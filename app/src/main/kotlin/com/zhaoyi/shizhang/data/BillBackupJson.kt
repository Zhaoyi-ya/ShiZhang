package com.zhaoyi.shizhang.data

import android.util.JsonReader
import android.util.JsonToken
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
    const val VERSION = 3

    data class Payload(
        val exportedAt: Long,
        val transactions: List<Transaction>,
    )

    fun export(
        transactions: List<Transaction>,
        now: Long = System.currentTimeMillis(),
    ): String {
        val buffer = java.io.StringWriter()
        writeSnapshot(transactions, now, buffer)
        return buffer.toString()
    }

    private fun writeSnapshot(transactions: List<Transaction>, now: Long, out: java.io.Writer) {
        android.util.JsonWriter(out).use { writer ->
            writer.beginObject().name("format").value(FORMAT).name("version").value(VERSION.toLong())
                .name("exportedAt").value(now).name("transactions").beginArray()
            for (t in transactions) {
                writer.beginObject().name("id").value(t.id).name("amount").value(t.amount)
                    .name("type").value(t.type.name).name("category").value(t.category)
                    .name("note").value(t.note).name("date").value(t.date)
                    .name("createdAt").value(t.createdAt).name("excluded").value(t.excluded)
                if (t.refundOf != null) writer.name("refundOf").value(t.refundOf)
                writer.endObject()
            }
            writer.endArray().endObject()
        }
    }

    /**
     * 解析并收敛。
     *
     * 保留用户定义的分类路径，旧版文件默认参与统计。
     *
     * 旧版备份文件里可能带一个 `prefs` 字段，这里直接忽略（不读、不校验），保证旧文件仍能恢复。
     */
    fun parse(text: String, allowEmpty: Boolean = false): Payload {
        val list = ArrayList<Transaction>()
        val ids = HashSet<String>()
        val fields = HashSet<String>()
        var exportedAt = 0L
        JsonReader(text.reader()).use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                val key = reader.nextName()
                require(fields.add(key)) { "备份字段重复" }
                when (key) {
                    "format" -> require(reader.string() in setOf(FORMAT, LEGACY_FORMAT)) { "不是拾账的备份文件" }
                    "version" -> require(reader.integer() in 1L..VERSION.toLong()) { "备份版本不受支持" }
                    "exportedAt" -> exportedAt = reader.integer()
                    "transactions" -> {
                        reader.beginArray()
                        while (reader.hasNext()) {
                            val row = reader.transaction()
                            require(ids.add(row.id)) { "备份包含重复账单 ID" }
                            list.add(row)
                        }
                        reader.endArray()
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
            require(reader.peek() == JsonToken.END_DOCUMENT && fields.containsAll(listOf("format", "version", "transactions"))) {
                "备份结构不完整"
            }
        }
        // 仅本机回滚允许恢复到原本为空的账本。
        require(allowEmpty || list.isNotEmpty()) { "云端备份为空，已取消恢复" }
        list.checkRefunds()
        return Payload(exportedAt, list)
    }

    private fun JsonReader.string(): String {
        require(peek() == JsonToken.STRING)
        return nextString()
    }

    private fun JsonReader.integer(): Long {
        require(peek() == JsonToken.NUMBER)
        return nextString().toLong()
    }

    private fun JsonReader.transaction(): Transaction {
        var id: String? = null
        var amount: Double? = null
        var type: TransactionType? = null
        var category: String? = null
        var note: String? = null
        var date: Long? = null
        var createdAt: Long? = null
        var excluded = false
        var refundOf: String? = null
        val fields = HashSet<String>()
        beginObject()
        while (hasNext()) {
            val key = nextName()
            require(fields.add(key))
            when (key) {
                "id" -> id = string().also { require(it.isNotBlank()) }
                "amount" -> {
                    require(peek() == JsonToken.NUMBER)
                    amount = nextDouble().also { require(it.isFinite() && it > 0) }
                }
                "type" -> type = TransactionType.valueOf(string())
                "category" -> category = string().also { require(it.isNotBlank()) }
                "note" -> if (peek() == JsonToken.NULL) nextNull() else note = string()
                "date" -> date = integer()
                "createdAt" -> createdAt = integer()
                "excluded" -> excluded = nextBoolean()
                "refundOf" -> refundOf = string().also { require(it.isNotBlank()) }
                else -> skipValue()
            }
        }
        endObject()
        val kind = requireNotNull(type)
        return Transaction(requireNotNull(id), requireNotNull(amount), kind,
            requireNotNull(category), note, requireNotNull(date), requireNotNull(createdAt), excluded, refundOf)
    }

    /** CSV 导出的文件名主体，保留与 WebDAV 备份相同的日期前缀。 */
    fun fileStem(at: Long): String = "shizhang-" + formatFileTime(at, "yyyyMMdd-HHmm")

    // Omit export time and normalize Room row order before comparing snapshots.
    fun digest(transactions: List<Transaction>): String {
        val hash = java.security.MessageDigest.getInstance("SHA-256")
        val sink = object : java.io.OutputStream() {
            override fun write(b: Int) = hash.update(b.toByte())
            override fun write(b: ByteArray, off: Int, len: Int) = hash.update(b, off, len)
        }
        writeSnapshot(transactions.sortedBy { it.id }, 0, sink.bufferedWriter())
        return java.util.Base64.getEncoder().encodeToString(hash.digest())
    }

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
