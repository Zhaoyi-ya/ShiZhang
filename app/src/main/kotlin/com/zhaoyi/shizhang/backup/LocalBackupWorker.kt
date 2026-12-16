package com.zhaoyi.shizhang.backup

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.work.*
import com.zhaoyi.shizhang.MainActivity
import com.zhaoyi.shizhang.R
import com.zhaoyi.shizhang.data.AppDatabase
import com.zhaoyi.shizhang.data.BillBackupJson
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

internal fun Context.backupAlert(local: Boolean, reason: String? = null) {
    val id = if (local) 8721 else 8722
    val manager = getSystemService(NotificationManager::class.java)
    if (reason == null) { manager.cancel(id); return }
    if (!manager.areNotificationsEnabled()) return
    val channel = "backup_errors"
    manager.createNotificationChannel(NotificationChannel(channel, "备份异常", NotificationManager.IMPORTANCE_DEFAULT))
    val open = PendingIntent.getActivity(this, id, Intent(this, MainActivity::class.java)
        .setAction(MainActivity.OPEN_BACKUP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    val notice = Notification.Builder(this, channel).setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle(if (local) "本地自动备份失败" else "云端自动备份失败")
        .setContentText(reason).setStyle(Notification.BigTextStyle().bigText(reason))
        .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true).build()
    try { manager.notify(id, notice) } catch (_: SecurityException) { }
}

class LocalBackupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val prefs = settings(ctx)
        if (!prefs.getBoolean("daily", false)) return Result.success()
        return try {
            write(ctx, true)
            Result.success()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            if (prefs.getBoolean("daily", false)) {
                prefs.edit().putBoolean("failed", true).apply()
                ctx.backupAlert(true, "请检查可用空间和目录授权，必要时重新选择文件夹。")
            }
            Result.failure()
        }
    }

    companion object {
        private const val NAME = "daily_local_backup"
        private val lock = Mutex()
        fun settings(ctx: Context) = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)

        fun schedule(ctx: Context, enabled: Boolean) {
            settings(ctx).edit().putBoolean("daily", enabled).apply()
            val wm = WorkManager.getInstance(ctx)
            if (enabled) wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<LocalBackupWorker>(1, TimeUnit.DAYS).build())
            else {
                wm.cancelUniqueWork(NAME)
                ctx.backupAlert(true)
            }
        }

        suspend fun write(ctx: Context, automatic: Boolean) = withContext(Dispatchers.IO) {
            lock.withLock {
                val prefs = settings(ctx)
                val tree = Uri.parse(requireNotNull(prefs.getString("tree", null)))
                val rows = AppDatabase.getInstance(ctx).transactionDao().getAllList()
                if (rows.isEmpty()) return@withLock "账本为空，已跳过"
                val digest = BillBackupJson.digest(rows)
                if (automatic && digest == prefs.getString("digest", null)) return@withLock "账单未变化"
                val resolver = ctx.contentResolver
                val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                val now = System.currentTimeMillis()
                val bytes = BillBackupJson.export(rows, now).toByteArray()
                check(bytes.size <= 32 * 1024 * 1024)
                ensureActive()
                check(tree.toString() == prefs.getString("tree", null))
                val file = requireNotNull(DocumentsContract.createDocument(resolver, parent, "application/json",
                    "local-" + BillBackupJson.fileName(now)))
                try {
                    requireNotNull(resolver.openOutputStream(file, "w")).use { it.write(bytes) }
                    requireNotNull(resolver.openInputStream(file)).use {
                        check(bytes.contentEquals(it.readNBytes(bytes.size + 1)))
                    }
                } catch (e: Exception) {
                    runCatching { DocumentsContract.deleteDocument(resolver, file) }
                    throw e
                }
                if (tree.toString() == prefs.getString("tree", null)) {
                    prefs.edit().putString("digest", digest).putLong("last", now).putBoolean("failed", false).apply()
                    ctx.backupAlert(true)
                }
                "已备份 ${rows.size} 笔到所选文件夹"
            }
        }
    }
}
