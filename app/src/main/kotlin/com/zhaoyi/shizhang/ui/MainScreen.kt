package com.zhaoyi.shizhang.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle

import android.net.Uri
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.ExperimentalFoundationApi
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import com.zhaoyi.shizhang.ui.ReportPage
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zhaoyi.shizhang.Prefs
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationBarDefaults
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.blur.Backdrop
import androidx.activity.compose.BackHandler
import com.zhaoyi.shizhang.AppLaunchRequests
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import kotlinx.coroutines.Job
import top.yukonga.miuix.kmp.utils.springAnimateToPage
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

// 页面路由：各二级页使用独立的 Miuix Nav 条目，
// 由 NavDisplay 负责带层级（背景页退 1/4 + 变暗）的推入/退出动画。
private sealed interface ScreenRoute : NavKey
private data object ScreenMain : ScreenRoute
private data object ScreenAbout : ScreenRoute
private data object ScreenLicense : ScreenRoute
private data object ScreenPermissionCheck : ScreenRoute
private data object ScreenWebDav : ScreenRoute

@OptIn(ExperimentalFoundationApi::class, ExperimentalAnimationApi::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel = viewModel(),
    onThemeChange: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val pagerState = rememberPagerState(pageCount = { 4 })
    val scope = rememberCoroutineScope()
    var showAddTransaction by remember { mutableStateOf(false) }
    // 搜索是整页覆盖层，状态放在首页顶层：放在 pager 子页里会跟着页面复用/焦点跑偏
    var searchOpen by remember { mutableStateOf(false) }
    // 搜索覆盖层的独立 haze 采样源：它不在 pager 内，不能用页面的 hazeState
    val searchHazeState = rememberHazeState()
    // 点击「记一笔」通知后，需要打开的账单 id（交给 LedgerPage 的 LaunchedEffect 去弹编辑面板）
    var pendingEditTxnId by remember { mutableStateOf<String?>(null) }
    var sharedBillPhoto by remember { mutableStateOf<Uri?>(null) }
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

    // ---- 多选状态（记账） ----
    var ledgerMultiSelect by remember { mutableStateOf(false) }
    var ledgerSelected = remember { mutableStateListOf<String>() }

    // ---- Miuix Nav 页面导航栈 ----
    val backStack = remember { mutableStateListOf<NavKey>(ScreenMain) }
    LaunchedEffect(Unit) {
        AppLaunchRequests.requests.collect { request ->
            when (request) {
                is AppLaunchRequests.OpenEditTxn -> {
                    switchTo(0)
                    pendingEditTxnId = request.txnId
                }
                AppLaunchRequests.OpenPhotoReview -> {
                    searchOpen = false
                    showAddTransaction = false
                    backStack.removeAll { it != ScreenMain }
                    (context.applicationContext as com.zhaoyi.shizhang.ShizhangApp).photoTask.show()
                    switchTo(0)
                }
                is AppLaunchRequests.OpenSharedImage -> {
                    searchOpen = false
                    ledgerMultiSelect = false
                    ledgerSelected.clear()
                    backStack.removeAll { it != ScreenMain }
                    sharedBillPhoto = request.uri
                    switchTo(0)
                }
            }
        }
    }
    // 「问问」页是否要接收可见性事件：只在页面停稳、且确实切到/切离第 2 页时才变化，
    // 避免把 pagerState.currentPage 直接塞进 pager content（滚动中每帧都读，造成整页重组）。
    val settledPage by remember { derivedStateOf { pagerState.settledPage } }
    val surfaceColor = MiuixTheme.colorScheme.surface
    val homeBackdrop = rememberLayerBackdrop(backgroundColor = surfaceColor)
    fun pushPage(from: ScreenRoute, destination: ScreenRoute) {
        if (backStack.lastOrNull() == from) backStack.add(destination)
    }

    fun popPage(page: ScreenRoute) {
        if (backStack.size > 1 && backStack.last() == page) backStack.removeAt(backStack.lastIndex)
    }

    NavDisplay(
        backStack = backStack,
        onBack = {
            when {
                ledgerMultiSelect -> { ledgerMultiSelect = false; ledgerSelected.clear() }
                backStack.size > 1 -> backStack.removeAt(backStack.lastIndex)
                else -> (context as? android.app.Activity)?.finish()
            }
        },
        // 与旧版 NavDisplayTransitionEffects.Default 等价：开启圆角裁剪、按设备屏幕圆角取值、暗化 0.5
        effects = NavDisplayEffects(cornerClipRadius = rememberNavSystemCornerRadius()),
    ) {
        entry<ScreenMain> {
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
                                        ActionSpec("取消", AppIcons.Close, { ledgerMultiSelect = false; ledgerSelected.clear() }),
                                        ActionSpec(
                                            "删除(${ledgerSelected.size})",
                                            AppIcons.Delete,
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
                                        GlassNavigationItem(AppIcons.AfterSalesPolicy, label = "记账"),
                                        GlassNavigationItem(AppIcons.AppData, label = "报表"),
                                        GlassNavigationItem(AppIcons.Ai, label = "问问"),
                                        GlassNavigationItem(AppIcons.AppSettings, label = "设置"),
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
                                                imageVector = AppIcons.Add,
                                                contentDescription = "记一笔",
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    },
                ) { innerPadding ->
                    // GlassDialog needs the Scaffold overlay host, including for errors and review.
                    val photoPicker = rememberBillPhotoPicker(
                        backdrop = homeBackdrop,
                        canReview = settledPage == 0 && selectedTab == 0 && !searchOpen && !showAddTransaction &&
                            backStack.lastOrNull() == ScreenMain,
                        insert = viewModel::insertNow,
                        sharedImage = sharedBillPhoto,
                        onSharedImageHandled = { if (sharedBillPhoto == it) sharedBillPhoto = null },
                    )
                    Box(Modifier.fillMaxSize().layerBackdrop(homeBackdrop)) {
                    // 多选状态下，安卓返回键先退出多选，而不是直接退出 App
                    BackHandler(enabled = ledgerMultiSelect) {
                        ledgerMultiSelect = false; ledgerSelected.clear()
                    }
                    HorizontalPager(
                        state = pagerState,
                        // 搜索是叠加层：不禁用滑动的话可以在搜索态下切页，搜索页会盖到别的页上
                        userScrollEnabled = !searchOpen,
                        // Do not retain off-screen charts and backdrop layers at rest.
                        beyondViewportPageCount = 0,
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
                                onBillPhotoClick = photoPicker.open,
                                recognizingPhoto = photoPicker.busy,
                                canRelease = {
                                    settledPage == 0 && selectedTab == 0 && !pagerState.isScrollInProgress &&
                                        backStack.lastOrNull() == ScreenMain && !searchOpen && !showAddTransaction &&
                                        !ledgerMultiSelect && pendingEditTxnId == null && sharedBillPhoto == null &&
                                        !photoPicker.picking && !viewModel.hasPendingWrites
                                },
                            )
                            1 -> ReportPage(
                                viewModel = viewModel,
                                bottomPadding = homeBottomPadding,
                            )
                            2 -> AskPage(
                                // 用 settledPage 而非 currentPage：后者在滚动过程中每帧都可能变化，
                                // 会让 AskPage 在整段翻页动画里持续重组；settledPage 只在停稳后更新。
                                isVisible = settledPage == 2,
                                onInsert = { viewModel.insertNow(it) },
                                onUpdate = { viewModel.updateNow(it) },
                                onDelete = { viewModel.deleteNow(it) },
                            )
                            3 -> SettingsPage(
                                onAboutClick = { pushPage(ScreenMain, ScreenAbout) },
                                onPermissionCheckClick = { pushPage(ScreenMain, ScreenPermissionCheck) },
                                onWebDavBackupClick = { pushPage(ScreenMain, ScreenWebDav) },
                                onThemeChange = onThemeChange,
                                refreshKey = 0,
                                showBack = false,
                                bottomPadding = homeBottomPadding,
                                islandMode = islandMode,
                                onIslandModeChange = onIslandModeChange,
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
                        // 在 lambda 内收集：只有搜索层展开时才会订阅，账单变化不再重组整个 Pager
                        val transactions by viewModel.transactions.collectAsStateWithLifecycle()
                        val q = query.trim()
                        val results = remember(q, transactions) {
                            val numeric = q.all { it.isDigit() || it == '.' || it == ',' }
                            if (q.isEmpty()) emptyList() else transactions.filter { t ->
                                t.note?.contains(q, ignoreCase = true) == true ||
                                    t.category.contains(q, ignoreCase = true) ||
                                    (numeric && "%.2f".format(t.amount).contains(q))
                            }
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
            AboutPage(onBack = { popPage(ScreenAbout) }, onLicenseClick = { pushPage(ScreenAbout, ScreenLicense) })
        }
        entry<ScreenLicense> {
            LicensePage(onBack = { popPage(ScreenLicense) })
        }
        entry<ScreenWebDav> {
            WebDavBackupPage(onBack = { popPage(ScreenWebDav) })
        }
        entry<ScreenPermissionCheck> {
            PermissionCheckPage(onBack = { popPage(ScreenPermissionCheck) })
        }
    }
}

private data class ActionSpec(
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val onClick: () -> Unit,
    val enabled: Boolean = true
)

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
