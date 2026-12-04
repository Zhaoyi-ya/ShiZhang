package com.zhaoyi.shizhang.data

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * 备份文件的序列化格式：**只包含账单**。
 *
 * 刻意不备份 `shizhang.db` 本体：Room 的 schema 版本会随功能变化（这次刚从 7 回到 1），
 * 把旧库文件灌进新版本会直接触发迁移异常。JSON 全量导出在版本之间是安全的，
 * 导入时还能逐条做一次分类收敛。
 *
 * 也不备份任何设置项：备份的职责就是账单数据本身。设置（识别后端、API 地址、
 * 岛样式等）留在本机 prefs 里，换机后手动重配即可，避免备份职责边界模糊。
 */
object BillBackupJson {
    const val FORMAT = "shizhang-backup"
    private const val LEGACY_FORMAT = "maji-backup"
    const val VERSION = 1

    data class Payload(
        val exportedAt: Long,
        val transactions: List<Transaction>,
    )

    fun export(
        transactions: List<Transaction>,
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

        return JSONObject().apply {
            put("format", FORMAT)
            put("version", VERSION)
            put("exportedAt", now)
            put("transactions", arr)
        }.toString(2)
    }

    /**
     * 解析并收敛。
     *
     * 分类用 [normalizeCategory] 过一遍：备份可能来自分类更少/更多的版本，
     * 直接塞进数据库会留下 UI 里选不到的脏值。
     *
     * 旧版备份文件里可能带一个 `prefs` 字段，这里直接忽略（不读、不校验），保证旧文件仍能恢复。
     */
    fun parse(text: String): Payload {
        val root = JSONObject(text)
        val format = root.optString("format")
        require(format == FORMAT || format == LEGACY_FORMAT) { "不是拾账的备份文件" }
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

        return Payload(root.optLong("exportedAt", 0L), list)
    }

    /** CSV 导出的文件名主体，保留与 WebDAV 备份相同的日期前缀。 */
    fun fileStem(at: Long): String = "shizhang-" + formatFileTime(at, "yyyyMMdd-HHmm")

    fun fileName(at: Long, encrypted: Boolean = false): String {
        val timestamp = formatFileTime(at, "yyyyMMdd-HHmm-ssSSS")
        val uniquePart = UUID.randomUUID().toString().replace("-", "").take(12)
        val suffix = if (encrypted) BackupCrypto.SUFFIX else ".json"
        return "shizhang-$timestamp-$uniquePart$suffix"
    }

    private fun formatFileTime(at: Long, pattern: String): String =
        SimpleDateFormat(pattern, Locale.US).format(Date(at))

    /** 旧版分钟级备份在同一分钟内排在新版备份之后。 */
    fun fileOrderKey(name: String): String = name.substringAfter('-').substringBefore(".json")

    /** 只认自己命名的文件，自动清理时绝不碰用户其它文件（含明文 .json 与加密 .json.enc） */
    private val NAME_RULE = Regex("""^shizhang-\d{8}-\d{4}(?:-\d{5}-[0-9a-f]{12})?\.json(\.enc)?$""")
    private val LEGACY_NAME_RULE = Regex("""^maji-\d{8}-\d{4}\.json(\.enc)?$""")
    fun isOwnBackup(name: String): Boolean = NAME_RULE.matches(name)

    /** 恢复列表也接受旧版文件名，自动清理只处理拾账生成的备份。 */
    fun isRestorableBackup(name: String): Boolean = isOwnBackup(name) || LEGACY_NAME_RULE.matches(name)
    fun isEncrypted(name: String): Boolean = name.endsWith(BackupCrypto.SUFFIX)
}
