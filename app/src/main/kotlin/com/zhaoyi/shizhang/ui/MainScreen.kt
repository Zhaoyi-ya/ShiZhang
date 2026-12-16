package com.zhaoyi.shizhang.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle

import android.net.Uri
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zhaoyi.shizhang.Prefs
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationBarDefaults
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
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
private data object ScreenSettings : ScreenRoute
private data object ScreenCategories : ScreenRoute
private data object ScreenRecurring : ScreenRoute
private data object ScreenRules : ScreenRoute
private data object ScreenRefunds : ScreenRoute
private data object ScreenYear : ScreenRoute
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
    val pagerState = rememberPagerState(pageCount = { 5 })
    val scope = rememberCoroutineScope()
    var showAddTransaction by remember { mutableStateOf(false) }
    // 搜索是整页覆盖层，状态放在首页顶层：放在 pager 子页里会跟着页面复用/焦点跑偏
    var searchOpen by remember { mutableStateOf(false) }
    // 点击「记一笔」通知后，需要打开的账单 id（交给 LedgerPage 的 LaunchedEffect 去弹编辑面板）
    var pendingEditTxnId by remember { mutableStateOf<String?>(null) }
    var sharedBillPhoto by remember { mutableStateOf<Uri?>(null) }
    val prefs = remember { Prefs.get(context, Prefs.Category.GENERAL) }
    var islandMode by remember { mutableStateOf(prefs.getString("island_mode", "xiaomi") ?: "xiaomi") }
    val onIslandModeChange: (String) -> Unit = { v ->
        islandMode = v
        prefs.edit().putString("island_mode", v).apply()
    }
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
    var pendingDeletion by remember { mutableStateOf(emptyList<String>()) }
    var deletionCount by remember { mutableIntStateOf(0) }
    var changeCategory by remember { mutableStateOf(false) }
    var ledgerMultiSelect by remember { mutableStateOf(false) }
    val ledgerSelected = remember { mutableStateListOf<String>() }

    fun exitLedgerSelection() {
        pendingDeletion = emptyList()
        changeCategory = false
        ledgerMultiSelect = false
        ledgerSelected.clear()
    }

    // ---- Miuix Nav 页面导航栈 ----
    val backStack = remember { mutableStateListOf<NavKey>(ScreenMain) }
    LaunchedEffect(Unit) {
        AppLaunchRequests.requests.collect { request ->
            when (request) {
                is AppLaunchRequests.OpenEditTxn -> {
                    searchOpen = false
                    exitLedgerSelection()
                    showAddTransaction = false
                    backStack.removeAll { it != ScreenMain }
                    switchTo(0)
                    pendingEditTxnId = request.txnId
                }
                AppLaunchRequests.OpenBackup -> {
                    if (backStack.lastOrNull() != ScreenWebDav) backStack.add(ScreenWebDav)
                }
                AppLaunchRequests.OpenPhotoReview -> {
                    exitLedgerSelection()
                    searchOpen = false
                    showAddTransaction = false
                    backStack.removeAll { it != ScreenMain }
                    (context.applicationContext as com.zhaoyi.shizhang.ShizhangApp).photoTask.show()
                    switchTo(0)
                }
                is AppLaunchRequests.OpenSharedImage -> {
                    searchOpen = false
                    exitLedgerSelection()
                    backStack.removeAll { it != ScreenMain }
                    sharedBillPhoto = request.uri
                    switchTo(0)
                }
            }
        }
    }
    // 仅在翻页停稳后更新可见性，避免滚动期间重组整个 Pager。
    val settledPage by remember { derivedStateOf { pagerState.settledPage } }
    val surfaceColor = MiuixTheme.colorScheme.surface
    val homeBackdrop = rememberLayerBackdrop(backgroundColor = surfaceColor)
    fun pushPage(from: ScreenRoute, destination: ScreenRoute) {
        if (backStack.lastOrNull() == from) backStack.add(destination)
    }

    fun popPage(page: ScreenRoute) {
        if (backStack.size > 1 && backStack.last() == page) backStack.removeAt(backStack.lastIndex)
    }

    // 在 NavDisplay 及弹层之前注册，弹层优先消费返回，二级页由 NavDisplay 退栈。
    BackHandler(enabled = backStack.size == 1 && (ledgerMultiSelect || selectedTab != 0)) {
        if (ledgerMultiSelect) {
            exitLedgerSelection()
        } else {
            switchTo(0)
        }
    }

    NavDisplay(
        backStack = backStack,
        onBack = {
            if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
        },
        effects = NavDisplayEffects(cornerClipRadius = rememberNavSystemCornerRadius()),
    ) {
        entry<ScreenMain> {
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
                                    ActionSpec("取消", AppIcons.Close, { exitLedgerSelection() }),
                                    ActionSpec("改分类", AppIcons.AppData, { changeCategory = true },
                                        enabled = ledgerSelected.isNotEmpty()),
                                    ActionSpec(
                                        "删除(${ledgerSelected.size})",
                                        AppIcons.Delete,
                                        {
                                            pendingDeletion = ledgerSelected.toList()
                                            deletionCount = pendingDeletion.size
                                        },
                                        enabled = ledgerSelected.isNotEmpty()
                                    )
                                )
                            )
                            else -> GlassNavigationBar(
                                // OS4 玻璃导航栏：五个 tab 等宽，右侧「+」作为独立尾部操作。
                                // 背景采样源是 Scaffold 内容层的 homeBackdrop，不在采样范围内。
                                items = listOf(
                                    GlassNavigationItem(AppIcons.AfterSalesPolicy, label = "记账"),
                                    GlassNavigationItem(AppIcons.Calendar, label = "日历"),
                                    GlassNavigationItem(AppIcons.AppData, label = "报表"),
                                    GlassNavigationItem(AppIcons.Ai, label = "问问"),
                                    GlassNavigationItem(AppIcons.Profile, label = "我的"),
                                ),
                                selectedIndex = selectedTab,
                                onSelect = { if (!searchOpen) switchTo(it) },
                                backdrop = homeBackdrop,
                                // 官方示例用 24dp：不写 modifier 会撑满屏幕两边
                                modifier = Modifier.padding(horizontal = 12.dp),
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
                DeleteConfirmation(
                    show = pendingDeletion.isNotEmpty() && ledgerMultiSelect,
                    backdrop = homeBackdrop,
                    title = "删除 $deletionCount 笔账单？",
                    summary = "删除后无法撤销。",
                    onDismiss = { pendingDeletion = emptyList() },
                ) {
                    viewModel.deleteTransactions(pendingDeletion)
                    exitLedgerSelection()
                }
                if (changeCategory && ledgerMultiSelect) {
                    BatchCategory(viewModel, ledgerSelected.toList(), homeBackdrop) { done ->
                        changeCategory = false
                        if (done) exitLedgerSelection()
                    }
                }
                val photoPicker = rememberBillPhotoPicker(
                    backdrop = homeBackdrop,
                    canReview = settledPage == 0 && selectedTab == 0 && !searchOpen && !showAddTransaction && !ledgerMultiSelect &&
                        backStack.lastOrNull() == ScreenMain,
                    sharedImage = sharedBillPhoto,
                    onSharedImageHandled = { if (sharedBillPhoto == it) sharedBillPhoto = null },
                )
                Box(Modifier.fillMaxSize().layerBackdrop(homeBackdrop)) {
                    HorizontalPager(
                        state = pagerState,
                        // 搜索和多选都属于记账页，操作时锁定当前标签。
                        userScrollEnabled = !searchOpen && !ledgerMultiSelect,
                        beyondViewportPageCount = 0,
                    ) { page ->
                        when (page) {
                            0 -> LedgerPage(
                                viewModel = viewModel,
                                bottomPadding = innerPadding.calculateBottomPadding(),
                                multiSelect = ledgerMultiSelect,
                                selectedIds = ledgerSelected,
                                onEnterMultiSelect = {
                                    ledgerMultiSelect = true
                                    ledgerSelected.add(it)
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
                            1 -> CalendarPage(viewModel, innerPadding.calculateBottomPadding())
                            2 -> ReportPage(
                                viewModel = viewModel,
                                bottomPadding = innerPadding.calculateBottomPadding(),
                            )
                            3 -> AskPage(
                                mainViewModel = viewModel,
                                // 用 settledPage 而非 currentPage：后者在滚动过程中每帧都可能变化，
                                // 会让 AskPage 在整段翻页动画里持续重组；settledPage 只在停稳后更新。
                                isVisible = settledPage == 3,
                                onInsert = { viewModel.insertNow(it) },
                                onUpdate = { viewModel.updateNow(it) },
                                onDelete = { viewModel.deleteNow(it) },
                            )
                            4 -> MinePage(viewModel, innerPadding.calculateBottomPadding(),
                                settings = { pushPage(ScreenMain, ScreenSettings) },
                                categories = { pushPage(ScreenMain, ScreenCategories) },
                                recurring = { pushPage(ScreenMain, ScreenRecurring) },
                                rules = { pushPage(ScreenMain, ScreenRules) },
                                refunds = { pushPage(ScreenMain, ScreenRefunds) },
                                annual = { pushPage(ScreenMain, ScreenYear) },
                            )
                        }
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
                SearchWithFilters(viewModel, searchOpen, onDismissRequest = { searchOpen = false }) { filters, trigger ->
                    GlassSearchOverlay(
                        trailing = trigger,
                        expanded = searchOpen,
                        onDismissRequest = { searchOpen = false },
                        label = "搜索账单",
                    ) { query, searchListState ->
                        // 在 lambda 内收集：只有搜索层展开时才会订阅，账单变化不再重组整个 Pager
                        val (transactions, statistics) = viewModel.ledger.collectAsStateWithLifecycle().value
                        val q = query.trim()
                        val results = remember(q, transactions, filters) { filters.find(transactions, q) }
                        LazyColumn(
                            state = searchListState,
                            modifier = Modifier.fillMaxSize().overScrollVertical(),
                            overscrollEffect = null,
                            contentPadding = PaddingValues(
                                top = 76.dp + WindowInsets.statusBars.asPaddingValues()
                                    .calculateTopPadding(),
                                bottom = 24.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
                            ),
                        ) {
                            if (results.isNotEmpty()) item {
                                val summary = remember(results, statistics) {
                                    val ids = results.mapTo(HashSet()) { it.id }
                                    statistics.filter { it.id in ids }.totals()
                                }
                                Text(summary, style = MiuixTheme.textStyles.footnote1, modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp))
                            }
                            if (results.isNotEmpty()) item {
                                TextButton(text = "多选全部结果（${results.size}）", modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                                    onClick = {
                                        ledgerSelected.clear()
                                        ledgerSelected.addAll(results.map { it.id })
                                        searchOpen = false
                                        ledgerMultiSelect = true
                                    })
                            }
                            if (q.isEmpty() && filters == Filters()) {
                                item {
                                    Text(
                                        "输入备注、分类或金额，多个关键词用空格分隔",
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
        }
        entry<ScreenSettings> {
            SettingsPage(
                vm = viewModel,
                onBack = { popPage(ScreenSettings) },
                onAboutClick = { pushPage(ScreenSettings, ScreenAbout) },
                onPermissionCheckClick = { pushPage(ScreenSettings, ScreenPermissionCheck) },
                onWebDavBackupClick = { pushPage(ScreenSettings, ScreenWebDav) },
                onThemeChange = onThemeChange,
                islandMode = islandMode,
                onIslandModeChange = onIslandModeChange,
            )
        }
        entry<ScreenYear> { AnnualPage(viewModel) { popPage(ScreenYear) } }
        entry<ScreenCategories> { CategoryManager { popPage(ScreenCategories) } }
        entry<ScreenRecurring> { RecurringManager { popPage(ScreenRecurring) } }
        entry<ScreenRules> { KeywordPage { popPage(ScreenRules) } }
        entry<ScreenRefunds> { RefundPage(viewModel) { popPage(ScreenRefunds) } }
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
