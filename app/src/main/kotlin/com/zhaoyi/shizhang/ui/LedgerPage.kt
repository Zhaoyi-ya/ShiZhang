package com.zhaoyi.shizhang.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.zhaoyi.shizhang.data.Transaction
import com.zhaoyi.shizhang.data.TransactionType
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import androidx.compose.foundation.combinedClickable
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private class DaySummary {
    val rows = mutableListOf<Transaction>()
    var income = 0.0
    var expense = 0.0
}

@Composable
fun LedgerPage(
    viewModel: MainViewModel,
    bottomPadding: androidx.compose.ui.unit.Dp = 72.dp,
    multiSelect: Boolean = false,
    selectedIds: androidx.compose.runtime.snapshots.SnapshotStateList<String> = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateListOf() },
    onEnterMultiSelect: (String) -> Unit = {},
    pendingEditTxnId: String? = null,
    onConsumePendingEdit: () -> Unit = {},
    searchExpanded: Boolean = false,
    onSearchClick: () -> Unit = {},
    onBillPhotoClick: () -> Unit,
    recognizingPhoto: Boolean,
    canRelease: () -> Boolean,
) {
    val (transactions, statistics) = viewModel.ledger.collectAsStateWithLifecycle().value
    var editingTx by remember { mutableStateOf<Transaction?>(null) }
    var showEditTx by remember { mutableStateOf(false) }
    val host = androidx.activity.compose.LocalActivity.current as? com.zhaoyi.shizhang.MainActivity
    val canReleaseNow by androidx.compose.runtime.rememberUpdatedState(canRelease)
    androidx.compose.runtime.DisposableEffect(host) {
        host?.idleLedger = { !showEditTx && canReleaseNow() }
        onDispose { host?.idleLedger = null }
    }

    // 通知可能早于 Room 首次推送，也可能指向已删除的账单。
    LaunchedEffect(pendingEditTxnId) {
        val id = pendingEditTxnId ?: return@LaunchedEffect
        val tx = viewModel.transactionById(id)
        if (tx != null) {
            editingTx = tx
            showEditTx = true
        } else if (host != null) {
            android.widget.Toast.makeText(host, "账单已不存在", android.widget.Toast.LENGTH_SHORT).show()
        }
        onConsumePendingEdit()
    }

    val zone = java.time.ZoneId.systemDefault()
    val today = java.time.LocalDate.now(zone)
    val dayFormat = remember { java.time.format.DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.getDefault()) }
    // 保持 Room 已按日期倒序排列的顺序。
    val dayGroups = remember(transactions, statistics, zone) {
        val groups = linkedMapOf<java.time.LocalDate, DaySummary>()
        for (t in transactions) {
            val day = t.day(zone)
            val group = groups.getOrPut(day) { DaySummary() }
            group.rows.add(t)
        }
        for (t in statistics) {
            val group = groups.getValue(t.day(zone))
            if (t.type == TransactionType.INCOME) group.income += t.amount else group.expense += t.amount
        }
        groups
    }
    val todayExpense = dayGroups[today]?.expense ?: 0.0
    val (income, expense) = remember(dayGroups, today) {
        var received = 0.0
        var spent = 0.0
        for ((day, group) in dayGroups) {
            if (day.year == today.year && day.month == today.month) {
                received += group.income
                spent += group.expense
            }
        }
        received to spent
    }

    val scrollBehavior = MiuixScrollBehavior()
    val listState = rememberLazyListState()

    val surfaceColor = MiuixTheme.colorScheme.surface
    val backdrop = if (isRuntimeShaderSupported()) {
        rememberLayerBackdrop(backgroundColor = surfaceColor)
    } else null
    // 顶栏在搜索态淡出，与 MainScreen 的覆盖层共享同一个 expanded 状态
    val topBarAlpha = rememberGlassSearchBarAlpha(searchExpanded)

    Scaffold(
        topBar = {
            CollapseTopBar(
                title = "记账",
                scrollBehavior = scrollBehavior,
                listState = listState,
                backdrop = backdrop,
                modifier = Modifier.glassSearchBarTransition(searchExpanded) { topBarAlpha.value },
            ) {
                if (!searchExpanded) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassIconButton(onClick = onBillPhotoClick) {
                            if (recognizingPhoto) {
                                top.yukonga.miuix.kmp.basic.CircularProgressIndicator(size = 22.dp)
                            } else {
                                Icon(AppIcons.Album, "从相册识别账单", Modifier.size(28.dp))
                            }
                        }
                        GlassIconButton(onClick = onSearchClick) {
                            Icon(AppIcons.Search, "搜索", Modifier.size(28.dp))
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        PageContent(backdrop, Modifier.graphicsLayer { alpha = topBarAlpha.value }) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().pageScroll(scrollBehavior),
                overscrollEffect = null,
                contentPadding = PaddingValues(
                    top = innerPadding.calculateTopPadding(),
                    bottom = bottomPadding + 24.dp
                )
            ) {
                item {
                    SummaryCard(
                        todayExpense = todayExpense,
                        monthExpense = expense,
                        monthIncome = income,
                        modifier = Modifier.fillMaxWidth().padding(16.dp)
                    )
                }
                if (transactions.isEmpty()) {
                    item {
                        Text(
                            "还没有记账，点右下角 + 记一笔",
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(top = 48.dp, start = 32.dp, end = 32.dp)
                        )
                    }
                } else {
                    // 一天一张卡片：日期与当日收支作为卡片头部，当日流水收进同一张卡
                    dayGroups.forEach { (day, group) ->
                        item(key = "day_$day") {
                            DayCard(
                                dayLabel = day.format(dayFormat),
                                dayIncome = group.income,
                                dayExpense = group.expense,
                                list = group.rows,
                                multiSelect = multiSelect,
                                selectedIds = selectedIds,
                                onEnterMultiSelect = onEnterMultiSelect,
                                onEdit = { editingTx = it; showEditTx = true },
                            )
                        }
                    }
                }
            }
        }
        AddTransactionDialog(
            show = showEditTx,
            backdrop = backdrop,
            editing = editingTx,
            onDismiss = { showEditTx = false },
            onDismissFinished = { editingTx = null },
            onAdd = { updated ->
                viewModel.updateTransaction(updated)
                showEditTx = false
            },
        )
    }
}

@Composable
private fun SummaryCard(todayExpense: Double, monthExpense: Double, monthIncome: Double, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
        insideMargin = PaddingValues(16.dp),
        colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
        pressFeedbackType = PressFeedbackType.Tilt,
    ) {
        Column {
            Text("今日支出（元）", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            Spacer(Modifier.height(4.dp))
            Text("¥%.2f".format(todayExpense), style = MiuixTheme.textStyles.title1, color = MiuixTheme.colorScheme.onBackground)
            Spacer(Modifier.height(12.dp))
            HorizontalDivider()
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("本月支出（元）", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    Spacer(Modifier.height(4.dp))
                    Text("¥%.2f".format(monthExpense), style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onBackground)
                }
                Column(Modifier.weight(1f)) {
                    Text("本月收入（元）", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    Spacer(Modifier.height(4.dp))
                    Text("¥%.2f".format(monthIncome), style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onBackground)
                }
            }
        }
    }
}

/**
 * 一天一张卡片。卡片头部是日期 + 当日收支合计，下面是当日全部流水。
 * insideMargin 设为 0，由每一行自己带内边距，这样行的点击区域能铺满整张卡的宽度。
 */
@Composable
private fun DayCard(
    dayLabel: String,
    dayIncome: Double,
    dayExpense: Double,
    list: List<Transaction>,
    multiSelect: Boolean,
    selectedIds: androidx.compose.runtime.snapshots.SnapshotStateList<String>,
    onEnterMultiSelect: (String) -> Unit,
    onEdit: (Transaction) -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 12.dp),
        cornerRadius = 16.dp,
        insideMargin = PaddingValues(0.dp),
        colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                dayLabel,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
            )
            Text(
                "支${"%.2f".format(dayExpense)} 收${"%.2f".format(dayIncome)}",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
            )
        }
        // 只在日期头部与账单内容之间保留一条分界线，账单行之间不再分隔
        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
        list.forEach { t ->
            TransactionRow(
                t,
                onClick = {
                    if (multiSelect) {
                        if (t.id in selectedIds) selectedIds.remove(t.id) else selectedIds.add(t.id)
                    } else {
                        onEdit(t)
                    }
                },
                onLongPress = { if (!multiSelect) onEnterMultiSelect(t.id) },
                selected = t.id in selectedIds,
                showCheckbox = multiSelect,
                onToggleSelect = {
                    if (t.id in selectedIds) selectedIds.remove(t.id)
                    else selectedIds.add(t.id)
                }
            )
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
internal fun TransactionRow(
    t: Transaction,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    selected: Boolean,
    showCheckbox: Boolean,
    onToggleSelect: () -> Unit
) {
    val isIncome = t.type == TransactionType.INCOME
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val visual = categoryVisual(t.category)
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(visual.color.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = visual.icon,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = visual.color
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t.category, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onBackground)
            Spacer(Modifier.height(2.dp))
            val sub = if (t.note.isNullOrBlank()) t.category else t.note
            val subText = (if (t.excluded) "不计统计 · " else if (t.refundOf != null) "关联退款 · " else "") + "${timeFmt.format(Date(t.date))} | $sub"
            Text(subText, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        val sign = if (isIncome) "+" else "-"
        val color = if (isIncome) Color(0xFF43A047) else Color(0xFFE53935)
        Text("$sign¥%.2f".format(t.amount), style = MiuixTheme.textStyles.body2, color = color)
        if (showCheckbox) {
            Spacer(Modifier.width(8.dp))
            Checkbox(state = if (selected) ToggleableState.On else ToggleableState.Off, onClick = onToggleSelect)
        }
    }
}
