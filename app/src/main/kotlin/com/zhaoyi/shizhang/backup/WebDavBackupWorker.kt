package com.zhaoyi.shizhang.backup

import android.content.Context
import android.content.SharedPreferences
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.zhaoyi.shizhang.Prefs
import com.zhaoyi.shizhang.data.AppDatabase
import com.zhaoyi.shizhang.data.BackupCrypto
import com.zhaoyi.shizhang.data.BillBackupJson
import com.zhaoyi.shizhang.data.WebDavClient
import com.zhaoyi.shizhang.data.WebDavRequestException
import com.zhaoyi.shizhang.data.WebDavUploadMode
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * 周期备份。
 *
 * 只在自动备份开启时排期。短暂网络故障由 WorkManager 按退避策略重试。
 */
class WebDavBackupWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val prefs = Prefs.get(ctx, Prefs.Category.GENERAL)
        val settings = prefs.all
        val url = settings[KEY_URL] as? String ?: ""
        val user = settings[KEY_USER] as? String ?: ""
        val dir = settings[KEY_DIR] as? String ?: DEFAULT_DIR
        val trustAll = settings[KEY_TRUST] as? Boolean ?: false
        val password = settings[KEY_PASS] as? String ?: ""
        val uploadMode = WebDavUploadMode.fromPreference(settings[KEY_UPLOAD_MODE] as? String)
        val encryptPass = settings[KEY_ENCRYPT_PASS] as? String ?: ""

        if (url.isBlank() || password.isBlank()) return Result.success()
        val destination = webDavBackupDestination(url, user, dir)

        return try {
            val dao = AppDatabase.getInstance(ctx).transactionDao()
            val txns = dao.getAllList()
            val json = BillBackupJson.export(txns)
            val enc = encryptPass.isNotBlank()
            val out = if (enc) BackupCrypto.encrypt(json, encryptPass) else json
            val name = BillBackupJson.fileName(System.currentTimeMillis(), enc)
            val client = WebDavClient(url, user, password, trustAll, uploadMode)
            client.ensureDir(dir).getOrThrow()
            client.upload(dir, name, out).getOrThrow()
            recordWebDavBackupSuccess(prefs, url, destination, automatic = true)
            pruneOldWebDavBackups(client, dir)
            Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (prefs.currentWebDavDestination() == destination) {
                val message = (error as? WebDavRequestException)?.message ?: "备份未完成，请手动备份查看详情"
                val failure = JSONObject()
                    .put("destination", destination)
                    .put("at", System.currentTimeMillis())
                    .put("message", message)
                prefs.edit().putString(KEY_AUTO_BACKUP_FAILURE, failure.toString()).apply()
            }
            if (error is WebDavRequestException && !error.retryable) Result.failure() else Result.retry()
        }
    }

    companion object {
        const val KEY_URL = "webdav_url"
        const val KEY_USER = "webdav_user"
        const val KEY_DIR = "webdav_dir"
        const val DEFAULT_DIR = "shizhang"
        const val KEY_TRUST = "webdav_trust_all"
        const val KEY_UPLOAD_MODE = "webdav_upload_mode"
        const val KEY_PASS = "webdav_password"
        const val KEY_ENCRYPT_PASS = "webdav_encrypt_password"
        const val KEY_LAST_SYNC = "webdav_last_sync"
        const val KEY_LAST_SYNC_URL = "webdav_last_sync_url"
        const val KEY_LAST_SYNC_DESTINATION = "webdav_last_sync_destination"
        const val KEY_AUTO_BACKUP_FAILURE = "webdav_auto_backup_failure"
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

internal data class WebDavAutoFailure(val destination: String, val at: Long, val message: String)

internal data class WebDavBackupHistory(
    val lastSuccessAt: Long,
    val lastSuccessUrl: String?,
    val lastSuccessDestination: String?,
    val automaticFailure: WebDavAutoFailure?,
) {
    fun lastSuccessMatches(url: String, destination: String): Boolean {
        if (lastSuccessAt <= 0L) return false
        return lastSuccessDestination?.let { it == destination }
            ?: (lastSuccessUrl == null || lastSuccessUrl.trimEnd('/') == url.trimEnd('/'))
    }
}

internal fun readWebDavBackupHistory(prefs: SharedPreferences): WebDavBackupHistory {
    val values = prefs.all
    val failure = (values[WebDavBackupWorker.KEY_AUTO_BACKUP_FAILURE] as? String)?.let { raw ->
        runCatching {
            val json = JSONObject(raw)
            WebDavAutoFailure(json.getString("destination"), json.getLong("at"), json.getString("message"))
        }.getOrNull()
    }
    return WebDavBackupHistory(
        lastSuccessAt = values[WebDavBackupWorker.KEY_LAST_SYNC] as? Long ?: 0L,
        lastSuccessUrl = values[WebDavBackupWorker.KEY_LAST_SYNC_URL] as? String,
        lastSuccessDestination = values[WebDavBackupWorker.KEY_LAST_SYNC_DESTINATION] as? String,
        automaticFailure = failure,
    )
}

internal fun webDavBackupDestination(url: String, user: String, dir: String): String {
    val normalizedDir = dir.split('/').filter(String::isNotEmpty).joinToString("/")
    val settings = JSONArray().put(url.trim().trimEnd('/')).put(user.trim()).put(normalizedDir)
    val digest = MessageDigest.getInstance("SHA-256").digest(settings.toString().toByteArray(Charsets.UTF_8))
    return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
}

private fun SharedPreferences.currentWebDavDestination(): String {
    val values = all
    return webDavBackupDestination(
        url = values[WebDavBackupWorker.KEY_URL] as? String ?: "",
        user = values[WebDavBackupWorker.KEY_USER] as? String ?: "",
        dir = values[WebDavBackupWorker.KEY_DIR] as? String ?: WebDavBackupWorker.DEFAULT_DIR,
    )
}

internal fun recordWebDavBackupSuccess(
    prefs: SharedPreferences,
    url: String,
    destination: String,
    automatic: Boolean = false,
) {
    if (prefs.currentWebDavDestination() != destination) return
    val editor = prefs.edit()
        .putLong(WebDavBackupWorker.KEY_LAST_SYNC, System.currentTimeMillis())
        .putString(WebDavBackupWorker.KEY_LAST_SYNC_URL, url)
        .putString(WebDavBackupWorker.KEY_LAST_SYNC_DESTINATION, destination)
    if (automatic) editor.remove(WebDavBackupWorker.KEY_AUTO_BACKUP_FAILURE)
    editor.apply()
}

internal suspend fun pruneOldWebDavBackups(client: WebDavClient, dir: String) {
    client.list(dir).getOrNull()
        ?.filter { BillBackupJson.isOwnBackup(it.name) }
        ?.sortedByDescending { BillBackupJson.fileOrderKey(it.name) }
        ?.drop(WebDavBackupWorker.MAX_KEEP)
        ?.forEach { client.delete(dir, it.name) }
}
