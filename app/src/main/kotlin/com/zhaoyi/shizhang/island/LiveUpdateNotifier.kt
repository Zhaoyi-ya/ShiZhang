package com.zhaoyi.shizhang.island

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.zhaoyi.shizhang.MainActivity
import com.zhaoyi.shizhang.R

/**
 * Android 16 通用「实时更新（Live Update / 推广常驻通知）」后端。
 *
 * 与小米超级岛（私有 `miui.focus.param`）不同，这是 AOSP 标准能力：
 * 用标准样式（BigTextStyle）+ setOngoing + 请求推广（EXTRA_REQUEST_PROMOTED_ONGOING），
 * 系统会把通知提升到状态栏胶囊、锁屏与通知栏顶部。API < 36 时该 extra 被忽略，
 * 自动降级为普通常驻通知（仍可用，只是不「推广」）。
 *
 * 取件码上岛能力已移除，本类承载进度通知与记账结果上岛（复用同一岛位 slot）。
 */
object LiveUpdateNotifier {

    private const val CHANNEL_ID = "shizhang_island"
    private const val ID_BASE = 7100
    // 与 IslandNotifier 的 PROGRESS_ID(=ID_BASE+9000) 区分，避免 dismissProgress 误伤
    private const val PROGRESS_ID = ID_BASE + 9003
    // 结果独立 ID：进度与结果分开，避免 dismissProgress 的 cancel 与结果的 notify 争抢同一 slot
    // （曾导致「已记一笔」偶尔不上岛）
    private const val LEDGER_ID = ID_BASE + 9004

    private const val PROGRESS_TIMEOUT_MS = 120_000L
    private val progressHandler = Handler(Looper.getMainLooper())
    private var progressCtx: Context? = null
    private val progressAutoDismiss = Runnable {
        progressCtx?.let { ctx ->
            runCatching { ctx.getSystemService(NotificationManager::class.java).cancel(PROGRESS_ID) }
        }
    }

    // 记账结果上岛后短暂停留即收起，避免长期占通知
    private const val LEDGER_TIMEOUT_MS = 10_000L
    private val ledgerHandler = Handler(Looper.getMainLooper())
    private var ledgerCtx: Context? = null
    private val ledgerAutoDismiss = Runnable {
        ledgerCtx?.let { ctx ->
            runCatching { ctx.getSystemService(NotificationManager::class.java).cancel(LEDGER_ID) }
        }
    }

    fun showProgress(context: Context, text: String) {
        IslandNotifier.ensureChannel(context)
        val nm = context.getSystemService(NotificationManager::class.java)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle(text)
            .setContentText("正在处理截图")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            // 展开态的 app 图标：setSmallIcon 只进状态栏，展开态的应用图标靠 largeIcon
            .setLargeIcon(
                android.graphics.BitmapFactory.decodeResource(
                    context.resources, R.mipmap.ic_launcher,
                )
            )
            .setProgress(0, 0, true) // 不确定进度（indeterminate）
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)

        requestPromoted(builder)
        nm.notify(PROGRESS_ID, builder.build())

        // 安全超时：识别卡死也最多占 120s，绝不永久占通知
        progressCtx = context.applicationContext
        progressHandler.removeCallbacks(progressAutoDismiss)
        progressHandler.postDelayed(progressAutoDismiss, PROGRESS_TIMEOUT_MS)
    }

    fun dismissProgress(context: Context) {
        progressHandler.removeCallbacks(progressAutoDismiss)
        progressCtx = null
        // 只清进度岛，**绝不能清 LEDGER_ID**：
        // 截图识别成功后 stopSelf() → onDestroy() 会调 dismissProgress，
        // 若这里 cancel 结果岛，就会把刚发出的「已记一笔」清掉 → 偶发不上岛。
        // 结果岛有自己的 5s 超时（ledgerAutoDismiss）负责收起。
        context.getSystemService(NotificationManager::class.java).cancel(PROGRESS_ID)
    }

    /**
     * 记账成功 → 上岛（推广常驻通知形态）：复用岛位 slot [PROGRESS_ID] 展示「已记一笔」，
     * 点击打开对应账单编辑面板；[LEDGER_TIMEOUT_MS] 后自动收起，避免长期占通知。
     */
    fun notifyLedger(context: Context, title: String, body: String, txnId: String? = null) {
        IslandNotifier.ensureChannel(context)
        val nm = context.getSystemService(NotificationManager::class.java)
        // 清掉进度的超时计时器 + 进度通知本体。
        // 关键：结果改用独立的 LEDGER_ID，不再 notify 到 PROGRESS_ID——
        // 原先 cancel(PROGRESS_ID) 后立刻 notify 同一 ID，推广通知状态下偶发被系统丢弃 → 结果不上岛。
        progressHandler.removeCallbacks(progressAutoDismiss)
        progressCtx = null
        nm.cancel(PROGRESS_ID)

        val contentIntent = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                if (txnId != null) putExtra(MainActivity.EXTRA_EDIT_TXN_ID, txnId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // 胶囊摘要态只显示 contentTitle，金额才是此刻最关键的信息；
        // 「已记一笔」+ 分类放到 contentText，展开态（下拉/通知栏）里看得到。
        // body 形如 "其他 ¥6.0"（多笔为 "共 ¥XX.XX"），取最后一段即金额。
        val amount = body.substringAfterLast(" ", body)
        val detail = listOf(title, body.substringBeforeLast(" ", "").trim())
            .filter { it.isNotBlank() && it != "共" }
            .joinToString(" · ")
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle(amount)
            .setContentText(detail)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent)
            .setLargeIcon(
                android.graphics.BitmapFactory.decodeResource(
                    context.resources, R.mipmap.ic_launcher,
                )
            )

        requestPromoted(builder)
        nm.notify(LEDGER_ID, builder.build())

        // 记账结果短暂停留后自动收起
        ledgerCtx = context.applicationContext
        ledgerHandler.removeCallbacks(ledgerAutoDismiss)
        ledgerHandler.postDelayed(ledgerAutoDismiss, LEDGER_TIMEOUT_MS)
    }

    /**
     * 请求系统把这条常驻通知「推广」为 Live Update。
     * EXTRA_REQUEST_PROMOTED_ONGOING 仅 Android 16(API 36, BAKLAVA) 及以上识别，
     * 低版本忽略该 extra，退化为普通常驻通知。
     */
    internal fun requestPromoted(builder: NotificationCompat.Builder) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            builder.addExtras(Bundle().apply {
                putBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING, true)
            })
        }
    }
}
