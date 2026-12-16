package com.zhaoyi.shizhang.bill

import com.zhaoyi.shizhang.data.Transaction
import com.zhaoyi.shizhang.data.TransactionType
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 账单备份：通用 CSV 生成。
 *
 * 导出的 CSV 与 [BillImporters.parseGenericRows] 完全对齐，可直接用「导入账单 → 通用CSV」导回。
 */
object BillBackup {

    /** DateTimeFormatter 不可变、线程安全；SimpleDateFormat 单例并发会串数据 */
    private val DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)

    /**
     * 生成与 [BillImporters.parseGenericRows] 完全对齐的 CSV：
     * 表头 `类型,金额,分类,日期,备注,排除统计`，类型用「收入/支出」，日期 `yyyy-MM-dd HH:mm:ss`。
     * 这样导出的文件可直接用「导入账单 → 通用CSV」导回。
     */
    fun buildCsv(transactions: List<Transaction>): String {
        val sb = StringBuilder()
        sb.append("类型,金额,分类,日期,备注,排除统计\n")
        for (t in transactions) {
            val type = if (t.type == TransactionType.INCOME) "收入" else "支出"
            val amount = "%.2f".format(Locale.US, t.amount)
            val category = t.category.replace(",", "，").replace("\n", " ")
            val date = Instant.ofEpochMilli(t.date).atZone(ZoneId.systemDefault()).format(DATE_FMT)
            val note = (t.note ?: "").replace(",", "，").replace("\n", " ")
            sb.append("$type,$amount,$category,$date,$note,${if (t.excluded) "是" else "否"}\n")
        }
        return sb.toString()
    }

    fun writeCsv(transactions: List<Transaction>, openOutput: () -> OutputStream?) {
        val csv = buildCsv(transactions).toByteArray(Charsets.UTF_8)
        checkNotNull(openOutput()).use { output ->
            // UTF-8 BOM 供 Excel 正确识别中文。
            output.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
            output.write(csv)
        }
    }
}
