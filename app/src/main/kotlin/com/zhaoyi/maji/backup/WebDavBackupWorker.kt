package com.zhaoyi.maji.backup

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.zhaoyi.maji.Prefs
import com.zhaoyi.maji.data.AppDatabase
import com.zhaoyi.maji.data.BackupCrypto
import com.zhaoyi.maji.data.BillBackupJson
import com.zhaoyi.maji.data.WebDavClient
import java.util.concurrent.TimeUnit

/**
 * 周期备份。
 *
 * 只在「自动备份开关」打开时排期；周期用天为单位（WorkManager 最小 15 分钟，这里远大于下限）。
 * 失败返回 retry，让 WorkManager 按退避策略重试——网络抖动很常见，不该直接判定失败。
 */
class WebDavBackupWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val prefs = Prefs.get(ctx, Prefs.Category.GENERAL)
        val url = prefs.getString(KEY_URL, "") ?: ""
        val user = prefs.getString(KEY_USER, "") ?: ""
        val dir = prefs.getString(KEY_DIR, "maji") ?: "maji"
        val trustAll = prefs.getBoolean(KEY_TRUST, false)
        val password = prefs.getString(KEY_PASS, "") ?: ""
        val encryptPass = prefs.getString(KEY_ENCRYPT_PASS, "") ?: ""

        if (url.isBlank() || password.isBlank()) return Result.success() // 没配好就不打扰

        return runCatching {
            val dao = AppDatabase.getInstance(ctx).transactionDao()
            val txns = dao.getAllList()
            val json = BillBackupJson.export(txns, BackupPrefs.collect(ctx))
            val enc = encryptPass.isNotBlank()
            val out = if (enc) BackupCrypto.encrypt(json, encryptPass) else json
            val name = BillBackupJson.fileName(System.currentTimeMillis(), enc)
            val client = WebDavClient(url, user, password, trustAll)
            client.ensureDir(dir).getOrThrow()
            client.upload(dir, name, out).getOrThrow()
            runCatching {
                client.list(dir).getOrNull()
                    ?.filter { BillBackupJson.isOwnBackup(it.name) }
                    ?.sortedByDescending { it.name }
                    ?.drop(MAX_KEEP)
                    ?.forEach { client.delete(dir, it.name) }
            }
            prefs.edit().putLong(KEY_LAST_SYNC, System.currentTimeMillis()).apply()
            Result.success()
        }.getOrElse { Result.retry() }
    }

    companion object {
        const val KEY_URL = "webdav_url"
        const val KEY_USER = "webdav_user"
        const val KEY_DIR = "webdav_dir"
        const val KEY_TRUST = "webdav_trust_all"
        const val KEY_PASS = "webdav_password"
        const val KEY_ENCRYPT_PASS = "webdav_encrypt_password"
        const val KEY_LAST_SYNC = "webdav_last_sync"
        const val KEY_AUTO = "webdav_auto_enabled"
        const val KEY_PERIOD_DAYS = "webdav_period_days"
        const val MAX_KEEP = 30

        private const val WORK_NAME = "webdav_periodic_backup"

        /** 排期；periodDays <= 0 或关闭时取消 */
        fun schedule(context: Context, enabled: Boolean, periodDays: Int) {
            val wm = WorkManager.getInstance(context)
            if (!enabled || periodDays <= 0) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<WebDavBackupWorker>(
                periodDays.toLong(), TimeUnit.DAYS,
            )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
            // REPLACE：用户改周期后立刻按新周期重排，不需要等旧任务跑完
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.REPLACE, request)
        }
    }
}

/** 备份里要带走的表现层配置（不含任何密钥） */
object BackupPrefs {
    fun collect(ctx: Context): Map<String, String> {
        val general = Prefs.get(ctx, Prefs.Category.GENERAL)
        val keys = listOf("blur_style", "island_mode", "accent_color", "recognition_backend", "api_url", "model")
        return keys.mapNotNull { k -> general.getString(k, null)?.let { k to it } }.toMap()
    }
}
