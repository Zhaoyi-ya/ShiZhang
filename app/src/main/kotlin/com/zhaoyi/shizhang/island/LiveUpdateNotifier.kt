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

    private const val PROGRESS_TIMEOUT_MS = 120_000L
    private val progressHandler = Handler(Looper.getMainLooper())
    private var progressCtx: Context? = null
    private val progressAutoDismiss = Runnable {
        progressCtx?.let { ctx ->
            runCatching { ctx.getSystemService(NotificationManager::class.java).cancel(PROGRESS_ID) }
        }
    }

    // 记账结果上岛后短暂停留即收起，避免长期占通知
    private const val LEDGER_TIMEOUT_MS = 6_000L
    private val ledgerHandler = Handler(Looper.getMainLooper())
    private var ledgerCtx: Context? = null
    private val ledgerAutoDismiss = Runnable {
        ledgerCtx?.let { ctx ->
            runCatching { ctx.getSystemService(NotificationManager::class.java).cancel(PROGRESS_ID) }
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
        context.getSystemService(NotificationManager::class.java).cancel(PROGRESS_ID)
    }

    /**
     * 记账成功 → 上岛（推广常驻通知形态）：复用岛位 slot [PROGRESS_ID] 展示「已记一笔」，
     * 点击打开对应账单编辑面板；[LEDGER_TIMEOUT_MS] 后自动收起，避免长期占通知。
     */
    fun notifyLedger(context: Context, title: String, body: String, txnId: String? = null) {
        IslandNotifier.ensureChannel(context)
        val nm = context.getSystemService(NotificationManager::class.java)
        // 清掉可能存在的进度残留（含其超时计时器），避免结果被旧计时器误清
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
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(body)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent)

        requestPromoted(builder)
        nm.notify(PROGRESS_ID, builder.build())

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
    private fun requestPromoted(builder: NotificationCompat.Builder) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            builder.addExtras(Bundle().apply {
                putBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING, true)
            })
        }
    }
}
