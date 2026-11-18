package com.zhaoyi.maji.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.delay
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import com.zhaoyi.maji.backup.WebDavBackupWorker
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TextFieldDefaults
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Lock
import top.yukonga.miuix.kmp.icon.extended.*
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.zhaoyi.maji.Prefs
import com.zhaoyi.maji.data.AppDatabase
import com.zhaoyi.maji.data.BackupCrypto
import com.zhaoyi.maji.data.BillBackupJson
import com.zhaoyi.maji.data.WebDavClient

private const val KEY_URL = "webdav_url"
private const val KEY_USER = "webdav_user"
private const val KEY_DIR = "webdav_dir"
private const val KEY_TRUST = "webdav_trust_all"
private const val KEY_PASS = "webdav_password"
private const val KEY_ENCRYPT_PASS = "webdav_encrypt_password"
private enum class ConnState { UNCONFIGURED, CHECKING, CONNECTED, FAILED }

private const val KEY_LAST_SYNC = "webdav_last_sync"
private const val KEY_AUTO = "webdav_auto_enabled"
private const val KEY_PERIOD_DAYS = "webdav_period_days"

/** 远端保留的备份份数：数据只有几十 KB，留宽松些，避免坏副本把旧好副本顶掉 */
private const val MAX_KEEP = 30

/** 前台连通性探测间隔（毫秒） */
private const val PROBE_INTERVAL_MS = 3000L

/**
 * WebDAV 备份页。
 *
 * 版式：主页面只显示状态（是否已配置、上次同步时间）与动作，
 * 服务器地址/账号/密码收进弹窗，与 MiMo 登录那种一次性填写的形式保持一致。
 *
 * 密码用 Keystore 加密后落盘：不保存的话，下次打开页面或自动备份时没有凭证可用，
 * 等于每次都要重填，所以这里不做「记住密码」开关。
 */
@Composable
fun WebDavBackupPage(onBack: () -> Unit, enableBlur: Boolean = true) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { Prefs.get(ctx, Prefs.Category.GENERAL) }

    val blurSupported = isRuntimeShaderSupported()
    val blurOn = enableBlur && blurSupported
    val surface = MiuixTheme.colorScheme.surface
    val backdrop = rememberLayerBackdrop { drawRect(surface); drawContent() }
    val hazeState = rememberHazeState()
    val scrollBehavior = MiuixScrollBehavior()
    val listState = rememberLazyListState()

    var url by remember { mutableStateOf(prefs.getString(KEY_URL, "") ?: "") }
    var user by remember { mutableStateOf(prefs.getString(KEY_USER, "") ?: "") }
    var dir by remember { mutableStateOf(prefs.getString(KEY_DIR, "maji") ?: "maji") }
    var trustAll by remember { mutableStateOf(prefs.getBoolean(KEY_TRUST, false)) }
    var password by remember { mutableStateOf(prefs.getString(KEY_PASS, "") ?: "") }
    var encryptPass by remember { mutableStateOf(prefs.getString(KEY_ENCRYPT_PASS, "") ?: "") }
    var lastSync by remember { mutableStateOf(prefs.getLong(KEY_LAST_SYNC, 0L)) }
    var autoBackup by remember { mutableStateOf(prefs.getBoolean(KEY_AUTO, false)) }
    var periodDays by remember { mutableStateOf(prefs.getInt(KEY_PERIOD_DAYS, 1)) }

    var showConfig by remember { mutableStateOf(false) }
    var showRestore by remember { mutableStateOf(false) }
    var selectedFile by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var files by remember { mutableStateOf<List<WebDavClient.RemoteFile>>(emptyList()) }
    // 真实连通性：前台每 3 秒静默探测，服务状态变化即时反映，不依赖"是否填了地址"
    var conn by remember { mutableStateOf(ConnState.UNCONFIGURED) }
    var connError by remember { mutableStateOf<String?>(null) }

    // 弹窗内的临时编辑态：取消即丢弃，不污染已保存的配置
    var editUrl by remember { mutableStateOf("") }
    var editUser by remember { mutableStateOf("") }
    var editPass by remember { mutableStateOf("") }
    var editDir by remember { mutableStateOf("") }
    var editTrust by remember { mutableStateOf(false) }
    var showEncrypt by remember { mutableStateOf(false) }
    var editEncryptPass by remember { mutableStateOf("") }
    // 恢复单个加密备份时的独立密码流程（与「加密设置」里用于上传的密码完全解耦）
    var showDecrypt by remember { mutableStateOf(false) }
    var editDecryptPass by remember { mutableStateOf("") }
    var decryptError by remember { mutableStateOf<String?>(null) }
    var pendingEncName by remember { mutableStateOf<String?>(null) }
    // 恢复前的本地回滚副本（仅存在时显示回滚入口）
    var hasRollback by remember { mutableStateOf(false) }
    var showRollback by remember { mutableStateOf(false) }

    val configured = url.isNotBlank() && password.isNotBlank()
    val periodLabels = listOf("每天", "每 3 天", "每周", "每两周", "每月")
    val periodKeys = listOf(1, 3, 7, 14, 30)
    val periodIdx = periodKeys.indexOf(periodDays).coerceAtLeast(0)

    fun client(): WebDavClient = WebDavClient(url.trim(), user.trim(), password, trustAll)

    /** 探测一次连通性。silent=true 时不切「检测中」，供后台静默刷新用，避免绿点每轮闪烁 */
    fun probe(silent: Boolean = false) = scope.launch {
        if (!configured) {
            conn = ConnState.UNCONFIGURED
            connError = null
            return@launch
        }
        if (!silent) conn = ConnState.CHECKING
        client().test()
            .onSuccess {
                conn = ConnState.CONNECTED
                connError = null
            }
            .onFailure {
                conn = ConnState.FAILED
                connError = it.message ?: "未知错误"
            }
    }

    // 前台持续探测：resume 立即探一次，之后每 3 秒静默刷新；切后台暂停，省电省流量。
    // key 带上全部连接参数：配置一改，循环立刻用新地址/密码重探。
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumed by remember { mutableStateOf(true) }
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
    LaunchedEffect(resumed, url, user, password, dir, trustAll) {
        if (!resumed) return@LaunchedEffect
        var first = true
        while (true) {
            if (first) { probe().join(); first = false }
            else { probe(silent = true).join() }
            delay(PROBE_INTERVAL_MS)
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
        encryptPass = editEncryptPass
        prefs.edit().putString(KEY_ENCRYPT_PASS, encryptPass).apply()
        showEncrypt = false
        status = if (encryptPass.isNotBlank()) "已开启备份加密" else "已关闭备份加密（新备份为明文）"
    }

    fun openConfig() {
        editUrl = url
        editUser = user
        editPass = password
        editDir = dir
        editTrust = trustAll
        showConfig = true
    }

    fun saveConfig() {
        url = editUrl.trim()
        user = editUser.trim()
        dir = editDir.trim().ifBlank { "maji" }
        trustAll = editTrust
        password = editPass
        prefs.edit()
            .putString(KEY_URL, url)
            .putString(KEY_USER, user)
            .putString(KEY_DIR, dir)
            .putBoolean(KEY_TRUST, trustAll)
            .putString(KEY_PASS, password)
            .apply()
        showConfig = false
        status = null
        // 配置变化后重新按最新参数排期
        WebDavBackupWorker.schedule(ctx, autoBackup, periodDays)
        probe()
    }

    fun fail(e: Throwable) {
        status = e.message ?: "操作失败"
        Toast.makeText(ctx, status, Toast.LENGTH_LONG).show()
    }

    fun rollbackFile(): java.io.File = java.io.File(ctx.filesDir, "restore_rollback.json")

    // 进入页面（及每次 resume）检测回滚副本是否存在
    LaunchedEffect(resumed) {
        if (resumed) hasRollback = rollbackFile().exists()
    }

    fun doBackup() = scope.launch {
        if (!configured) { fail(IllegalStateException("请先在「服务器」里填写地址与密码")); return@launch }
        busy = true; status = "正在备份…"
        runCatching {
            val dao = AppDatabase.getInstance(ctx).transactionDao()
            val txns = dao.getAllList()
            val json = BillBackupJson.export(txns, collectPrefs(ctx))
            val enc = encryptPass.isNotBlank()
            // PBKDF2 派生较重，放 IO 线程
            val out = withContext(Dispatchers.IO) {
                if (enc) BackupCrypto.encrypt(json, encryptPass) else json
            }
            val name = BillBackupJson.fileName(System.currentTimeMillis(), enc)
            val c = client()
            c.ensureDir(dir).getOrThrow()
            c.upload(dir, name, out).getOrThrow()
            // 清理只针对自己命名的旧文件，失败不影响备份结果
            runCatching {
                c.list(dir).getOrNull()
                    ?.filter { BillBackupJson.isOwnBackup(it.name) }
                    ?.sortedByDescending { it.name }
                    ?.drop(MAX_KEEP)
                    ?.forEach { c.delete(dir, it.name) }
            }
            val now = System.currentTimeMillis()
            lastSync = now
            prefs.edit().putLong(KEY_LAST_SYNC, now).apply()
            "已备份 $name（${txns.size} 条）"
        }.onSuccess { status = it }
            .onFailure { fail(it) }
        busy = false
    }

    fun loadList() = scope.launch {
        if (!configured) { fail(IllegalStateException("请先在「服务器」里填写地址与密码")); return@launch }
        busy = true; status = "正在读取云端…"
        client().list(dir)
            .onSuccess {
                files = it.filter { f -> BillBackupJson.isOwnBackup(f.name) }
                status = if (files.isEmpty()) "云端还没有备份" else "共 ${files.size} 份备份"
                if (files.isNotEmpty()) { selectedFile = null; showRestore = true }
            }
            .onFailure { fail(it) }
        busy = false
    }

    /** 下载到本地临时文件：加密备份点对勾先落盘，弹密码框；取消则删除，成功则清理 */
    fun pendingFile(): java.io.File = java.io.File(ctx.cacheDir, "pending_restore.enc")

    /** 真正把 JSON 写库（明文与解密后共用）：覆盖前留回滚副本 */
    suspend fun applyRestore(json: String): String = withContext(Dispatchers.IO) {
        val payload = BillBackupJson.parse(json)
        val dao = AppDatabase.getInstance(ctx).transactionDao()
        val current = dao.getAllList()
        ctx.openFileOutput("restore_rollback.json", android.content.Context.MODE_PRIVATE).use {
            it.write(BillBackupJson.export(current, collectPrefs(ctx)).toByteArray())
        }
        dao.clear()
        dao.insertAll(payload.transactions)
        "已恢复 ${payload.transactions.size} 条"
    }

    /** 回滚：用恢复前的快照覆盖当前账本，成功后删除快照 */
    fun doRollback() = scope.launch {
        busy = true; status = "正在回滚…"
        runCatching {
            val f = rollbackFile()
            val json = withContext(Dispatchers.IO) { f.readText() }
            val msg = applyRestore(json)
            withContext(Dispatchers.IO) { f.delete() }
            hasRollback = false
            showRollback = false
            msg
        }.onSuccess { status = it }.onFailure { fail(it) }
        busy = false
    }

    fun doRestore(name: String) = scope.launch {
        if (!BillBackupJson.isEncrypted(name)) {
            // 明文：直接下载并恢复
            busy = true; status = "正在恢复…"
            runCatching {
                val remote = client().download(dir, name).getOrThrow()
                applyRestore(remote)
            }.onSuccess { status = it; showRestore = false; selectedFile = null }
                .onFailure { fail(it) }
            busy = false
        } else {
            // 加密：先下载到本地，再弹密码框单独输入该文件的密码
            busy = true; status = "正在下载…"
            runCatching {
                val remote = client().download(dir, name).getOrThrow()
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

    /** 解密弹窗「确定」：用输入密码解密本地文件，成功写库并清理，失败提示可重试 */
    fun confirmDecrypt() = scope.launch {
        busy = true; status = "正在解密并恢复…"; decryptError = null
        runCatching {
            val f = pendingFile()
            val remote = withContext(Dispatchers.IO) { f.readText() }
            val json = withContext(Dispatchers.IO) { BackupCrypto.decrypt(remote, editDecryptPass) }
            val msg = applyRestore(json)
            withContext(Dispatchers.IO) { f.delete() }
            msg
        }.onSuccess {
            status = it; showDecrypt = false; showRestore = false
            selectedFile = null; pendingEncName = null
        }.onFailure {
            decryptError = "密码错误或文件已损坏，请重试"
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
            BlurTopBar(backdrop, blurOn, blurOn, hazeState) {
                CollapseTopBar(
                    title = "WebDAV 备份",
                    scrollBehavior = scrollBehavior,
                    barColor = if (blurOn) Color.Transparent else MiuixTheme.colorScheme.surface,
                    navigationIcon = {
                        GlassTopIconButton(
                            onClick = onBack,
                            backdrop = backdrop,
                            scrolled = scrollBehavior.state.collapsedFraction > 0.01f,
                        ) { Icon(MiuixIcons.ChevronBackward, "返回") }
                    },
                )
            }
        },
    ) { innerPadding ->
        BlurContentBox(backdrop, blurOn, hazeState, Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .nestedScroll(scrollBehavior.nestedScrollConnection),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = innerPadding.calculateTopPadding() + 16.dp,
                        bottom = 12.dp,
                    ),
                ) {
                    // ---- 状态卡：与主页 SummaryCard 同款 ----
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            cornerRadius = 16.dp,
                            insideMargin = PaddingValues(vertical = 20.dp, horizontal = 16.dp),
                            colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
                            pressFeedbackType = PressFeedbackType.Tilt,
                            onClick = { probe() },
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    // 绿=连通，黄=检测中，红=未配置/连接失败
                                    Box(
                                        Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(
                                                when (conn) {
                                                    ConnState.CONNECTED -> Color(0xFF34C759)
                                                    ConnState.CHECKING -> Color(0xFFFF9F0A)
                                                    else -> Color(0xFFFF3B30)
                                                }
                                            ),
                                    )
                                    Text(
                                        text = when (conn) {
                                            ConnState.CONNECTED -> "已连接"
                                            ConnState.CHECKING -> "检测中…"
                                            ConnState.FAILED -> "连接失败"
                                            ConnState.UNCONFIGURED -> "未连接"
                                        },
                                        style = MiuixTheme.textStyles.title3,
                                        color = MiuixTheme.colorScheme.onBackground,
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = if (conn == ConnState.UNCONFIGURED) "还没有配置服务器" else hostOf(url),
                                    style = MiuixTheme.textStyles.footnote1,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                                if (conn == ConnState.FAILED && !connError.isNullOrBlank()) {
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = connError!!,
                                        style = MiuixTheme.textStyles.footnote1,
                                        color = Color(0xFFFF3B30),
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = if (lastSync > 0) {
                                        "上次备份于 " + java.text.SimpleDateFormat(
                                            "yyyy-MM-dd HH:mm:ss", java.util.Locale.US
                                        ).format(java.util.Date(lastSync))
                                    } else {
                                        "尚未备份过"
                                    },
                                    style = MiuixTheme.textStyles.footnote1,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantActions,
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }

                    // ---- 设置列表 ----
                    item {
                        Card(Modifier.padding(bottom = 12.dp)) {
                            SwitchPreference(
                                title = "自动备份",
                                summary = "仅在联网时执行；关闭后不再排期",
                                checked = autoBackup,
                                onCheckedChange = {
                                    autoBackup = it
                                    prefs.edit().putBoolean(KEY_AUTO, it).apply()
                                    WebDavBackupWorker.schedule(ctx, it, periodDays)
                                },
                            )
                            BasicComponent(
                                title = "配置服务端",
                                summary = if (configured) hostOf(url) else "未配置",
                                onClick = { openConfig() },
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
                            if (hasRollback) {
                                val rbFile = rollbackFile()
                                BasicComponent(
                                    title = "回滚到恢复前",
                                    summary = "快照时间 " + java.text.SimpleDateFormat(
                                        "yyyy-MM-dd HH:mm:ss", java.util.Locale.US
                                    ).format(java.util.Date(rbFile.lastModified())) + " · 覆盖当前账本",
                                    onClick = { if (!busy) showRollback = true },
                                )
                            }
                            BasicComponent(
                                title = "加密设置",
                                summary = if (encryptPass.isNotBlank()) "已开启 · 仅新备份加密（.json.enc）" else "未开启 · 新备份为明文",
                                onClick = { openEncrypt() },
                            )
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
                    text = if (busy) "处理中…" else "立即备份",
                    onClick = { if (!busy) doBackup() },
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = innerPadding.calculateBottomPadding() + 16.dp),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }

    // 服务器配置弹窗：与 MiMo 登录保持同一形态（必须在 Scaffold content 内）
    GlassDialog(
        show = showConfig,
        backdrop = backdrop,
        title = "WebDAV 服务器",
        summary = "密码以明文存在本地，与地址、用户名一起保存",
        onDismissRequest = { showConfig = false },
        content = {
            TextField(
                value = editUrl,
                onValueChange = { editUrl = it },
                label = "服务器地址",
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                colors = TextFieldDefaults.textFieldColors(backgroundColor = fieldBackground()),
            )
            TextField(
                value = editUser,
                onValueChange = { editUser = it },
                label = "用户名",
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                colors = TextFieldDefaults.textFieldColors(backgroundColor = fieldBackground()),
            )
            TextField(
                value = editPass,
                onValueChange = { editPass = it },
                label = "密码",
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                colors = TextFieldDefaults.textFieldColors(backgroundColor = fieldBackground()),
            )
            TextField(
                value = editDir,
                onValueChange = { editDir = it },
                label = "远端目录",
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                colors = TextFieldDefaults.textFieldColors(backgroundColor = fieldBackground()),
            )
            SwitchPreference(
                title = "信任自签证书",
                summary = "群晖 / 绿联等 NAS 的 HTTPS 证书通常不受系统信任",
                checked = editTrust,
                onCheckedChange = { editTrust = it },
            )
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(
                    text = "取消",
                    onClick = { showConfig = false },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColors(color = fieldBackground()),
                )
                Spacer(Modifier.width(20.dp))
                TextButton(
                    text = "保存",
                    onClick = { saveConfig() },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
            Spacer(Modifier.height(4.dp))
        },
    )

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
        backdrop = backdrop,
        title = "云端备份（${files.size}）",
        startAction = {
            IconButton(onClick = { showRestore = false }, modifier = Modifier.size(40.dp)) {
                Icon(MiuixIcons.Light.Close, "关闭", tint = MiuixTheme.colorScheme.onBackground)
            }
        },
        endAction = {
            val canRestore = selectedFile != null && !busy && !showDecrypt
            IconButton(
                onClick = { selectedFile?.let { if (!busy && !showDecrypt) doRestore(it) } },
                modifier = Modifier.size(40.dp),
                enabled = canRestore,
            ) {
                Icon(
                    MiuixIcons.Light.Ok,
                    "恢复",
                    tint = MiuixTheme.colorScheme.onBackground.copy(alpha = if (canRestore) 1f else 0.3f),
                )
            }
        },
        onDismissRequest = { showRestore = false },
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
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
                                    MiuixIcons.Lock,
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

private fun hostOf(url: String): String =
    runCatching { java.net.URI(url).host ?: url }.getOrDefault(url)

private fun kb(size: Long): String = when {
    size <= 0 -> "未知大小"
    size < 1024 -> "$size B"
    size < 1024 * 1024 -> "%.1f KB".format(size / 1024.0)
    else -> "%.1f MB".format(size / 1024.0 / 1024.0)
}

/** 只备份「表现层 + 识别后端」，不碰任何密钥类配置 */
private fun collectPrefs(ctx: android.content.Context): Map<String, String> {
    val general = Prefs.get(ctx, Prefs.Category.GENERAL)
    val keys = listOf("blur_style", "island_mode", "accent_color", "recognition_backend", "api_url", "model")
    return keys.mapNotNull { k -> general.getString(k, null)?.let { k to it } }.toMap()
}
