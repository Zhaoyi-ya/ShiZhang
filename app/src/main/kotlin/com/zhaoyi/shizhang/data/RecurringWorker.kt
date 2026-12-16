package com.zhaoyi.shizhang.data

import android.content.Context
import androidx.room.withTransaction
import androidx.work.*
import java.time.*
import java.util.concurrent.TimeUnit

internal val frequencies = listOf("每天", "每周", "每月", "每年")
internal fun Recurring.after(time: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
    val base = Instant.ofEpochMilli(item.date).atZone(zone).toLocalDateTime()
    val current = Instant.ofEpochMilli(time).atZone(zone).toLocalDateTime()
    val unit = when (frequency) {
        "每天" -> java.time.temporal.ChronoUnit.DAYS
        "每周" -> java.time.temporal.ChronoUnit.WEEKS
        "每月" -> java.time.temporal.ChronoUnit.MONTHS
        else -> java.time.temporal.ChronoUnit.YEARS
    }
    var n = unit.between(base, current).coerceAtLeast(0)
    while (true) {
        val candidate = base.plus(n++, unit).atZone(zone).toInstant().toEpochMilli()
        if (candidate > time) return candidate
    }
}

class RecurringWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = try {
        val db = AppDatabase.getInstance(applicationContext)
        val dao = db.transactionDao()
        val now = System.currentTimeMillis()
        val count = db.withTransaction {
            var pending = 0
            for (rule in dao.due(now)) {
                var next = rule.next
                var limit = 0
                while (next <= now && next <= rule.until && limit++ < 366) {
                    val t = rule.item.copy(id = "period-${rule.item.id}-$next", date = next, createdAt = now)
                    if (dao.matches(t.type, t.amount, next) || dao.pendingMatch(t.type, t.amount, next)) {
                        dao.enqueue(listOf(Pending(t)))
                        pending++
                    } else dao.insert(t)
                    next = rule.after(next)
                }
                dao.advance(rule.copy(next = next, enabled = next <= rule.until))
            }
            pending
        }
        if (count > 0) com.zhaoyi.shizhang.island.IslandNotifier.photoStatus(applicationContext, count)
        Result.success()
    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
      catch (_: Exception) { Result.retry() }

    companion object {
        fun schedule(ctx: Context) {
            val wm = WorkManager.getInstance(ctx)
            wm.enqueueUniquePeriodicWork("recurring", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<RecurringWorker>(1,TimeUnit.HOURS).build())
            wm.enqueueUniqueWork("recurring-now", ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<RecurringWorker>().build())
        }
    }
}
