package com.zhaoyi.shizhang.island

import android.content.Context
import com.zhaoyi.shizhang.data.EXPENSE_CATEGORIES_TEXT
import com.zhaoyi.shizhang.data.INCOME_CATEGORIES_TEXT
import com.zhaoyi.shizhang.data.LedgerActions
import com.zhaoyi.shizhang.data.LedgerTools
import com.zhaoyi.shizhang.data.Transaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** 一问一答的历史条目。只保留问句与最终答复，工具调用细节不跨轮保存（模型需要时会自己重新查）。 */
data class AskTurn(val question: String, val answer: String)

/**
 * 「AI 问账」客户端。
 *
 * 数据流（工具调用 / agent 形态，账本明细不会整包外发）：
 * ```
 * 提问 → 模型判断要查什么 → 返回 tool_calls
 *      → 本地 [LedgerTools] 执行（毫秒级，算数在这里完成）
 *      → 结果作为 tool 消息回填 → 模型组织语言 → 答案
 * ```
 *
 * 四条不可让步的约束：
 * 1. 算数在本地做，模型只负责选工具和表述，避免大模型心算错账。写操作也只走本地回调。
 * 2. 最多 [MAX_ROUNDS] 轮，最后一轮强制 `tool_choice=none`，防止死循环。
 * 3. 模型不支持工具调用（返回空）时，退化为「本地预聚合 + 单轮回答」，保证功能可用。
 * 4. 历史只保留「问句 + 最终答复」，不重放 tool_calls —— 重放需要逐字节还原协议字段，
 *    任何一处对不上服务端就 400；而模型需要旧数据时完全可以再查一次。
 */
object AskClient {

    /** 最大工具调用轮数（含最终作答那一轮）。 */
    private const val MAX_ROUNDS = 3

    /** MiMo 文本模型，与识别链路保持一致。 */
    private const val MIMO_MODEL = "xiaomi/mimo-v2.6-flash"

    data class Result(
        val answer: String,
        val rounds: Int,
        val usedFallback: Boolean,
    )

    /**
     * 回答一个关于账本的自然语言问题。
     *
     * @param transactions 当前账本全量数据（个人级数据量，内存里聚合足够；不需要动数据库结构）
     * @param actions      写操作通道（新增 / 修改 / 删除）。为 null 时写工具会返回只读错误。
     * @param history      之前轮次的一问一答，用于支持「那餐饮呢」这类追问
     * @param onDelta      流式增量回调。仅 MiMo 后端的最终作答轮会真正逐字回调；
     *                     传 null 或 OpenAI 兼容后端时，退化为一次性返回。
     */
    suspend fun ask(
        context: Context,
        question: String,
        transactions: List<Transaction>,
        actions: LedgerActions? = null,
        history: List<AskTurn> = emptyList(),
        onDelta: ((String) -> Unit)? = null,
        onProgress: ((String) -> Unit)? = null,
    ): Result = withContext(Dispatchers.IO) {
        require(question.isNotBlank()) { "问题不能为空" }

        val cal = Calendar.getInstance()
        val today = dayKey(cal.timeInMillis)
        val month = monthKey(cal.timeInMillis)
        cal.add(Calendar.MONTH, -1)
        val prevMonth = monthKey(cal.timeInMillis)

        val messages = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", systemPrompt(today, month, prevMonth)))
            history.forEach { turn ->
                put(JSONObject().put("role", "user").put("content", turn.question))
                put(JSONObject().put("role", "assistant").put("content", turn.answer))
            }
            put(JSONObject().put("role", "user").put("content", question.trim()))
        }

        val isMimo = RecognitionPipeline.isMimoBackend(context)
        val streamAvailable = if (isMimo) onDelta else null
        var round = 0
        onProgress?.invoke("正在理解问题…")
        while (round < MAX_ROUNDS) {
            round++
            // 最后一轮不再允许调工具，逼模型给出文字结论
            val allowTools = round < MAX_ROUNDS
            // 重要：只有"明确禁止调工具"的最后一轮才开流式。
            // 实测 MiMo 在 stream=true 与 tools 同时下发时会返回畸形内容
            // （`<tool_call><function=sum_flow` 后面几百个 null，连 `>` 都没有，无法解析），
            // 而结构化 tool_calls 只在非流式下可靠。所以工具轮一律非流式。
            val delta = if (!allowTools) streamAvailable else null
            if (round > 1) onProgress?.invoke("正在整理答案…")
            var msg = requestMessage(context, isMimo, messages, allowTools, delta)

            var content = msg.content
            var calls = msg.toolCalls

            // 兜底：正文里出现工具调用痕迹（XML 块 / 成串 null），说明这一轮没按协议返回。
            // 能解析就把参数捞回来当工具调用，解析不了就直接判为无效，绝不把脏文本当答案显示。
            if (calls.isEmpty() && looksLikeLeakedToolCall(content)) {
                val parsed = if (allowTools) parseXmlToolCalls(content) else null
                if (parsed != null) {
                    calls = parsed
                    content = ""
                    AppLog.i("问账", "从正文 XML 解析出 ${parsed.length()} 个工具调用")
                } else {
                    AppLog.i("问账", "round=$round 正文疑似畸形工具调用（len=${content.length}），丢弃")
                    content = ""
                }
            }

            // 取一个不可变的快照，避免 lambda 里改过 calls 后智能转换失效
            val callList = calls
            if (callList != null && callList.length() > 0 && allowTools) {
                // 回填 assistant 的 tool_calls（只保留协议必需字段，避免回声多余字段被服务端拒绝）
                messages.put(JSONObject().apply {
                    put("role", "assistant")
                    if (content.isNotBlank()) put("content", content) else put("content", JSONObject.NULL)
                    put("tool_calls", callList)
                })
                for (i in 0 until callList.length()) {
                    val call = callList.optJSONObject(i) ?: continue
                    val id = call.optString("id", "call_$i")
                    val fn = call.optJSONObject("function")
                    val name = fn?.optString("name").orEmpty()
                    val argText = fn?.optString("arguments").orEmpty().ifBlank { "{}" }
                    val args = try {
                        JSONObject(argText)
                    } catch (_: Exception) {
                        JSONObject()
                    }
                    val result = try {
                        onProgress?.invoke("正在查询账本 · ${toolLabel(name, args)}")
                        LedgerTools.execute(transactions, name, args, actions)
                    } catch (e: Exception) {
                        AppLog.e("问账", "工具执行失败 name=$name args=$argText", e)
                        JSONObject().put("error", e.message ?: "工具执行失败").toString()
                    }
                    AppLog.i("问账", "round=$round tool=$name args=$argText result=${result.take(300)}")
                    messages.put(JSONObject().apply {
                        put("role", "tool")
                        put("tool_call_id", id)
                        put("content", result)
                    })
                }
                continue
            }

            if (content.isNotBlank()) {
                return@withContext Result(stripAnswerLabels(content), round, false)
            }
            // 既没工具调用也没内容 —— 视为该后端未按协议返回，走兜底
            AppLog.i("问账", "round=$round 无 tool_calls 且无内容，转兜底")
            break
        }

        onProgress?.invoke("正在本地汇总账本…")
        val answer = fallbackAnswer(context, isMimo, question, transactions, today)
        Result(stripAnswerLabels(answer), round.coerceAtLeast(1), true)
    }

    // ------------------------------------------------------------------ 请求

    /** 一轮模型响应的归一化形态：正文 + tool_calls（流式与非流式在这里统一）。 */
    private data class ModelMessage(val content: String, val toolCalls: JSONArray?)

    private suspend fun requestMessage(
        context: Context,
        isMimo: Boolean,
        messages: JSONArray,
        allowTools: Boolean,
        onDelta: ((String) -> Unit)? = null,
    ): ModelMessage {
        val model = if (isMimo) MIMO_MODEL else RecognitionPipeline.readOpenAiConfig(context).model
        val payload = JSONObject().apply {
            put("model", model)
            put("messages", messages)
            put("temperature", 0)
            put("stream", isMimo && onDelta != null)
            put("max_tokens", 1200)
            if (isMimo) {
                // 关闭思考链：查账场景要的是快和稳，不需要长推理
                put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
            }
            if (allowTools) {
                put("tools", LedgerTools.specs())
                put("tool_choice", "auto")
            } else {
                put("tool_choice", "none")
            }
        }

        if (isMimo) {
            val client = MiclawRecognitionClient(context)
            if (onDelta != null) {
                val out = client.chatRawStream(payload, onDelta)
                return ModelMessage(out.content.trim(), out.toolCalls)
            }
            val msg = parseMessage(client.chatRaw(payload))
            return ModelMessage(msg.optString("content", "").trim(), msg.optJSONArray("tool_calls"))
        }

        // OpenAI 兼容后端目前只有非流式实现：整段返回，UI 会在结果到达时一次性显示
        val cfg = RecognitionPipeline.readOpenAiConfig(context)
        val msg = parseMessage(RecognitionPipeline.post(cfg.apiUrl, cfg.apiKey, payload))
        return ModelMessage(msg.optString("content", "").trim(), msg.optJSONArray("tool_calls"))
    }

    private fun parseMessage(raw: String): JSONObject {
        val root = JSONObject(raw)
        val choices = root.optJSONArray("choices")
            ?: error("模型返回格式异常：缺少 choices")
        if (choices.length() == 0) error("模型没有返回任何结果")
        return choices.getJSONObject(0).optJSONObject("message")
            ?: error("模型返回格式异常：缺少 message")
    }

    // ------------------------------------------------------------------ XML 工具调用兜底

    private val XML_CALL_BLOCK = Regex("""(?s)<tool_call>.*?</tool_call>""")
    private val XML_FUNCTION = Regex("""(?s)<function=([^>]*)>(.*?)</function>""")
    private val XML_PARAMETER = Regex("""(?s)<parameter=([^>]*)>(.*?)</parameter>""")

    /** tool_calls 可能为 null 或空数组，两种情况都算"没有工具调用"。 */
    private fun JSONArray?.isEmpty(): Boolean = this == null || length() == 0

    /**
     * 正文里是否出现工具调用痕迹：XML 块、孤立标签，或成串的 null。
     * 后者是实测到的畸形输出（`<function=sum_flow` + 几百个 null，连 `>` 都没有）。
     */
    private fun looksLikeLeakedToolCall(text: String): Boolean =
        text.contains("<tool_call") || text.contains("<function=") ||
            Regex("(?i)(?:null){4,}").containsMatchIn(text)

    /**
     * 给 UI 用的一行工具说明：`拆分构成（2026-11 · 按分类 · 支出）`。
     * 只翻译人名和关键参数，不把整段 JSON 丢给用户看。
     */
    private fun toolLabel(name: String, args: JSONObject): String {
        val verb = when (name) {
            "sum_flow" -> "统计收支"
            "breakdown" -> "拆分构成"
            "list_txns" -> "查明细"
            "add_txn" -> "记一笔"
            "update_txn" -> "改账单"
            "delete_txn" -> "删账单"
            else -> name
        }
        val parts = buildList {
            args.optString("month").takeIf { it.isNotBlank() }?.let { add(it) }
            val s = args.optString("start")
            val e = args.optString("end")
            if (s.isNotBlank() || e.isNotBlank()) {
                add("${s.ifBlank { "…" }}~${e.ifBlank { "…" }}")
            }
            args.optString("dim").takeIf { it.isNotBlank() }?.let {
                add("按" + when (it) {
                    "merchant" -> "商户"
                    "day" -> "日期"
                    else -> "分类"
                })
            }
            args.optString("category").takeIf { it.isNotBlank() && it != "null" }?.let { add(it) }
            args.optString("merchant").takeIf { it.isNotBlank() && it != "null" }?.let { add(it) }
            args.optString("kind").takeIf { it.isNotBlank() && it != "all" && it != "null" }?.let {
                add(if (it == "income") "收入" else "支出")
            }
            if (args.has("amount")) {
                args.optString("amount").takeIf { it.isNotBlank() }?.let { add("¥$it") }
            }
        }
        return if (parts.isEmpty()) verb else "$verb（${parts.joinToString(" · ")}）"
    }

    /**
     * 把 Qwen 系模板的 XML 工具调用解析成标准 tool_calls 结构。
     *
     * 实测 MiMo 会吐出 `<function=breakdownnullnull…>` 这种名字（模板占位符漏进正文），
     * 所以名字只取前导标识符，后面的垃圾一律丢掉。
     */
    private fun parseXmlToolCalls(text: String): JSONArray? {
        val calls = JSONArray()
        for (block in XML_CALL_BLOCK.findAll(text)) {
            val fn = XML_FUNCTION.find(block.value) ?: continue
            val name = Regex("^[A-Za-z_][A-Za-z0-9_]*")
                .find(fn.groupValues[1].trim())?.value ?: continue
            if (name.isBlank()) continue
            val args = JSONObject()
            for (p in XML_PARAMETER.findAll(fn.groupValues[2])) {
                val key = p.groupValues[1].trim().trim('"', '\'')
                if (key.isNotBlank()) args.put(key, p.groupValues[2].trim())
            }
            calls.put(JSONObject().apply {
                put("id", "call_xml_${calls.length()}")
                put("type", "function")
                put("function", JSONObject().apply {
                    put("name", name)
                    put("arguments", args.toString())
                })
            })
        }
        return calls.takeIf { it.length() > 0 }
    }

    // ------------------------------------------------------------------ 兜底

    /**
     * 兜底链路：模型不支持工具调用（或协议不兼容）时，本地把最近 3 个月算成摘要，
     * 单轮请求让它「只读数字、只做表述」。功能降级但不失效。
     */
    private suspend fun fallbackAnswer(
        context: Context,
        isMimo: Boolean,
        question: String,
        transactions: List<Transaction>,
        today: String,
    ): String {
        val digest = buildDigest(transactions)
        val messages = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", FALLBACK_PROMPT))
            put(JSONObject().put("role", "user").put("content", "今天是 $today。\n账本统计（已由本地精确计算）：\n$digest\n\n用户问题：$question"))
        }
        val raw = requestMessage(context, isMimo, messages, allowTools = false)
        return raw.content.ifBlank { "抱歉，这次没能取到答案，请稍后再试。" }
    }

    /** 最近 3 个月 + 全量的收支与分类摘要，体积控制在 1KB 上下。 */
    private suspend fun buildDigest(transactions: List<Transaction>): String {
        val sb = StringBuilder()
        val cal = Calendar.getInstance()
        repeat(3) { i ->
            val key = monthKey(cal.timeInMillis)
            val sum = LedgerTools.execute(
                transactions, "sum_flow",
                JSONObject().put("month", key).put("kind", "all")
            )
            val byCat = LedgerTools.execute(
                transactions, "breakdown",
                JSONObject().put("month", key).put("dim", "category").put("kind", "expense").put("limit", 10)
            )
            sb.append("[").append(key).append("]\n合计: ").append(sum).append("\n分类: ").append(byCat).append("\n")
            cal.add(Calendar.MONTH, -1)
        }
        sb.append("[全部] ")
            .append(
                LedgerTools.execute(
                    transactions, "sum_flow",
                    JSONObject().put("start", "2000-01-01").put("end", "2099-12-31").put("kind", "all")
                )
            )
        return sb.toString()
    }

    // ------------------------------------------------------------------ 提示词

    private fun systemPrompt(today: String, month: String, prevMonth: String): String = """
        你是「拾账」的账本助手，通过调用工具查询、修改用户手机本地的记账数据来回答问题。

        硬性规则：
        1. 任何金额、笔数、占比、排名，只能来自工具返回的结果，禁止心算、估算或推测。
        2. 需要数据时必须先调用工具，不要凭常识或假设回答。
        3. 只有用户**明确要求记账**（「帮我记一笔」「记下来」「记一下」）时，才调用 add_txn 写入；
           用户只是在询问、统计、抱怨花销时，绝对不要写入。
        4. 调用 add_txn 前必须确认三件事：金额（大于 0）、是支出还是收入、分类。
           任何一项用户没说明，就先追问，不要替他挑一个。
        5. 分类只能从这两组里原样取一个：支出用（${EXPENSE_CATEGORIES_TEXT}），收入用（${INCOME_CATEGORIES_TEXT}）。
        6. add_txn / update_txn / delete_txn 返回 ok=true 才算成功；要据此回报「改了什么」，不要把失败说成成功。
        7. 工具返回为空、或没有对应维度时，直接说明「账本里没有这项数据」，不要编造。
        8. 语气像朋友聊天，简短、口语化，不要公文腔：
           - 第一句直接说结果本身，例如「这个月花了 1987 块，一半以上在吃饭」；
           - 禁止写「结论：」「答案：」「总结：」「综上所述」「根据查询结果」这类标签和套话；
           - 后面最多补 2-4 个关键数字。金额保留两位小数，占比保留一位小数。
        9. 排版用 Markdown，但保持精简：
           - 3 项以上的数据对比用表格（表头一行 + 分隔行 + 数据行），表格不超过 5 列；
           - 需要罗列时用「- 」开头的短列表，不要在列表里再套列表；
           - 不要用 # 标题、不要加粗整段、不要写代码块；
           - 最关键的数字放第一句，不要先铺垫背景。
        10. 时间约定：今天是 $today，「这个月/本月」指 $month，「上个月」指 $prevMonth。
        11. 修改或删除账单（update_txn / delete_txn）的流程，缺一步都不许动手：
            a. 先按用户描述用 list_txns 找到那笔，从返回里取 id；
            b. 如果命中多笔、或用户描述不足以唯一定位，就把候选列出来问「是哪一笔」，不要自己挑；
            c. 只传用户明确说到的字段，没提到的字段不要传（update_txn 会保留原值）；
            d. 删除只有用户明确说「删掉/删除/去掉」时才执行，不要因为用户说「记错了」就擅自删除。
    """.trimIndent()

    private val FALLBACK_PROMPT = """
        你是「拾账」的账本助手。用户的问题会附带一份本地已精确计算好的账本统计 JSON。

        硬性规则：
        1. 只能引用 JSON 中出现的数字，禁止做任何加减乘除，禁止估算。
        2. JSON 里没有的数据就直说「账本里没有这项数据」，不要编造。
        3. 第一句直接说结果本身，再补 2-4 个关键数字；不要写「结论：」「答案：」这类标签，
           也不要用「根据统计」「综上所述」这类公文腔。金额两位小数，占比一位小数。
    """.trimIndent()

    // ------------------------------------------------------------------ 时间

    private fun dayKey(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(ms))

    private fun monthKey(ms: Long): String =
        SimpleDateFormat("yyyy-MM", Locale.CHINA).format(Date(ms))
}

/**
 * 出口清洗：去掉开头的小标题、残留的 XML 工具调用块，以及模板漏出来的成串 null。
 *
 * 提示词已经禁止这些，模型偶尔还是会带；流式与最终结果都过这一层，避免先闪一下脏文本。
 */
internal fun stripAnswerLabels(text: String): String {
    var t = text
    t = t.replace(Regex("(?s)<tool_call>.*?</tool_call>"), "")
    t = t.replace(Regex("""(?i)(?:null){4,}"""), "")
    t = t.replace(Regex("""(?i)<function=[^>]*>?"""), "")
    t = t.replace(Regex("""</?function>"""), "")
    t = t.replace(Regex("^\\s*(结论|答案|总结|答复|回答)\\s*[:：]\\s*"), "")
    return t.trim()
}

