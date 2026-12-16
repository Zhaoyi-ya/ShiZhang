package com.zhaoyi.shizhang.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zhaoyi.shizhang.data.Transaction
import com.zhaoyi.shizhang.data.TransactionType
import java.time.Instant
import java.time.LocalDate
import java.time.Year
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.sqrt
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassMotion
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal fun Transaction.day(zone: ZoneId) = Instant.ofEpochMilli(date).atZone(zone).toLocalDate()

private data class Amounts(val income: Double, val expense: Double)

private fun List<Transaction>.amounts(): Amounts {
    var income = 0.0
    var expense = 0.0
    for (row in this) {
        if (row.excluded) continue
        if (row.type == TransactionType.INCOME) income += row.amount else expense += row.amount
    }
    return Amounts(income, expense)
}

internal fun List<Transaction>.totals(): String {
    val (income, expense) = amounts()
    return "收入 ¥%.2f    支出 ¥%.2f".format(income, expense)
}

private fun compact(value: Double) = when {
    value == 0.0 -> ""
    value >= 10000 -> "%.1f万".format(value / 10000)
    value >= 1000 -> "%.1fk".format(value / 1000)
    value % 1.0 == 0.0 -> value.toInt().toString()
    else -> "%.2f".format(value)
}

@Composable
internal fun CalendarPage(model: MainViewModel, bottomBarPadding: Dp) {
    val (rows, statistics) = model.ledger.collectAsStateWithLifecycle().value
    val zone = ZoneId.systemDefault()
    var today by remember { mutableStateOf(LocalDate.now()) }
    LifecycleResumeEffect(Unit) {
        today = LocalDate.now()
        onPauseOrDispose {}
    }

    var epoch by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }
    val selected = LocalDate.ofEpochDay(epoch)
    val month = YearMonth.from(selected)
    val range = remember(month, zone) {
        val first = month.atDay(1)
        first.atStartOfDay(zone).toInstant().toEpochMilli() until
            first.plusMonths(1).atStartOfDay(zone).toInstant().toEpochMilli()
    }
    // 明细可编辑原账单，日历金额使用已抵扣退款的统计数据。
    val entries = remember(rows, range, zone) {
        rows.asSequence().filter { it.date in range }.groupBy { it.day(zone) }
    }
    val summary = remember(statistics, range, zone) {
        statistics.asSequence().filter { it.date in range }.groupBy { it.day(zone) }
            .mapValues { (_, day) -> day.amounts() }
    }

    var showPicker by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Transaction?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    LedgerSection(
        title = "日历",
        bottomBarPadding = bottomBarPadding,
        floatingAction = {
            TodayButton(visible = selected != today) {
                today = LocalDate.now()
                epoch = today.toEpochDay()
            }
        },
        overlay = { backdrop ->
            AddTransactionDialog(
                show = showEditor,
                backdrop = backdrop,
                editing = editing,
                onDismiss = { showEditor = false },
                onDismissFinished = { editing = null },
                onAdd = { updated ->
                    model.updateTransaction(updated)
                    showEditor = false
                },
            )
            if (showPicker) {
                MonthPicker(month, backdrop, onDismiss = { showPicker = false }) {
                    epoch = it.atDay(1).toEpochDay()
                    showPicker = false
                }
            }
        },
    ) {
        item {
            MonthGrid(
                month = month,
                selected = selected,
                today = today,
                summary = summary,
                onPickMonth = { showPicker = true },
                onSelect = { epoch = it.toEpochDay() },
            )
        }
        items(entries[selected].orEmpty(), key = { it.id }) { row ->
            Card(Modifier.fillMaxWidth()) {
                TransactionRow(
                    t = row,
                    onClick = {
                        editing = row
                        showEditor = true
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

@Composable
private fun TodayButton(visible: Boolean, onClick: () -> Unit) {
    // 仅缩放实色圆形，不对带阴影的离屏图层做透明度过渡。
    AnimatedVisibility(
        visible = visible,
        enter = scaleIn(GlassMotion.scaleIn()),
        exit = scaleOut(GlassMotion.navShowHide()),
    ) {
        FloatingActionButton(
            onClick = onClick,
            modifier = Modifier.semantics { contentDescription = "返回今天" },
            shadowElevation = 0.dp,
        ) {
            Text("今", style = MiuixTheme.textStyles.title3, color = MiuixTheme.colorScheme.onPrimary)
        }
    }
}

@Composable
private fun MonthGrid(
    month: YearMonth,
    selected: LocalDate,
    today: LocalDate,
    summary: Map<LocalDate, Amounts>,
    onPickMonth: () -> Unit,
    onSelect: (LocalDate) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onSelect(selected.minusMonths(1)) }) {
                    Icon(AppIcons.ChevronBackward, "上个月")
                }
                Text(
                    "${month.year}年${month.monthValue}月",
                    fontSize = 20.sp,
                    modifier = Modifier.weight(1f).clickable(onClick = onPickMonth).padding(8.dp),
                    textAlign = TextAlign.Center,
                )
                IconButton(onClick = { onSelect(selected.plusMonths(1)) }) {
                    Icon(AppIcons.ChevronForward, "下个月")
                }
            }
            Row(Modifier.padding(vertical = 10.dp)) {
                "一二三四五六日".forEach {
                    Text(
                        it.toString(),
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
            val offset = month.atDay(1).dayOfWeek.value - 1
            val length = month.lengthOfMonth()
            repeat((offset + length + 6) / 7) { week ->
                Row {
                    repeat(7) { column ->
                        val number = week * 7 + column - offset + 1
                        if (number in 1..length) {
                            val date = month.atDay(number)
                            DayCell(
                                date = date,
                                isToday = date == today,
                                isSelected = date == selected,
                                amounts = summary[date],
                                onSelect = onSelect,
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    date: LocalDate,
    isToday: Boolean,
    isSelected: Boolean,
    amounts: Amounts?,
    onSelect: (LocalDate) -> Unit,
    modifier: Modifier,
) {
    val colors = MiuixTheme.colorScheme
    val radius = 14.dp
    val border = if (isSelected) Modifier.squircleBorder(1.5.dp, colors.primary, radius) else Modifier
    IconButton(
        onClick = { onSelect(date) },
        modifier = modifier.then(border).semantics { selected = isSelected },
        cornerRadius = radius,
    ) {
        Column(Modifier.padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                if (isToday) "今" else date.dayOfMonth.toString(),
                fontSize = 16.sp,
                color = if (isToday) colors.primary else colors.onSurface,
            )
            DayAmount(amounts?.expense ?: 0.0, Color(0xFFE53935))
            DayAmount(amounts?.income ?: 0.0, Color(0xFF43A047))
        }
    }
}

@Composable
private fun DayAmount(value: Double, color: Color) {
    Text(compact(value), fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1, color = color)
}

@Composable
private fun MonthPicker(
    month: YearMonth,
    backdrop: Backdrop?,
    onDismiss: () -> Unit,
    select: (YearMonth) -> Unit,
) {
    var year by remember { mutableIntStateOf(month.year) }
    GlassDialog(show = true, backdrop = backdrop, title = "跳转月份", onDismissRequest = onDismiss) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { year-- }) { Icon(AppIcons.ChevronBackward, "上一年") }
                Text("${year}年", modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                IconButton(onClick = { year++ }) { Icon(AppIcons.ChevronForward, "下一年") }
            }
            repeat(4) { row ->
                Row {
                    repeat(3) { column ->
                        val num = row * 3 + column + 1
                        IconButton(
                            onClick = { select(YearMonth.of(year, num)) },
                            modifier = Modifier.weight(1f),
                        ) { Text("${num}月") }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SpendingHeatmap(rows: List<Transaction>, year: Int, changeYear: (Int) -> Unit) {
    val zone = ZoneId.systemDefault()
    val expense = remember(rows, year, zone) {
        val range = yearRange(year)
        rows.filter { it.type == TransactionType.EXPENSE && it.date in range }
            .groupBy { it.day(zone) }.mapValues { (_, list) -> list.sumOf { it.amount } }
    }
    val max = remember(expense) { expense.values.maxOrNull() ?: 0.0 }
    val first = LocalDate.of(year, 1, 1)
    val length = first.lengthOfYear()
    val elapsed = (LocalDate.now().toEpochDay() - first.toEpochDay() + 1).coerceIn(0L, length.toLong())
    var picked by remember(year) { mutableStateOf<LocalDate?>(null) }
    val color = MiuixTheme.colorScheme.primary
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("消费热力图", style = MiuixTheme.textStyles.body1, modifier = Modifier.weight(1f))
                IconButton(onClick = { changeYear(-1) }) { Icon(AppIcons.ChevronBackward, "上一年") }
                Text("${year}年")
                IconButton(onClick = { changeYear(1) }, enabled = year < Year.now().value) {
                    Icon(AppIcons.ChevronForward, "下一年")
                }
            }
            val offset = first.dayOfWeek.value - 1
            val scroll = rememberScrollState()
            LaunchedEffect(year, scroll.maxValue) {
                if (scroll.maxValue != Int.MAX_VALUE) {
                    scroll.scrollTo((scroll.maxValue * (elapsed / length.toDouble())).toInt())
                }
            }
            Row(Modifier.horizontalScroll(scroll), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                repeat((offset + length + 6) / 7) { week ->
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        val monday = first.plusDays((week * 7 - offset).toLong())
                        val showMonth = monday.dayOfMonth <= 7 && monday.year == year
                        Text(if (showMonth) monday.monthValue.toString() else "", fontSize = 10.sp)
                        repeat(7) { i ->
                            val d = monday.plusDays(i.toLong())
                            val amount = expense[d] ?: 0.0
                            val tint = when {
                                d.year != year -> Color.Transparent
                                amount == 0.0 -> MiuixTheme.colorScheme.onSurface.copy(alpha = .08f)
                                else -> color.copy(alpha = .2f + .8f * sqrt(amount / max).toFloat())
                            }
                            Box(
                                Modifier.size(14.dp).clip(RoundedCornerShape(3.dp)).background(tint)
                                    .clickable(enabled = d.year == year) { picked = d },
                            )
                        }
                    }
                }
            }
            val label = picked?.let { "$it · 支出 ¥%.2f".format(expense[it] ?: 0.0) }
                ?: "$year 年支出 ¥%.2f".format(expense.values.sum())
            Text(label, style = MiuixTheme.textStyles.footnote1)
        }
    }
}
