package com.zhaoyi.maji.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextOverflow
import com.zhaoyi.maji.ui.ReportPage
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zhaoyi.maji.Prefs
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.*
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurDefaults
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.highlight.Highlight
import top.yukonga.miuix.kmp.blur.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.blur.textureBlur
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.squircle.squircleBackground
import androidx.compose.ui.graphics.RectangleShape
import androidx.activity.compose.BackHandler
import com.zhaoyi.maji.AppLaunchRequests
import top.yukonga.miuix.kmp.window.WindowDialog
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import androidx.compose.foundation.combinedClickable
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.runtime.snapshots.SnapshotStateList
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// 页面路由：复用 Miuix 示例 app 的 navigation3 模式，关于页做成独立的 Scene，
// 由 NavDisplay 负责带层级（背景页退 1/4 + 变暗）的推入/退出动画。
private sealed interface ScreenRoute : NavKey
private data object ScreenMain : ScreenRoute
private data object ScreenSettings : ScreenRoute
private data object ScreenAbout : ScreenRoute
private data object ScreenLicense : ScreenRoute
private data object ScreenPermissionCheck : ScreenRoute
private data object ScreenNotifySettings : ScreenRoute

/** 记住上次记账用的账户，新建时默认选中 */
private const val LAST_ACCOUNT_KEY = "last_account_id"

@OptIn(ExperimentalFoundationApi::class, ExperimentalAnimationApi::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel = viewModel(),
    onThemeChange: (String) -> Unit = {},
    onAccentColorChange: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val pagerState = rememberPagerState(pageCount = { 4 })
    val scope = rememberCoroutineScope()
    // 账本书籍数据：问账页需要全量列表做本地聚合，统一在顶层收集一次
    val transactions by viewModel.transactions.collectAsState()
    val accounts by viewModel.accounts.collectAsState()
    var showAddTransaction by remember { mutableStateOf(false) }
    // 点击「记一笔」通知后，需要打开的账单 id（交给 LedgerPage 的 LaunchedEffect 去弹编辑面板）
    var pendingEditTxnId by remember { mutableStateOf<String?>(null) }
    val prefs = remember { Prefs.get(context, Prefs.Category.GENERAL) }
    var islandMode by remember { mutableStateOf(prefs.getString("island_mode", "xiaomi") ?: "xiaomi") }
    val onIslandModeChange: (String) -> Unit = { v ->
        islandMode = v
        prefs.edit().putString("island_mode", v).apply()
    }
    val homeBottomPadding = 100.dp
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var isNavigating by remember { mutableStateOf(false) }
    var navJob by remember { mutableStateOf<Job?>(null) }
    var navSeq by remember { mutableIntStateOf(0) }

    // 选中态跟随 pager：手动滑动时实时跟随 currentPage（高亮跟手）；
    // 程序化翻页（switchTo）期间用 isNavigating 锁住，避免 pager 经过中间页时把选中态带偏，
    // 进而触发底栏 onSelected 把滚动重定向到中间页（表现为「一次只换一页、还经过中间页」）。
    // 与参考 app KernelSU-Style-UI-Kit 的 MainPagerState(selectedPage + isNavigating + syncPage) 一致。
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect { page ->
            if (!isNavigating) selectedTab = page
        }
    }

    /**
     * 统一切换页面（对应参考 app 的 MainPagerState.animateToPage）：
     * 先在同步点把选中目标设为 index（稳定，不随 pager 滚动经过中间页），再滚过去。
     * 这样底栏的 selectedIndex 直接命中最终页，onSelected 不会被中间页触发，点击可直达目标页。
     */
    fun switchTo(index: Int) {
        if (index == selectedTab) return
        navJob?.cancel()
        selectedTab = index
        isNavigating = true
        val seq = ++navSeq
        navJob = scope.launch {
            try {
                pagerState.animateScrollToPage(index)
            } finally {
                if (seq == navSeq) {
                    isNavigating = false
                    selectedTab = pagerState.currentPage
                }
            }
        }
    }

    val genPrefs = remember { Prefs.get(context, Prefs.Category.GENERAL) }

    // ---- 通知点击 ----
    LaunchedEffect(Unit) {
        AppLaunchRequests.requests.collect { req ->
                when (req) {
                    is AppLaunchRequests.OpenEditTxn -> {
                        // 切到记账页并打开对应账单的编辑面板
                        switchTo(0)
                        pendingEditTxnId = req.txnId
                    }
                }
        }
    }

    // ---- 多选状态（记账） ----
    var ledgerMultiSelect by remember { mutableStateOf(false) }
    // 账户页多选（与记账页各管一套，互不影响）
    var accountMultiSelect by remember { mutableStateOf(false) }
    val accountSelected = remember { mutableStateListOf<String>() }
    // 账户编辑弹窗：FAB 与列表点击都往这里塞数据
    var accountEditing by remember { mutableStateOf<com.zhaoyi.maji.data.Account?>(null) }
    var showAccountDialog by remember { mutableStateOf(false) }
    var ledgerSelected = remember { mutableStateListOf<String>() }

    // ---- 页面导航栈：直接用 Miuix 0.9.4 的 NavDisplay（top.yukonga.miuix.kmp.nav）----
    val backStack = remember { mutableStateListOf<NavKey>(ScreenMain) }
    val popAbout: () -> Unit = {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }
    val popSettings: () -> Unit = {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }
    val popLicense: () -> Unit = {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }
    val popPermissionCheck: () -> Unit = {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }
    val popNotifySettings: () -> Unit = {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }

    NavDisplay(
        backStack = backStack,
        onBack = {
            when {
                ledgerMultiSelect -> { ledgerMultiSelect = false; ledgerSelected.clear() }
                accountMultiSelect -> { accountMultiSelect = false; accountSelected.clear() }
                backStack.size > 1 && backStack.last() is ScreenSettings -> popSettings()
                backStack.size > 1 && backStack.last() is ScreenAbout -> popAbout()
                backStack.size > 1 && backStack.last() is ScreenLicense -> popLicense()
                backStack.size > 1 && backStack.last() is ScreenPermissionCheck -> popPermissionCheck()
                backStack.size > 1 && backStack.last() is ScreenNotifySettings -> popNotifySettings()
                else -> (context as? android.app.Activity)?.finish()
            }
        },
        // 与旧版 NavDisplayTransitionEffects.Default 等价：开启圆角裁剪、按设备屏幕圆角取值、暗化 0.5
        effects = NavDisplayEffects(cornerClipRadius = rememberNavSystemCornerRadius()),
    ) {
        entry<ScreenMain> {
                val surfaceColor = MiuixTheme.colorScheme.surface
                val homeBackdrop = rememberLayerBackdrop {
                    drawRect(surfaceColor)
                    drawContent()
                }
                val blurActive = isRuntimeShaderSupported()
                Scaffold(
                    bottomBar = {
                        AnimatedContent(
                            targetState = when {
                                ledgerMultiSelect -> "ledger"
                                accountMultiSelect -> "account"
                                else -> "tabs"
                            },
                            transitionSpec = {
                                fadeIn(tween(280)) + slideInVertically(initialOffsetY = { it }) togetherWith
                                    fadeOut(tween(280)) + slideOutVertically(targetOffsetY = { it })
                            }
                        ) { st ->
                            when (st) {
                                "ledger" -> ActionBar(
                                    homeBackdrop = homeBackdrop,
                                    blurActive = blurActive,
                                    items = listOf(
                                        ActionSpec("取消", MiuixIcons.Close, { ledgerMultiSelect = false; ledgerSelected.clear() }),
                                        ActionSpec(
                                            "删除(${ledgerSelected.size})",
                                            MiuixIcons.Delete,
                                            {
                                                viewModel.deleteTransactions(ledgerSelected.toList())
                                                ledgerMultiSelect = false; ledgerSelected.clear()
                                            },
                                            enabled = ledgerSelected.isNotEmpty()
                                        )
                                    )
                                )
                                "account" -> ActionBar(
                                    homeBackdrop = homeBackdrop,
                                    blurActive = blurActive,
                                    items = listOf(
                                        ActionSpec("取消", MiuixIcons.Close, { accountMultiSelect = false; accountSelected.clear() }),
                                        ActionSpec(
                                            "删除(${accountSelected.size})",
                                            MiuixIcons.Delete,
                                            {
                                                val targets = accounts.filter { it.id in accountSelected }
                                                scope.launch { viewModel.removeAccounts(targets) }
                                                accountMultiSelect = false; accountSelected.clear()
                                            },
                                            enabled = accountSelected.isNotEmpty()
                                        )
                                    )
                                )
                                else -> {
                                    val floatingBarColor = if (blurActive) Color.Transparent else MiuixTheme.colorScheme.surfaceContainer
                                    val floatingBarShape = RoundedCornerShape(FloatingToolbarDefaults.CornerRadius)
                                    val isDark = isSystemInDarkTheme()
                                    val floatingHighlight = remember(isDark) {
                                        if (isDark) Highlight.GlassStrokeMiddleDark else Highlight.GlassStrokeMiddleLight
                                    }
                                    HomeBottomBar(
                                        modifier = if (blurActive) {
                                            Modifier.textureBlur(
                                                backdrop = homeBackdrop,
                                                shape = floatingBarShape,
                                                blurRadius = 25f,
                                                colors = BlurDefaults.blurColors(
                                                    blendColors = listOf(
                                                        BlendColorEntry(color = MiuixTheme.colorScheme.surfaceContainer.copy(0.6f))
                                                    )
                                                ),
                                                highlight = floatingHighlight,
                                            )
                                        } else {
                                            Modifier
                                        },
                                        color = floatingBarColor,
                                        onAddClick = {
                                            if (selectedTab == 1) {
                                                // 账户页：添加账户
                                                accountEditing = null
                                                showAccountDialog = true
                                            } else {
                                                showAddTransaction = true
                                            }
                                        },
                                    ) {
                                        FloatingNavigationBarItem(
                                            selected = selectedTab == 0,
                                            onClick = { switchTo(0) },
                                            icon = MiuixIcons.Notes, label = "记账"
                                        )
                                        FloatingNavigationBarItem(
                                            selected = selectedTab == 1,
                                            onClick = { switchTo(1) },
                                            icon = MiuixIcons.BankCards, label = "账户"
                                        )
                                        FloatingNavigationBarItem(
                                            selected = selectedTab == 2,
                                            onClick = { switchTo(2) },
                                            icon = MiuixIcons.Report, label = "报表"
                                        )
                                        FloatingNavigationBarItem(
                                            selected = selectedTab == 3,
                                            onClick = { switchTo(3) },
                                            icon = MiuixIcons.Answer, label = "问问"
                                        )
                                    }
                                }
                            }
                        }
                    },
                ) { innerPadding ->
                    Box(Modifier.fillMaxSize().layerBackdrop(homeBackdrop)) {
                    // 多选状态下，安卓返回键先退出多选，而不是直接退出 App
                    BackHandler(enabled = ledgerMultiSelect) {
                        ledgerMultiSelect = false; ledgerSelected.clear()
                    }
                    BackHandler(enabled = accountMultiSelect) {
                        accountMultiSelect = false; accountSelected.clear()
                    }
                    HorizontalPager(state = pagerState) { page ->
                        when (page) {
                            0 -> LedgerPage(
                                viewModel = viewModel,
                                bottomPadding = homeBottomPadding,
                                onSettingsClick = { backStack.add(ScreenSettings) },
                                multiSelect = ledgerMultiSelect,
                                selectedIds = ledgerSelected,
                                onEnterMultiSelect = {
                                    ledgerMultiSelect = true
                                    ledgerSelected.add(it)
                                },
                                onExitMultiSelect = {
                                    ledgerMultiSelect = false
                                    ledgerSelected.clear()
                                },
                                pendingEditTxnId = pendingEditTxnId,
                                onConsumePendingEdit = { pendingEditTxnId = null }
                            )
                            1 -> AccountsPage(
                                viewModel = viewModel,
                                bottomPadding = homeBottomPadding,
                                multiSelect = accountMultiSelect,
                                selectedIds = accountSelected,
                                onEnterMultiSelect = { id ->
                                    accountMultiSelect = true
                                    accountSelected.add(id)
                                },
                                onExitMultiSelect = {
                                    accountMultiSelect = false
                                    accountSelected.clear()
                                },
                                onEdit = { accountEditing = it; showAccountDialog = true },
                            )
                            2 -> ReportPage(
                                viewModel = viewModel,
                                bottomPadding = homeBottomPadding,
                                onSettingsClick = { backStack.add(ScreenSettings) }
                            )
                            3 -> AskPage(
                                transactions = transactions,
                                onSettingsClick = { backStack.add(ScreenSettings) },
                                onInsert = { viewModel.insertNow(it) },
                                onUpdate = { viewModel.updateNow(it) },
                                onDelete = { viewModel.deleteNow(it) },
                            )
                        }
                    }

                    AddTransactionDialog(
                        show = showAddTransaction,
                        onDismiss = { showAddTransaction = false },
                        onAdd = {
                            viewModel.addTransaction(it)
                            // 记住这次选的账户，下次新建默认用它
                            it.accountId?.let { id ->
                                prefs.edit().putString(LAST_ACCOUNT_KEY, id).apply()
                            }
                            showAddTransaction = false
                        },
                        accounts = accounts,
                        defaultAccountId = prefs.getString(LAST_ACCOUNT_KEY, null),
                    )
                    AccountEditDialog(
                        show = showAccountDialog,
                        editing = accountEditing,
                        onDismiss = { showAccountDialog = false },
                        onSave = { acc -> scope.launch { viewModel.saveAccount(acc) } },
                    )
                    }
                }
        }
        entry<ScreenAbout> {
            AboutPage(onBack = popAbout, onLicenseClick = { backStack.add(ScreenLicense) })
        }
        entry<ScreenLicense> {
            LicensePage(onBack = popLicense)
        }
        entry<ScreenPermissionCheck> {
            PermissionCheckPage(onBack = popPermissionCheck)
        }
        entry<ScreenSettings> {
            SettingsPage(
                onAboutClick = { backStack.add(ScreenAbout) },
                onPermissionCheckClick = { backStack.add(ScreenPermissionCheck) },
                onThemeChange = onThemeChange,
                onAccentColorChange = { accent ->
                    genPrefs.edit().putString("accent_color", accent).apply()
                    (context as? android.app.Activity)?.recreate()
                },
                onBack = popSettings,
                refreshKey = 0,
                islandMode = islandMode,
                onIslandModeChange = onIslandModeChange,
                onNotifySettingsClick = { backStack.add(ScreenNotifySettings) },
            )
        }
        entry<ScreenNotifySettings> {
            NotifySettingsPage(
                onBack = popNotifySettings,
            )
        }
    }
}

private data class ActionSpec(
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val onClick: () -> Unit,
    val enabled: Boolean = true
)

/** 悬浮底栏高度：药丸与右侧圆形「+」按钮共用，保证两者完全等高。 */
private val FloatBarHeight = 52.dp

/**
 * 首页底部悬浮栏：左侧是 tab 药丸（沿用 Miuix 的 FloatingNavigationBarItem），
 * 右侧是独立的圆形「记一笔」按钮，与药丸等高、留 12dp 间距。
 *
 * 之所以不用 Miuix 的 FloatingNavigationBar：它内部是 fillMaxWidth 的 Column，
 * 药丸宽度由内容自适应且整体占满一行，无法在它右侧再挂一个兄弟元素，
 * 因此这里按同样的视觉规则（squircle 背景、投影、模糊、底部安全区）重写了一层外壳。
 */
@Composable
private fun HomeBottomBar(
    modifier: Modifier = Modifier,
    color: Color,
    onAddClick: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    val cornerRadius = FloatingToolbarDefaults.CornerRadius
    val shape = RoundedCornerShape(cornerRadius)
    val navBottom = WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
        .asPaddingValues().calculateBottomPadding()
    // 与 Miuix 一致的悬浮高度：有导航栏时 26dp + 导航栏，否则 36dp
    val bottomPadding = if (navBottom > 0.dp) 26.dp + navBottom else 36.dp

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = bottomPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
    ) {
        Row(
            modifier = Modifier
                .height(FloatBarHeight)
                .dropShadow(
                    shape = shape,
                    shadow = Shadow(radius = 10.dp, color = Color.Black, alpha = 0.2f),
                )
                .squircleBackground(color = color, cornerRadius = cornerRadius)
                .then(modifier)
                .padding(horizontal = FloatingNavigationBarDefaults.HorizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FloatingNavigationBarDefaults.ItemSpacing),
            content = content,
        )
        // 「+」常驻：不随 tab 切换增删，避免底栏整体宽度变化导致位置跳动
        AddCircleButton(onClick = onAddClick)
    }
}

/** 底栏右侧的圆形「记一笔」按钮，直径与底栏高度一致。 */
@Composable
private fun AddCircleButton(onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    Box(
        modifier = Modifier
            .size(FloatBarHeight)
            .dropShadow(
                shape = CircleShape,
                shadow = Shadow(radius = 10.dp, color = Color.Black, alpha = 0.2f),
            )
            .clip(CircleShape)
            .background(
                MiuixTheme.colorScheme.primary.copy(alpha = if (pressed) 0.72f else 1f)
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = MiuixIcons.Add,
            contentDescription = "记一笔",
            tint = Color.White,
            modifier = Modifier.size(24.dp),
        )
    }
}

@Composable
private fun ActionBar(
    homeBackdrop: Backdrop,
    blurActive: Boolean,
    items: List<ActionSpec>,
) {
    val floatingBarColor = if (blurActive) Color.Transparent else MiuixTheme.colorScheme.surfaceContainer
    val floatingBarShape = RoundedCornerShape(FloatingToolbarDefaults.CornerRadius)
    val isDark = isSystemInDarkTheme()
    val floatingHighlight = remember(isDark) {
        if (isDark) Highlight.GlassStrokeMiddleDark else Highlight.GlassStrokeMiddleLight
    }
    FloatingNavigationBar(
        modifier = if (blurActive) {
            Modifier.textureBlur(
                backdrop = homeBackdrop,
                shape = floatingBarShape,
                blurRadius = 25f,
                colors = BlurDefaults.blurColors(
                    blendColors = listOf(
                        BlendColorEntry(color = MiuixTheme.colorScheme.surfaceContainer.copy(0.6f))
                    )
                ),
                highlight = floatingHighlight,
            )
        } else {
            Modifier
        },
        color = floatingBarColor,
    ) {
        // 直接用 Miuix 的 item：它自带按压反馈、禁用态配色与图标/文字排版，
        // 之前那套手绘的 Column+Icon+Text 属于"另写一套"，观感和导航栏不一致。
        items.forEach { spec ->
            FloatingNavigationBarItem(
                // 这里借用 selected 表达"是否可用"：FloatingNavigationBarItem 对未选中项
                // 会乘 0.4 的透明（UnselectedAlpha），传死 false 会让"删除"这种可用操作也变灰。
                // 可用 → 正常前景色；不可用 → 40% 透明，正好是"灰掉"的观感。
                selected = spec.enabled,
                onClick = spec.onClick,
                icon = spec.icon,
                label = spec.label,
                enabled = spec.enabled,
            )
        }
    }
}

/**
 * 首页右上角"设置"入口按钮（齿轮图标），放进页面折叠顶栏的 actions 槽里。
 * 图标固定、不随标题折叠，点击直接跳转设置页。
 */
@Composable
internal fun HomeTopActions(onSettingsClick: () -> Unit) {
    IconButton(onClick = onSettingsClick) {
        Icon(
            imageVector = MiuixIcons.Settings,
            contentDescription = "设置",
            tint = MiuixTheme.colorScheme.onBackground,
        )
    }
}
