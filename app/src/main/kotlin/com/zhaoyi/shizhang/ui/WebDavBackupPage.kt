package com.zhaoyi.shizhang.ui

import androidx.room.withTransaction
import com.zhaoyi.shizhang.data.accountingRows
import com.zhaoyi.shizhang.backup.backupAlert
import com.zhaoyi.shizhang.backup.LocalBackupWorker
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.provider.DocumentsContract
import android.content.Intent
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import android.content.SharedPreferences
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import com.zhaoyi.shizhang.SecurePrefs
import com.zhaoyi.shizhang.data.QuarkDriveClient
import com.zhaoyi.shizhang.data.BackupProvider
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.Alignment
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import com.zhaoyi.shizhang.backup.WebDavAutoFailure
import com.zhaoyi.shizhang.backup.WebDavBackupWorker
import com.zhaoyi.shizhang.backup.WebDavBackupWorker.Companion.KEY_AUTO_BACKUP_FAILURE
import com.zhaoyi.shizhang.backup.WebDavBackupWorker.Companion.KEY_LAST_SYNC
import com.zhaoyi.shizhang.backup.WebDavBackupWorker.Companion.KEY_LAST_SYNC_DESTINATION
import com.zhaoyi.shizhang.backup.WebDavBackupWorker.Companion.KEY_LAST_SYNC_URL
import com.zhaoyi.shizhang.backup.WebDavBackupWorker.Companion.KEY_UPLOAD_MODE
import com.zhaoyi.shizhang.backup.WebDavBackupWorker.Companion.MAX_KEEP
import com.zhaoyi.shizhang.backup.pruneOldWebDavBackups
import com.zhaoyi.shizhang.backup.readWebDavBackupHistory
import com.zhaoyi.shizhang.backup.recordWebDavBackupSuccess
import com.zhaoyi.shizhang.backup.webDavBackupDestination
import top.yukonga.miuix.kmp.basic.Badge
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TextFieldDefaults
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.UploadCloud
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.zhaoyi.shizhang.Prefs
import com.zhaoyi.shizhang.data.AppDatabase
import com.zhaoyi.shizhang.data.BackupCrypto
import com.zhaoyi.shizhang.data.BillBackupJson
import com.zhaoyi.shizhang.data.WebDavClient
import com.zhaoyi.shizhang.data.WebDavUploadMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val restoreLock = Mutex()
private class InvalidBackup(cause: Exception) : Exception("备份为空、损坏或格式不受支持，未修改账本", cause)

private const val KEY_URL = "webdav_url"
private const val KEY_USER = "webdav_user"
private const val KEY_DIR = "webdav_dir"
private const val KEY_TRUST = "webdav_trust_all"
private const val KEY_PASS = "webdav_password"
private const val KEY_ENCRYPT_PASS = "webdav_encrypt_password"
private enum class ConnState { UNCONFIGURED, CHECKING, CONNECTED, FAILED }

private const val KEY_AUTO = "webdav_auto_enabled"
private const val KEY_PERIOD_DAYS = "webdav_period_days"
private val webDavUploadLabels = listOf("标准 WebDAV", "OpenList Stream")

@Composable
fun WebDavBackupPage(onBack: () -> Unit, enableBlur: Boolean = true) {
    val ctx = LocalContext.current
    val general = remember { Prefs.get(ctx, Prefs.Category.GENERAL) }
    var quark by remember { mutableStateOf(general.getBoolean("use_quark", false)) }
    key(quark) {
        val prefs = if (quark) SecurePrefs.open(ctx, "quark") else general
        var settings by remember(prefs) { mutableStateOf<Map<String, *>?>(null) }
        LaunchedEffect(prefs) {
            settings = withContext(Dispatchers.IO) { prefs.all }
        }
        val snapshot = settings
        if (snapshot == null) {
            Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
                top.yukonga.miuix.kmp.basic.CircularProgressIndicator()
            }
        } else CloudBackupPage(onBack, enableBlur, prefs, snapshot, quark) { next ->
            if (quark != next) {
                WebDavBackupWorker.schedule(ctx, false, 1)
                prefs.edit().putBoolean(KEY_AUTO, false).apply()
                val target = if (next) SecurePrefs.open(ctx, "quark") else general
                target.edit().putBoolean(KEY_AUTO, false).apply()
                general.edit().putBoolean("use_quark", next).apply()
                quark = next
            }
        }
    }
}

@Composable
private fun CloudBackupPage(onBack: () -> Unit, enableBlur: Boolean, prefs: SecurePrefs, initial: Map<String, *>, quark: Boolean, switch: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var changedOnly by remember { mutableStateOf(prefs.getBoolean("only_changed", false)) }
    var unmetered by remember { mutableStateOf(prefs.getBoolean("unmetered", false)) }

    val blurSupported = isRuntimeShaderSupported()
    val blurOn = enableBlur && blurSupported
    val surface = MiuixTheme.colorScheme.surface
    val backdrop = rememberLayerBackdrop(backgroundColor = surface)
    val scrollBehavior = MiuixScrollBehavior()
    val listState = rememberLazyListState()

    var url by remember { mutableStateOf(initial[KEY_URL] as? String ?: "") }
    var user by remember { mutableStateOf(initial[KEY_USER] as? String ?: "") }
    var dir by remember { mutableStateOf(initial[KEY_DIR] as? String ?: WebDavBackupWorker.DEFAULT_DIR) }
    var uploadMode by remember { mutableStateOf(WebDavUploadMode.fromPreference(initial[KEY_UPLOAD_MODE] as? String)) }
    var trustAll by remember { mutableStateOf(prefs.getBoolean(KEY_TRUST, false)) }
    var password by remember { mutableStateOf(initial[KEY_PASS] as? String ?: "") }
    var encryptPass by remember { mutableStateOf(initial[KEY_ENCRYPT_PASS] as? String ?: "") }
    var autoBackup by remember { mutableStateOf(prefs.getBoolean(KEY_AUTO, false)) }
    var periodDays by remember { mutableStateOf(prefs.getInt(KEY_PERIOD_DAYS, 1)) }

    val destination = remember(url, user, dir) { webDavBackupDestination(url, user, dir) }
    var backupHistory by remember(prefs) { mutableStateOf(com.zhaoyi.shizhang.backup.backupHistoryFrom(initial)) }
    DisposableEffect(prefs) {
        var refresh: kotlinx.coroutines.Job? = null
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (key) {
                KEY_LAST_SYNC, KEY_LAST_SYNC_URL, KEY_LAST_SYNC_DESTINATION, KEY_AUTO_BACKUP_FAILURE -> {
                    refresh?.cancel()
                    refresh = scope.launch {
                        kotlinx.coroutines.delay(60)
                        backupHistory = withContext(Dispatchers.IO) { readWebDavBackupHistory(prefs) }
                    }
                }
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { refresh?.cancel(); prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    val configured = url.isNotBlank() && password.isNotBlank()
    var showConfig by remember { mutableStateOf(false) }
    var backupOptionsExpanded by remember { mutableStateOf(false) }
    var showRestore by remember { mutableStateOf(false) }
    var selectedFile by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var files by remember { mutableStateOf<List<WebDavClient.RemoteFile>>(emptyList()) }
    val webDavClient: BackupProvider = remember(url, user, password, trustAll, uploadMode) {
        if (quark) QuarkDriveClient(prefs, user) else WebDavClient(url, user, password, trustAll, uploadMode)
    }
    var connectionRefresh by remember { mutableIntStateOf(0) }
    var conn by remember(webDavClient, dir) {
        mutableStateOf(if (configured) ConnState.CHECKING else ConnState.UNCONFIGURED)
    }
    var connError by remember(webDavClient, dir) { mutableStateOf<String?>(null) }

    // 弹窗内的临时编辑态：取消即丢弃，不污染已保存的配置
    var editUrl by remember { mutableStateOf("") }
    var editUser by remember { mutableStateOf("") }
    var editPass by remember { mutableStateOf("") }
    var editDir by remember { mutableStateOf("") }
    var editTrust by remember { mutableStateOf(false) }
    var editUploadMode by remember { mutableStateOf(WebDavUploadMode.STANDARD) }
    var configError by remember { mutableStateOf<String?>(null) }
    var showEncrypt by remember { mutableStateOf(false) }
    var editEncryptPass by remember { mutableStateOf("") }
    // 恢复单个加密备份时的独立密码流程（与「加密设置」里用于上传的密码完全解耦）
    var showDecrypt by remember { mutableStateOf(false) }
    var editDecryptPass by remember { mutableStateOf("") }
    var decryptError by remember { mutableStateOf<String?>(null) }
    var pendingEncName by remember { mutableStateOf<String?>(null) }
    // 恢复前的本地回滚副本（仅存在时显示回滚入口）
    var rollbackTime by remember { mutableStateOf(0L) }
    var showRollback by remember { mutableStateOf(false) }

    val periodLabels = listOf("每天", "每 3 天", "每周", "每两周", "每月")
    val periodKeys = listOf(1, 3, 7, 14, 30)
    val periodIdx = periodKeys.indexOf(periodDays).coerceAtLeast(0)

    val lifecycleOwner = LocalLifecycleOwner.current
    var resumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> resumed = true
                Lifecycle.Event.ON_PAUSE -> resumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(resumed, webDavClient, dir, connectionRefresh) {
        if (!resumed || !configured) return@LaunchedEffect
        conn = ConnState.CHECKING
        connError = null
        webDavClient.test().onSuccess {
            conn = ConnState.CONNECTED
        }.onFailure {
            conn = ConnState.FAILED
            connError = it.message ?: "未知错误"
        }
    }

    // 离开页面时清理可能残留的待解密临时文件
    DisposableEffect(Unit) {
        onDispose { runCatching { java.io.File(ctx.cacheDir, "pending_restore.enc").delete() } }
    }

    fun openEncrypt() {
        editEncryptPass = encryptPass
        showEncrypt = true
    }

    fun saveEncrypt() {
        if (!prefs.edit().putString(KEY_ENCRYPT_PASS, editEncryptPass).remove("backup_digest").remove("quark_receipt").commit()) return
        encryptPass = editEncryptPass
        showEncrypt = false
        status = if (encryptPass.isNotBlank()) "已开启备份加密" else "已关闭备份加密（新备份为明文）"
    }

    fun openConfig() {
        editUrl = url
        editUser = user
        editPass = if (quark) "" else password
        editDir = if (quark && !configured) "拾账备份" else dir
        editTrust = trustAll
        editUploadMode = uploadMode
        configError = null
        backupOptionsExpanded = false
        showConfig = true
    }

    fun saveConfig() {
        if (quark) {
            val cookie = editPass.trim().removePrefix("Cookie:").trim()
            val folder = editDir.trim().ifBlank { "拾账备份" }
            if (!QuarkDriveClient.valid(cookie) || '/' in folder || folder in setOf(".", "..")) {
                configError = "请粘贴完整 Cookie，并填写单层目录名"
                return
            }
            val id = java.util.UUID.randomUUID().toString()
            if (!prefs.edit().putString(KEY_URL, QuarkDriveClient.URL).putString(KEY_USER, id)
                    .putString(KEY_PASS, cookie).putString(KEY_DIR, folder).remove("backup_digest").remove("quark_receipt")
                    .putBoolean(KEY_AUTO, false).commit()) return
            autoBackup = false
            WebDavBackupWorker.schedule(ctx, false, 1)
            user = id
            url = QuarkDriveClient.URL
            password = cookie
            editPass = ""
            dir = folder
            showConfig = false
            status = null
            return
        }
        if (editUrl.isNotBlank()) {
            configError = WebDavClient.validateAddress(editUrl, editUploadMode)
            if (configError != null) return
        }
        if (editDir.trim().split('/').any { it == "." || it == ".." }) {
            focusManager.clearFocus()
            backupOptionsExpanded = true
            configError = "远端目录不能包含 . 或 .."
            return
        }
        val previousUrl = url
        url = editUrl.trim()
        user = editUser.trim()
        dir = editDir.trim().ifBlank { WebDavBackupWorker.DEFAULT_DIR }
        trustAll = editTrust
        uploadMode = editUploadMode
        password = editPass
        val updatedDestination = webDavBackupDestination(url, user, dir)
        val currentHistory = backupHistory
        if (!prefs.edit().remove("backup_digest").remove("quark_receipt")
            .putString(KEY_URL, url)
            .putString(KEY_USER, user)
            .putString(KEY_DIR, dir)
            .putBoolean(KEY_TRUST, trustAll)
            .putString(KEY_UPLOAD_MODE, uploadMode.name)
            .putString(KEY_PASS, password)
            .apply {
                if (destination != updatedDestination && previousUrl.isNotBlank() &&
                    currentHistory.lastSuccessDestination == null &&
                    currentHistory.lastSuccessMatches(previousUrl, destination)
                ) {
                    putString(KEY_LAST_SYNC_URL, previousUrl)
                    putString(KEY_LAST_SYNC_DESTINATION, destination)
                }
            }
            .commit()) {
            configError = SecurePrefs.KEY_ERROR
            return
        }
        focusManager.clearFocus()
        showConfig = false
        status = null
        connectionRefresh++
        // 配置变化后重新按最新参数排期
        WebDavBackupWorker.schedule(ctx, autoBackup, periodDays)
    }

    fun fail(e: Throwable) {
        status = e.message ?: "操作失败"
        Toast.makeText(ctx, status, Toast.LENGTH_LONG).show()
    }

    fun rollbackFile(): java.io.File = java.io.File(ctx.filesDir, "restore_rollback.json")

    // 进入页面（及每次 resume）检测回滚副本是否存在
    LaunchedEffect(resumed) {
        if (resumed) rollbackTime = withContext(Dispatchers.IO) {
            restoreLock.withLock { rollbackFile().lastModified() }
        }
    }

    fun doBackup() = scope.launch {
        if (prefs.locked()) { fail(IllegalStateException(SecurePrefs.KEY_ERROR)); return@launch }
        if (!configured) { fail(IllegalStateException("请先配置备份服务")); return@launch }
        val backupUrl = url
        val backupDir = dir
        val backupPassword = encryptPass
        busy = true; status = "正在备份…"
        runCatching {
            val dao = AppDatabase.getInstance(ctx).transactionDao()
            val txns = dao.getAllList()
            val enc = backupPassword.isNotBlank()
            val digest = withContext(Dispatchers.Default) { BillBackupJson.digest(txns) }
            val out = withContext(Dispatchers.Default) {
                val json = BillBackupJson.export(txns)
                if (enc) BackupCrypto.encrypt(json, backupPassword) else json
            }
            val name = BillBackupJson.fileName(System.currentTimeMillis(), enc)
            webDavClient.ensureDir(backupDir).getOrThrow()
            val actual = webDavClient.upload(backupDir, name, out, digest).getOrThrow()
            withContext(Dispatchers.IO) {
                if (prefs.getString(KEY_ENCRYPT_PASS, "") == backupPassword && !prefs.locked())
                    prefs.edit().putString("backup_digest", digest).apply()
                recordWebDavBackupSuccess(prefs, backupUrl, destination)
            }
            ctx.backupAlert(false)
            pruneOldWebDavBackups(webDavClient, backupDir)
            if (actual == name) "已备份 $name（${txns.size} 条）" else "已确认上次备份，账单未变化，无需重复上传"
        }.onSuccess { status = it }
            .onFailure { fail(it) }
        busy = false
    }

    fun loadList() = scope.launch {
        if (!configured) { fail(IllegalStateException("请先配置备份服务")); return@launch }
        busy = true; status = "正在读取云端…"
        webDavClient.list(dir)
            .onSuccess {
                files = it.filter { f -> BillBackupJson.isRestorableBackup(f.name) }
                    .sortedByDescending { f -> BillBackupJson.fileOrderKey(f.name) }
                status = if (files.isEmpty()) "云端还没有备份" else "共 ${files.size} 份备份"
                if (files.isNotEmpty()) { selectedFile = null; showRestore = true }
            }
            .onFailure { fail(it) }
        busy = false
    }

    /** 下载到本地临时文件：加密备份点对勾先落盘，弹密码框；取消则删除，成功则清理 */
    fun pendingFile(): java.io.File = java.io.File(ctx.cacheDir, "pending_restore.enc")

    // 预览与最终写入复用同一份已校验数据。
    var preview by remember { mutableStateOf<BillBackupJson.Payload?>(null) }
    var previewSummary by remember { mutableStateOf("") }
    suspend fun previewBackup(json: String): String {
        val (payload, summary) = withContext(Dispatchers.Default) {
            val parsed = try { BillBackupJson.parse(json) } catch (e: Exception) { throw InvalidBackup(e) }
            val rows = parsed.transactions
            val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA)
            val from = fmt.format(java.util.Date(rows.minOf { it.date }))
            val to = fmt.format(java.util.Date(rows.maxOf { it.date }))
            val counted = rows.accountingRows()
            fun total(kind: com.zhaoyi.shizhang.data.TransactionType) =
                counted.sumOf { if (it.type == kind) java.math.BigDecimal.valueOf(it.amount) else java.math.BigDecimal.ZERO }
                    .setScale(2, java.math.RoundingMode.HALF_UP).toPlainString()
            val income = total(com.zhaoyi.shizhang.data.TransactionType.INCOME)
            val expense = total(com.zhaoyi.shizhang.data.TransactionType.EXPENSE)
            parsed to "共 ${rows.size} 笔 · $from 至 $to\n收入 ¥$income · 支出 ¥$expense\n确认后会覆盖当前账本，并保留一份回滚快照。"
        }
        previewSummary = summary
        preview = payload
        return "备份已校验，请核对后确认"
    }

    suspend fun applyRestore(remote: BillBackupJson.Payload? = null): String {
        val (message, timestamp) = withContext(Dispatchers.IO) {
            restoreLock.withLock {
                val snapshot = rollbackFile()
                val rollback = remote == null
                val payload = remote ?: try {
                    BillBackupJson.parse(snapshot.readText(), allowEmpty = true)
                } catch (e: Exception) {
                    throw InvalidBackup(e)
                }
                val db = AppDatabase.getInstance(ctx)
                val dao = db.transactionDao()
                val staged = if (rollback) null else java.io.File(ctx.filesDir, "restore_rollback.tmp")
                try {
                    db.withTransaction {
                        // 同一事务内读取原账本，避免在快照和覆盖之间漏掉并发写入。
                        if (staged != null) {
                            val original = BillBackupJson.export(dao.getAllList())
                            java.io.FileOutputStream(staged).use {
                                it.write(original.toByteArray())
                                it.fd.sync()
                            }
                        }
                        dao.clear()
                        dao.insertAll(payload.transactions)
                        // 同目录原子替换。写入或重命名失败时，Room 会撤销本次覆盖。
                        if (staged != null) android.system.Os.rename(staged.path, snapshot.path)
                    }
                } finally {
                    staged?.delete()
                }
                val result = when {
                    !rollback -> "已恢复 ${payload.transactions.size} 条"
                    snapshot.delete() -> "已回滚到恢复前，共 ${payload.transactions.size} 条"
                    else -> "已回滚，未能删除本地快照"
                }
                result to snapshot.lastModified()
            }
        }
        rollbackTime = timestamp
        return message
    }

    val local = remember { LocalBackupWorker.settings(ctx) }
    var folder by remember { mutableStateOf(local.getString("tree", null)) }
    var daily by remember { mutableStateOf(local.getBoolean("daily", false)) }
    var localLast by remember { mutableStateOf(local.getLong("last", 0L)) }
    var localFailed by remember { mutableStateOf(local.getBoolean("failed", false)) }
    DisposableEffect(local) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, _ ->
            localLast = p.getLong("last", 0L)
            localFailed = p.getBoolean("failed", false)
        }
        local.registerOnSharedPreferenceChangeListener(listener)
        onDispose { local.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val chooseFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val access = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try {
                ctx.contentResolver.takePersistableUriPermission(uri, access)
                val old = folder
                if (old != uri.toString()) {
                    folder = uri.toString()
                    local.edit().putString("tree", folder).remove("digest").remove("last").remove("failed").apply()
                    if (old != null) runCatching { ctx.contentResolver.releasePersistableUriPermission(Uri.parse(old), access) }
                }
                status = "已选择备份目录"
            } catch (_: SecurityException) { status = "无法保存读写权限，请重新选择文件夹" }
        }
    }
    val openLocal = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            runCatching {
                val json = withContext(Dispatchers.IO) {
                    val limit = 32 * 1024 * 1024
                    val bytes = requireNotNull(ctx.contentResolver.openInputStream(uri)).use { it.readNBytes(limit + 1) }
                    require(bytes.size <= limit) { "备份超过 32 MB" }
                    bytes.toString(Charsets.UTF_8)
                }
                previewBackup(json)
            }.onSuccess { status = it }.onFailure { fail(it) }
            busy = false
        }
    }

    fun doRollback() = scope.launch {
        busy = true; status = "正在回滚…"
        runCatching { applyRestore() }
            .onSuccess { status = it; showRollback = false }
            .onFailure { fail(it) }
        busy = false
    }

    fun doRestore(name: String) = scope.launch {
        if (!BillBackupJson.isEncrypted(name)) {
            // 明文：下载后先预览
            busy = true; status = "正在读取备份…"
            runCatching {
                val remote = webDavClient.download(dir, name).getOrThrow()
                previewBackup(remote)
            }.onSuccess { status = it; showRestore = false; selectedFile = null }
                .onFailure { fail(it) }
            busy = false
        } else {
            // 加密：先下载到本地，再弹密码框单独输入该文件的密码
            busy = true; status = "正在下载…"
            runCatching {
                val remote = webDavClient.download(dir, name).getOrThrow()
                val f = pendingFile()
                withContext(Dispatchers.IO) { f.writeText(remote) }
                pendingEncName = name
                editDecryptPass = ""
                decryptError = null
                showRestore = false
                showDecrypt = true
                status = "已下载，请输入该备份的解密密码"
            }.onFailure { fail(it) }
            busy = false
        }
    }

    /** 解密成功后先展示预览，用户确认后才覆盖账本。 */
    fun confirmDecrypt() = scope.launch {
        busy = true; status = "正在解密并恢复…"; decryptError = null
        runCatching {
            val f = pendingFile()
            val remote = withContext(Dispatchers.IO) { f.readText() }
            val json = withContext(Dispatchers.IO) { BackupCrypto.decrypt(remote, editDecryptPass) }
            val msg = previewBackup(json)
            editDecryptPass = ""
            withContext(Dispatchers.IO) { f.delete() }
            msg
        }.onSuccess {
            status = it; showDecrypt = false; showRestore = false
            selectedFile = null; pendingEncName = null
        }.onFailure {
            decryptError = if (it is InvalidBackup) it.message else "密码错误或文件已损坏，请重试"
        }
        busy = false
    }

    /** 解密弹窗「取消」：删除已下载的本地文件，不写库 */
    fun cancelDecrypt() {
        runCatching { pendingFile().delete() }
        pendingEncName = null
        editDecryptPass = ""
        decryptError = null
        showDecrypt = false
        status = "已取消恢复"
    }

    Scaffold(
        topBar = {
            CollapseTopBar(
                title = "备份与恢复",
                scrollBehavior = scrollBehavior,
                listState = listState,
                backdrop = backdrop.takeIf { blurOn },
                back = onBack,
            )
        },
    ) { innerPadding ->
        PageContent(backdrop, Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth().pageScroll(scrollBehavior),
                    overscrollEffect = null,
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = innerPadding.calculateTopPadding() + 16.dp,
                        bottom = 12.dp,
                    ),
                ) {
                    item {
                        val backupIsForCurrentServer = backupHistory.lastSuccessMatches(url, destination)
                        WebDavStatusCard(
                            connection = conn,
                            serverUrl = url,
                            connectionError = connError,
                            lastBackupAt = if (backupIsForCurrentServer) backupHistory.lastSuccessAt else 0L,
                            automaticFailure = backupHistory.automaticFailure?.takeIf {
                                configured && autoBackup && it.destination == destination
                            },
                            onClick = { if (configured && conn != ConnState.CHECKING) connectionRefresh++ },
                        )
                        Spacer(Modifier.height(12.dp))
                    }

                    // ---- 设置列表 ----
                    item {
                        Card(Modifier.padding(bottom = 12.dp)) {
                            GlassDropdownPreference(
                                title = "备份服务",
                                summary = "切换后需重新开启自动备份",
                                items = listOf("WebDAV", "夸克网盘"),
                                selectedIndex = if (quark) 1 else 0,
                                enabled = !busy,
                                backdrop = backdrop,
                                onSelectedIndexChange = { switch(it == 1) },
                            )
                            SwitchPreference(
                                title = "自动备份",
                                summary = if (configured) "由系统在联网时调度" else "请先配置备份服务",
                                enabled = !busy && (autoBackup || (configured && !prefs.locked())),
                                checked = autoBackup,
                                onCheckedChange = {
                                    autoBackup = it
                                    prefs.edit().putBoolean(KEY_AUTO, it).apply()
                                    WebDavBackupWorker.schedule(ctx, it, periodDays)
                                },
                            )
                            BasicComponent(
                                title = if (quark) "夸克网盘配置" else "配置服务端",
                                summary = if (prefs.locked()) SecurePrefs.KEY_ERROR else if (!configured) "未配置" else if (quark) "/$dir" else hostOf(url),
                                onClick = { if (!busy) openConfig() },
                            )
                            if (quark && prefs.contains(KEY_PASS)) BasicComponent(
                                title = "清除夸克登录",
                                summary = "停止自动备份，保留网盘文件",
                                onClick = {
                                    if (!busy) {
                                        WebDavBackupWorker.schedule(ctx, false, 1)
                                        prefs.edit().remove(KEY_PASS).remove(KEY_USER).remove(KEY_URL)
                                            .remove("backup_digest").remove("quark_receipt").putBoolean(KEY_AUTO, false).apply()
                                        password = ""
                                        editPass = ""
                                        user = ""
                                        url = ""
                                        autoBackup = false
                                        status = null
                                    }
                                },
                            )
                            if (autoBackup) SwitchPreference(
                                title = "仅在非计费网络备份",
                                checked = unmetered,
                                onCheckedChange = {
                                    unmetered = it
                                    prefs.edit().putBoolean("unmetered", it).apply()
                                    WebDavBackupWorker.schedule(ctx, true, periodDays)
                                },
                            )
                            if (autoBackup) SwitchPreference(
                                title = "仅账单变化时自动备份",
                                checked = changedOnly,
                                onCheckedChange = {
                                    changedOnly = it
                                    prefs.edit().putBoolean("only_changed", it).apply()
                                },
                            )
                            GlassDropdownPreference(
                                title = "自动备份周期",
                                summary = "选择备份间隔",
                                items = periodLabels,
                                selectedIndex = periodIdx,
                                backdrop = backdrop,
                                onSelectedIndexChange = { i ->
                                    val days = periodKeys[i]
                                    periodDays = days
                                    prefs.edit().putInt(KEY_PERIOD_DAYS, days).apply()
                                    if (autoBackup) WebDavBackupWorker.schedule(ctx, true, days)
                                },
                            )
                            BasicComponent(
                                title = "从云端还原",
                                summary = "读取远端备份列表后选择要恢复的文件",
                                onClick = { if (!busy) loadList() },
                            )
                            if (rollbackTime > 0L) {
                                BasicComponent(
                                    title = "回滚到恢复前",
                                    summary = "快照时间 " + java.text.SimpleDateFormat(
                                        "yyyy-MM-dd HH:mm:ss", java.util.Locale.US
                                    ).format(java.util.Date(rollbackTime)) + " · 覆盖当前账本",
                                    onClick = { if (!busy) showRollback = true },
                                )
                            }
                            BasicComponent(
                                title = "加密设置",
                                summary = if (encryptPass.isNotBlank()) "已开启 · 仅新备份加密（.json.enc）" else "未开启 · 新备份为明文",
                                onClick = { if (!busy) openEncrypt() },
                            )
                        }
                    }

                    item {
                        Card(Modifier.padding(bottom = 12.dp)) {
                            BasicComponent(
                                title = "本地备份文件夹",
                                summary = folder?.let { DocumentsContract.getTreeDocumentId(Uri.parse(it)) }
                                    ?: "选择目录 · 文件为明文 JSON，请妥善保管",
                                onClick = { if (!busy) chooseFolder.launch(folder?.let(Uri::parse)) },
                            )
                            SwitchPreference(
                                title = "本地自动备份",
                                summary = "每天检查，账单有变化时新增明文 JSON，不自动删除旧文件",
                                checked = daily, enabled = !busy && (daily || folder != null),
                                onCheckedChange = { daily = it; LocalBackupWorker.schedule(ctx, it) },
                            )
                            BasicComponent(
                                title = "立即备份到文件夹",
                                summary = when {
                                    localFailed -> "自动备份失败，请检查目录权限和存储空间"
                                    localLast > 0L -> "上次备份 " + java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date(localLast))
                                    else -> "仅包含已保存账单，未加密"
                                },
                                onClick = {
                                    if (!busy && folder == null) chooseFolder.launch(null)
                                    else if (!busy) scope.launch {
                                        busy = true
                                        status = try { LocalBackupWorker.write(ctx, false) }
                                            catch (_: Exception) { "本地备份失败，请检查目录权限、文件大小和可用空间" }
                                        Toast.makeText(ctx, status, Toast.LENGTH_LONG).show()
                                        busy = false
                                    }
                                },
                            )
                            BasicComponent(title = "从本地文件还原", summary = "选择拾账 JSON 备份，预览后确认",
                                onClick = { if (!busy) openLocal.launch(arrayOf("*/*")) })
                        }
                    }
                    status?.let { msg ->
                        item {
                            Text(
                                text = msg,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                            )
                        }
                    }

                    item {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "远端保留最近 $MAX_KEEP 份，自动清理只删本应用命名的文件。恢复会覆盖当前账单，覆盖前会自动在本地留一份回滚副本。",
                            color = MiuixTheme.colorScheme.onSurfaceVariantActions,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }

                // ---- 底部大按钮：占满整行，与 MiMo 的「沿用已有登录账户」同一形态 ----
                TextButton(
                    text = if (busy) "处理中…" else "立即备份到云端",
                    onClick = { if (!busy) doBackup() },
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = innerPadding.calculateBottomPadding() + 16.dp),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }

    GlassDialog(
        show = showConfig,
        backdrop = backdrop,
        title = if (quark) "夸克网盘" else "WebDAV 服务器",
        onDismissRequest = { editPass = ""; showConfig = false },
    ) {
        Column {
            Column(
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val fieldColors = TextFieldDefaults.textFieldColors(backgroundColor = fieldBackground())
                val hintStyle = MiuixTheme.textStyles.footnote2
                val hintColor = MiuixTheme.colorScheme.onSurfaceVariantSummary

                if (quark) {
                    Text("粘贴夸克网页版 Cookie，仅在本机加密保存。登录过期后请重新填写。", style = hintStyle, color = hintColor)
                    TextField(
                        value = editPass,
                        onValueChange = { editPass = it; configError = null },
                        label = if (configured) "新 Cookie" else "Cookie",
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors,
                    )
                    TextField(
                        value = editDir,
                        onValueChange = { editDir = it; configError = null },
                        label = "根目录下的文件夹",
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors,
                    )
                    Text("使用夸克网页接口。保存后会测试连接，自动备份需手动开启。", style = hintStyle, color = hintColor)
                } else {
                TextField(
                    value = editUrl,
                    onValueChange = { editUrl = it; configError = null },
                    label = "服务器地址",
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors,
                )
                TextField(
                    value = editUser,
                    onValueChange = { editUser = it },
                    label = "用户名",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors,
                )
                TextField(
                    value = editPass,
                    onValueChange = { editPass = it },
                    label = "密码",
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors,
                )
                Text("连接信息使用 Android Keystore 在本机加密保存。", style = hintStyle, color = hintColor)
                ExpandablePreferenceCard(
                    title = "备份选项",
                    summary = webDavUploadLabels[editUploadMode.ordinal],
                    expanded = backupOptionsExpanded,
                    onExpandedChange = {
                        focusManager.clearFocus()
                        backupOptionsExpanded = it
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TextField(
                            value = editDir,
                            onValueChange = { editDir = it; configError = null },
                            label = "远端目录",
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = TextFieldDefaults.textFieldColors(),
                        )
                        Text("填 / 使用服务器地址所在目录。", style = hintStyle, color = hintColor)
                        Text("上传方式", style = MiuixTheme.textStyles.footnote1)
                        GlassSegmentedTabRow(
                            tabs = webDavUploadLabels,
                            selectedIndex = editUploadMode.ordinal,
                            onSelect = { index ->
                                editUploadMode = WebDavUploadMode.entries[index]
                                configError = null
                            },
                            backdrop = backdrop,
                            modifier = Modifier.fillMaxWidth(),
                            surfaceAlpha = 0f,
                            shadow = null,
                        )
                        if (editUploadMode == WebDavUploadMode.OPENLIST_STREAM) {
                            Text("地址须包含 /dav/。上传时关闭尝试秒传。", style = hintStyle, color = hintColor)
                        }
                        if (editUrl.trim().startsWith("https://", ignoreCase = true)) {
                            SwitchPreference(
                                title = "信任自签证书",
                                checked = editTrust,
                                onCheckedChange = { editTrust = it },
                                insideMargin = PaddingValues(vertical = 8.dp),
                            )
                        }
                    }
                }
                }
                configError?.let { message ->
                    Text(message, style = hintStyle, color = MiuixTheme.colorScheme.error)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(
                    text = "取消",
                    onClick = { editPass = ""; showConfig = false },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColors(color = fieldBackground()),
                )
                TextButton(
                    text = "保存",
                    onClick = { saveConfig() },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }

    // 加密设置弹窗：套用配置服务端同一形态
    GlassDialog(
        show = showEncrypt,
        backdrop = backdrop,
        title = "备份加密",
        summary = "此密码只用于之后新备份上传时的加密，不影响已有备份。恢复加密备份时会在选择文件后单独输入密码。留空则新备份为明文。",
        onDismissRequest = { showEncrypt = false },
        content = {
            TextField(
                value = editEncryptPass,
                onValueChange = { editEncryptPass = it },
                label = "加密密码",
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                colors = TextFieldDefaults.textFieldColors(backgroundColor = fieldBackground()),
            )
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(
                    text = "取消",
                    onClick = { showEncrypt = false },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColors(color = fieldBackground()),
                )
                Spacer(Modifier.width(20.dp))
                TextButton(
                    text = "保存",
                    onClick = { saveEncrypt() },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
            Spacer(Modifier.height(4.dp))
        },
    )

    GlassDialog(
        show = preview != null, backdrop = backdrop, title = "备份预览",
        summary = previewSummary, onDismissRequest = { if (!busy) { preview = null; status = null } },
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(text = "取消", enabled = !busy, modifier = Modifier.weight(1f),
                onClick = { preview = null; status = null })
            TextButton(text = if (busy) "恢复中…" else "确认覆盖", enabled = !busy,
                modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary(),
                onClick = {
                    val selected = preview
                    if (!busy && selected != null) {
                        busy = true
                        scope.launch {
                            runCatching { applyRestore(selected) }.onSuccess { status = it; preview = null }
                                .onFailure { fail(it) }
                            busy = false
                        }
                    }
                })
        }
    }

    // 回滚确认弹窗：覆盖是破坏性操作，确认后用快照覆盖当前账本
    GlassDialog(
        show = showRollback,
        backdrop = backdrop,
        title = "回滚到恢复前",
        summary = "将用最近一次恢复前的账本快照覆盖当前数据，覆盖后当前数据不可找回。确认要继续吗？",
        onDismissRequest = { showRollback = false },
        content = {
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(
                    text = "取消",
                    onClick = { showRollback = false },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColors(color = fieldBackground()),
                )
                Spacer(Modifier.width(20.dp))
                TextButton(
                    text = "确认回滚",
                    onClick = { if (!busy) doRollback() },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
            Spacer(Modifier.height(4.dp))
        },
    )

    // 解密密码弹窗：恢复单个加密备份时用，形态与「配置服务端」同一套
    GlassDialog(
        show = showDecrypt,
        backdrop = backdrop,
        title = "解密备份",
        summary = if (pendingEncName != null) "备份：$pendingEncName\n输入该备份上传时所用的加密密码" else "输入该备份上传时所用的加密密码",
        onDismissRequest = { cancelDecrypt() },
        content = {
            TextField(
                value = editDecryptPass,
                onValueChange = { editDecryptPass = it; decryptError = null },
                label = "解密密码",
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                colors = TextFieldDefaults.textFieldColors(backgroundColor = fieldBackground()),
            )
            if (!decryptError.isNullOrBlank()) {
                Text(
                    text = decryptError!!,
                    color = Color(0xFFFF3B30),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(
                    text = "取消",
                    onClick = { cancelDecrypt() },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColors(color = fieldBackground()),
                )
                Spacer(Modifier.width(20.dp))
                TextButton(
                    text = "确定",
                    onClick = { if (!busy) confirmDecrypt() },
                    enabled = editDecryptPass.isNotBlank(),
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
            Spacer(Modifier.height(4.dp))
        },
    )

    // 云端备份列表：底部玻璃弹层，与「记一笔」同一形态
    GlassBottomSheet(
        show = showRestore,
        progressiveBlur = true,
        backdrop = backdrop,
        title = "云端备份（${files.size}）",
        startAction = { SheetClose { showRestore = false } },
        endAction = {
            SheetConfirm(enabled = selectedFile != null && !busy && !showDecrypt, label = "恢复") {
                selectedFile?.let { if (!busy && !showDecrypt) doRestore(it) }
            }
        },
        onDismissRequest = { showRestore = false },
    ) { padding ->
        Column(Modifier.fillMaxWidth().overScrollVertical()
            .verticalScroll(rememberScrollState(), overscrollEffect = null).padding(padding).padding(horizontal = 8.dp)) {
            if (busy) {
                Text(
                    text = "正在恢复…",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
            }
            files.forEach { f ->
                Card(
                    Modifier.padding(bottom = 8.dp),
                    colors = CardDefaults.defaultColors(color = fieldBackground()),
                ) {
                BasicComponent(
                    insideMargin = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    endActions = {
                        Checkbox(
                            state = if (selectedFile == f.name) ToggleableState.On else ToggleableState.Off,
                            onClick = { if (!busy && !showDecrypt) selectedFile = if (selectedFile == f.name) null else f.name },
                        )
                    },
                    onClick = { if (!busy && !showDecrypt) selectedFile = if (selectedFile == f.name) null else f.name },
                    content = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = f.name,
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onBackground,
                            )
                            if (BillBackupJson.isEncrypted(f.name)) {
                                Spacer(Modifier.width(6.dp))
                                Icon(
                                    AppIcons.Lock,
                                    "加密备份",
                                    modifier = Modifier.size(18.dp),
                                    tint = MiuixTheme.colorScheme.onBackground,
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = buildString {
                                append(kb(f.size))
                                if (f.lastModified > 0) {
                                    append(" · ")
                                    append(
                                        java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
                                            .format(java.util.Date(f.lastModified))
                                    )
                                }
                            },
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    },
                )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
        }
    }
}

@Composable
private fun WebDavStatusCard(
    connection: ConnState,
    serverUrl: String,
    connectionError: String?,
    lastBackupAt: Long,
    automaticFailure: WebDavAutoFailure?,
    onClick: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val textStyles = MiuixTheme.textStyles
    val (statusLabel, badgeBackground, badgeForeground) = when (connection) {
        ConnState.CONNECTED -> Triple("已连接", colors.primaryContainer, colors.onPrimaryContainer)
        ConnState.CHECKING -> Triple("检测中…", colors.surfaceContainerHigh, colors.onSurfaceContainerHigh)
        ConnState.FAILED -> Triple("连接失败", colors.errorContainer, colors.onErrorContainer)
        ConnState.UNCONFIGURED -> Triple("未配置", colors.surfaceContainerHigh, colors.onSurfaceContainerHigh)
    }
    val hasBackup = lastBackupAt > 0L && serverUrl.isNotBlank()
    val summary = when {
        hasBackup -> "备份已保存到 " + webDavDisplayAddress(serverUrl)
        connection == ConnState.UNCONFIGURED -> "配置云端服务后即可开始备份"
        else -> "首次备份后将在这里显示时间"
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
        insideMargin = PaddingValues(16.dp),
        colors = CardDefaults.defaultColors(color = colors.surfaceContainer),
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier.size(32.dp)
                            .background(colors.primaryContainer, RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = rememberSymbolPainter(MiuixIcons.Symbol.UploadCloud),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = colors.onPrimaryContainer,
                        )
                    }
                    Text("最近备份", style = textStyles.footnote1, color = colors.onSurfaceContainer)
                }
                Badge(containerColor = badgeBackground, contentColor = badgeForeground) {
                    Row(
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Badge(containerColor = badgeForeground)
                        Text(statusLabel)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = if (hasBackup) formatWebDavBackupTime(lastBackupAt) else "尚无备份",
                style = textStyles.title1,
                color = colors.onSurfaceContainer,
            )
            Spacer(Modifier.height(4.dp))
            Text(summary, style = textStyles.footnote1, color = colors.onSurfaceVariantSummary)
            if (connection == ConnState.FAILED && !connectionError.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(connectionError, style = textStyles.footnote1, color = colors.error)
            }
            if (automaticFailure != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "上次自动备份失败 · " + formatWebDavBackupTime(automaticFailure.at),
                    style = textStyles.footnote1,
                    color = colors.error,
                )
                Text(automaticFailure.message, style = textStyles.footnote2, color = colors.onSurfaceVariantSummary)
            }
        }
    }
}

private val WebDavBackupClock = DateTimeFormatter.ofPattern("HH:mm")
private val WebDavBackupDate = DateTimeFormatter.ofPattern("M月d日 HH:mm")
private val WebDavBackupFullDate = DateTimeFormatter.ofPattern("uuuu年M月d日 HH:mm")

private fun formatWebDavBackupTime(timestamp: Long): String {
    val backup = Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault())
    val today = LocalDate.now(backup.zone)
    return when {
        backup.toLocalDate() == today -> "今天 " + backup.format(WebDavBackupClock)
        backup.toLocalDate() == today.minusDays(1) -> "昨天 " + backup.format(WebDavBackupClock)
        backup.year == today.year -> backup.format(WebDavBackupDate)
        else -> backup.format(WebDavBackupFullDate)
    }
}

private fun webDavDisplayAddress(address: String): String {
    val uri = Uri.parse(address)
    val authority = uri.encodedAuthority ?: return address.substringBefore('?').substringBefore('#')
    return uri.buildUpon()
        .encodedAuthority(authority.substringAfterLast('@'))
        .clearQuery()
        .fragment(null)
        .build().toString()
}

private fun hostOf(url: String): String =
    runCatching { java.net.URI(url).host ?: url }.getOrDefault(url)

private fun kb(size: Long): String = when {
    size <= 0 -> "未知大小"
    size < 1024 -> "$size B"
    size < 1024 * 1024 -> "%.1f KB".format(size / 1024.0)
    else -> "%.1f MB".format(size / 1024.0 / 1024.0)
}
