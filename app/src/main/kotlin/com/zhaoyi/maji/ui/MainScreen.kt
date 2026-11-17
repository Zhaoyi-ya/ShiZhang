package com.zhaoyi.maji.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.ExperimentalFoundationApi
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationBarDefaults
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.SettingsFill
import top.yukonga.miuix.kmp.icon.glass.Ai
import top.yukonga.miuix.kmp.icon.glass.AppData
import top.yukonga.miuix.kmp.icon.glass.AfterSalesPolicy
import top.yukonga.miuix.kmp.icon.extended.*
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurDefaults
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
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
import top.yukonga.miuix.kmp.utils.springAnimateToPage
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

// 页面路由：复用 Miuix 示例 app 的 navigation3 模式，关于页做成独立的 Scene，
// 由 NavDisplay 负责带层级（背景页退 1/4 + 变暗）的推入/退出动画。
private sealed interface ScreenRoute : NavKey
private data object ScreenMain : ScreenRoute
private data object ScreenAbout : ScreenRoute
private data object ScreenLicense : ScreenRoute
private data object ScreenPermissionCheck : ScreenRoute
private data object ScreenNotifySettings : ScreenRoute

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
    var showAddTransaction by remember { mutableStateOf(false) }
    // 搜索是整页覆盖层，状态放在首页顶层：放在 pager 子页里会跟着页面复用/焦点跑偏
    var searchOpen by remember { mutableStateOf(false) }
    // 搜索覆盖层的独立 haze 采样源：它不在 pager 内，不能用页面的 hazeState
    val searchHazeState = rememberHazeState()
    // 点击「记一笔」通知后，需要打开的账单 id（交给 LedgerPage 的 LaunchedEffect 去弹编辑面板）
    var pendingEditTxnId by remember { mutableStateOf<String?>(null) }
    val prefs = remember { Prefs.get(context, Prefs.Category.GENERAL) }
    var islandMode by remember { mutableStateOf(prefs.getString("island_mode", "xiaomi") ?: "xiaomi") }
    val onIslandModeChange: (String) -> Unit = { v ->
        islandMode = v
        prefs.edit().putString("island_mode", v).apply()
    }
    val homeBottomPadding = 100.dp
    // 底栏选中态 + 翻页：结构对齐 Miuix example 的 MainPagerState
    // （selectedPage / isNavigating / syncPage，见 example/.../AppContent.kt）。
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var isNavigating by remember { mutableStateOf(false) }
    var navJob by remember { mutableStateOf<Job?>(null) }

    // 手动滑动时高亮跟手；程序化翻页期间用 isNavigating 锁住，
    // 避免 pager 经过中间页把选中态带偏（否则中间页会触发底栏 onSelected 重定向）。
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect {
            if (!isNavigating && selectedTab != pagerState.currentPage) {
                selectedTab = pagerState.currentPage
            }
        }
    }

    /**
     * 切换页面（对应官方 MainPagerState.animateToPage）：
     * 先在同步点把选中目标设为 index，再用 Miuix 的 springAnimateToPage 滚过去，
     * 这样底栏 selectedIndex 直接命中最终页，点击可直达而不经过中间页。
     */
    fun switchTo(index: Int) {
        if (index == selectedTab) return
        navJob?.cancel()
        selectedTab = index
        isNavigating = true
        navJob = scope.launch {
            val myJob = coroutineContext.job
            try {
                pagerState.springAnimateToPage(index)
            } finally {
                if (navJob == myJob) {
                    isNavigating = false
                    if (pagerState.currentPage != index) {
                        selectedTab = pagerState.currentPage
                    }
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
    var ledgerSelected = remember { mutableStateListOf<String>() }

    // ---- 页面导航栈：直接用 Miuix 0.9.4 的 NavDisplay（top.yukonga.miuix.kmp.nav）----
    val backStack = remember { mutableStateListOf<NavKey>(ScreenMain) }
    val popAbout: () -> Unit = {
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
                        val bottomBarAlpha by animateFloatAsState(
                            targetValue = if (searchOpen) 0f else 1f,
                            animationSpec = tween(200),
                            label = "homeBottomBarAlpha",
                        )
                        AnimatedContent(
                            modifier = Modifier.graphicsLayer { alpha = bottomBarAlpha },
                            targetState = if (ledgerMultiSelect) "ledger" else "tabs",
                            transitionSpec = {
                                fadeIn(tween(280)) + slideInVertically(initialOffsetY = { it }) togetherWith
                                    fadeOut(tween(280)) + slideOutVertically(targetOffsetY = { it })
                            }
                        ) { st ->
                            when (st) {
                                "ledger" -> ActionBar(
                                    homeBackdrop = homeBackdrop,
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
                                else -> GlassNavigationBar(
                                    // OS4 玻璃导航栏：四个 tab 等宽，右侧「+」作为独立尾部操作。
                                    // 背景采样源是 Scaffold 内容层的 homeBackdrop，不在采样范围内。
                                    items = listOf(
                                        GlassNavigationItem(MiuixIcons.Glass.AfterSalesPolicy, label = "记账"),
                                        GlassNavigationItem(MiuixIcons.Glass.AppData, label = "报表"),
                                        GlassNavigationItem(MiuixIcons.Glass.Ai, label = "问问"),
                                        GlassNavigationItem(MiuixIcons.Glass.SettingsFill, label = "设置"),
                                    ),
                                    selectedIndex = selectedTab,
                                    onSelect = { if (!searchOpen) switchTo(it) },
                                    backdrop = homeBackdrop,
                                    // 官方示例用 24dp：不写 modifier 会撑满屏幕两边
                                    modifier = Modifier.padding(horizontal = 24.dp),
                                    trailingAction = {
                                        GlassIconButton(
                                            onClick = { if (!searchOpen) showAddTransaction = true },
                                            backdrop = homeBackdrop,
                                            size = GlassNavigationBarDefaults.Height,
                                        ) {
                                            Icon(
                                                imageVector = MiuixIcons.Add,
                                                contentDescription = "记一笔",
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    },
                ) { innerPadding ->
                    Box(Modifier.fillMaxSize().layerBackdrop(homeBackdrop)) {
                    // 多选状态下，安卓返回键先退出多选，而不是直接退出 App
                    BackHandler(enabled = ledgerMultiSelect) {
                        ledgerMultiSelect = false; ledgerSelected.clear()
                    }
                    HorizontalPager(
                        state = pagerState,
                        // 搜索是叠加层：不禁用滑动的话可以在搜索态下切页，搜索页会盖到别的页上
                        userScrollEnabled = !searchOpen,
                    ) { page ->
                        when (page) {
                            0 -> LedgerPage(
                                viewModel = viewModel,
                                bottomPadding = homeBottomPadding,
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
                                onConsumePendingEdit = { pendingEditTxnId = null },
                                searchExpanded = searchOpen,
                                onSearchClick = { searchOpen = true },
                            )
                            1 -> ReportPage(
                                viewModel = viewModel,
                                bottomPadding = homeBottomPadding,
                            )
                            2 -> AskPage(
                                transactions = transactions,
                                isVisible = pagerState.currentPage == 2,
                                onInsert = { viewModel.insertNow(it) },
                                onUpdate = { viewModel.updateNow(it) },
                                onDelete = { viewModel.deleteNow(it) },
                            )
                            3 -> SettingsPage(
                                onAboutClick = { backStack.add(ScreenAbout) },
                                onPermissionCheckClick = { backStack.add(ScreenPermissionCheck) },
                                onThemeChange = onThemeChange,
                                onAccentColorChange = { accent ->
                                    genPrefs.edit().putString("accent_color", accent).apply()
                                    (context as? android.app.Activity)?.recreate()
                                },
                                refreshKey = 0,
                                showBack = false,
                                bottomPadding = homeBottomPadding,
                                islandMode = islandMode,
                                onIslandModeChange = onIslandModeChange,
                                onNotifySettingsClick = { backStack.add(ScreenNotifySettings) },
                            )
                        }
                    }



                    AddTransactionDialog(
                        show = showAddTransaction,
                        backdrop = homeBackdrop,
                        onDismiss = { showAddTransaction = false },
                        onAdd = {
                            viewModel.addTransaction(it)
                            showAddTransaction = false
                        },
                    )
                    }
                    GlassSearchOverlay(
                        expanded = searchOpen,
                        onDismissRequest = { searchOpen = false },
                        label = "搜索账单",
                        hazeState = searchHazeState,
                        backdrop = homeBackdrop,
                    ) { query ->
                        val q = query.trim()
                        val results = if (q.isEmpty()) emptyList() else transactions.filter { t ->
                            t.note?.contains(q, ignoreCase = true) == true ||
                                t.category.contains(q, ignoreCase = true) ||
                                "%.2f".format(t.amount).contains(q)
                        }
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                // 顶部让出状态栏 + 搜索框，底部让出悬浮底栏与 + 按钮
                                top = 76.dp + WindowInsets.statusBars.asPaddingValues()
                                    .calculateTopPadding(),
                                bottom = 140.dp,
                            ),
                        ) {
                            if (q.isEmpty()) {
                                item {
                                    Text(
                                        "输入备注、分类或金额",
                                        style = MiuixTheme.textStyles.body2,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth().padding(top = 40.dp),
                                    )
                                }
                            } else if (results.isEmpty()) {
                                item {
                                    Text(
                                        "没有匹配的账单",
                                        style = MiuixTheme.textStyles.body2,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth().padding(top = 40.dp),
                                    )
                                }
                            } else {
                                // 按需加载：不能 forEach 一次性组合，几千条会直接卡住主线程
                                items(results, key = { it.id }) { t ->
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 3.dp),
                                        cornerRadius = 14.dp,
                                        insideMargin = PaddingValues(0.dp),
                                        colors = CardDefaults.defaultColors(
                                            color = MiuixTheme.colorScheme.surfaceContainer,
                                        ),
                                    ) {
                                        TransactionRow(
                                            t = t,
                                            onClick = {
                                                searchOpen = false
                                                pendingEditTxnId = t.id
                                                switchTo(0)
                                            },
                                            onLongPress = {},
                                            selected = false,
                                            showCheckbox = false,
                                            onToggleSelect = {},
                                        )
                                    }
                                }
                            }
                        }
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
    items: List<ActionSpec>,
) {
    // 多选态同样用 OS4 玻璃导航栏，但把指示器涂透明：
    // "取消 / 删除"是动作不是目的地，没有"当前选中项"这回事。
    // selectedIndex 传 -1（组件内部会 coerce 到 0），点击仍按 index 回调。
    GlassNavigationBar(
        items = items.map { GlassNavigationItem(icon = it.icon, label = it.label) },
        selectedIndex = -1,
        onSelect = { index -> items.getOrNull(index)?.takeIf { it.enabled }?.onClick?.invoke() },
        backdrop = homeBackdrop,
        modifier = Modifier.padding(horizontal = 24.dp),
        indicatorColor = Color.Transparent,
        indicatorPressedColor = Color.Transparent,
    )
}

