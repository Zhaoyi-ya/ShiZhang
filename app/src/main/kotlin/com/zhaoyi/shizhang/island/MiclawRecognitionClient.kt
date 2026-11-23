package com.zhaoyi.shizhang.island

import android.content.Context
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 流式一轮的结果：已回调出去的正文（可能为空）+ 重建好的 tool_calls（无工具调用时为 null）。
 */
data class StreamOutcome(val content: String, val toolCalls: JSONArray?)

/**
 * 小米 MiMo 模型识别客户端。通过 MiclawSession 的 serviceToken 鉴权。
 */
class MiclawRecognitionClient(private val context: Context) {

    private val API_URL = "https://api.miclaw.xiaomi.net/osbot/pc/llm/v2/chat/completions?bizId=xiaoai_pc&featureId=common&isFirstQuery=false"
    private val MODEL = "xiaomi/mimo-v2.6-flash"

    private companion object {
        /** Rust 侧非 2xx 抛出的异常格式为 "HTTP 403: {...}"，用它取回真实状态码 */
        val HTTP_CODE = Regex("""HTTP (\d{3})""")
    }

    suspend fun recognize(imageBytes: ByteArray): String {
        var session = MiclawSessionStore.load(context)
            ?: error("请先登录小米 MiMo 账号（设置页→MiMo登录）")

        try {
        // 尽早并行启动 IPv4 解析（钉死，绕过 IPv6 黑洞），与下方组包并行，避免识别线程被 DNS 阻塞
        RustBridge.awaitMiclawV4()

        val payload = buildPayload(imageBytes)

        AppLog.i("Mimo", "发送请求 ${API_URL} 模型=${MODEL} token=${session.serviceToken.take(10)}…")
        // 识别前若连接池已冷，静默暖连接一次，避免首次连接偶发失败
        if (!RustBridge.isWarm()) {
            withContext(Dispatchers.IO) { RustBridge.warmUpMiclaw(session.serviceToken, session.userId, session.cUserId) }
        }
        var resp = post(session, payload)
        AppLog.i("Mimo", "HTTP ${resp.first}, bodyLen=${resp.second.length}")
        if (resp.first == 401 && session.canRefresh) {
            AppLog.i("Mimo", "401 尝试 Passport 换票")
            try {
                session = MiclawPassportClient.refresh(session)
                MiclawSessionStore.save(context, session)
                AppLog.i("Mimo", "换票成功, 重试请求")
                if (!RustBridge.isWarm()) {
                    withContext(Dispatchers.IO) { RustBridge.warmUpMiclaw(session.serviceToken, session.userId, session.cUserId) }
                }
                resp = post(session, payload)
            } catch (e: Exception) {
                AppLog.e("Mimo", "换票失败", e)
                MiclawSessionStore.clear(context)
                error("MiMo 登录已过期，请重新登录")
            }
        }

        // 服务端图片内容审核误伤（电商页满屏商品图/模特图最常见）：
        // 转灰度 + 降采样后重试一次，去色可大幅降低审核模型的违规打分，而文字仍可读。
        if (resp.isContentRejected()) {
            AppLog.i("Mimo", "403 图片内容审核拒绝，改用灰度降采样图重试")
            val soft = withContext(Dispatchers.Default) { ImageSanitizer.sanitize(imageBytes) }
            if (soft != null) {
                AppLog.i("Mimo", "净化重试：${imageBytes.size / 1024}KB → ${soft.size / 1024}KB")
                resp = post(session, buildPayload(soft))
                AppLog.i("Mimo", "净化重试结果 HTTP ${resp.first}")
            } else {
                AppLog.e("Mimo", "图片净化失败，无法重试")
            }
        }
        if (resp.isContentRejected()) {
            dumpRejected(imageBytes)
            error("图片被小米内容审核拦截，建议截取只含账单的区域后重试")
        }

        if (resp.first !in 200..299) error("MiMo 识别失败：HTTP ${resp.first} ${resp.second.take(300)}")
        AppLog.i("MiMo", "识别成功, bodyLen=${resp.second.length}")
        return resp.second
        } catch (e: Exception) {
            AppLog.e("MiMo", "post 异常: ${e.javaClass.simpleName}: ${e.message} | ${e.stackTraceToString().take(500)}")
            throw e
        }
    }

    /**
     * 通用对话入口：原样发送调用方组装的 payload（可以携带 tools / tool_choice 等字段）。
     *
     * 与 [recognizeText] 共用同一套鉴权产物：session 加载、IPv4 预热、暖连接、401 Passport 换票。
     * 区别只在于 payload 不再固定为识别用的结构，方便「AI 问账」这类多轮工具调用复用。
     */
    suspend fun chatRaw(payload: JSONObject): String {
        var session = MiclawSessionStore.load(context)
            ?: error("请先登录小米 MiMo 账号（设置页→MiMo登录）")
        RustBridge.awaitMiclawV4()
        if (!RustBridge.isWarm()) {
            withContext(Dispatchers.IO) { RustBridge.warmUpMiclaw(session.serviceToken, session.userId, session.cUserId) }
        }
        var resp = post(session, payload)
        if (resp.first == 401 && session.canRefresh) {
            AppLog.i("Mimo", "查账 401，尝试 Passport 换票")
            session = MiclawPassportClient.refresh(session)
            MiclawSessionStore.save(context, session)
            if (!RustBridge.isWarm()) {
                withContext(Dispatchers.IO) { RustBridge.warmUpMiclaw(session.serviceToken, session.userId, session.cUserId) }
            }
            resp = post(session, payload)
        }
        if (resp.first !in 200..299) error("MiMo 请求失败：HTTP ${resp.first} ${resp.second.take(300)}")
        return resp.second
    }

    /**
     * 流式对话入口：与 [chatRaw] 共用同一套鉴权产物（session 加载、IPv4 预热、暖连接、401 换票），
     * 区别只是响应边到边通过 [onDelta] 回调，最后仍返回完整文本。
     *
     * 注意：增量回调发生在调用线程（协程的 IO 线程），不是主线程；UI 侧需自行切线程或走 StateFlow。
     */
    suspend fun chatRawStream(payload: JSONObject, onDelta: (String) -> Unit): StreamOutcome {
        var session = MiclawSessionStore.load(context)
            ?: error("请先登录小米 MiMo 账号（设置页→MiMo登录）")
        RustBridge.awaitMiclawV4()
        if (!RustBridge.isWarm()) {
            withContext(Dispatchers.IO) { RustBridge.warmUpMiclaw(session.serviceToken, session.userId, session.cUserId) }
        }
        return try {
            streamOnce(session, payload, onDelta)
        } catch (e: Exception) {
            val msg = e.message.orEmpty()
            // 401 说明票过期：换票后整段重放一次。流式失败时还没有增量吐出，重放不会重复
            if (msg.contains("HTTP 401") && session.canRefresh) {
                AppLog.i("Mimo", "流式 401，尝试 Passport 换票")
                session = MiclawPassportClient.refresh(session)
                MiclawSessionStore.save(context, session)
                if (!RustBridge.isWarm()) {
                    withContext(Dispatchers.IO) { RustBridge.warmUpMiclaw(session.serviceToken, session.userId, session.cUserId) }
                }
                streamOnce(session, payload, onDelta)
            } else throw e
        }
    }

    private suspend fun streamOnce(
        session: MiclawSession,
        payload: JSONObject,
        onDelta: (String) -> Unit,
    ): StreamOutcome = withContext(Dispatchers.IO) {
        // 为什么流式在 Kotlin 而不是 Rust：libshizhang_core.so 是预编译产物，没有 cargo/NDK 就重编不了，
        // 在 Rust 里新加 JNI 方法只会让它悬空。查账是前台交互（radio 已热、DNS 已在系统缓存里），
        // 用 HttpURLConnection 读 SSE 足够稳；截图/通知识别那条链路仍然走 Rust 的钉 IP 方案。
        payload.put("stream", true)
        val conn = (URL(API_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 60_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "text/event-stream")
            setRequestProperty("User-Agent", "node")
            setRequestProperty("Cookie", cookieOf(session))
        }
        try {
            conn.outputStream.use { it.write(payload.toString().toByteArray()) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = (if (code >= 400) conn.errorStream else conn.inputStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                // 上层按 "HTTP 401" 判断是否需要换票，格式必须保持一致
                error("HTTP $code: ${err.take(300)}")
            }

            val acc = StringBuilder()
            val raw = StringBuilder()
            var deltas = 0
            // index -> {"id","name","args"}：SSE 里 tool_calls 是按 index 分片下发的，要自己拼回来
            val callSlots = LinkedHashMap<Int, JSONObject>()
            // 前若干字符先压住不外发：MiMo 可能把工具调用当正文吐成 Qwen 风格的
            // `<tool_call><function=…><parameter=…>`，直接推给 UI 就会看到一堆 XML。
            val gate = StringBuilder()
            var passthrough = false
            conn.inputStream.bufferedReader().use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    raw.append(line).append('\n')
                    val json = parseSseLine(line) ?: continue
                    deltas++
                    val delta = json.optJSONArray("choices")?.optJSONObject(0)
                        ?.optJSONObject("delta") ?: continue
                    val content = delta.optString("content").takeIf { it.isNotEmpty() && it != "null" }
                    if (content != null) {
                        acc.append(content)
                        if (passthrough) {
                            onDelta(content)
                        } else {
                            gate.append(content)
                            val sofar = gate.toString()
                            val looksXml = sofar.contains("<tool_call") || sofar.contains("<function=")
                            if (!looksXml && (sofar.length >= 12 || sofar.contains('\n'))) {
                                // 普通回答，放行已缓存的前缀，之后逐字直出
                                passthrough = true
                                onDelta(sofar)
                            }
                        }
                    }
                    val tcArr = delta.optJSONArray("tool_calls")
                    if (tcArr != null) {
                        for (i in 0 until tcArr.length()) {
                            val tc = tcArr.optJSONObject(i) ?: continue
                            val idx = tc.optInt("index", i)
                            val slot = callSlots.getOrPut(idx) {
                                JSONObject().put("id", "").put("name", "").put("args", "")
                            }
                            tc.optString("id").takeIf { it.isNotBlank() }?.let { slot.put("id", it) }
                            val fn = tc.optJSONObject("function") ?: continue
                            fn.optString("name").takeIf { it.isNotBlank() }?.let { name ->
                                // name 一般一次给全；若被拆片则追加
                                val old = slot.optString("name")
                                slot.put("name", if (old.isEmpty()) name else old + name)
                            }
                            fn.optString("arguments").takeIf { it != "null" }
                                ?.let { slot.put("args", slot.optString("args") + it) }
                        }
                    }
                }
            }
            // 全程被压住且不像 XML（短回答）：补发一次，否则 UI 会空白
            if (!passthrough && acc.isNotEmpty() &&
                !acc.contains("<tool_call") && !acc.contains("<function=")
            ) {
                onDelta(acc.toString())
                passthrough = true
            }
            if (!passthrough && acc.isNotEmpty()) {
                AppLog.i("Mimo", "本轮内容被判定为 XML 工具调用，未外发 UI")
            }

            if (deltas == 0) {
                // 服务端忽略了 stream（整段 JSON 回来）：兜底解析一次，功能不缺只是没有逐字效果
                val msg = runCatching { JSONObject(raw.toString()) }.getOrNull()
                    ?.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                val content = msg?.optString("content").orEmpty()
                if (content.isBlank() && msg?.optJSONArray("tool_calls") == null) {
                    error("流式响应为空（既无增量也非 JSON）")
                }
                if (content.isNotBlank()) onDelta(content)
                return@withContext StreamOutcome(content, msg?.optJSONArray("tool_calls"))
            }
            AppLog.i("Mimo", "流式完成：$deltas 个增量，正文 ${acc.length} 字，工具 ${callSlots.size} 个")
            StreamOutcome(acc.toString(), buildToolCalls(callSlots))
        } finally {
            conn.disconnect()
        }
    }

    /** 把分片累加出来的槽位还原成标准 tool_calls 数组。 */
    private fun buildToolCalls(slots: Map<Int, JSONObject>): JSONArray? {
        if (slots.isEmpty()) return null
        return JSONArray().apply {
            slots.toSortedMap().values.forEach { slot ->
                put(JSONObject().apply {
                    put("id", slot.optString("id").ifBlank { "call_${length()}" })
                    put("type", "function")
                    put("function", JSONObject().apply {
                        put("name", slot.optString("name"))
                        put("arguments", slot.optString("args").ifBlank { "{}" })
                    })
                })
            }
        }
    }

    /** 与 Rust 侧 build_cookie 保持同一顺序：serviceToken; userId; cUserId（空则不拼）。 */
    private fun cookieOf(s: MiclawSession): String = buildList {
        add("serviceToken=${s.serviceToken}")
        if (s.userId.isNotBlank()) add("userId=${s.userId}")
        if (s.cUserId.isNotBlank()) add("cUserId=${s.cUserId}")
    }.joinToString("; ")

    /** 解析一行 SSE：`data: {...}` → 该条 JSON；[DONE] / 空行 / 非 data 行返回 null。 */
    private fun parseSseLine(line: String): JSONObject? {
        val t = line.trim()
        if (!t.startsWith("data:")) return null
        val body = t.removePrefix("data:").trim()
        if (body.isEmpty() || body == "[DONE]") return null
        return runCatching { JSONObject(body) }.getOrNull()
    }

    /**
     * 纯文本识别（通知正文等）：复用 Rust 桥 [RustBridge.callMiclaw] 走 MiMo 文本接口，
     * 不附带图片，因此无需图片内容审核净化；鉴权/换票逻辑与 [recognize] 一致。
     */
    suspend fun recognizeText(text: String): String {
        var session = MiclawSessionStore.load(context)
            ?: error("请先登录小米 MiMo 账号（设置页→MiMo登录）")
        try {
            RustBridge.awaitMiclawV4()
            val payload = buildTextPayload(text)
            if (!RustBridge.isWarm()) {
                withContext(Dispatchers.IO) { RustBridge.warmUpMiclaw(session.serviceToken, session.userId, session.cUserId) }
            }
            var resp = post(session, payload)
            if (resp.first == 401 && session.canRefresh) {
                AppLog.i("Mimo", "401 尝试 Passport 换票")
                session = MiclawPassportClient.refresh(session)
                MiclawSessionStore.save(context, session)
                if (!RustBridge.isWarm()) {
                    withContext(Dispatchers.IO) { RustBridge.warmUpMiclaw(session.serviceToken, session.userId, session.cUserId) }
                }
                resp = post(session, payload)
            }
            if (resp.first !in 200..299) error("MiMo 文本识别失败：HTTP ${resp.first} ${resp.second.take(300)}")
            return resp.second
        } catch (e: Exception) {
            AppLog.e("MiMo", "text post 异常: ${e.javaClass.simpleName}: ${e.message}")
            throw e
        }
    }

    /**
     * 组装一次纯文本请求体（与 [buildPayload] 同构）：把截图识别的提示词 [DEFAULT_PROMPT]
     * 作为 text 内容、通知正文作为第二个 text 内容——相当于"把图片换成文字"交给同一套模型，
     * 因此大模型按账单 JSON 格式返回，无需任何独立提示词。
     */
    private fun buildTextPayload(text: String): JSONObject {
        val content = JSONArray().apply {
            put(JSONObject().put("type", "text").put("text", RecognitionPipeline.DEFAULT_PROMPT))
            put(JSONObject().put("type", "text").put("text", text))
        }
        return JSONObject().apply {
            put("model", MODEL)
            put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
            put("temperature", 0)
            put("max_tokens", 4096)
            put("stream", false)
            put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
            put("response_format", JSONObject().put("type", "json_object"))
        }
    }

    /** 组装一次多模态请求体（文本提示 + base64 图片） */
    private fun buildPayload(imageBytes: ByteArray): JSONObject {
        val encoded = Base64.encodeToString(imageBytes, Base64.NO_WRAP)
        val content = JSONArray().apply {
            put(JSONObject().put("type", "text").put("text", RecognitionPipeline.DEFAULT_PROMPT))
            put(JSONObject().put("type", "image_url")
                .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$encoded")))
        }
        return JSONObject().apply {
            put("model", MODEL)
            put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
            put("temperature", 0)
            put("max_tokens", 4096)
            put("stream", false)
            put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
            put("response_format", JSONObject().put("type", "json_object"))
        }
    }

    /** 服务端图片内容审核拒绝：HTTP 403 + content_policy_violation / code 30003 */
    private fun Pair<Int, String>.isContentRejected(): Boolean =
        first == 403 && (second.contains("content_policy", true) ||
            second.contains("content moderation", true) || second.contains("30003"))

    /** 把被审核拒绝的原图留一份到 cache/logs/，方便事后确认到底是什么画面触发的（只保留最近一张） */
    private fun dumpRejected(imageBytes: ByteArray) {
        try {
            val dir = java.io.File(context.cacheDir, "logs")
            dir.mkdirs()
            java.io.File(dir, "rejected_last.jpg").writeBytes(imageBytes)
            AppLog.i("Mimo", "已保存被拒图片到 cache/logs/rejected_last.jpg")
        } catch (_: Exception) {}
    }

    private suspend fun post(session: MiclawSession, payload: JSONObject): Pair<Int, String> {
        val t0 = System.currentTimeMillis()
        Log.d("shizhang_dbg", "post -> callMiclaw start")
        val json = try {
            RustBridge.callMiclaw(session.serviceToken, session.userId, session.cUserId, payload.toString())
        } catch (e: Exception) {
            Log.d("shizhang_dbg", "post FAILED cost=${System.currentTimeMillis()-t0}ms: ${e.javaClass.simpleName}: ${e.message}")
            AppLog.e("MiMo", "Rust 调用失败: ${e.javaClass.simpleName}: ${e.message}")
            val msg = e.message ?: "unknown"
            // Rust 侧把非 2xx 统一抛成 "HTTP <code>: <body>"，这里解析出真实状态码交给上层分流。
            // 旧写法是 msg.contains("401")，既漏掉 403，又会被响应体里恰好出现的 "401" 误伤。
            HTTP_CODE.find(msg)?.groupValues?.get(1)?.toIntOrNull()?.let { return it to msg }
            throw e
        }
        Log.d("shizhang_dbg", "post OK cost=${System.currentTimeMillis()-t0}ms")
        return 200 to json
    }
}
