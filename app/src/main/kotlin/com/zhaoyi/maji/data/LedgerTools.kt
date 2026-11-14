package com.zhaoyi.maji.data

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 账本查询工具集：给「AI 问账」提供本地数据访问能力。
 *
 * 设计原则：
 * 1. **算数全部在本地完成**。模型只负责决定「查什么」和「怎么表述」，绝不参与加减乘除。
 * 2. **不暴露 SQL**。工具参数是受限的日期 + 枚举，杜绝注入与字段幻觉。
 * 3. **只读**。这里没有任何写操作方法。
 *
 * 工具返回值统一是紧凑 JSON 字符串，直接回填到模型的 tool 消息里。
 */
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
     * @param insert 写入通道。为 null 时 add_txn 会直接报错（只读模式）。
     *   做成回调而不是持有 DAO，是为了让 [LedgerTools] 保持纯函数、便于单测。
     */
    suspend fun execute(
        all: List<Transaction>,
        name: String,
        args: JSONObject,
        insert: (suspend (Transaction) -> Unit)? = null,
    ): String = when (name) {
        "sum_flow" -> sumFlow(all, args)
        "breakdown" -> breakdown(all, args)
        "list_txns" -> listTxns(all, args)
        "add_txn" -> addTxn(args, insert)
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
        val amount = args.optDouble("amount", 0.0)
        if (amount <= 0.0) return errorJson("金额必须大于 0，请先向用户确认具体金额")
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
            amount = round2(amount),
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

    private fun round2(v: Double): Double = Math.round(v * 100.0) / 100.0

    private fun errorJson(msg: String): String =
        JSONObject().put("error", msg).toString()

    private val MONTH_RE = Regex("""\d{4}-\d{2}""")
    private val DAY_RE = Regex("""\d{4}-\d{2}-\d{2}""")
    private const val DAY_MS = 24L * 3600 * 1000
}
