package com.zhaoyi.maji.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * 备份文件的序列化格式。
 *
 * 刻意不备份 `maji.db` 本体：Room 的 schema 版本会随功能变化（这次刚从 7 回到 1），
 * 把旧库文件灌进新版本会直接触发迁移异常。JSON 全量导出在版本之间是安全的，
 * 导入时还能逐条做一次分类收敛。
 */
object BillBackupJson {
    const val FORMAT = "maji-backup"
    const val VERSION = 1

    data class Payload(
        val exportedAt: Long,
        val transactions: List<Transaction>,
        val prefs: Map<String, String>,
    )

    fun export(
        transactions: List<Transaction>,
        prefs: Map<String, String>,
        now: Long = System.currentTimeMillis(),
    ): String {
        val arr = JSONArray()
        transactions.forEach { t ->
            arr.put(
                JSONObject().apply {
                    put("id", t.id)
                    put("amount", t.amount)
                    put("type", t.type.name)
                    put("category", t.category)
                    put("note", t.note ?: JSONObject.NULL)
                    put("date", t.date)
                    put("createdAt", t.createdAt)
                }
            )
        }
        val prefsObj = JSONObject()
        prefs.forEach { (k, v) -> prefsObj.put(k, v) }

        return JSONObject().apply {
            put("format", FORMAT)
            put("version", VERSION)
            put("exportedAt", now)
            put("transactions", arr)
            put("prefs", prefsObj)
        }.toString(2)
    }

    /**
     * 解析并收敛。
     *
     * 分类用 [normalizeCategory] 过一遍：备份可能来自分类更少/更多的版本，
     * 直接塞进数据库会留下 UI 里选不到的脏值。
     */
    fun parse(text: String): Payload {
        val root = JSONObject(text)
        require(root.optString("format") == FORMAT) { "不是码记的备份文件" }
        val version = root.optInt("version", 0)
        require(version in 1..VERSION) { "备份版本不受支持（v$version）" }

        val arr = root.optJSONArray("transactions") ?: JSONArray()
        val list = ArrayList<Transaction>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val type = runCatching { TransactionType.valueOf(o.getString("type")) }
                .getOrDefault(TransactionType.EXPENSE)
            list += Transaction(
                id = o.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                amount = o.optDouble("amount", 0.0),
                type = type,
                category = normalizeCategory(o.optString("category"), type),
                note = o.optString("note").takeIf { it.isNotBlank() && it != "null" },
                date = o.optLong("date", System.currentTimeMillis()),
                createdAt = o.optLong("createdAt", System.currentTimeMillis()),
            )
        }

        val prefsObj = root.optJSONObject("prefs")
        val prefs = LinkedHashMap<String, String>()
        prefsObj?.keys()?.forEach { k ->
            val v = prefsObj.optString(k)
            if (v.isNotBlank()) prefs[k] = v
        }

        return Payload(root.optLong("exportedAt", 0L), list, prefs)
    }

    /** 备份文件名：时间戳天然可排序，清理时按名字倒序即可。encrypted=true 用 .json.enc 后缀 */
    fun fileName(at: Long, encrypted: Boolean = false): String {
        val fmt = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US)
        val suffix = if (encrypted) BackupCrypto.SUFFIX else ".json"
        return "maji-${fmt.format(java.util.Date(at))}$suffix"
    }

    /** 只认自己命名的文件，自动清理时绝不碰用户其它文件（含明文 .json 与加密 .json.enc） */
    private val NAME_RULE = Regex("""^maji-\d{8}-\d{4}\.json(\.enc)?$""")
    fun isOwnBackup(name: String): Boolean = NAME_RULE.matches(name)
    fun isEncrypted(name: String): Boolean = name.endsWith(BackupCrypto.SUFFIX)
}
