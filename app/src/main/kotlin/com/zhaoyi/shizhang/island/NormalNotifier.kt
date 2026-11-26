package com.zhaoyi.shizhang.island

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.zhaoyi.shizhang.MainActivity
import com.zhaoyi.shizhang.R

/**
 * 普通通知后端：不上岛、不请求推广，就是一条标准 Android 通知。
 *
 * 给不需要/不支持岛的用户用（MIUI 之外的 ROM、或纯粹嫌岛碍事）。
 * 对外 API 与 [IslandNotifier] / [LiveUpdateNotifier] 对齐：
 *  - 进度通知：带不确定进度条，点击无动作（后台进行中）
 *  - 结果通知：点击打开对应账单编辑面板，10s 后自动收起
 *  - 空结果：普通通知，自动取消
 *
 * 通知 ID 与两个岛后端错开（ID_BASE+9005/9006），避免互相覆盖。
 */
object NormalNotifier {

    private const val CHANNEL_ID = "shizhang_island"
    private const val ID_BASE = 7100
    private const val PROGRESS_ID = ID_BASE + 9005
    private const val RESULT_ID = ID_BASE + 9006
    private const val EMPTY_ID = ID_BASE + 9007

    private const val PROGRESS_TIMEOUT_MS = 120_000L
    private const val RESULT_TIMEOUT_MS = 10_000L

    private val handler = Handler(Looper.getMainLooper())
    private var progressCtx: Context? = null
    private val progressDismiss = Runnable {
        progressCtx?.let { ctx ->
            runCatching { ctx.getSystemService(NotificationManager::class.java).cancel(PROGRESS_ID) }
        }
    }
    private var resultCtx: Context? = null
    private val resultDismiss = Runnable {
        resultCtx?.let { ctx ->
            runCatching { ctx.getSystemService(NotificationManager::class.java).cancel(RESULT_ID) }
        }
    }

    private fun baseBuilder(context: Context): NotificationCompat.Builder =
        NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setLargeIcon(
                android.graphics.BitmapFactory.decodeResource(
                    context.resources, R.mipmap.ic_launcher,
                )
            )
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)

    fun showProgress(context: Context, text: String) {
        IslandNotifier.ensureChannel(context)
        val n = baseBuilder(context)
            .setContentTitle(text)
            .setContentText("正在处理截图")
            .setProgress(0, 0, true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(PROGRESS_ID, n)

        progressCtx = context.applicationContext
        handler.removeCallbacks(progressDismiss)
        handler.postDelayed(progressDismiss, PROGRESS_TIMEOUT_MS)
    }

    fun dismissProgress(context: Context) {
        handler.removeCallbacks(progressDismiss)
        progressCtx = null
        // 只清进度，绝不清 RESULT_ID（onDestroy 会调这里，清了就没结果通知了）
        context.getSystemService(NotificationManager::class.java).cancel(PROGRESS_ID)
    }

    fun notifyLedger(context: Context, title: String, body: String, txnId: String? = null) {
        IslandNotifier.ensureChannel(context)
        val nm = context.getSystemService(NotificationManager::class.java)
        // 只清进度，不动结果 ID（结果有自己的 10s 超时）
        handler.removeCallbacks(progressDismiss)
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
        // 与 LiveUpdateNotifier 一致：胶囊/标题放金额，细节放正文
        val amount = body.substringAfterLast(" ", body)
        val detail = listOf(title, body.substringBeforeLast(" ", "").trim())
            .filter { it.isNotBlank() && it != "共" }
            .joinToString(" · ")

        val n = baseBuilder(context)
            .setContentTitle(amount)
            .setContentText(detail)
            .setContentIntent(contentIntent)
            .build()
        nm.notify(RESULT_ID, n)

        // 结果独立 ID + 独立计时器，10s 后收起；不与进度/onDestroy 互相干扰
        handler.removeCallbacks(resultDismiss)
        resultCtx = context.applicationContext
        handler.postDelayed(resultDismiss, RESULT_TIMEOUT_MS)
    }

    fun notifyEmptyResult(context: Context) {
        IslandNotifier.ensureChannel(context)
        val n = baseBuilder(context)
            .setContentTitle("未识别到有效内容")
            .setContentText("截图中未检测到账单")
            .setOngoing(false)
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(EMPTY_ID, n)
    }
}
