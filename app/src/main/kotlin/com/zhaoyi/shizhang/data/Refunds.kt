package com.zhaoyi.shizhang.data

import java.math.BigDecimal

/** Raw rows always retain their original amounts. Only the reporting projection nets refunds. */
internal fun List<Transaction>.refundSums(ignore: String? = null): Map<String, BigDecimal> {
    val amounts = HashMap<String, BigDecimal>()
    for (row in this) {
        val expense = row.refundOf ?: continue
        if (row.id != ignore) amounts[expense] = (amounts[expense] ?: BigDecimal.ZERO) + BigDecimal.valueOf(row.amount)
    }
    return amounts
}

internal fun List<Transaction>.checkRefunds() {
    val totals = refundSums()
    if (totals.isEmpty()) return
    val purchases = filter { it.id in totals }.associateBy { it.id }
    for (refund in this) {
        val id = refund.refundOf ?: continue
        val purchase = requireNotNull(purchases[id]) { "请先解除退款关联再删除原支出" }
        require(refund.type == TransactionType.INCOME && purchase.type == TransactionType.EXPENSE &&
            !refund.excluded && !purchase.excluded && refund.date >= purchase.date) { "请先解除退款关联再修改类型、时间或统计方式" }
        require(totals.getValue(id) <= BigDecimal.valueOf(purchase.amount)) { "累计退款超过原支出" }
    }
}

internal fun List<Transaction>.accountingRows(): List<Transaction> {
    val sums = refundSums()
    return mapNotNull { row ->
        val refund = sums[row.id]
        when {
            row.excluded || row.refundOf != null -> null
            refund == null -> row
            else -> {
                val remaining = BigDecimal.valueOf(row.amount) - refund
                if (remaining.signum() <= 0) null else row.copy(amount = remaining.toDouble())
            }
        }
    }
}
