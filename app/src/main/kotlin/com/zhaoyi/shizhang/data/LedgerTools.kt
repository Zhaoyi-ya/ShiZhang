package com.zhaoyi.shizhang.data

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 账本写操作通道。做成回调集合而不是持有 DAO，是为了让 [LedgerTools] 保持纯函数、便于单测；
 * 为 null 或某个字段为 null 时，对应工具会直接报「只读模式」。
 */
class LedgerActions(
    val insert: (suspend (Transaction) -> Unit)? = null,
    val update: (suspend (Transaction) -> Unit)? = null,
    val delete: (suspend (String) -> Unit)? = null,
)

/** 在本地统计账单，写操作仅通过传入的 LedgerActions 执行。 */
object LedgerTools {

    /** 明细查询的硬上限，防止模型一次要求过多数据把上下文撑爆。 */
    private const val MAX_LIST = 20

    /** 明细里的默认条数。 */
    private const val DEFAULT_LIST = 10

    /** 常见支付通道名。归集商户时要把它们排除掉，否则「瑞幸咖啡 · 微信支付」会被算成「微信支付」。 */
    private val CHANNELS = setOf(
        "微信支付", "支付宝", "云闪付", "财付通", "银联", "美团支付",
        "抖音支付", "京东支付", "拼多多", "华为支付", "小米支付",
    )

    // ------------------------------------------------------------------ 工具声明

    /**
     * OpenAI 风格的 tools 声明。字段名与描述会直接影响模型选工具和填参数的准确率，
     * 所以每个参数都写清「格式 + 示例」。
     */
    fun specs(): JSONArray = JSONArray().apply {
        put(
            tool(
                name = "sum_flow",
                description = "统计某时间段的收入/支出总额与笔数。用于回答「这个月花了多少」「上月收入多少」这类只要合计的问题。",
                params = periodSchema(
                    extraProps = JSONObject().apply {
                        put("kind", JSONObject().apply {
                            put("type", "string")
                            put("enum", JSONArray().put("expense").put("income").put("all"))
                            put("description", "统计口径，默认 expense")
                        })
                    }
                )
            )
        )
        put(
            tool(
                name = "breakdown",
                description = "把某时间段的收支按分类/商户/日期拆开，带金额与笔数，已按金额从高到低排序。用于回答「支出占比」「哪家商户花最多」「每天花多少」这类需要分项的问题。",
                params = periodSchema(
                    extraProps = JSONObject().apply {
                        put("dim", JSONObject().apply {
                            put("type", "string")
                            put("enum", JSONArray().put("category").put("merchant").put("day"))
                            put("description", "拆分维度，默认 category")
                        })
                        put("kind", JSONObject().apply {
                            put("type", "string")
                            put("enum", JSONArray().put("expense").put("income").put("all"))
                            put("description", "统计口径，默认 expense")
                        })
                        put("limit", JSONObject().apply {
                            put("type", "integer")
                            put("description", "最多返回多少项，默认 15，上限 20")
                        })
                    }
                )
            )
        )
        put(
            tool(
                name = "list_txns",
                description = "列出某时间段的账单明细，可按分类或商户关键字过滤。用于回答「上周三在美团那笔」「最近几笔餐饮」这类需要看具体记录的问题。",
                params = periodSchema(
                    extraProps = JSONObject().apply {
                        put("category", JSONObject().apply {
                            put("type", "string")
                            put("description", "分类名，如 餐饮、交通；不填表示不限")
                        })
                        put("merchant", JSONObject().apply {
                            put("type", "string")
                            put("description", "商户名关键字，模糊匹配；不填表示不限")
                        })
                        put("kind", JSONObject().apply {
                            put("type", "string")
                            put("enum", JSONArray().put("expense").put("income").put("all"))
                            put("description", "统计口径，默认 all")
                        })
                        put("limit", JSONObject().apply {
                            put("type", "integer")
                            put("description", "最多返回多少条，默认 10，上限 20")
                        })
                    }
                )
            )
        )

        put(
            tool(
                name = "add_txn",
                description = "往本地账本新增一笔账单。只有用户明确要求记账（如「帮我记一笔」「记下来」）时才调用；用户只是在询问、统计时不要调用。",
                params = JSONObject().apply {
                    put("type", "object")
                    put("properties", JSONObject().apply {
                        put("amount", JSONObject().apply {
                            put("type", "number")
                            put("description", "金额，正数，例如 12.5")
                        })
                        put("type", JSONObject().apply {
                            put("type", "string")
                            put("enum", JSONArray().put("expense").put("income"))
                            put("description", "expense=支出，income=收入")
                        })
                        put("category", JSONObject().apply {
                            put("type", "string")
                            put("description", "分类。支出用 $EXPENSE_CATEGORIES_TEXT，收入用 $INCOME_CATEGORIES_TEXT，只能原样取一个")
                        })
                        put("note", JSONObject().apply {
                            put("type", "string")
                            put("description", "备注，写商户名或事项，可为空")
                        })
                        put("date", JSONObject().apply {
                            put("type", "string")
                            put("description", "日期 YYYY-MM-DD，不填表示今天")
                        })
                    })
                    put("required", JSONArray().put("amount").put("type").put("category"))
                }
            )
        )

        put(
            tool(
                name = "update_txn",
                description = "修改一笔已存在的账单。必须先用 list_txns 拿到该笔的 id；只能改用户明确要求改的字段，没提到的字段不要传。",
                params = JSONObject().apply {
                    put("type", "object")
                    put("properties", JSONObject().apply {
                        put("id", JSONObject().apply {
                            put("type", "string")
                            put("description", "账单 id，来自 list_txns 返回的 id 字段，不要自己编造")
                        })
                        put("amount", JSONObject().apply {
                            put("type", "number")
                            put("description", "新金额，正数；不改就不传")
                        })
                        put("type", JSONObject().apply {
                            put("type", "string")
                            put("enum", JSONArray().put("expense").put("income"))
                            put("description", "新的收支方向；不改就不传")
                        })
                        put("category", JSONObject().apply {
                            put("type", "string")
                            put("description", "新分类。支出用 $EXPENSE_CATEGORIES_TEXT，收入用 $INCOME_CATEGORIES_TEXT；不改就不传")
                        })
                        put("note", JSONObject().apply {
                            put("type", "string")
                            put("description", "新备注；不改就不传")
                        })
                        put("date", JSONObject().apply {
                            put("type", "string")
                            put("description", "新日期 YYYY-MM-DD；不改就不传")
                        })
                    })
                    put("required", JSONArray().put("id"))
                }
            )
        )

        put(
            tool(
                name = "delete_txn",
                description = "删除一笔账单。必须先用 list_txns 拿到 id，且用户明确要求删除时才调用。",
                params = JSONObject().apply {
                    put("type", "object")
                    put("properties", JSONObject().apply {
                        put("id", JSONObject().apply {
                            put("type", "string")
                            put("description", "要删除的账单 id，来自 list_txns 返回的 id 字段")
                        })
                    })
                    put("required", JSONArray().put("id"))
                }
            )
        )
    }

    /**
     * 单个工具声明。必须严格是 {"type":"function","function":{...}} 这一层结构，
     * 少一层 function 服务端会直接回 400「function is not set」。
     */
    private fun tool(name: String, description: String, params: JSONObject): JSONObject =
        JSONObject().apply {
            put("type", "function")
            put(
                "function",
                JSONObject().apply {
                    put("name", name)
                    put("description", description)
                    put("parameters", params)
                }
            )
        }

    /** 三个工具共用的时间参数：month 优先，否则用 start/end。 */
    private fun periodSchema(extraProps: JSONObject): JSONObject = JSONObject().apply {
        put("type", "object")
        put(
            "properties", JSONObject().apply {
                put("month", JSONObject().apply {
                    put("type", "string")
                    put("description", "要查询的整月，格式 YYYY-MM，例如 2026-11。跨月查询请改用 start/end")
                })
                put("start", JSONObject().apply {
                    put("type", "string")
                    put("description", "起始日期 YYYY-MM-DD，包含当天。与 end 配合表示一个区间")
                })
                put("end", JSONObject().apply {
                    put("type", "string")
                    put("description", "结束日期 YYYY-MM-DD，包含当天")
                })
                extraProps.keys().forEach { k -> put(k, extraProps.get(k)) }
            }
        )
        put("required", JSONArray())
    }

    // ------------------------------------------------------------------ 执行入口

    /**
     * 统一执行入口：按工具名分派。返回给模型的 JSON 字符串。
     *
     * @param actions 写操作通道。为 null 时三个写工具都会返回「只读模式」错误。
     *   做成回调而不是持有 DAO，是为了让 [LedgerTools] 保持纯函数、便于单测。
     */
    suspend fun execute(
        all: List<Transaction>,
        name: String,
        args: JSONObject,
        actions: LedgerActions? = null,
    ): String = when (name) {
        "sum_flow" -> sumFlow(all, args)
        "breakdown" -> breakdown(all, args)
        "list_txns" -> listTxns(all, args)
        "add_txn" -> addTxn(args, actions?.insert)
        "update_txn" -> updateTxn(all, args, actions?.update)
        "delete_txn" -> deleteTxn(all, args, actions?.delete)
        else -> errorJson("未知工具：$name")
    }

    /**
     * 新增一笔账单。金额、类型、分类缺一不可——缺了就报错回给模型，
     * 让它去追问用户，而不是自己拍脑袋补一个。
     */
    private suspend fun addTxn(
        args: JSONObject,
        insert: (suspend (Transaction) -> Unit)?,
    ): String {
        if (insert == null) return errorJson("当前为只读模式，无法写入账单")
        val amount = args.positiveAmount() ?: return errorJson("金额必须有效且四舍五入后至少为 0.01 元")
        val typeStr = args.optString("type", "").trim()
        if (typeStr != "expense" && typeStr != "income") {
            return errorJson("type 只能是 expense 或 income，请先确认是支出还是收入")
        }
        val category = args.optString("category", "").trim()
        val allowed = categoriesFor(if (typeStr == "income") TransactionType.INCOME else TransactionType.EXPENSE)
        if (category !in allowed) {
            // 不让模型的自创分类进库：直接把可选值回给它，让它重挑一个
            return errorJson("category 不在允许范围内，只能从这些里原样选一个：${allowed.joinToString("、")}")
        }
        val note = args.optString("note", "").trim().takeIf { it.isNotBlank() }
        val dateStr = args.optString("date", "").trim()
        val date = parseDay(dateStr) ?: System.currentTimeMillis()

        val txn = Transaction(
            amount = amount,
            type = if (typeStr == "income") TransactionType.INCOME else TransactionType.EXPENSE,
            category = category,
            note = note,
            date = date,
        )
        return try {
            insert(txn)
            JSONObject().apply {
                put("ok", true)
                put("id", txn.id)
                put("amount", txn.amount)
                put("type", typeStr)
                put("category", txn.category)
                put("note", note ?: "")
                put("date", dayKey(txn.date))
            }.toString()
        } catch (e: Exception) {
            errorJson("写入失败：${e.message ?: "未知错误"}")
        }
    }

    /**
     * 修改一笔账单。只改 args 里显式给出的字段，其余保持原值。
     *
     * 两道硬约束：
     * 1. 必须按 id 定位（id 由 list_txns 提供），找不到就报错让模型重新 list，绝不"猜一笔"。
     * 2. 改完的类型 / 分类组合必须合法：只改 type 不改 category 时，旧分类可能不在新方向的清单里，
     *    这时要求模型显式给出新分类，而不是硬塞「其他」。
     */
    private suspend fun updateTxn(
        all: List<Transaction>,
        args: JSONObject,
        update: (suspend (Transaction) -> Unit)?,
    ): String {
        if (update == null) return errorJson("当前为只读模式，无法修改账单")
        val id = args.optString("id", "").trim()
        if (id.isBlank()) return errorJson("缺少 id：请先调用 list_txns 获取要修改账单的 id")
        val existing = all.firstOrNull { it.id == id }
            ?: return errorJson("没有找到 id=$id 的账单，请重新调用 list_txns 确认 id")

        val newType = when (val raw = args.optString("type", "").trim()) {
            "" -> existing.type
            "expense" -> TransactionType.EXPENSE
            "income" -> TransactionType.INCOME
            else -> return errorJson("type 只能是 expense 或 income，收到：$raw")
        }
        val newAmount = if (args.has("amount")) {
            args.positiveAmount() ?: return errorJson("金额必须有效且四舍五入后至少为 0.01 元")
        } else existing.amount

        val categoryArg = args.optString("category", "").trim()
        val allowed = categoriesFor(newType)
        val newCategory = when {
            categoryArg.isNotBlank() && categoryArg in allowed -> categoryArg
            categoryArg.isNotBlank() -> return errorJson("category 不在允许范围内，只能从这些里原样选一个：${allowed.joinToString("、")}")
            newType == existing.type || existing.category in allowed -> existing.category
            // 只改了收支方向，旧分类不属于新方向 → 必须让模型补一个，别替它猜
            else -> return errorJson(
                "改了收入/支出方向后，原分类「${existing.category}」不适用于新方向，请补充 category：${allowed.joinToString("、")}"
            )
        }

        val newNote = when {
            !args.has("note") -> existing.note
            else -> args.optString("note", "").trim().takeIf { it.isNotBlank() }
        }
        val newDate = if (args.has("date")) {
            val raw = args.optString("date", "").trim()
            if (raw.isBlank()) existing.date
            else parseDay(raw) ?: return errorJson("日期无法识别（需 YYYY-MM-DD）：$raw")
        } else existing.date

        val updated = existing.copy(
            amount = newAmount,
            type = newType,
            category = newCategory,
            note = newNote,
            date = newDate,
        )
        return try {
            update(updated)
            JSONObject().apply {
                put("ok", true)
                put("id", updated.id)
                put("amount", updated.amount)
                put("type", if (updated.type == TransactionType.INCOME) "income" else "expense")
                put("category", updated.category)
                put("note", updated.note ?: "")
                put("date", dayKey(updated.date))
            }.toString()
        } catch (e: Exception) {
            errorJson("修改失败：${e.message ?: "未知错误"}")
        }
    }

    /** 按 id 删除一笔账单。删之前把这笔的摘要回给模型，方便它复述"删掉了哪一笔"。 */
    private suspend fun deleteTxn(
        all: List<Transaction>,
        args: JSONObject,
        delete: (suspend (String) -> Unit)?,
    ): String {
        if (delete == null) return errorJson("当前为只读模式，无法删除账单")
        val id = args.optString("id", "").trim()
        if (id.isBlank()) return errorJson("缺少 id：请先调用 list_txns 获取要删除账单的 id")
        val existing = all.firstOrNull { it.id == id }
            ?: return errorJson("没有找到 id=$id 的账单，请重新调用 list_txns 确认 id")
        return try {
            delete(id)
            JSONObject().apply {
                put("ok", true)
                put("deleted", true)
                put("id", id)
                put("amount", round2(existing.amount))
                put("type", if (existing.type == TransactionType.INCOME) "income" else "expense")
                put("category", existing.category)
                put("note", existing.note ?: "")
                put("date", dayKey(existing.date))
            }.toString()
        } catch (e: Exception) {
            errorJson("删除失败：${e.message ?: "未知错误"}")
        }
    }

    private fun sumFlow(all: List<Transaction>, args: JSONObject): String {
        val range = resolveRange(args) ?: return errorJson("时间范围无法识别，请用 month=YYYY-MM 或 start/end=YYYY-MM-DD")
        val kind = args.optString("kind", "expense")
        val list = all.filter { it.date in range && kindMatches(it, kind) }
        val expense = list.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amount }
        val income = list.filter { it.type == TransactionType.INCOME }.sumOf { it.amount }
        return JSONObject().apply {
            put("range", rangeJson(range))
            put("kind", kind)
            put("total", round2(if (kind == "income") income else if (kind == "all") income - expense else expense))
            put("count", list.size)
            put("expense", round2(expense))
            put("income", round2(income))
        }.toString()
    }

    private fun breakdown(all: List<Transaction>, args: JSONObject): String {
        val range = resolveRange(args) ?: return errorJson("时间范围无法识别，请用 month=YYYY-MM 或 start/end=YYYY-MM-DD")
        val kind = args.optString("kind", "expense")
        val dim = args.optString("dim", "category")
        val limit = args.optInt("limit", 15).coerceIn(1, MAX_LIST)

        val list = all.filter { it.date in range && kindMatches(it, kind) }
        val grouped = list.groupBy { t ->
            when (dim) {
                "merchant" -> merchantOf(t)
                "day" -> dayKey(t.date)
                else -> t.category.ifBlank { "其他" }
            }
        }
        val items = grouped.map { (k, v) ->
            Triple(k, v.sumOf { it.amount }, v.size)
        }.sortedByDescending { it.second }.take(limit)

        return JSONObject().apply {
            put("range", rangeJson(range))
            put("dim", dim)
            put("kind", kind)
            put("grandTotal", round2(list.sumOf { it.amount }))
            put("count", list.size)
            put("items", JSONArray().apply {
                items.forEach { (name, amount, count) ->
                    put(JSONObject().apply {
                        put("name", name)
                        put("amount", round2(amount))
                        put("count", count)
                    })
                }
            })
        }.toString()
    }

    private fun listTxns(all: List<Transaction>, args: JSONObject): String {
        val range = resolveRange(args) ?: return errorJson("时间范围无法识别，请用 month=YYYY-MM 或 start/end=YYYY-MM-DD")
        val kind = args.optString("kind", "all")
        val category = args.optString("category", "").trim()
        val merchant = args.optString("merchant", "").trim()
        val limit = args.optInt("limit", DEFAULT_LIST).coerceIn(1, MAX_LIST)

        val list = all.asSequence()
            .filter { it.date in range && kindMatches(it, kind) }
            .filter { category.isBlank() || it.category.contains(category, true) }
            .filter { merchant.isBlank() || (it.note ?: "").contains(merchant, true) }
            .sortedByDescending { it.date }
            .take(limit)
            .toList()

        return JSONObject().apply {
            put("range", rangeJson(range))
            put("count", list.size)
            put("items", JSONArray().apply {
                list.forEach { t ->
                    put(JSONObject().apply {
                        // id 是改 / 删的唯一凭据：模型必须先 list 拿到 id，再调 update_txn / delete_txn
                        put("id", t.id)
                        put("date", dayKey(t.date))
                        put("amount", round2(t.amount))
                        put("type", if (t.type == TransactionType.INCOME) "income" else "expense")
                        put("category", t.category)
                        put("note", t.note ?: "")
                    })
                }
            })
        }.toString()
    }

    // ------------------------------------------------------------------ 辅助

    /**
     * 把模型给的参数解析成毫秒区间（含首尾）。
     * 优先 month（YYYY-MM），否则 start/end（YYYY-MM-DD）；end 缺省时等于 start。
     */
    private fun resolveRange(args: JSONObject): LongRange? {
        val month = args.optString("month", "").trim()
        if (MONTH_RE.matches(month)) {
            val y = month.substring(0, 4).toInt()
            val m = month.substring(5, 7).toInt()
            if (m !in 1..12) return null
            val cal = Calendar.getInstance().apply {
                clear()
                set(y, m - 1, 1, 0, 0, 0)
            }
            val start = cal.timeInMillis
            cal.add(Calendar.MONTH, 1)
            val end = cal.timeInMillis - 1
            return start..end
        }
        val s = parseDay(args.optString("start", "").trim())
        val e = parseDay(args.optString("end", "").trim())
        if (s == null && e == null) return null
        val start = s ?: e!!
        val endDay = e ?: s!!
        val end = endDay + DAY_MS - 1
        return start..end
    }

    private fun rangeJson(range: LongRange): JSONObject = JSONObject().apply {
        put("start", dayKey(range.first))
        put("end", dayKey(range.last))
    }

    private fun kindMatches(t: Transaction, kind: String): Boolean = when (kind) {
        "expense" -> t.type == TransactionType.EXPENSE
        "income" -> t.type == TransactionType.INCOME
        else -> true
    }

    /**
     * 从备注里猜商户名。备注的拼接格式是 `商品名 · 品牌 · 门店`（见 RecognitionPipeline），
     * 各段可能缺失，所以取「第一个不是支付通道的片段」当商户。
     */
    fun merchantOf(t: Transaction): String {
        val note = t.note?.trim().orEmpty()
        if (note.isBlank()) return "未标注商户"
        val parts = note.split("·").map { it.trim() }.filter { it.isNotBlank() }
        if (parts.isEmpty()) return "未标注商户"
        return parts.firstOrNull { p -> CHANNELS.none { p.contains(it) } } ?: parts.first()
    }

    private fun parseDay(s: String): Long? {
        if (!DAY_RE.matches(s)) return null
        return try {
            SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).parse(s)?.time
        } catch (_: Exception) {
            null
        }
    }

    private fun dayKey(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(ms))

    private fun JSONObject.positiveAmount(): Double? {
        val raw = optDouble("amount", Double.NaN)
        if (!raw.isFinite() || raw <= 0.0) return null
        return raw.toBigDecimal().setScale(2, java.math.RoundingMode.HALF_UP).toDouble().takeIf { it > 0.0 }
    }

    private fun round2(v: Double): Double = Math.round(v * 100.0) / 100.0

    private fun errorJson(msg: String): String =
        JSONObject().put("error", msg).toString()

    private val MONTH_RE = Regex("""\d{4}-\d{2}""")
    private val DAY_RE = Regex("""\d{4}-\d{2}-\d{2}""")
    private const val DAY_MS = 24L * 3600 * 1000
}
