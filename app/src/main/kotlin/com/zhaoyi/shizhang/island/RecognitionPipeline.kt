package com.zhaoyi.shizhang.island

import android.content.Context
import android.util.Base64
import com.zhaoyi.shizhang.data.EXPENSE_CATEGORIES_TEXT
import com.zhaoyi.shizhang.data.INCOME_CATEGORIES_TEXT
import com.zhaoyi.shizhang.data.Transaction
import com.zhaoyi.shizhang.data.TransactionType
import com.zhaoyi.shizhang.data.normalizeCategory
import com.zhaoyi.shizhang.data.CategoryRules
import com.zhaoyi.shizhang.data.categoryFor
import com.zhaoyi.shizhang.data.categoriesFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.internal.http2.ErrorCode
import okhttp3.internal.http2.StreamResetException
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketException
import java.text.Normalizer
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resumeWithException

/**
 * 在线大模型识别客户端。调用 OpenAI 兼容 API（含 MiMo、智谱等）。
 */
object RecognitionPipeline {

    private val openAiClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .callTimeout(50, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .build()
    private val openAiHttp1Client by lazy {
        openAiClient.newBuilder().protocols(listOf(Protocol.HTTP_1_1)).build()
    }
    private val jsonContentType = "application/json; charset=utf-8".toMediaType()
    private val jsonFence = Regex("""\A\x60\x60\x60(?:json)?\s*(.*?)\s*\x60\x60\x60\z""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val amountPattern = Regex("""([+-])?\s*(?:[¥￥]|(?i:CNY|RMB))?\s*([+-])?\s*([0-9]+|[0-9]{1,3}(?:,[0-9]{3})+)(?:\.([0-9]{1,2}))?\s*元?""")

    private const val SYSTEM_PROMPT = "你是订单与账单信息提取引擎。你必须只输出 JSON，不能输出 Markdown。"

    suspend fun recognize(context: Context, imageBytes: ByteArray, onParsing: (() -> Unit)? = null): RecognizedData =
        withContext(Dispatchers.IO) {
            if (isMimoBackend(context)) {
                val session = MiclawSessionStore.load(context)
                if (session != null && session.isUsable) {
                    AppLog.i("识别", "使用 MiMo 后端")
                    val client = MiclawRecognitionClient(context)
                    val response = client.recognize(imageBytes)
                    if (onParsing != null) withContext(Dispatchers.Main) { onParsing() }
                    return@withContext parseResponse(context, response)
                }
                error("未登录小米 MiMo，请先在「设置 → 大模型配置」中登录")
            }

            AppLog.i("识别", "使用 OpenAI 兼容后端")
            val encoded = Base64.encodeToString(imageBytes, Base64.NO_WRAP)
            val config = readOpenAiConfig(context)
            val payload = JSONObject().apply {
                put("model", config.model)
                put("stream", false)
                put("messages", org.json.JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT))
                    put(JSONObject().put("role", "user").put("content", org.json.JSONArray().apply {
                        put(JSONObject().put("type", "image_url")
                            .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$encoded")))
                        put(JSONObject().put("type", "text").put("text", DEFAULT_PROMPT))
                    }))
                })
                put("max_tokens", 4096)
                put("temperature", 0)
                put("response_format", JSONObject().put("type", "json_object"))
            }
            val response = post(config.apiUrl, config.apiKey, payload)
            if (onParsing != null) withContext(Dispatchers.Main) { onParsing() }
            parseResponse(context, response)
        }

    /**
     * 模型正常回复、但内容不是账单（服务端公告/功能限制/拒答等）时，除了向界面抛提示，
     * 再发一条普通通知把模型原文带出来，避免只看到笼统的「格式有误」。
     */
    private fun parseResponse(context: Context, response: String): RecognizedData =
        try {
            parseOrders(response)
        } catch (notice: ModelNoticeException) {
            AppLog.i("识别提示", notice.notice.take(200))
            IslandController.notifyModelNotice(context, notice.notice)
            throw notice
        }

    /** 当前是否选择「小米 MiMo」后端（默认 mimo，保持原行为）。 */
    internal fun isMimoBackend(context: Context): Boolean {
        val prefs = com.zhaoyi.shizhang.SecurePrefs.open(context, "recognition")
        return prefs.getString("recognition_backend", "mimo") != "openai"
    }

    /** 读取 OpenAI 兼容后端的接口配置，未配置 API 地址 / 模型 / Key 时直接报错。 */
    internal fun readOpenAiConfig(context: Context): OpenAiConfig {
        val prefs = com.zhaoyi.shizhang.SecurePrefs.open(context, "recognition")
        val apiUrl = prefs.getString("api_url", "")!!
        val apiKey = prefs.getString("api_key", "")!!
        val model = prefs.getString("model", "")!!
        require(apiUrl.isNotBlank()) { "未配置 API 地址（请先在「设置 → 大模型配置 → OpenAI 兼容」中填写接口信息）" }
        require(model.isNotBlank()) { "未配置模型名称（请先在「设置 → 大模型配置 → OpenAI 兼容」中填写模型名称）" }
        require(apiKey.isNotBlank()) { "未配置 API Key（请先在「设置 → 大模型配置 → OpenAI 兼容」中填写接口信息）" }
        return OpenAiConfig(apiUrl, apiKey, model)
    }

    internal data class OpenAiConfig(
        val apiUrl: String,
        val apiKey: String,
        val model: String,
    )

    internal suspend fun post(apiUrl: String, apiKey: String, payload: JSONObject): String {
        val request = Request.Builder()
            .url(apiUrl)
            .header("Authorization", "Bearer $apiKey")
            .header("api-key", apiKey)
            .post(payload.toString().toRequestBody(jsonContentType))
            .build()
        return try {
            withTimeoutOrNull(55_000) {
                try {
                    executeOpenAi(openAiClient, request)
                } catch (error: StreamResetException) {
                    when (error.errorCode) {
                        ErrorCode.INTERNAL_ERROR, ErrorCode.PROTOCOL_ERROR, ErrorCode.HTTP_1_1_REQUIRED -> {
                            AppLog.i("OpenAI 兼容", "HTTP/2 ${error.errorCode}，使用 HTTP/1.1 重试一次")
                            executeOpenAi(openAiHttp1Client, request)
                        }
                        else -> throw error
                    }
                } catch (_: SocketException) {
                    delay(500)
                    executeOpenAi(openAiClient, request)
                }
            } ?: error("模型请求超时，请检查网络后重试")
        } catch (error: IOException) {
            val message = when (error) {
                is InterruptedIOException -> "模型请求超时，请检查网络后重试"
                is SSLException -> "模型服务的 HTTPS 连接失败，请检查接口地址和证书"
                is StreamResetException -> "模型服务中断了连接，请稍后重试"
                else -> "无法完成模型请求，请检查网络和接口地址后重试"
            }
            val reason = if (error is StreamResetException) error.errorCode.name else error.javaClass.simpleName
            AppLog.e("OpenAI 兼容", "请求失败 ($reason)")
            throw IOException(message, error)
        }
    }

    private suspend fun executeOpenAi(client: OkHttpClient, request: Request): String = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                continuation.resumeWith(runCatching {
                    response.use {
                        check(it.isSuccessful) { "模型请求失败：HTTP " + it.code }
                        it.body?.string().orEmpty()
                    }
                })
            }
        })
    }

    internal fun parseOrders(response: String): RecognizedData {
        val root = runCatching { JSONObject(response) }.getOrNull()
            ?: error("模型返回的账单格式有误，请重试")
        val json = if (root.has("choices")) {
            val content = root.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                ?.optString("content")?.trim().orEmpty()
            if (content.isEmpty()) error("模型返回的账单格式有误，请重试")
            val unwrapped = jsonFence.matchEntire(content)?.groupValues?.get(1) ?: content
            val parsed = runCatching { JSONObject(unwrapped) }.getOrNull()
            // 模型正常回复了非 JSON 文本（如小米 MiMo 的服务公告）——不是解析出错，原文交给上层提示
                ?: throw ModelNoticeException(content)
            if (!parsed.has("orders") && !parsed.has("type") && !parsed.has("orderAmount") && !parsed.has("brandName")) {
                throw ModelNoticeException(content)
            }
            parsed
        } else {
            // 无 choices 包装：可能是服务端直接返回的账单 JSON，也可能是其它内容（公告 / 错误体）
            if (!root.has("orders") && !root.has("type") && !root.has("orderAmount") && !root.has("brandName")) {
                throw ModelNoticeException(response.take(300))
            }
            root
        }
        val orders = if (json.has("orders")) {
            val array = json.optJSONArray("orders") ?: error("模型没有返回有效的账单列表，请重试")
            List(array.length()) { array.opt(it) as? JSONObject }
        } else {
            listOf(json)
        }

        val transactions = mutableListOf<Transaction>()
        var skippedOrderCount = 0
        for (order in orders) {
            if (order?.optString("type")?.trim()?.equals("none", ignoreCase = true) == true) continue
            val transaction = order?.let { parseOrder(it) }
            if (transaction == null) skippedOrderCount++ else transactions.add(transaction)
        }
        return RecognizedData(transactions, skippedOrderCount)
    }

    private fun parseOrder(order: JSONObject): Transaction? {
        val type = when (order.optString("type").trim().lowercase(Locale.ROOT)) {
            "income", "in" -> TransactionType.INCOME
            "expense", "out" -> TransactionType.EXPENSE
            else -> return null
        }
        val amount = parseAmount(order.optString("orderAmount"), type) ?: return null
        val date = order.textField("date")
        val time = order.textField("time")
        val happenedAt = if (date == null && time == null) {
            System.currentTimeMillis()
        } else {
            parseDateTime(date, time) ?: return null
        }
        val fields = listOfNotNull(order.textField("itemName"), order.textField("brandName"), order.textField("storeName"))
        val matched = CategoryRules.rules.value.categoryFor(type, fields, categoriesFor(type))
        return Transaction(
            amount = amount,
            type = type,
            category = matched ?: normalizeCategory(order.textField("category") ?: "其他", type),
            note = fields
                .joinToString(" · ").take(200).ifBlank { null },
            date = happenedAt,
        )
    }

    private fun JSONObject.textField(key: String): String? =
        optString(key).trim().takeUnless { it.isBlank() || it.equals("null", ignoreCase = true) }

    private fun parseAmount(raw: String, type: TransactionType): Double? {
        val value = Normalizer.normalize(raw, Normalizer.Form.NFKC).trim().replace('−', '-')
        val match = amountPattern.matchEntire(value) ?: return null
        val (leadingSign, currencySign, digits, cents) = match.destructured
        if (leadingSign.isNotEmpty() && currencySign.isNotEmpty()) return null
        val sign = leadingSign.ifEmpty { currencySign }
        if (sign == "-" && type == TransactionType.INCOME) return null
        if (sign == "+" && type == TransactionType.EXPENSE) return null
        val decimal = digits.replace(",", "") + if (cents.isNotEmpty()) ".$cents" else ""
        return decimal.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
    }

    /**
     * 把模型返回的 date/time 字符串解析成本地时区的时间戳。
     * 支持 "8月1日"/"8/1"/"2025-08-01" 等常见中文/数字格式，
     * 年份缺失时用当前年；若解析出的月日比今天还晚，则视为上一年。
     */
    private fun parseDateTime(dateStr: String?, timeStr: String?): Long? {
        if (dateStr.isNullOrBlank() && timeStr.isNullOrBlank()) return null

        val now = Calendar.getInstance()
        val cal = Calendar.getInstance().apply {
            isLenient = false
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        // 解析日期
        when {
            dateStr.isNullOrBlank() -> {
                cal.timeInMillis = now.timeInMillis
                cal.set(Calendar.HOUR_OF_DAY, 0)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
            }
            else -> {
                val d = dateStr.trim()
                val yearMonthDay = parseYearMonthDay(d, now)
                    ?: return null
                cal.set(Calendar.YEAR, yearMonthDay.first)
                cal.set(Calendar.MONTH, yearMonthDay.second - 1) // Calendar.MONTH 从 0 开始
                cal.set(Calendar.DAY_OF_MONTH, yearMonthDay.third)
            }
        }

        // 解析时间
        when {
            timeStr.isNullOrBlank() -> {
                cal.set(Calendar.HOUR_OF_DAY, now.get(Calendar.HOUR_OF_DAY))
                cal.set(Calendar.MINUTE, now.get(Calendar.MINUTE))
            }
            else -> {
                val (hour, minute) = parseHourMinute(timeStr.trim()) ?: return null
                cal.set(Calendar.HOUR_OF_DAY, hour)
                cal.set(Calendar.MINUTE, minute)
            }
        }

        return runCatching { cal.timeInMillis }.getOrNull()
    }

    private fun parseYearMonthDay(d: String, now: Calendar): Triple<Int, Int, Int>? {
        val text = d.trim()
        // 相对日：今天 / 昨天 / 前天 / 大前天（大模型可能直接吐这些词）
        parseRelativeDay(text, now)?.let { return it }
        // 本周星期几：周一 … 周日（微信「微信支付」页本周记录只显示星期，不写具体日期）
        parseWeekdayThisWeek(text, now)?.let { return it }
        // 2025-08-01 / 2025/08/01 / 2025.08.01 / 2025年08月01日
        Regex("""(\d{2,4})[\-/年.](\d{1,2})[\-/月.](\d{1,2})[日]?""").find(d)?.let {
            val (y, m, day) = it.destructured
            return Triple(y.toYear(), m.toInt(), day.toInt())
        }
        // 8月1日 / 8月1号
        Regex("""(\d{1,2})月(\d{1,2})[日号]?""").find(d)?.let {
            val (m, day) = it.destructured
            return Triple(inferYear(now, m.toInt(), day.toInt()), m.toInt(), day.toInt())
        }
        // 8/1 / 8-1 / 8.1
        Regex("""(\d{1,2})[\-/.](\d{1,2})""").find(d)?.let {
            val (m, day) = it.destructured
            return Triple(inferYear(now, m.toInt(), day.toInt()), m.toInt(), day.toInt())
        }
        return null
    }

    /** 今天 / 昨天 / 前天 / 大前天 → 相对今天的具体日期。 */
    private fun parseRelativeDay(d: String, now: Calendar): Triple<Int, Int, Int>? {
        val cal = Calendar.getInstance().apply { timeInMillis = now.timeInMillis }
        when {
            d.contains("大前天") -> cal.add(Calendar.DAY_OF_MONTH, -3)
            d.contains("前天") -> cal.add(Calendar.DAY_OF_MONTH, -2)
            d.contains("昨天") || d.contains("昨日") -> cal.add(Calendar.DAY_OF_MONTH, -1)
            d.contains("今天") || d.contains("今日") -> { /* 当天，无需偏移 */ }
            else -> return null
        }
        return Triple(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))
    }

    /**
     * 本周星期几（周一..周日 / 星期一..星期日 / 星期天 / 周天）→ 本周对应的具体日期。
     * 以周一为一周起点（与微信一致）：把 now 回退到本周一，再加星期偏移。
     */
    private fun parseWeekdayThisWeek(d: String, now: Calendar): Triple<Int, Int, Int>? {
        val offset = when {
            d.contains("周一") || d.contains("星期一") -> 0
            d.contains("周二") || d.contains("星期二") -> 1
            d.contains("周三") || d.contains("星期三") -> 2
            d.contains("周四") || d.contains("星期四") -> 3
            d.contains("周五") || d.contains("星期五") -> 4
            d.contains("周六") || d.contains("星期六") -> 5
            d.contains("周日") || d.contains("星期日") || d.contains("星期天") || d.contains("周天") -> 6
            else -> return null
        }
        // Calendar.DAY_OF_WEEK: SUNDAY=1 … SATURDAY=7；距本周一的天数：周一=0 … 周日=6
        val dow = now.get(Calendar.DAY_OF_WEEK)
        val daysSinceMonday = (dow - Calendar.MONDAY + 7) % 7
        val monday = Calendar.getInstance().apply {
            timeInMillis = now.timeInMillis
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_MONTH, -daysSinceMonday)
        }
        monday.add(Calendar.DAY_OF_MONTH, offset)
        return Triple(monday.get(Calendar.YEAR), monday.get(Calendar.MONTH) + 1, monday.get(Calendar.DAY_OF_MONTH))
    }

    /** 年份缺失时推断：若月日尚未到来，则视为上一年。 */
    private fun inferYear(now: Calendar, month: Int, day: Int): Int {
        val todayMonth = now.get(Calendar.MONTH) + 1
        val todayDay = now.get(Calendar.DAY_OF_MONTH)
        val year = now.get(Calendar.YEAR)
        return if (month * 100 + day > todayMonth * 100 + todayDay) year - 1 else year
    }

    private fun parseHourMinute(t: String): Pair<Int, Int>? {
        // 12:08 / 12:08:30 / 12时08分
        val match = Regex("""(\d{1,2})[:点时](\d{1,2})(?::[0-5]?\d|分)?""").matchEntire(t) ?: return null
        val (h, m) = match.destructured
        val hour = h.toInt()
        val minute = m.toInt()
        return if (hour in 0..23 && minute in 0..59) hour to minute else null
    }

    private fun String.toYear(): Int {
        val y = this.toInt()
        return when {
            y >= 100 -> y
            y >= 50 -> 1900 + y
            else -> 2000 + y
        }
    }

    /**
     * 内置提示词（代码内置常量，固定写入，用户不可修改）。
     * 重点约束了"什么不是金额"——柜号、重量、时长、条件费率、电话号等数字
     * 不得当作 orderAmount，避免截图中的无关数字被误记成账单。
     */
    val DEFAULT_PROMPT get() = """你是订单与账单信息提取引擎。请从截图中提取订单与"已发生的"资金变动，输出严格受控的 JSON。

最高优先级规则（不可违反）：
1. 仅输出纯 JSON。禁止 Markdown、代码块、解释文字。
2. 非必填字段无法识别时返回 ""。
3. 数字、字母、大小写逐字符保留。
4. 多笔相互独立的记录逐条写入 orders 数组；单笔则只有一个元素；不要合并、不要只取其中一笔。
5. 账单按日期分组时，每笔沿用所属分组标题的日期，遇到下一日期标题立即切换；每日收支合计、月度汇总和余额不单独记账。

返回格式：
{"orders":[{"type":"<income|expense|none>","brandName":"","storeName":"","orderAmount":"","itemName":"","category":"","date":"","time":""}]}

字段规则：
- type: income=收入(资金流入) / expense=支出(资金流出) / none=无关
- brandName: 品牌名（微信支付、支付宝、美团等；无法确认返回""）
- storeName: 门店/商家名（仅门店名，去掉品牌前缀）
- orderAmount: 仅当"已经发生的资金变动"才填写，格式含符号如 "¥156.40"
- itemName: 商品名（取第一个）
- category: 记账分类。支出用（${EXPENSE_CATEGORIES_TEXT}），收入用（${INCOME_CATEGORIES_TEXT}）；按商品、商家和用途选最贴切的分类，具体分类优先于宽泛分类。列表顺序不代表优先级。只能原样选一个，无法判断时用「其他」
- date: 该笔记录自身显示的日期（如 2026-08-01 或 8月1日）；星期几换算本周日期；今天/昨天/前天同理；禁止用当前日期占位，也禁止留空
- time: 该笔记录自身显示的时间（如 16:30）

判断逻辑：
先判定资金方向，再赋值 type：
- 资金流入（你收到钱）：收款/收钱/到账/工资/退款/红包/别人付款给你/经营收款 → type=income
- 资金流出（你花出钱）：付款/支付/消费/扣款/代付/到付/缴费/转账支出 → type=expense
- 都不相关 → 该 order 的 type=none（字段返回""），不要编造
注意："到账""转账"本身不决定方向，要看钱进还是出。例如"收到转账 ¥500"是 income，"向XX转账 ¥500"是 expense。

【严禁把以下内容当作 orderAmount】（这些是数字，但不是金额）：
- 柜号（如 "12 号柜"、"B1 层 12 号柜"）
- 订单尾号 / 运单号（如 "JD8842-1290"、"尾号 6673"）
- 重量（如 "2.4kg"）、体积
- 时长（如 "18 小时"、"12 小时"）
- 条件费率 / 未来才可能收取的费用（如 "1 元/12 小时"、"0.5 元/天"——这是超时后才收，不是已发生交易，禁止填 orderAmount）
- 电话号码、区号（如 "0571-8833-2211"）

【关键】只有截图内容明确显示"已付款/已支付/到账/转账/扣款/代付/到付"等真实资金变动时，才填 orderAmount 并生成记账；其余一律 type=none，不要编造。

示例：
微信支付：您向XX付款 ¥156.40
→ {"orders":[{"type":"expense","brandName":"微信支付","storeName":"","orderAmount":"¥156.40","itemName":"","category":"其他","date":"","time":""}]}
支付宝：你已收到转账 ¥500.00
→ {"orders":[{"type":"income","brandName":"支付宝","storeName":"","orderAmount":"¥500.00","itemName":"","category":"其他","date":"","time":""}]}"""
}

data class RecognizedData(
    val transactions: List<Transaction> = emptyList(),
    val skippedOrderCount: Int = 0,
)

/** 模型正常回答了内容，但不是账单 JSON（如服务端「功能暂关」公告、拒答等）；原文用于提示用户。 */
class ModelNoticeException(val notice: String) : Exception(notice)
