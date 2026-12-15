package com.zhaoyi.shizhang.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.overscroll
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import com.zhaoyi.shizhang.MainActivity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import android.widget.Toast
import com.zhaoyi.shizhang.Prefs
import com.zhaoyi.shizhang.bill.BillPlatform
import com.zhaoyi.shizhang.data.BillBackupJson
import com.zhaoyi.shizhang.island.MiclawAccountLoginClient
import com.zhaoyi.shizhang.island.XiaomiVerification
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TextFieldDefaults
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import dev.chrisbanes.haze.rememberHazeState
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun SettingsPage(
    onAboutClick: () -> Unit = {},
    onPermissionCheckClick: () -> Unit = {},
    onWebDavBackupClick: () -> Unit = {},
    onThemeChange: (String) -> Unit = {},
    refreshKey: Int = 0,
    onBack: () -> Unit = {},
    /** 作为底栏一级页面时不显示返回键；从二级路由进入时才显示 */
    showBack: Boolean = true,
    /** 底栏高度避让：作为底栏一级页面时必须传，否则最后几项会被悬浮栏压住 */
    bottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
    islandMode: String = "xiaomi",
    onIslandModeChange: (String) -> Unit = {},
) {
    val ctx = LocalContext.current
    val vm = viewModel<MainViewModel>()
    var themeMode by remember { mutableStateOf(Prefs.get(ctx, Prefs.Category.GENERAL).getString("theme_mode", "system") ?: "system") }
    val themeItems = listOf("跟随系统", "浅色", "深色")
    val themeKeys = listOf("system", "light", "dark")
    val themeIdx = themeKeys.indexOf(themeMode).coerceAtLeast(0)
    // 账单导入多选项弹窗状态（必须在 launcher 之前声明，lambda 才能捕获）

    // 导出：SAF 选保存位置
    val csvExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri -> if (uri != null) vm.exportCsv(ctx, uri) }

    // 账单导入：二选一（支付宝 CSV / 微信 XLSX），复用 GetContent 选文件
    var pendingPlatform by remember { mutableStateOf<BillPlatform?>(null) }
    val billLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        val plat = pendingPlatform
        if (uri != null && plat != null) vm.importBill(ctx, uri, plat)
        pendingPlatform = null
    }

    val scope = rememberCoroutineScope()

    val exportMessage by vm.exportMessage.collectAsState()
    LaunchedEffect(exportMessage) {
        exportMessage?.let { message ->
            Toast.makeText(ctx, message, Toast.LENGTH_LONG).show()
            vm.clearExportMessage()
        }
    }

    // 账单导入结果提示
    val importResult by vm.importResult.collectAsState()
    LaunchedEffect(importResult) {
        importResult?.let {
            val msg = it.error ?: "已导入 ${it.inserted} 条，跳过 ${it.skipped} 条"
            Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
            vm.clearImportResult()
        }
    }

    // 快捷键 / API 配置状态
    val recPrefs = com.zhaoyi.shizhang.SecurePrefs.open(ctx, "recognition")
    var showApiConfig by remember { mutableStateOf(false) }
    var apiKey by remember { mutableStateOf("") }
    var apiUrl by remember { mutableStateOf("") }
    var modelName by remember { mutableStateOf(recPrefs.getString("model", "") ?: "") }

    // MiMo 登录状态
    var showMimoLogin by remember { mutableStateOf(false) }
    var mimoAccount by remember { mutableStateOf("") }
    var mimoPassword by remember { mutableStateOf("") }
    var mimoCaptcha by remember { mutableStateOf("") }
    var mimoCaptchaBytes by remember { mutableStateOf<ByteArray?>(null) }
    var mimoMethod by remember { mutableStateOf<XiaomiVerification?>(null) }
    var mimoTwoFactorCode by remember { mutableStateOf("") }
    var mimoLoading by remember { mutableStateOf(false) }
    var mimoLoggedIn by remember { mutableStateOf(false) }
    var hasMimoSession by remember { mutableStateOf(false) }
    var hasOpenAi by remember { mutableStateOf(false) }
    LaunchedEffect(refreshKey, showMimoLogin, showApiConfig) {
        val configured = withContext(Dispatchers.IO) {
            (com.zhaoyi.shizhang.island.MiclawSessionStore.load(ctx) != null) to
                !recPrefs.getString("api_key", "").isNullOrBlank()
        }
        hasMimoSession = configured.first
        hasOpenAi = configured.second
    }
    val mimoClient = remember { com.zhaoyi.shizhang.island.MiclawAccountLoginClient() }
    val listState = rememberLazyListState()
    val scrollBehavior = MiuixScrollBehavior()
    // 页面级 backdrop：顶栏作为兄弟节点消费它，内容区用 layerBackdrop 捕获。
    val surfaceColor = MiuixTheme.colorScheme.surface
    val backdrop = if (isRuntimeShaderSupported()) {
        rememberLayerBackdrop(backgroundColor = surfaceColor)
    } else null
    val blurActive = backdrop != null
    val hazeState = rememberHazeState()
    val useProgressive = blurActive
    val barColor = if (blurActive) Color.Transparent else MiuixTheme.colorScheme.surface

    Scaffold(
        topBar = {
            BlurTopBar(backdrop, blurActive, useProgressive, hazeState) {
                CollapseTopBar(
                    title = "设置",
                    scrollBehavior = scrollBehavior,
                    barColor = barColor,
                    navigationIcon = {
                        if (showBack) {
                            GlassTopIconButton(
                                onClick = onBack,
                                backdrop = backdrop,
                                scrolled = listState.canScrollBackward,
                            ) {
                                Icon(AppIcons.ChevronBackward, contentDescription = "返回")
                            }
                        }
                    },
                )
            }
        }
    ) { innerPadding ->
        BlurContentBox(backdrop, useProgressive, hazeState) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .overscroll(rememberOverscrollEffect()),
            contentPadding = PaddingValues(
                start = 12.dp,
                end = 12.dp,
                top = innerPadding.calculateTopPadding() + 12.dp,
                bottom = innerPadding.calculateBottomPadding() + bottomPadding + 16.dp
            )
        ) {
            // ---- 识别与模型 ----
            item(key = "model") {
                SmallTitle("识别与模型")
                Card(modifier = Modifier.padding(bottom = 12.dp)) {
                    val backendItems = listOf("小米 MiMo", "OpenAI 兼容")
                    val backendKeys = listOf("mimo", "openai")
                    val backendIdx = backendKeys.indexOf(
                        recPrefs.getString("recognition_backend", "mimo")
                    ).coerceAtLeast(0)
                    val backendSummary = when (recPrefs.getString("recognition_backend", "mimo")) {
                        "openai" -> if (hasOpenAi) "OpenAI 兼容 · 已配置" else "OpenAI 兼容"
                        else -> if (hasMimoSession) "小米 MiMo · 已登录" else "小米 MiMo"
                    }
                    GlassDropdownPreference(
                        title = "大模型配置",
                        summary = backendSummary,
                        backdrop = backdrop,
                        items = backendItems,
                        selectedIndex = backendIdx,
                        onSelectedIndexChange = { index ->
                            val key = backendKeys[index]
                            recPrefs.edit().putString("recognition_backend", key).apply()
                            if (key == "mimo") {
                                val existing = com.zhaoyi.shizhang.island.MiclawSessionStore.load(ctx)
                                // 一律弹登录框；已有登录态时框内会多一个"沿用已有登录账户"，
                                // 避免为了切回模型又走一遍账号密码 + 验证码（会累积风控评分）
                                mimoLoggedIn = existing != null
                                mimoAccount = existing?.userId ?: ""
                                mimoPassword = ""; mimoCaptcha = ""
                                mimoCaptchaBytes = null; mimoMethod = null; mimoTwoFactorCode = ""
                                showMimoLogin = true
                            } else {
                                // 打开时重新载入已有配置，确保自动填入
                                apiUrl = recPrefs.getString("api_url", "") ?: ""
                                modelName = recPrefs.getString("model", "") ?: ""
                                apiKey = recPrefs.getString("api_key", "") ?: ""
                                showApiConfig = true
                            }
                        },
                    )
                    ArrowPreference(
                        title = "权限检查",
                        summary = "后台运行 · 自启动 · 通知 · Shizuku · 无障碍",
                        onClick = onPermissionCheckClick
                    )
                }
            }

            // ---- 记账数据 ----
            item(key = "data") {
                SmallTitle("记账数据")
                Card(modifier = Modifier.padding(bottom = 12.dp)) {
                    // 纯动作菜单：selectedIndex 固定 0 且不显示当前值，选完立刻触发导入
                    GlassDropdownPreference(
                        title = "导入账单",
                        summary = "从支付宝 / 微信 / 通用CSV 导入",
                        items = listOf("支付宝账单", "微信账单", "通用CSV"),
                        selectedIndex = 0,
                        showValue = false,
                        backdrop = backdrop,
                        onSelectedIndexChange = { index ->
                            when (index) {
                                0 -> pendingPlatform = BillPlatform.ALIPAY
                                1 -> pendingPlatform = BillPlatform.WECHAT
                                2 -> pendingPlatform = BillPlatform.GENERIC
                                else -> {}
                            }
                            billLauncher.launch("*/*")
                        },
                    )
                    ArrowPreference(
                        title = "导出数据",
                        summary = "导出全部账单为通用CSV（未加密）",
                        onClick = {
                            csvExportLauncher.launch(BillBackupJson.fileStem(System.currentTimeMillis()) + ".csv")
                        },
                    )
                    ArrowPreference(
                        title = "云端备份",
                        summary = "WebDAV 或夸克网盘",
                        onClick = onWebDavBackupClick,
                    )
                }
            }

            // ---- 外观与交互：从"看得见"到"看不见" ----
            item(key = "appearance") {
                SmallTitle("外观与交互")
                Card(modifier = Modifier.padding(bottom = 12.dp)) {
                    GlassDropdownPreference(
                        title = "主题",
                        items = themeItems,
                        selectedIndex = themeIdx,
                        backdrop = backdrop,
                        onSelectedIndexChange = { themeMode = themeKeys[it]; onThemeChange(themeKeys[it]) },
                    )
                    val islandItems = listOf("小米超级岛", "Live Update (Android 16+)", "普通通知")
                    val islandKeys = listOf("xiaomi", "live_update", "normal")
                    val islandIdx = islandKeys.indexOf(islandMode).coerceAtLeast(0)
                    GlassDropdownPreference(
                        title = "通知样式",
                        items = islandItems,
                        selectedIndex = islandIdx,
                        backdrop = backdrop,
                        onSelectedIndexChange = { onIslandModeChange(islandKeys[it]) },
                    )
                    var hideFromRecents by remember {
                        mutableStateOf(
                            Prefs.get(ctx, Prefs.Category.GENERAL)
                                .getBoolean(MainActivity.HIDE_FROM_RECENTS, false),
                        )
                    }
                    SwitchPreference(
                        title = "隐藏后台",
                        summary = "在多任务最近列表隐藏本应用",
                        checked = hideFromRecents,
                        onCheckedChange = {
                            hideFromRecents = it
                            Prefs.get(ctx, Prefs.Category.GENERAL).edit()
                                .putBoolean(MainActivity.HIDE_FROM_RECENTS, it).apply()
                            MainActivity.applyHideFromRecents(ctx, it)
                        },
                    )
                }
            }

            // ---- 关于：开源许可、致谢、版本都在这一页里 ----
            item(key = "about") {
                SmallTitle("关于")
                Card(modifier = Modifier.padding(bottom = 12.dp)) {
                    ArrowPreference(
                        title = "关于",
                        summary = "版本 · 开源许可 · 致谢",
                        onClick = onAboutClick
                    )
                }
            }
        }
        }
    } // close Scaffold content

        // OpenAI 兼容 配置弹窗
        GlassDialog(
            show = showApiConfig,
            backdrop = backdrop,
            title = "OpenAI 兼容配置",
            summary = "配置大模型 API Key 和地址",
            onDismissRequest = { showApiConfig = false },
            content = {
                Column {
                    if (apiUrl.isNotBlank() || modelName.isNotBlank() || apiKey.isNotBlank()) {
                        Text("已检测到已有配置，可直接修改后保存")
                        Spacer(Modifier.height(12.dp))
                    }
                    TextField(
                        value = apiUrl,
                        onValueChange = { apiUrl = it },
                        label = "API 地址",
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = TextFieldDefaults.textFieldColors(
                            backgroundColor = fieldBackground(),
                        ),
                    )
                    Spacer(Modifier.height(12.dp))
                    TextField(
                        value = modelName,
                        onValueChange = { modelName = it },
                        label = "模型名称",
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = TextFieldDefaults.textFieldColors(
                            backgroundColor = fieldBackground(),
                        ),
                    )
                    Spacer(Modifier.height(12.dp))
                    TextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = "API Key",
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = TextFieldDefaults.textFieldColors(
                            backgroundColor = fieldBackground(),
                        ),
                    )
                    Spacer(Modifier.height(20.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(
                            text = "取消",
                            onClick = { showApiConfig = false },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColors(color = fieldBackground()),
                        )
                        Spacer(Modifier.width(20.dp))
                        TextButton(
                            text = "保存",
                            onClick = {
                                if (recPrefs.edit().apply {
                                    putString("api_url", apiUrl)
                                    putString("api_key", apiKey)
                                    putString("model", modelName)
                                }.commit()) showApiConfig = false
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }
                }
            }
        )

    // MiMo 登录弹窗
    GlassDialog(
        show = showMimoLogin,
        backdrop = backdrop,
            title = "小米账号登录 MiMo",
            summary = "使用小米账号密码登录，换取 MiMo 模型的 serviceToken",
            onDismissRequest = { showMimoLogin = false; mimoClient.reset() },
            content = {
                val method = mimoMethod
                Column {
                    if (mimoLoggedIn) {
                        Text("已登录小米 MiMo（账号：${mimoAccount.ifBlank { "已保存会话" }}），可重新登录以更新")
                        Spacer(Modifier.height(12.dp))
                    }
                    TextField(
                        value = mimoAccount,
                        onValueChange = { mimoAccount = it; mimoMethod = null; mimoTwoFactorCode = "" },
                        label = "小米账号（手机号/邮箱/ID）",
                        singleLine = true,
                        enabled = !mimoLoading,
                        modifier = Modifier.fillMaxWidth(),
                        colors = TextFieldDefaults.textFieldColors(
                            backgroundColor = fieldBackground(),
                        ),
                    )
                    Spacer(Modifier.height(12.dp))
                    TextField(
                        value = mimoPassword,
                        onValueChange = { mimoPassword = it; mimoMethod = null; mimoTwoFactorCode = "" },
                        label = "密码",
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        singleLine = true,
                        enabled = !mimoLoading,
                        modifier = Modifier.fillMaxWidth(),
                        colors = TextFieldDefaults.textFieldColors(
                            backgroundColor = fieldBackground(),
                        ),
                    )
                    // 取成本地不可变变量，绕过委托属性的智能转换限制
                    val captchaBytes = mimoCaptchaBytes
                    if (captchaBytes != null) {
                        Spacer(Modifier.height(12.dp))
                        // 图形验证码：服务端已经把图返回了，必须画出来，否则用户根本不知道该填什么
                        CaptchaImage(bytes = captchaBytes)
                        Spacer(Modifier.height(8.dp))
                        TextField(
                            value = mimoCaptcha,
                            onValueChange = { mimoCaptcha = it },
                            label = "验证码",
                            singleLine = true,
                            enabled = !mimoLoading,
                            modifier = Modifier.fillMaxWidth(),
                            colors = TextFieldDefaults.textFieldColors(
                                backgroundColor = fieldBackground(),
                            ),
                        )
                    }
                    if (method != null) {
                        Spacer(Modifier.height(12.dp))
                        TextField(
                            value = mimoTwoFactorCode,
                            onValueChange = { mimoTwoFactorCode = it },
                            label = if (method == XiaomiVerification.SMS) "短信验证码" else "邮箱验证码",
                            singleLine = true,
                            enabled = !mimoLoading,
                            modifier = Modifier.fillMaxWidth(),
                            colors = TextFieldDefaults.textFieldColors(
                                backgroundColor = fieldBackground(),
                            ),
                        )
                    }
                    if (method != null) {
                        Spacer(Modifier.height(12.dp))
                        TextButton(
                            text = "发送验证码",
                            onClick = {
                                scope.launch {
                                    // sendTicket 内部已把业务失败装进 Result，这里只需把结果翻译成提示，
                                    // 绝不让异常逃出协程（逃出去就是一次闪退）
                                    val r = withContext(Dispatchers.IO) { mimoClient.sendTicket(method) }
                                    val text = r.exceptionOrNull()?.message ?: "验证码已发送"
                                    Toast.makeText(ctx, text, Toast.LENGTH_LONG).show()
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }
                    if (mimoLoggedIn) {
                        Spacer(Modifier.height(16.dp))
                        // 已有登录态：直接沿用，不发任何登录请求
                        TextButton(
                            text = "沿用已有登录账户",
                            onClick = {
                                showMimoLogin = false
                                mimoClient.reset()
                                Toast.makeText(ctx, "已切换到小米 MiMo（沿用已保存的登录状态）", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }
                    Spacer(Modifier.height(20.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(
                            text = "取消",
                            onClick = { showMimoLogin = false; mimoClient.reset() },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColors(color = fieldBackground()),
                        )
                        Spacer(Modifier.width(20.dp))
                        TextButton(
                            text = if (mimoLoading) "登录中…" else if (method != null) "验证" else "登录",
                            onClick = {
                                mimoLoading = true
                                scope.launch {
                                    // 登录/验证链路里 check、require、网络异常都可能抛；全部兜成 Outcome.Failed，
                                    // 只弹提示、不崩进程。取消（关弹窗）按原样抛出，交给结构化并发处理。
                                    val outcome = runCatching {
                                        withContext(Dispatchers.IO) {
                                            when {
                                                method != null -> mimoClient.verifyTicket(method, mimoTwoFactorCode)
                                                else -> mimoClient.login(mimoAccount, mimoPassword, mimoCaptcha)
                                            }
                                        }
                                    }.getOrElse { e ->
                                        if (e is CancellationException) throw e
                                        MiclawAccountLoginClient.Outcome.Failed(
                                            e.message?.takeIf { it.isNotBlank() }
                                                ?: "登录失败：${e.javaClass.simpleName}"
                                        )
                                    }
                                    withContext(Dispatchers.Main) {
                                        try {
                                            when (outcome) {
                                                is MiclawAccountLoginClient.Outcome.Authenticated -> {
                                                    if (runCatching { com.zhaoyi.shizhang.island.MiclawSessionStore.save(ctx, outcome.session) }.isFailure) return@withContext
                                                    mimoLoggedIn = true
                                                    Toast.makeText(ctx, "MiMo 登录成功", Toast.LENGTH_SHORT).show()
                                                    showMimoLogin = false
                                                    // 登录成功后立即暖连接，避免首次识别冷连接失败
                                                    scope.launch(Dispatchers.IO) {
                                                        com.zhaoyi.shizhang.island.RustBridge.warmUpMiclaw(
                                                            outcome.session.serviceToken,
                                                            outcome.session.userId,
                                                            outcome.session.cUserId,
                                                        )
                                                    }
                                                }
                                                is MiclawAccountLoginClient.Outcome.CaptchaRequired -> {
                                                    mimoCaptchaBytes = outcome.imageBytes
                                                    mimoMethod = null
                                                }
                                                is MiclawAccountLoginClient.Outcome.TwoFactorRequired -> {
                                                    mimoMethod = outcome.method
                                                    mimoTwoFactorCode = ""
                                                    mimoCaptchaBytes = null
                                                }
                                                is MiclawAccountLoginClient.Outcome.Failed -> {
                                                    Toast.makeText(ctx, outcome.message, Toast.LENGTH_LONG).show()
                                                }
                                            }
                                        } finally {
                                            // 任何分支都必须解锁按钮，否则一次失败后按钮永久"登录中…"
                                            mimoLoading = false
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            enabled = !mimoLoading,
                        )
                    }
                }
            }
        )
}

// ---- 辅助组件 ----

/**
 * 图形验证码图片。
 *
 * 服务端把验证码当成图片字节返回（`Outcome.CaptchaRequired.imageBytes`），
 * 但登录弹窗以前只在拿到字节时**显示一个输入框**，从来不画图 —— 用户等于闭眼填空。
 * 解码放在 remember 里：每输入一个字符就重组，重复 decode 会卡。
 */
@Composable
private fun CaptchaImage(bytes: ByteArray) {
    val bitmap = remember(bytes) {
        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
    }
    if (bitmap == null) {
        Text(
            text = "验证码图片解析失败，请重新登录",
            color = MiuixTheme.colorScheme.error,
            fontSize = 13.sp,
        )
        return
    }
    Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = "图形验证码",
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 120.dp)
            .clip(RoundedCornerShape(8.dp)),
    )
}
