package com.zhaoyi.maji.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.zhaoyi.maji.data.Transaction
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import com.zhaoyi.maji.data.categoriesFor
import com.zhaoyi.maji.data.TransactionType
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TextFieldDefaults
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.*
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.preference.ArrowPreference
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.icon.extended.ExpandLess
import top.yukonga.miuix.kmp.icon.extended.ExpandMore
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.glass.GlassDialog
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private const val DATE_PICKER_DAY_RANGE = 20000 // about ±55 years

private fun Calendar.setToStartOfDay(): Calendar {
    set(Calendar.HOUR_OF_DAY, 0)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
    return this
}

private fun Calendar.atStartOfDay(): Calendar = (clone() as Calendar).setToStartOfDay()

private fun dayOffsetBetween(base: Calendar, target: Calendar): Int {
    val msPerDay = 24L * 60 * 60 * 1000
    return ((target.atStartOfDay().timeInMillis - base.atStartOfDay().timeInMillis) / msPerDay).toInt()
}


/**
 * 输入框在玻璃抽屉里的底色。
 *
 * 抽屉的玻璃容器色是 `background`（浅色 #F7F7F7），TextField 默认的 secondaryContainer
 * 是 #F0F0F0、surfaceContainerHighest 是 #E8E8E8 —— 三者只差 7~8 级，再被玻璃模糊一抹，
 * 输入框就等于没有边界。所以要跳到更外一档，并用不透明色，不再叠半透明：
 * 浅色 #E2E2E2（比背景深约 21 级），深色 #3E3E3E（比背景亮约 36 级）。
 */
@Composable
private fun fieldBackground(): Color {
    val isDark = MiuixTheme.colorScheme.background.luminance() < 0.5f
    return if (isDark) Color(0xFF3E3E3E) else Color(0xFFE2E2E2)
}

@Composable
fun AddTransactionDialog(
    show: Boolean,
    backdrop: Backdrop? = null,
    onDismiss: () -> Unit,
    onAdd: (Transaction) -> Unit,
    editing: Transaction? = null,
    onDismissFinished: (() -> Unit)? = null
) {
    var date by remember { mutableStateOf(System.currentTimeMillis()) }
    val initCal = Calendar.getInstance().apply { timeInMillis = date }
    var amountText by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(TransactionType.EXPENSE) }
    var categoryIndex by remember { mutableStateOf(0) }
    var note by remember { mutableStateOf("") }
    val imagePaths = remember { mutableStateListOf<String>() }
    val activeCategories = categoriesFor(type)

    // GlassSegmentedTabRow 要求非空 Backdrop；关闭模糊时用空采样源兜底
    val segBackdrop = backdrop ?: rememberLayerBackdrop {}
    var showDatePicker by remember { mutableStateOf(false) }
    var dateOffset by remember { mutableStateOf(0) }
    var pickHour by remember { mutableStateOf(initCal.get(Calendar.HOUR_OF_DAY)) }
    var pickMinute by remember { mutableStateOf(initCal.get(Calendar.MINUTE)) }
    // 实时跟随滚轮的状态（拖动/惯性过程中即更新，停稳后由 onValueChange 同步到上面的提交值）
    var liveDateOffset by remember { mutableStateOf(0) }
    var liveHour by remember { mutableStateOf(initCal.get(Calendar.HOUR_OF_DAY)) }
    var liveMinute by remember { mutableStateOf(initCal.get(Calendar.MINUTE)) }

    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    val dateDisplayFormat = remember { SimpleDateFormat("M月d日", Locale.getDefault()) }
    val summaryFormat = remember { SimpleDateFormat("yyyy年M月d日 HH:mm", Locale.getDefault()) }

    LaunchedEffect(showDatePicker) {
        if (showDatePicker) {
            val today = Calendar.getInstance().setToStartOfDay()
            val target = Calendar.getInstance().apply { timeInMillis = date }
            dateOffset = dayOffsetBetween(today, target)
            pickHour = target.get(Calendar.HOUR_OF_DAY)
            pickMinute = target.get(Calendar.MINUTE)
            liveDateOffset = dateOffset
            liveHour = pickHour
            liveMinute = pickMinute
        }
    }

    LaunchedEffect(show, editing) {
        if (show) {
            if (editing != null) {
                amountText = if (editing.amount % 1.0 == 0.0) editing.amount.toInt().toString() else editing.amount.toString()
                type = editing.type
                // 旧数据的分类可能不在当前清单里（清单扩充/类型不匹配），不能 coerceAtLeast(0)
                // —— 那会静默把分类改成第一项「餐饮」。先收敛到合法值，再取索引。
                val allowed = categoriesFor(type)
                val safe = com.zhaoyi.maji.data.normalizeCategory(editing.category, type)
                categoryIndex = allowed.indexOf(safe).coerceAtLeast(0)
                note = editing.note ?: ""
                date = editing.date
                imagePaths.clear()
                editing.imagePath?.let { imagePaths.add(it) }
            } else {
                amountText = ""
                type = TransactionType.EXPENSE
                categoryIndex = 0
                note = ""
                date = System.currentTimeMillis()
                imagePaths.clear()
            }
        }
    }

    GlassBottomSheet(
        show = show,
        backdrop = backdrop,
        title = if (editing != null) "编辑记录" else "记一笔",
        startAction = {
            IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
                Icon(MiuixIcons.Light.Close, "关闭", tint = MiuixTheme.colorScheme.onBackground)
            }
        },
        endAction = {
            IconButton(onClick = {
                val amt = amountText.toDoubleOrNull()
                if (amt == null || amt <= 0) return@IconButton
                val t = if (editing != null) {
                    editing.copy(
                        amount = amt,
                        type = type,
                        category = activeCategories[categoryIndex],
                        note = note.takeIf { it.isNotBlank() },
                        imagePath = imagePaths.firstOrNull(),
                        date = date,
                    )
                } else {
                    Transaction(
                        amount = amt,
                        type = type,
                        category = activeCategories[categoryIndex],
                        note = note.takeIf { it.isNotBlank() },
                        imagePath = imagePaths.firstOrNull(),
                        date = date,
                    )
                }
                onAdd(t)
                onDismiss()
            }) { Icon(MiuixIcons.Light.Ok, "保存", tint = MiuixTheme.colorScheme.onBackground) }
        },
        onDismissRequest = onDismiss,
        onDismissFinished = onDismissFinished
    ) {
        Box(Modifier.fillMaxWidth()) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 8.dp)
            ) {
                Spacer(Modifier.height(4.dp))
                GlassSegmentedTabRow(
                    tabs = listOf("支出", "收入"),
                    selectedIndex = if (type == TransactionType.EXPENSE) 0 else 1,
                    onSelect = {
                        type = if (it == 0) TransactionType.EXPENSE else TransactionType.INCOME
                        categoryIndex = 0
                    },
                    backdrop = segBackdrop,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                TextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = "金额",
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                    // 玻璃弹窗里的输入框默认底色与玻璃面同色系，会糊在一起
                    colors = TextFieldDefaults.textFieldColors(
                            backgroundColor = fieldBackground(),
                        ),
                )
                Spacer(Modifier.height(10.dp))
                var categoryExpanded by remember { mutableStateOf(false) }
                Card(
                    colors = CardDefaults.defaultColors(color = fieldBackground()),
                ) {
                    // 照搬官方示例 "Click to expand a Switch" 的写法：
                    // 一行可点，AnimatedVisibility(fadeIn + expandVertically) 向下展开，
                    // 分类项用 BasicComponent 承载图标 + 名称。
                    BasicComponent(
                        title = "分类",
                        summary = activeCategories[categoryIndex],
                        startAction = {
                            val v = categoryVisual(activeCategories[categoryIndex])
                            Icon(
                                imageVector = v.icon,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                                tint = v.color,
                            )
                        },
                        endActions = {
                            Icon(
                                imageVector = if (categoryExpanded) MiuixIcons.ExpandLess else MiuixIcons.ExpandMore,
                                contentDescription = if (categoryExpanded) "收起" else "展开",
                                tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                            )
                        },
                        onClick = { categoryExpanded = !categoryExpanded },
                    )
                    AnimatedVisibility(
                        visible = categoryExpanded,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically(),
                    ) {
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            maxItemsInEachRow = 4,
                        ) {
                            activeCategories.forEachIndexed { i, cat ->
                                val v = categoryVisual(cat)
                                val selected = i == categoryIndex
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            categoryIndex = i
                                            categoryExpanded = false
                                        }
                                        .padding(vertical = 6.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(CircleShape)
                                            .background(
                                                v.color.copy(alpha = if (selected) 0.28f else 0.14f),
                                            )
                                            // 选中项加一圈主色描边，和未选中拉开差别
                                            .then(
                                                if (selected) {
                                                    Modifier.border(
                                                        width = 2.dp,
                                                        color = MiuixTheme.colorScheme.primary,
                                                        shape = CircleShape,
                                                    )
                                                } else {
                                                    Modifier
                                                },
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = v.icon,
                                            contentDescription = null,
                                            modifier = Modifier.size(22.dp),
                                            tint = v.color,
                                        )
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = cat,
                                        style = MiuixTheme.textStyles.footnote1,
                                        color = if (selected) {
                                            MiuixTheme.colorScheme.primary
                                        } else {
                                            MiuixTheme.colorScheme.onSurfaceVariantSummary
                                        },
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Card(
                    onClick = { showDatePicker = true },
                    colors = CardDefaults.defaultColors(color = fieldBackground()),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("日期", style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                        Text(dateFormat.format(Date(date)), style = MiuixTheme.textStyles.body1, color = MiuixTheme.colorScheme.onSurface)
                    }
                }
                Spacer(Modifier.height(10.dp))
                TextField(
                    value = note,
                    onValueChange = { note = it },
                    label = "备注（选填）",
                    singleLine = false,
                    modifier = Modifier.fillMaxWidth(),
                    colors = TextFieldDefaults.textFieldColors(
                            backgroundColor = fieldBackground(),
                        ),
                )
                if (imagePaths.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("已附 ${imagePaths.size} 张截图（后续可用于识别）", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    val summaryText = remember(liveDateOffset, liveHour, liveMinute) {
        val cal = Calendar.getInstance().setToStartOfDay().apply { add(Calendar.DAY_OF_MONTH, liveDateOffset) }
        cal.set(Calendar.HOUR_OF_DAY, liveHour)
        cal.set(Calendar.MINUTE, liveMinute)
        summaryFormat.format(cal.time)
    }

    GlassDialog(
        show = showDatePicker,
        backdrop = backdrop,
        title = "选择时间",
        onDismissRequest = { showDatePicker = false },
        onDismissFinished = {}
    ) {
        Column(Modifier.fillMaxWidth()) {
            // 标题下方的总览直接放在 content 里，随滚轮实时刷新（WindowDialog 的 summary 参数只在弹窗打开时快照一次）
            Text(
                text = summaryText,
                style = MiuixTheme.textStyles.subtitle,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp)
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
            ) {
                Column(Modifier.width(150.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    LiveNumberPicker(
                        value = dateOffset,
                        onValueChange = { dateOffset = it },
                        onScrolling = { liveDateOffset = it },
                        range = -DATE_PICKER_DAY_RANGE..DATE_PICKER_DAY_RANGE,
                        label = { offset ->
                            val cal = Calendar.getInstance().setToStartOfDay().apply { add(Calendar.DAY_OF_MONTH, offset) }
                            dateDisplayFormat.format(cal.time)
                        },
                        textStyle = MiuixTheme.textStyles.body2,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Column(Modifier.width(60.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    LiveNumberPicker(value = pickHour, onValueChange = { pickHour = it }, onScrolling = { liveHour = it }, range = 0..23, textStyle = MiuixTheme.textStyles.body2, modifier = Modifier.fillMaxWidth())
                }
                Column(Modifier.width(60.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    LiveNumberPicker(value = pickMinute, onValueChange = { pickMinute = it }, onScrolling = { liveMinute = it }, range = 0..59, textStyle = MiuixTheme.textStyles.body2, modifier = Modifier.fillMaxWidth())
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp, top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(
                    text = "取消",
                    onClick = { showDatePicker = false },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColors()
                )
                Spacer(Modifier.width(20.dp))
                TextButton(
                    text = "确定",
                    onClick = {
                        val c = Calendar.getInstance().setToStartOfDay()
                        c.add(Calendar.DAY_OF_MONTH, dateOffset)
                        c.set(Calendar.HOUR_OF_DAY, pickHour)
                        c.set(Calendar.MINUTE, pickMinute)
                        c.set(Calendar.SECOND, 0)
                        c.set(Calendar.MILLISECOND, 0)
                        date = c.timeInMillis
                        showDatePicker = false
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary()
                )
            }
        }
    }
}

