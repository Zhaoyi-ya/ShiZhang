package com.zhaoyi.shizhang.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zhaoyi.shizhang.data.*
import java.time.*
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.glass.*
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.preference.ArrowPreference

@Composable
internal fun KeywordPage(close: () -> Unit) {
    val rules by CategoryRules.rules.collectAsStateWithLifecycle()
    var edit by remember { mutableStateOf<CategoryRule?>(null) }
    var word by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(TransactionType.EXPENSE) }
    var category by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    fun open(rule: CategoryRule?) {
        edit = rule
        word = rule?.keyword.orEmpty()
        type = rule?.type ?: TransactionType.EXPENSE
        category = rule?.category.orEmpty()
        show = true
    }
    LedgerSection("自动分类规则", close, floatingAction = { backdrop ->
        SectionFab(backdrop, "新增规则", onClick = { open(null) })
    }, overlay = { backdrop ->
        val categories = listOf("请选择") + categoriesFor(type)
        val index = categories.indexOf(category).coerceAtLeast(0)
        val used = rules.any { it != edit && it.type == type && it.keyword.equals(word.trim(), ignoreCase = true) }
        GlassBottomSheet(progressiveBlur = true, show = show, backdrop = backdrop, onDismissRequest = { show = false },
            title = if (edit == null) "新增规则" else "编辑规则",
            startAction = { SheetClose { show = false } },
            endAction = {
                val valid = word.isNotBlank() && index > 0 && !used
                SheetConfirm(enabled = valid) {
                    val updated = CategoryRule(word.trim(), type, category, edit?.enabled ?: true)
                    CategoryRules.save(if (edit == null) rules + updated else rules.map { if (it == edit) updated else it })
                    show = false
                }
            }) { padding ->
            Column(Modifier.fillMaxWidth().overScrollVertical()
                .verticalScroll(rememberScrollState(), overscrollEffect = null).padding(padding).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TextField(value = word, onValueChange = { if (it.length <= 60) word = it }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), label = "商品、品牌或门店关键词",
                    colors = TextFieldDefaults.textFieldColors(backgroundColor = fieldBackground()))
                if (used) Text("此类型下已有相同关键词", color = MiuixTheme.colorScheme.error)
                GlassDropdownPreference(title = "收支类型", items = listOf("支出", "收入"), selectedIndex = if (type == TransactionType.EXPENSE) 0 else 1,
                    backdrop = backdrop, onSelectedIndexChange = {
                        type = if (it == 0) TransactionType.EXPENSE else TransactionType.INCOME
                        category = ""
                    })
                GlassDropdownPreference(title = "记入分类", items = categories, selectedIndex = index, backdrop = backdrop,
                    onSelectedIndexChange = { category = categories[it] })
                if (edit != null) TextButton(text = "删除规则", modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColors(color = fieldBackground()), onClick = { confirm = true })
            }
        }
        DeleteConfirmation(
            show = confirm,
            backdrop = backdrop,
            title = "删除这条规则？",
            summary = "已记账的分类会保留。",
            onDismiss = { confirm = false },
        ) {
            CategoryRules.save(rules.filterNot { it == edit })
            confirm = false
            show = false
        }
    }) {
        item {
            Text("新账单按商品、品牌或门店匹配，优先使用较长的关键词。",
                style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(12.dp))
        }
        items(rules) { rule ->
            val valid = rule.category in categoriesFor(rule.type)
            Card(Modifier.fillMaxWidth()) {
                BasicComponent(title = rule.keyword,
                    summary = if (!valid) "原分类已移除，请重新选择" else (if (rule.type == TransactionType.EXPENSE) "支出 · " else "收入 · ") + rule.category,
                    onClick = { open(rule) }, endActions = {
                        Switch(checked = rule.enabled && valid, enabled = valid, onCheckedChange = { value ->
                            CategoryRules.save(rules.map { if (it == rule) it.copy(enabled = value) else it })
                        })
                    })
            }
        }
    }
}

private fun Transaction.describe(): String {
    val time = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA).format(java.util.Date(date))
    return "$time · $category" + (note?.let { "\n$it" } ?: "")
}

@Composable
internal fun RefundPage(model: MainViewModel, close: () -> Unit) {
    val rows = model.ledger.collectAsStateWithLifecycle().value.rows
    val byId = remember(rows) { rows.associateBy { it.id } }
    var all by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Transaction?>(null) }
    var target by remember { mutableStateOf<Transaction?>(null) }
    var query by remember { mutableStateOf("") }
    val refunds = remember(rows, all) { rows.filter {
        it.type == TransactionType.INCOME && !it.excluded && (all || it.refundOf != null || it.category.substringBefore(" › ") == "退款")
    } }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var saving by remember { mutableStateOf(false) }
    fun applyLink(row: Transaction, expense: Transaction?) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                model.associateRefund(row, expense)
                target = null
                selected = null
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                val message = (e as? IllegalArgumentException)?.message ?: "未能保存关联，请重试"
                android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
            } finally { saving = false }
        }
    }
    LedgerSection("退款关联", close, overlay = { backdrop ->
        val row = selected
        val old = byId[row?.refundOf]
        val remaining = remember(rows, row) { rows.refundSums(row?.id) }
        val candidates = remember(row, rows, query) {
            if (row == null) emptyList() else rows.filter {
                it.type == TransactionType.EXPENSE && !it.excluded && it.date <= row.date &&
                    it.amount.toBigDecimal() - (remaining[it.id] ?: java.math.BigDecimal.ZERO) >= row.amount.toBigDecimal() &&
                    (query.isBlank() || it.note.orEmpty().contains(query.trim(), true) || it.category.contains(query.trim(), true) ||
                        it.amount.toString().contains(query.trim()))
            }.sortedByDescending { it.amount == row.amount }
        }
        GlassBottomSheet(progressiveBlur = true, show = row != null && old == null, backdrop = backdrop,
            title = "选择原支出", onDismissRequest = { if (!saving && target == null) selected = null },
            startAction = { SheetClose { selected = null } },
            headerBottomContent = {
                TextField(value = query, onValueChange = { query = it }, label = "搜索备注、分类或金额", singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    colors = TextFieldDefaults.textFieldColors(backgroundColor = fieldBackground()))
            },
        ) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 500.dp).overScrollVertical(),
                overscrollEffect = null,
                contentPadding = PaddingValues(12.dp, padding.calculateTopPadding() + 10.dp, 12.dp, 12.dp),
            ) {
                if (candidates.isEmpty()) item { Text("没有时间早于退款且余额足够的支出") }
                items(candidates, key = { it.id }) { expense ->
                    val available = expense.amount.toBigDecimal() - (remaining[expense.id] ?: java.math.BigDecimal.ZERO)
                    BasicComponent(title = "¥%.2f · 可退 ¥%.2f".format(expense.amount,available), summary = expense.describe(),
                        onClick = { target = expense })
                }
            }
        }
        val purchase = old ?: target
        GlassDialog(show = row != null && purchase != null, backdrop = backdrop,
            title = if (old == null) "确认关联退款？" else "解除退款关联？",
            summary = if (purchase == null || row == null) "" else
                "退款 ¥%.2f · 原支出 ¥%.2f\n".format(row.amount, purchase.amount) + purchase.describe() +
                if (old == null) "\n按原支出日期冲减统计，保留两笔流水。" else "\n解除后两笔流水将分别计入收支。",
            onDismissRequest = { if (!saving) { if (old != null) selected = null; target = null } }) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassDialogButton(onClick = { if (old != null) selected = null; target = null },
                    enabled = !saving, modifier = Modifier.weight(1f)) { Text("取消") }
                GlassDialogButton(onClick = { if (row != null && purchase != null) applyLink(row, if (old == null) purchase else null) },
                    enabled = !saving, role = GlassDialogButtonRole.Primary, modifier = Modifier.weight(1f)) {
                    Text(if (old == null) "确认关联" else "解除关联")
                }
            }
        }
    }) {
        item {
            Card(Modifier.fillMaxWidth()) {
                SwitchPreference(title = "显示全部收入", summary = "可手动选择分类为其他收入的退款",
                    checked = all, onCheckedChange = { all = it })
            }
        }
        if (refunds.isEmpty()) item { SmallTitle(if (all) "没有可关联的收入" else "暂无退款记录") }
        items(refunds, key = { it.id }) { refund ->
            Card(Modifier.fillMaxWidth()) {
                ArrowPreference(title = "¥%.2f · ".format(refund.amount) + if (refund.refundOf != null) "已关联" else "选择原支出",
                    summary = refund.describe(), onClick = { target = null; query = ""; selected = refund })
            }
        }
    }
}
