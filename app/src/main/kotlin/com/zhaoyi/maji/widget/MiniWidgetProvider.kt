package com.zhaoyi.maji.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews
import com.zhaoyi.maji.MainActivity
import com.zhaoyi.maji.data.AppDatabase
import com.zhaoyi.maji.data.TransactionType
import com.zhaoyi.maji.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale

/**
 * 码记桌面收支 Widget（2×2，竖向排布）：
 * - 今日支出 / 今日收入 上下排列，蓝点 / 紫点前缀
 * - 右上角眼睛图标：点击切换「隐藏内容」(金额变 ****)
 * - 左下角「查看账单 >」跳转报表；右下角蓝色 + 记一笔
 * - 独立进程 :widgetProvider；onReceive 内读 Room 用 goAsync() 保活
 * - 刷新必须用显式组件广播（Android8+ 隐式广播送不到清单接收器）
 * - 跨天刷新：除数据变更主动广播外，另由每日 00:00 精确闹钟兜底（见 scheduleMidnight）
 */
class MiniWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_TOGGLE_HIDE = "com.zhaoyi.maji.widget.TOGGLE_HIDE"
        const val ACTION_REFRESH = "com.zhaoyi.maji.widget.REFRESH"
        const val ACTION_MIDNIGHT = "com.zhaoyi.maji.widget.MIDNIGHT"

        private const val PREF_NAME = "maji_widget"
        private const val KEY_HIDE = "hide_content"
        private const val MIDNIGHT_RC = 1001
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** 由应用主进程（如记账后）调用，主动刷新桌面 widget */
        fun refreshAll(context: Context) {
            val intent = Intent(context, MiniWidgetProvider::class.java).setAction(ACTION_REFRESH)
            context.sendBroadcast(intent)
        }

        /**
         * 安排每日 00:00 精确刷新。幂等：重复调用只会把同一个闹钟重新排到下一个 0 点。
         * 在 MaJiApp.onCreate 与 BootReceiver 中调用，保证跨天一定能重算「今日」。
         */
        fun scheduleMidnight(context: Context) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pi = midnightPI(context)
            val cal = Calendar.getInstance().apply {
                add(Calendar.DAY_OF_MONTH, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val trigger = cal.timeInMillis
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (am.canScheduleExactAlarms()) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC, trigger, pi)
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC, trigger, pi)
                }
            } else {
                @Suppress("MissingPermission")
                am.setExactAndAllowWhileIdle(AlarmManager.RTC, trigger, pi)
            }
        }

        private fun midnightPI(context: Context): PendingIntent {
            val intent = Intent(context, MiniWidgetProvider::class.java).setAction(ACTION_MIDNIGHT)
            return PendingIntent.getBroadcast(
                context, MIDNIGHT_RC, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }

    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { update(context, it) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            "miui.appwidget.action.APPWIDGET_UPDATE" -> {
                val ids = intent.getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS)
                if (ids != null) {
                    onUpdate(context, AppWidgetManager.getInstance(context), ids)
                } else {
                    super.onReceive(context, intent)
                }
            }
            ACTION_TOGGLE_HIDE -> {
                // 直接在本 onReceive（主线程）内重绘所有 widget，
                // 不再依赖「TOGGLE -> 广播 REFRESH -> 再次 onReceive」的二次跳转，
                // 避免 MIUI 下第二次广播被合并/丢弃导致眼睛按两次后失灵。
                val cur = loadHide(context)
                saveHide(context, !cur)
                val mgr = AppWidgetManager.getInstance(context)
                val ids = mgr.getAppWidgetIds(ComponentName(context, MiniWidgetProvider::class.java)) ?: return
                ids.forEach { update(context, it) }
            }
            ACTION_MIDNIGHT -> {
                // 跨天兜底刷新，并重排下一次 0 点闹钟
                val mgr = AppWidgetManager.getInstance(context)
                val ids = mgr.getAppWidgetIds(ComponentName(context, MiniWidgetProvider::class.java)) ?: return
                ids.forEach { update(context, it) }
                scheduleMidnight(context)
            }
            ACTION_REFRESH -> {
                val mgr = AppWidgetManager.getInstance(context)
                val ids = mgr.getAppWidgetIds(ComponentName(context, MiniWidgetProvider::class.java)) ?: return
                ids.forEach { update(context, it) }
            }
            else -> super.onReceive(context, intent)
        }
    }

    private fun update(context: Context, appWidgetId: Int) {
        val pending = goAsync()
        scope.launch {
            try {
                val dao = AppDatabase.getInstance(context).transactionDao()
                val all = dao.getAllList()
                // 今日 0 点 ~ 当前
                val cal = Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                val start = cal.timeInMillis
                val end = System.currentTimeMillis()
                var expense = 0.0
                var income = 0.0
                for (t in all) {
                    if (t.date in start..end) {
                        if (t.type == TransactionType.EXPENSE) expense += t.amount
                        else income += t.amount
                    }
                }
                val hide = loadHide(context)
                val rv = RemoteViews(context.packageName, R.layout.widget_income)
                // 隐藏态：金额统一打码为 ****；眼睛图标随之切换开/合
                rv.setTextViewText(R.id.expense, if (hide) "****" else formatMoney(expense))
                rv.setTextViewText(R.id.income, if (hide) "****" else formatMoney(income))
                rv.setImageViewResource(
                    R.id.eye_icon,
                    if (hide) R.drawable.widget_eye_off else R.drawable.widget_eye_open
                )

                rv.setOnClickPendingIntent(R.id.eye_icon, broadcastPI(context, ACTION_TOGGLE_HIDE, 1))
                rv.setOnClickPendingIntent(R.id.root, activityPI(context, MainActivity.EXTRA_OPEN_REPORT, 2))
                rv.setOnClickPendingIntent(R.id.view_bill, activityPI(context, MainActivity.EXTRA_OPEN_REPORT, 3))
                rv.setOnClickPendingIntent(R.id.add_btn, activityPI(context, MainActivity.EXTRA_NEW_TXN, 4))

                AppWidgetManager.getInstance(context).updateAppWidget(appWidgetId, rv)
            } catch (e: Throwable) {
                android.util.Log.e("MaJiWidget", "update failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    private fun activityPI(context: Context, extraKey: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(extraKey, true)
        }
        return PendingIntent.getActivity(
            context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
    }

    private fun broadcastPI(context: Context, action: String, requestCode: Int): PendingIntent {
        // 眼睛按钮不带任何 extras，用 IMMUTABLE 更稳定（MIUI 下反复重设 MUTABLE 易丢失点击）
        val intent = Intent(context, MiniWidgetProvider::class.java).apply { this.action = action }
        return PendingIntent.getBroadcast(
            context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun loadHide(context: Context): Boolean {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean(KEY_HIDE, false)
    }

    private fun saveHide(context: Context, hide: Boolean) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_HIDE, hide).apply()
    }

    private fun formatMoney(v: Double): String {
        val s = if (v % 1.0 == 0.0) v.toLong().toString() else String.format(Locale.US, "%.2f", v)
        return "¥$s"
    }
}
