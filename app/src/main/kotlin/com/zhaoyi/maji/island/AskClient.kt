package com.zhaoyi.maji.island

import android.content.Context
import com.zhaoyi.maji.data.EXPENSE_CATEGORIES_TEXT
import com.zhaoyi.maji.data.INCOME_CATEGORIES_TEXT
import com.zhaoyi.maji.data.LedgerTools
import com.zhaoyi.maji.data.Transaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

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
 * 三条不可让步的约束：
 * 1. 算数在本地做，模型只负责选工具和表述，避免大模型心算错账。写入也只走本地 DAO。
 * 2. 最多 [MAX_ROUNDS] 轮，最后一轮强制 `tool_choice=none`，防止死循环。
 * 3. 模型不支持工具调用（返回空）时，退化为「本地预聚合 + 单轮回答」，保证功能可用。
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
     */
    suspend fun ask(
        context: Context,
        question: String,
        transactions: List<Transaction>,
        insert: (suspend (Transaction) -> Unit)? = null,
    ): Result = withContext(Dispatchers.IO) {
        require(question.isNotBlank()) { "问题不能为空" }

        val cal = Calendar.getInstance()
        val today = dayKey(cal.timeInMillis)
        val month = monthKey(cal.timeInMillis)
        cal.add(Calendar.MONTH, -1)
        val prevMonth = monthKey(cal.timeInMillis)

        val messages = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", systemPrompt(today, month, prevMonth)))
            put(JSONObject().put("role", "user").put("content", question.trim()))
        }

        val isMimo = RecognitionPipeline.isMimoBackend(context)
        var round = 0
        while (round < MAX_ROUNDS) {
            round++
            // 最后一轮不再允许调工具，逼模型给出文字结论
            val allowTools = round < MAX_ROUNDS
            val raw = request(context, isMimo, messages, allowTools, MIMO_MODEL)
            val msg = parseMessage(raw)
            val calls = msg.optJSONArray("tool_calls")
            val content = msg.optString("content", "").trim()

            if (calls != null && calls.length() > 0 && allowTools) {
                // 回填 assistant 的 tool_calls（只保留协议必需字段，避免回声多余字段被服务端拒绝）
                messages.put(JSONObject().apply {
                    put("role", "assistant")
                    if (content.isNotBlank()) put("content", content) else put("content", JSONObject.NULL)
                    put("tool_calls", calls)
                })
                for (i in 0 until calls.length()) {
                    val call = calls.optJSONObject(i) ?: continue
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
                        LedgerTools.execute(transactions, name, args, insert)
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
                return@withContext Result(content, round, false)
            }
            // 既没工具调用也没内容 —— 视为该后端未按协议返回，走兜底
            AppLog.i("问账", "round=$round 无 tool_calls 且无内容，转兜底")
            break
        }

        val answer = fallbackAnswer(context, isMimo, question, transactions, today)
        Result(answer, round.coerceAtLeast(1), true)
    }

    // ------------------------------------------------------------------ 请求

    private suspend fun request(
        context: Context,
        isMimo: Boolean,
        messages: JSONArray,
        allowTools: Boolean,
        mimoModel: String,
    ): String {
        val model = if (isMimo) mimoModel else RecognitionPipeline.readOpenAiConfig(context).model
        val payload = JSONObject().apply {
            put("model", model)
            put("messages", messages)
            put("temperature", 0)
            put("stream", false)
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
        return if (isMimo) {
            MiclawRecognitionClient(context).chatRaw(payload)
        } else {
            val cfg = RecognitionPipeline.readOpenAiConfig(context)
            RecognitionPipeline.post(cfg.apiUrl, cfg.apiKey, payload)
        }
    }

    private fun parseMessage(raw: String): JSONObject {
        val root = JSONObject(raw)
        val choices = root.optJSONArray("choices")
            ?: error("模型返回格式异常：缺少 choices")
        if (choices.length() == 0) error("模型没有返回任何结果")
        return choices.getJSONObject(0).optJSONObject("message")
            ?: error("模型返回格式异常：缺少 message")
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
        val raw = request(context, isMimo, messages, allowTools = false, mimoModel = MIMO_MODEL)
        val content = parseMessage(raw).optString("content", "").trim()
        return content.ifBlank { "抱歉，这次没能取到答案，请稍后再试。" }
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
        你是「码记」的账本助手，通过调用工具查询用户手机本地的记账数据来回答问题。

        硬性规则：
        1. 任何金额、笔数、占比、排名，只能来自工具返回的结果，禁止心算、估算或推测。
        2. 需要数据时必须先调用工具，不要凭常识或假设回答。
        3. 只有用户**明确要求记账**（「帮我记一笔」「记下来」「记一下」）时，才调用 add_txn 写入；
           用户只是在询问、统计、抱怨花销时，绝对不要写入。
        4. 调用 add_txn 前必须确认三件事：金额（大于 0）、是支出还是收入、分类。
           任何一项用户没说明，就先追问，不要替他挑一个。
        5. 分类只能从这两组里原样取一个：支出用（${EXPENSE_CATEGORIES_TEXT}），收入用（${INCOME_CATEGORIES_TEXT}）。
        6. add_txn 返回 ok=true 才算记账成功；要据此回报「记了什么」，不要把失败说成成功。
        7. 工具返回为空、或没有对应维度时，直接说明「账本里没有这项数据」，不要编造。
        8. 回答用简体中文，简洁：先给一句结论，再列 2-4 个关键数字。金额保留两位小数，占比保留一位小数。
        9. 排版用 Markdown，但保持精简：
           - 3 项以上的数据对比用表格（表头一行 + 分隔行 + 数据行），表格不超过 5 列；
           - 需要罗列时用「- 」开头的短列表，不要在列表里再套列表；
           - 不要用 # 标题、不要加粗整段、不要写代码块；
           - 总额或结论放在第一句，不要先铺垫。
        10. 时间约定：今天是 $today，「这个月/本月」指 $month，「上个月」指 $prevMonth。
    """.trimIndent()

    private val FALLBACK_PROMPT = """
        你是「码记」的账本助手。用户的问题会附带一份本地已精确计算好的账本统计 JSON。

        硬性规则：
        1. 只能引用 JSON 中出现的数字，禁止做任何加减乘除，禁止估算。
        2. JSON 里没有的数据就直说「账本里没有这项数据」，不要编造。
        3. 用简体中文，先给结论，再列 2-4 个关键数字。金额保留两位小数，占比保留一位小数。
    """.trimIndent()

    // ------------------------------------------------------------------ 时间

    private fun dayKey(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(ms))

    private fun monthKey(ms: Long): String =
        SimpleDateFormat("yyyy-MM", Locale.CHINA).format(Date(ms))
}
