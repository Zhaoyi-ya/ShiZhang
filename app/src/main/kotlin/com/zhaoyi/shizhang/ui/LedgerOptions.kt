package com.zhaoyi.shizhang.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.zhaoyi.shizhang.data.*
import java.time.*
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.*
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

@Composable
internal fun CategoryManager(close: () -> Unit) {
    var income by rememberSaveable { mutableStateOf(false) }
    val kind = if (income) TransactionType.INCOME else TransactionType.EXPENSE
    val current = categoriesFor(kind)
    val listState = rememberLazyListState()
    val drag = remember(kind, listState) { CategoryDrag(kind, listState) }
    drag.Motion()
    var managing by remember { mutableStateOf(false) }
    var selected by remember(kind) { mutableStateOf(emptySet<String>()) }
    var removing by remember(kind) { mutableStateOf(false) }
    var removalCount by remember(kind) { mutableIntStateOf(0) }
    fun leaveManagement() {
        drag.finish(commit = false)
        selected = emptySet()
        managing = false
    }
    fun toggle(category: String) {
        if (category != "其他" && drag.active == null) {
            selected = if (category in selected) selected - category else selected + category
        }
    }
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        isBackEnabled = managing && !removing,
        onBackCompleted = { leaveManagement() },
    )
    var showEditor by remember(kind) { mutableStateOf(false) }
    var editing by remember(kind) { mutableStateOf<String?>(null) }
    var deleting by remember(kind) { mutableStateOf(false) }
    var name by remember(kind) { mutableStateOf("") }
    var icon by remember(kind) { mutableStateOf("其他") }
    fun open(category: String? = null) {
        editing = category
        name = category.orEmpty()
        icon = category?.let(CustomCategories::icon) ?: "其他"
        showEditor = true
    }

    val original = editing
    val builtIn = original != null && original in defaultCategories(kind)
    val label = name.trim()
    val error = when {
        label.length > 12 -> "分类名称最多 12 个字"
        name.any { !it.isLetterOrDigit() && it != ' ' } -> "请使用文字、数字或空格"
        label != original && (label in current ||
            label !in defaultCategories(kind) && (label in EXPENSE_CATEGORIES || label in INCOME_CATEGORIES)) ->
            "已有同名分类"
        else -> null
    }
    val valid = label.isNotEmpty() && error == null

    LedgerSection("分类管理",
        back = { if (managing) leaveManagement() else close() },
        listState = listState,
        actions = {
            if (managing) {
                val enabled = selected.isNotEmpty()
                GlassIconButton(
                    onClick = {
                        if (enabled) {
                            removalCount = selected.size
                            removing = true
                        }
                    },
                    modifier = Modifier.semantics { if (!enabled) disabled() },
                ) {
                    Icon(AppIcons.Delete, "删除所选分类", Modifier.size(28.dp),
                        tint = if (enabled) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.disabledOnSurface)
                }
            }
        },
        floatingAction = if (managing) null else ({ backdrop ->
            SectionFab(backdrop, "新增分类", onClick = { open() })
        }),
        overlay = { backdrop ->
            DeleteConfirmation(
                show = removing,
                backdrop = backdrop,
                title = "删除所选的 $removalCount 个分类？",
                summary = "历史账单保持原分类，关联的自动分类规则将暂停生效。",
                onDismiss = { removing = false },
            ) {
                CustomCategories.save(kind, current - selected)
                removing = false
                leaveManagement()
            }
            GlassBottomSheet(
                show = showEditor, backdrop = backdrop, progressiveBlur = true,
                title = when {
                    builtIn -> "更换图标"
                    original == null -> "新增分类"
                    else -> "编辑分类"
                },
                onDismissRequest = { showEditor = false },
                startAction = { SheetClose(onClick = { showEditor = false }) },
                endAction = {
                    SheetConfirm(enabled = valid, onClick = {
                        CustomCategories.chooseIcon(label, icon)
                        if (original == null) CustomCategories.save(kind, current + label)
                        else if (label != original) CustomCategories.save(kind, current.map { if (it == original) label else it })
                        showEditor = false
                    })
                },
                headerBottomContent = {
                    val preview = categoryIconVisual(icon)
                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                        if (builtIn && original != null) {
                            BasicComponent(
                                title = original,
                                startAction = { Icon(preview.icon, icon, Modifier.size(24.dp), tint = preview.color) },
                                endActions = {
                                    TextButton(text = "恢复默认", enabled = icon != original,
                                        colors = ButtonDefaults.textButtonColors(color = fieldBackground()),
                                        onClick = { icon = original })
                                },
                            )
                        } else {
                            TextField(
                                value = name, label = "分类名称", singleLine = true,
                                colors = TextFieldDefaults.textFieldColors(backgroundColor = fieldBackground()),
                                leadingIcon = {
                                    Box(Modifier.padding(start = 16.dp, end = 12.dp), contentAlignment = Alignment.Center) {
                                        Icon(preview.icon, icon, Modifier.size(24.dp), tint = preview.color)
                                    }
                                },
                                trailingIcon = if (original == null) null else ({
                                    IconButton(onClick = { deleting = true }) {
                                        Icon(AppIcons.Delete, "移除分类", tint = MiuixTheme.colorScheme.error)
                                    }
                                }),
                                onValueChange = { name = it }, modifier = Modifier.fillMaxWidth(),
                            )
                            if (error != null) {
                                Text(error, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.error)
                            } else if (original != null && label != original) {
                                Text("改名不修改历史账单，已设置的分类规则需重新选择。", style = MiuixTheme.textStyles.footnote1)
                            }
                        }
                    }
                },
            ) { padding ->
                CategoryIconPicker(icon, padding) { icon = it }
            }
            DeleteConfirmation(
                show = deleting,
                backdrop = backdrop,
                title = "移除分类？",
                summary = "历史账单保持原分类，关联的自动分类规则将暂停生效。",
                confirmLabel = "移除",
                onDismiss = { deleting = false },
            ) {
                if (original != null) CustomCategories.save(kind, current - original)
                deleting = false
                showEditor = false
            }
        },
    ) {
        item {
            // 分段控件位于内容采样层内部，使用独立的纯色底避免把自身采样进玻璃材质。
            GlassSegmentedTabRow(
                tabs = listOf("支出", "收入"), selectedIndex = if (income) 1 else 0,
                onSelect = { if (drag.active == null) income = it == 1 },
                backdrop = rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        items(drag.rows, key = { it }) { category ->
            val canRemove = category != "其他"
            Card(
                modifier = with(drag) { Modifier.fillMaxWidth().categoryMotion(this@items, category) },
                showIndication = true,
                onClick = { if (managing) toggle(category) else open(category) },
                onLongPress = if (managing) null else ({ managing = true }),
            ) {
                BasicComponent(
                    title = category,
                    startAction = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (managing) {
                                Checkbox(
                                    state = if (category in selected) ToggleableState.On else ToggleableState.Off,
                                    enabled = canRemove, onClick = { toggle(category) },
                                )
                                Spacer(Modifier.width(12.dp))
                            }
                            CategoryMark(category)
                        }
                    },
                    endActions = {
                        if (!managing) Icon(AppIcons.PreferenceArrow, null)
                        else if (selected.isEmpty()) CategoryHandle(category, drag)
                    },
                )
            }
        }
    }
}

@Composable
private fun CategoryIconPicker(current: String, padding: PaddingValues, onSelect: (String) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(6),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxWidth().heightIn(max = 500.dp).overScrollVertical(),
        overscrollEffect = null,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(12.dp, padding.calculateTopPadding() + 8.dp, 12.dp, 8.dp),
    ) {
        categoryIconGroups.forEach { (group, keys) ->
            item(span = { GridItemSpan(maxLineSpan) }) { SmallTitle(group) }
            items(keys, key = { it }) { key ->
                val visual = categoryIconVisual(key)
                val chosen = key == current
                Box(contentAlignment = Alignment.Center) {
                    IconButton(
                        onClick = { onSelect(key) },
                        modifier = Modifier.sizeIn(maxWidth = 44.dp, maxHeight = 44.dp).fillMaxWidth().aspectRatio(1f).semantics { selected = chosen },
                        backgroundColor = if (chosen) MiuixTheme.colorScheme.primary else fieldBackground(),
                    ) {
                        Icon(visual.icon, key, Modifier.size(24.dp),
                            tint = if (chosen) MiuixTheme.colorScheme.onPrimary else visual.color)
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryMark(name: String) {
    val visual = categoryVisual(name)
    Icon(visual.icon, null, Modifier.size(24.dp), tint = visual.color)
}

@Composable
internal fun RecurringManager(close: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val dao = remember { AppDatabase.getInstance(context).transactionDao() }
    val rules by remember { dao.rules() }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var creating by remember { mutableStateOf(false) }
    var template by remember { mutableStateOf<Transaction?>(null) }
    var remove by remember { mutableStateOf<Recurring?>(null) }
    var until by remember { mutableStateOf("") }
    var freq by remember { mutableIntStateOf(2) }
    var saving by remember { mutableStateOf(false) }
    val zone = ZoneId.systemDefault()
    fun display(t: Long) = Instant.ofEpochMilli(t).atZone(zone).toLocalDate().toString()
    fun write(job: suspend () -> Unit) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                job()
                RecurringWorker.schedule(context)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { android.widget.Toast.makeText(context,"操作失败，请重试",android.widget.Toast.LENGTH_SHORT).show() }
            finally { saving = false }
        }
    }
    LedgerSection("周期记账", close, floatingAction = { backdrop ->
        SectionFab(backdrop, "新增周期账单", onClick = {
            freq = 2
            until = ""
            creating = true
        })
    }, overlay = { backdrop ->
        if (creating) {
            val blank = remember { Transaction(amount = 0.0, type = TransactionType.EXPENSE, category = categoriesFor(TransactionType.EXPENSE).first()) }
            AddTransactionDialog(show = true, backdrop = backdrop, draft = blank, draftTitle = "设置首笔账单",
                onDismiss = { creating = false }, onAdd = { template = it; creating = false })
        }
        template?.let { row ->
            val end = if (until.isBlank()) Long.MAX_VALUE else dateInput(until)?.plusDays(1)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()?.minus(1)
            val valid = end != null && end >= row.date && row.day(zone) >= LocalDate.now()
            GlassDialog(show = true, backdrop = backdrop, title = "设置重复周期",
                summary = if (row.day(zone) < LocalDate.now()) "首笔日期不能早于今天，请重新选择" else "从 ${display(row.date)} 开始，首笔到期后自动入账",
                onDismissRequest = { if (!saving) template = null }) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassDropdownPreference(title = "频率", items = frequencies, selectedIndex = freq, backdrop = backdrop, onSelectedIndexChange = { freq = it })
                    TextField(value = until, colors = TextFieldDefaults.textFieldColors(backgroundColor = fieldBackground()), label = "结束日期 YYYY-MM-DD（选填）", singleLine = true, onValueChange = { if (it.length <= 10) until = it })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(text = "取消", colors = ButtonDefaults.textButtonColors(color = fieldBackground()), modifier = Modifier.weight(1f), onClick = { template = null })
                        TextButton(text = "确认创建", colors = ButtonDefaults.textButtonColorsPrimary(), modifier = Modifier.weight(1f), enabled = valid && !saving, onClick = {
                            write {
                                dao.addRule(Recurring(row, frequencies[freq], row.date, requireNotNull(end)))
                                template = null
                            }
                        })
                    }
                }
            }
        }
        DeleteConfirmation(
            show = remove != null,
            backdrop = backdrop,
            title = "删除周期规则？",
            summary = "已生成的账单会保留。",
            onDismiss = { remove = null },
            enabled = !saving,
        ) {
            remove?.let { rule -> write { dao.deleteRule(rule.item.id); remove = null } }
        }
    }) {
        items(rules, key = { it.item.id }) { rule ->
            val row = rule.item
            val next = if (rule.enabled) rule.next else rule.after(System.currentTimeMillis())
            Card(Modifier.fillMaxWidth()) {
                BasicComponent(title = row.note ?: row.category, startAction = { CategoryMark(row.category) },
                    summary = "${rule.frequency} · ${if (row.type == TransactionType.INCOME) "+" else "−"}¥%.2f".format(row.amount),
                    endActions = { IconButton(onClick = { remove = rule }) { Icon(AppIcons.Delete, "删除规则") } })
                top.yukonga.miuix.kmp.preference.SwitchPreference(
                    title = when {
                        next > rule.until -> "已结束"
                        rule.enabled -> "下次记账 ${display(next)}"
                        else -> "已暂停"
                    }, enabled = !saving && next <= rule.until, checked = rule.enabled,
                    onCheckedChange = { enabled -> write { dao.toggle(row.id, enabled, next) } })
            }
        }
        item { Text("系统可能延后执行，疑似重复会转入待核对。暂停期间不补记。",style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(horizontal = 12.dp)) }
    }
}
