package com.zhaoyi.shizhang.island

import android.content.Context
import com.zhaoyi.shizhang.Prefs
import com.zhaoyi.shizhang.data.AppDatabase
import com.zhaoyi.shizhang.data.Transaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 通知识别入口：通知监听服务 [NotifListener] 提取到通知文本后调用 [onNotification]，
 * 先过仅关键词白名单，命中才把整段文本交给大模型，识别出的账单直接入库并弹记账通知。
 */
object NotifIngest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    internal val DEFAULT_KEYWORDS = setOf(
        // 记账：支付 / 转账类通知（命中后由大模型解析成账单）
        "支付", "付款", "账单", "交易", "收款", "转账", "消费", "扣款", "已付", "已缴",
    )

    /**
     * 去重时间窗（按入库时间 createdAt 计）。短到不会吞掉同一天的两笔正常同额消费，
     * 长到能覆盖两条延迟到达的通知（支付宝先弹、银行 App 后弹，通常相差几秒到一两分钟）。
     */
    private const val DEDUPE_WINDOW_MS = 3 * 60 * 1000L

    /**
     * 同一笔消费的时间容差（按消费发生时间 date 计）。
     *
     * 两个渠道推同一笔时，解析出的消费时间一致或只差几秒；模型没解析出时间时会各自回退
     * 到当时的 now，同样只差几秒。而「12:00 和 12:02 各花 15 元」这种两笔真实同额消费，
     * date 相差 2 分钟就能被区分开，不会被误吞。
     *
     * 取 2 分钟：明显大于跨渠道解析误差，又小于一般连续消费的间隔。
     */
    private const val SAME_EVENT_TOLERANCE_MS = 2 * 60 * 1000L

    /**
     * 判定是否为「同一笔消费」。
     *
     * 只看收支方向、金额、消费时间接近度。**不比对商户**：同一笔消费在支付宝里写
     * 「XX 便利店」、在银行里写「财付通-XX便利店」，字符串永远对不上，纳入反而会让
     * 跨 App 去重失效。
     *
     * 倾向「宁可漏判、不可误吞」：漏判只是多一条重复账单（用户可手动删），
     * 误吞则是真实账单静默消失，用户无从察觉。
     */
    private fun sameEvent(a: Transaction, b: Transaction): Boolean =
        a.type == b.type &&
            kotlin.math.abs(a.amount - b.amount) < 0.01 &&
            kotlin.math.abs(a.date - b.date) <= SAME_EVENT_TOLERANCE_MS

    /** 唯一调用方是 [NotifListener]（通知监听服务回调）。appName 为来源，text 为拼接后的通知正文。 */
    fun onNotification(context: Context, appName: String, text: String) {
        if (!whitelistHit(context, text)) return
        scope.launch {
            try {
                val payload = "来源应用: $appName\n通知内容:\n$text"
                val data = RecognitionPipeline.recognizeText(context, payload)
                val tDao = AppDatabase.getInstance(context).transactionDao()

                // 跨 App 去重：支付宝与银行 App 会为同一笔消费各弹一次通知，各识别出一笔。
                // 判据是「同方向 + 同金额 + 消费时间接近」，且同一批里也互相比一次。
                val recent = tDao.getSince(System.currentTimeMillis() - DEDUPE_WINDOW_MS)
                val fresh = ArrayList<Transaction>(data.transactions.size)
                for (t in data.transactions) {
                    if (recent.any { sameEvent(it, t) } || fresh.any { sameEvent(it, t) }) {
                        AppLog.i("NOTIFY", "跳过疑似重复：$appName ${t.amount}")
                    } else {
                        fresh.add(t)
                    }
                }
                fresh.forEach { tDao.insert(it) }

                if (fresh.isEmpty()) {
                    AppLog.i("NOTIFY", "识别 ${data.transactions.size} 笔，全部判定为重复，未入库")
                    return@launch
                }

                // 记账成功 → 弹「已记一笔」系统通知（与截图识别一致），点击可进编辑面板改正
                run {
                    val n = fresh.size
                    val total = fresh.sumOf { it.amount }
                    val title = if (n > 1) "已记 $n 笔" else "已记一笔"
                    val body = if (n > 1) "共 ¥%.2f".format(total) else {
                        "${fresh.first().category} ¥${fresh.first().amount}"
                    }
                    IslandController.notifyLedger(
                        context,
                        title,
                        body,
                        fresh.lastOrNull()?.id,
                    )
                }

                AppLog.i("NOTIFY", "已处理：${data.transactions.size} 账单")
            } catch (e: Exception) {
                AppLog.e("NOTIFY", "处理失败：${e.message}")
            }
        }
    }

    private fun whitelistHit(context: Context, text: String): Boolean {
        val prefs = Prefs.get(context, Prefs.Category.NOTIFY)
        if (!prefs.getBoolean("enabled", true)) return false
        val keywords = prefs.getStringSet("keywords", null) ?: DEFAULT_KEYWORDS
        return keywords.any { it.isNotBlank() && text.contains(it, ignoreCase = true) }
    }
}
