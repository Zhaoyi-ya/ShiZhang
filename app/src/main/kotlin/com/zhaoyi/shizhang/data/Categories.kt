package com.zhaoyi.shizhang.data

/**
 * 记账分类的**唯一来源**。
 *
 * 之前分类清单散落在三处：手动记账对话框、识别提示词、AI 工具描述。
 * 任意一处不一致都会导致脏分类进入数据库，而编辑账单时
 * `indexOf(category)` 找不到就 `coerceAtLeast(0)` —— 分类会被**静默改成第一项**。
 * 所以这里收拢成一份，其余全部引用。
 */
val EXPENSE_CATEGORIES = listOf(
    "餐饮", "交通", "购物", "居家", "娱乐", "医疗", "通讯",
    "教育", "旅行", "服饰", "运动", "数码", "水电", "保险", "美容", "宠物", "母婴",
    "还款", "转账", "其他",
)

val INCOME_CATEGORIES = listOf(
    "工资", "奖金", "理财收益", "红包", "转账收款",
    "退款", "兼职", "报销", "分红", "利息", "其他",
)

internal fun defaultCategories(type: TransactionType): List<String> =
    if (type == TransactionType.INCOME) INCOME_CATEGORIES else EXPENSE_CATEGORIES

object CustomCategories {
    private lateinit var prefs: android.content.SharedPreferences
    private val icons = androidx.compose.runtime.mutableStateMapOf<String, String>()
    fun icon(category: String): String {
        val root = category.substringBefore(" › ")
        return icons[category] ?: icons[root] ?: root
    }
    fun chooseIcon(category: String, source: String) {
        icons[category] = source
        prefs.edit().putString("icon:$category", source).apply()
    }
    private val ordered = androidx.compose.runtime.mutableStateMapOf<TransactionType, List<String>>()
    fun init(ctx: android.content.Context) {
        prefs = ctx.getSharedPreferences("custom_categories", 0)
        prefs.all.forEach { (key, value) ->
            if (key.startsWith("icon:") && value is String) icons[key.removePrefix("icon:")] = value
        }
        TransactionType.entries.forEach { type ->
            // 旧版 StringSet 只有自定义分类，首次升级时还原当时的显示顺序。
            val stored = prefs.getString("order:${type.name}", null)
            val previous = stored?.lines() ?: (defaultCategories(type) +
                prefs.getStringSet(type.name, emptySet()).orEmpty().sorted())
            ordered[type] = sanitize(previous)
        }
    }

    private fun sanitize(items: List<String>) =
        (items.filterNot { it.isBlank() || " › " in it } + "其他").distinct()

    fun categories(type: TransactionType): List<String> = ordered[type] ?: defaultCategories(type)

    // 分类名只允许文字、数字与空格。按行存储完整有序列表，删除内置项后也不会在重启时重新添加。
    fun save(type: TransactionType, items: List<String>) {
        val next = sanitize(items)
        if (next == categories(type)) return
        ordered[type] = next
        prefs.edit().putString("order:${type.name}", next.joinToString("\n")).apply()
    }
}

/** 新建、编辑、规则与识别共用同一份可观察的有序分类。 */
fun categoriesFor(type: TransactionType): List<String> = CustomCategories.categories(type)

/** 供提示词 / 工具描述内联使用的文本形式。 */
val EXPENSE_CATEGORIES_TEXT: String get() = categoriesFor(TransactionType.EXPENSE).joinToString("/")
val INCOME_CATEGORIES_TEXT: String get() = categoriesFor(TransactionType.INCOME).joinToString("/")

/**
 * 把任意来源的分类（模型返回、历史数据、旧备份）收敛到当前清单。
 *
 * 已知近义词做一次映射，实在不认识就落到「其他」——
 * 宁可粗一点，也不能让一个 UI 里不存在的分类混进数据库。
 */
fun normalizeCategory(raw: String, type: TransactionType): String {
    val v = raw.trim()
    val allowed = categoriesFor(type)
    if (v in allowed) return v
    if (" › " in v) v.substringBefore(" › ").takeIf { it in allowed }?.let { return it }
    val alias = if (type == TransactionType.INCOME) INCOME_ALIAS else EXPENSE_ALIAS
    alias[v]?.let { if (it in allowed) return it }
    return "其他"
}

private val EXPENSE_ALIAS = mapOf(
    "日用" to "购物",
    "购物消费" to "购物",
    "话费" to "通讯",
    "通信" to "通讯",
    "网费" to "通讯",
    "宽带" to "通讯",
    "餐饮美食" to "餐饮",
    "交通出行" to "交通",
    "医疗健康" to "医疗",
    "房租" to "居家",
    "物业" to "居家",
    "打车" to "交通",
    "学费" to "教育",
    "培训" to "教育",
    "书籍" to "教育",
    "旅游" to "旅行",
    "衣服" to "服饰",
    "鞋" to "服饰",
    "健身" to "运动",
    "数码产品" to "数码",
    "电子产品" to "数码",
    "电费" to "水电",
    "水费" to "水电",
    "燃气" to "水电",
    "宠物用品" to "宠物",
    "母婴用品" to "母婴",
    "奶粉" to "母婴",
    "还信用卡" to "还款",
)

private val INCOME_ALIAS = mapOf(
    "薪资" to "工资",
    "年终奖" to "奖金",
    "绩效" to "奖金",
    "返现" to "退款",
    "退货" to "退款",
    "副业" to "兼职",
    "外快" to "兼职",
    "薪酬" to "工资",
    "收款" to "转账收款",
    "转账" to "转账收款",
    "理财" to "理财收益",
    "收益" to "理财收益",
)
