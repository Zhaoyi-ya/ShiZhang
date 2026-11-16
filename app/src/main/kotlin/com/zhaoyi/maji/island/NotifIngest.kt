package com.zhaoyi.maji.island

import android.content.Context
import com.zhaoyi.maji.Prefs
import com.zhaoyi.maji.data.AppDatabase
import com.zhaoyi.maji.data.Transaction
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
     * 去重时间窗。短到不会吞掉同一天的两笔正常同额消费，长到能覆盖两条延迟到达的通知
     * （支付宝先弹、银行 App 后弹，通常相差几秒到一两分钟）。
     */
    private const val DEDUPE_WINDOW_MS = 3 * 60 * 1000L

    /**
     * 同一条消费的不同来源，金额与收支方向一定一致，商户/备注却各写各的
     * （支付宝写「XX 便利店」，银行写「财付通-XX便利店」），所以只比这两项。
     */
    private fun sameMoney(a: Transaction, b: Transaction): Boolean =
        a.type == b.type && kotlin.math.abs(a.amount - b.amount) < 0.01

    /** 由 [NotifListener] 或设置页「发送测试」调用。appName 为来源，text 为拼接后的通知正文。 */
    fun onNotification(context: Context, appName: String, text: String) {
        if (!whitelistHit(context, text)) return
        scope.launch {
            try {
                val payload = "来源应用: $appName\n通知内容:\n$text"
                val data = RecognitionPipeline.recognizeText(context, payload)
                val db = AppDatabase.getInstance(context)
                val tDao = db.transactionDao()
                // 通知来源本身就是最强线索：来源应用名 + 正文（正文里常含"支付宝"等品牌名）
                val accounts = db.accountDao().getAllList()

                // 跨 App 去重：支付宝与银行 App 会为同一笔消费各弹一次通知，各识别出一笔。
                // 判据是「同方向 + 金额相同 + 时间窗内」，且同一批里也互相比一次。
                val recent = tDao.getSince(System.currentTimeMillis() - DEDUPE_WINDOW_MS)
                val fresh = ArrayList<Transaction>(data.transactions.size)
                for (t in data.transactions) {
                    if (recent.any { sameMoney(it, t) } || fresh.any { sameMoney(it, t) }) {
                        AppLog.i("NOTIFY", "跳过疑似重复：$appName ${t.amount}")
                    } else {
                        fresh.add(t)
                    }
                }
                fresh.forEach { t ->
                    val withAccount = com.zhaoyi.maji.data.AccountResolver.attach(accounts, t, appName, text)
                    if (withAccount.accountId != null) {
                        AppLog.i("NOTIFY", "按来源归入账户：$appName -> ${withAccount.accountId}")
                    }
                    tDao.insert(withAccount)
                }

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

                // 通知主界面刷新（账单有变化时）
                context.sendBroadcast(
                    android.content.Intent("com.zhaoyi.maji.DATA_CHANGED").setPackage(context.packageName),
                )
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
