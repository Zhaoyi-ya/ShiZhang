package com.zhaoyi.maji.data

/**
 * 把「这笔钱从哪来 / 从哪付」推断成**本地已存在**的账户。
 *
 * 匹配是双向的：本地叫「招商」、识别到「招商银行」要能对上；反过来本地写「招商银行」、
 * 识别只给「招商」也要能对上。做法是先归一化（小写、去标点、去掉"银行/信用卡/支付"这类
 * 共同后缀），再判断双向包含。
 *
 * 但**结论必须唯一**：命中多个账户一律返回 null（落到「无账户」）。
 * 自动入账误归属比不归属更糟——不归属能在列表里一眼看到"无账户"再去改，
 * 误归属会在某个账户下悄悄多一笔，对账时几乎发现不了。
 */
object AccountResolver {

    /** 归一化时剥掉的通用后缀：这些词不区分账户，"招商银行"与"招商"应视为同一个。 */
    private val STRIP_SUFFIXES = listOf(
        "信用卡", "储蓄卡", "银行卡", "账户", "钱包", "支付", "银行", "卡",
    )

    /** 名称命中不到时的兜底：靠类型关键词，且该类型必须只有一个账户。 */
    private val TYPE_KEYWORDS = mapOf(
        AccountType.ALIPAY to listOf("支付宝", "alipay"),
        AccountType.WECHAT to listOf("微信", "wechat", "财付通"),
        AccountType.CASH to listOf("现金"),
    )

    private fun normalize(raw: String): String {
        var s = raw.lowercase().replace(Regex("[\\s\\p{Punct}·—－_【】\\[\\]（）()]"), "")
        // 只剥一层后缀：剥完短于 2 个字就保留原样，避免"银行卡"被剥成空串
        for (suffix in STRIP_SUFFIXES) {
            if (s.length > suffix.length && s.endsWith(suffix)) {
                val cut = s.dropLast(suffix.length)
                if (cut.length >= 2) {
                    s = cut
                    break
                }
            }
        }
        return s
    }

    /**
     * 从一段文本里抽出"可能写着账户名"的短片段：
     *  - `【招商银行】您账户…` 开头的方括号前缀；
     *  - `招商银行：您…` 冒号前的短前缀；
     *  - `商品 · 支付宝 · 门店` 这种用 · 分隔的片段。
     */
    private fun fragmentsOf(text: String): List<String> {
        val out = mutableListOf<String>()
        Regex("^\\s*[【\\[]([^】\\]]{2,12})[】\\]]").find(text)
            ?.groupValues?.get(1)?.let(out::add)
        Regex("^\\s*([^\\s：:，,。]{2,10})\\s*[：:]").find(text)
            ?.groupValues?.get(1)?.let(out::add)
        text.split("·", "|", "｜").forEach { seg ->
            val t = seg.trim()
            if (t.length in 2..12) out.add(t)
        }
        return out
    }

    /**
     * @param accounts 当前可用账户（不含归档）
     * @param hints    线索：来源应用名、通知全文、note 等，可传多个
     * @return 唯一命中的账户；无法唯一确定时返回 null（调用方落「无账户」）
     */
    fun resolve(accounts: List<Account>, vararg hints: String?): Account? {
        if (accounts.isEmpty()) return null
        val hintList = hints.filterNotNull().filter { it.isNotBlank() }
        if (hintList.isEmpty()) return null
        val text = hintList.joinToString(" ").lowercase()
        // 去掉空白与标点后再做包含判断，否则"招 商 银 行"或带括号的写法会漏
        val flatText = text.replace(Regex("[\\s\\p{Punct}·—－]"), "")

        // 归一化后的"候选账户名片段"：识别侧给出的品牌/前缀
        val tokens = hintList.flatMap { fragmentsOf(it) }
            .map { normalize(it) }
            .filter { it.length >= 2 }
            .distinct()

        fun matches(acc: Account): Boolean {
            val name = normalize(acc.name)
            if (name.length < 2) return false
            // 方向一：本地名出现在线索文本里（"招商" ⊂ "招商银行：您有一笔支出…"）
            if (flatText.contains(name)) return true
            // 方向二：与识别出的品牌片段互相包含（"招商" ↔ "招商银行"、"微信" ↔ "微信支付"）
            return tokens.any { t -> t.contains(name) || name.contains(t) }
        }

        val hits = accounts.filter(::matches)
        if (hits.size == 1) return hits.single()
        if (hits.size > 1) return null // 歧义：宁可不错

        // 兜底：类型关键词，要求该类型唯一
        for ((type, keys) in TYPE_KEYWORDS) {
            if (keys.none { text.contains(it) }) continue
            val sameType = accounts.filter { it.type == type }
            if (sameType.size == 1) return sameType.single()
        }
        return null
    }

    /** 给一笔待入库的流水补账户；解析不出就原样返回（accountId 保持 null）。 */
    fun attach(accounts: List<Account>, txn: Transaction, vararg hints: String?): Transaction {
        if (txn.accountId != null) return txn
        val hit = resolve(accounts, *hints, txn.note) ?: return txn
        return txn.copy(accountId = hit.id)
    }
}
