// Popup layering adapted from compose-miuix-ui GlassPage (Apache-2.0).
package com.zhaoyi.shizhang.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.zhaoyi.shizhang.data.*
import java.time.*
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.*
import top.yukonga.miuix.kmp.layout.CascadingPopupDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal fun dateInput(s: String) = runCatching { LocalDate.parse(s.trim()).takeIf { it.year in 1..9999 } }.getOrNull()
internal data class Filters(
    val kind: Int = 0, val low: String = "", val high: String = "",
    val from: String = "", val to: String = "", val groups: Set<String> = emptySet(),
) {
    val start = dateInput(from)
    val end = dateInput(to)
    val min = low.toDoubleOrNull()
    val max = high.toDoubleOrNull()
    val error get() = when {
        from.isNotBlank() && start == null || to.isNotBlank() && end == null -> "日期格式示例 2026-01-31"
        start != null && end != null && start > end -> "开始日期不能晚于结束日期"
        low.isNotBlank() && (min == null || !min.isFinite() || min < 0) ||
            high.isNotBlank() && (max == null || !max.isFinite() || max < 0) -> "请输入有效金额"
        min != null && max != null && min > max -> "最低金额不能大于最高金额"
        else -> null
    }
    fun find(rows: List<Transaction>, q: String): List<Transaction> {
        if (error != null || q.isBlank() && this == Filters()) return emptyList()
        val words = q.split(Regex("\\s+")).filter { it.isNotBlank() }
        val zone = ZoneId.systemDefault()
        return rows.filter { t ->
            (kind == 0 || kind == 1 && t.type == TransactionType.EXPENSE ||
                kind == 2 && t.type == TransactionType.INCOME || kind == 3 && t.excluded) &&
            (min == null || t.amount >= min) && (max == null || t.amount <= max) &&
            (start == null || t.day(zone) >= start) && (end == null || t.day(zone) <= end) &&
            (groups.isEmpty() || t.category in groups || t.category.substringBefore(" › ") in groups) &&
            words.all { t.note.orEmpty().contains(it,true) || t.category.contains(it,true) ||
                it.first().isDigit() && "%.2f".format(java.util.Locale.ROOT,t.amount).contains(it) }
        }
    }
}

// The secondary glass samples both search results and the primary popup underneath it.
@Composable
private fun rememberSubmenuBackdrop(page: Backdrop, popup: Backdrop): Backdrop = remember(page, popup) {
    object : Backdrop {
        override val isCoordinatesDependent = true
        override val offsetResidualX: Float get() = page.offsetResidualX
        override val offsetResidualY: Float get() = page.offsetResidualY

        override fun DrawScope.drawBackdrop(
            density: Density,
            coordinates: LayoutCoordinates?,
            layerBlock: (GraphicsLayerScope.() -> Unit)?,
            downscaleFactor: Float,
        ) {
            with(page) { drawBackdrop(density, coordinates, layerBlock, downscaleFactor) }
            with(popup) { drawBackdrop(density, coordinates, layerBlock, downscaleFactor) }
        }
    }
}

@Composable
internal fun SearchWithFilters(
    model: MainViewModel, expanded: Boolean, onDismissRequest: () -> Unit,
    content: @Composable (Filters, @Composable () -> Unit) -> Unit,
) {
    var f by remember { mutableStateOf(Filters()) }
    var open by remember { mutableStateOf(false) }
    // Keep the row and its frozen bounds until the exit spring finishes. The primary panel
    // starts returning to full size immediately, in lockstep with the collapsing submenu.
    var sub by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf(f) }
    var frozen by remember { mutableStateOf(Rect.Zero) }
    // 弹层各自处理返回，避免先把下方的搜索页关掉。
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        isBackEnabled = expanded && !open && custom.isEmpty(),
        onBackCompleted = onDismissRequest,
    )
    val anchor = rememberGlassPopupAnchor()
    val backdrop = rememberLayerBackdrop()
    val primaryPopup = rememberLayerBackdrop()
    val secondaryBackdrop = rememberSubmenuBackdrop(backdrop, primaryPopup)
    val arrow = animateFloatAsState(
        targetValue = if (visible) CascadingPopupDefaults.arrowRotation(LocalLayoutDirection.current) else 0f,
        animationSpec = CascadingPopupDefaults.arrowSpring(visible),
        label = "filterSubmenuArrow",
    )
    val rotation = { arrow.value * (1f - anchor.secondaryBackProgress) }
    val focus = LocalFocusManager.current
    val density = LocalDensity.current
    var width by remember { mutableStateOf(200.dp) }
    val typeNames = listOf("全部", "支出", "收入", "排除项")
    val tint = if (f == Filters()) MiuixTheme.colorScheme.onSurfaceVariantSummary else MiuixTheme.colorScheme.primary
    LaunchedEffect(expanded) {
        if (!expanded) {
            open = false
            visible = false
            custom = ""
            f = Filters()
        }
    }
    val rows = listOf(
        "收支类型" to typeNames[f.kind],
        "分类" to if (f.groups.isEmpty()) "全部" else "已选 ${f.groups.size} 项",
        "金额" to if (f.low.isBlank() && f.high.isBlank()) "不限" else "${f.low.ifBlank { "0" }} – ${f.high.ifBlank { "不限" }}",
        "日期" to if (f.from.isBlank() && f.to.isBlank()) "不限" else "已限制",
    )
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.matchParentSize().then(if (expanded) Modifier.layerBackdrop(backdrop) else Modifier)) {
            content(f) {
                IconButton(
                    onClick = { focus.clearFocus(); open = true },
                    modifier = Modifier.size(36.dp).glassPopupAnchor(anchor, cornerRadius = 18.dp, floating = true),
                ) {
                    Icon(AppIcons.Filter, "高级筛选", Modifier.size(24.dp).glassPopupAnchorContent(anchor), tint = tint)
                }
            }
        }
        Box(Modifier.matchParentSize().then(if (sub.isNotEmpty()) Modifier.layerBackdrop(primaryPopup) else Modifier)) {
            GlassTransformPopup(
                show = open,
                onDismissRequest = { visible = false; open = false },
                anchor = anchor,
                backdrop = backdrop,
                simplified = true,
                stacked = visible,
                onMeasured = { width = with(density) { it.width.toDp() } },
                anchorContent = { Icon(AppIcons.Filter, null, Modifier.size(24.dp), tint = tint) },
            ) {
                for ((label, summary) in rows) {
                    var bounds by remember { mutableStateOf(Rect.Zero) }
                    GlassPopupItem(
                        text = label,
                        summary = summary,
                        showArrow = true,
                        modifier = Modifier.onGloballyPositioned {
                            if (sub.isEmpty()) bounds = it.boundsInWindow()
                        },
                        arrowRotation = { if (sub == label) rotation() else 0f },
                        onClick = {
                            if (open && sub.isEmpty() && !bounds.isEmpty) {
                                frozen = bounds
                                sub = label
                                visible = true
                            }
                        },
                    )
                }
                GlassPopupItem(text = "重置筛选", icon = AppIcons.Reset, onClick = { f = Filters(); open = false })
            }
        }
        GlassSecondaryPopup(
            show = open && visible,
            onDismissRequest = { visible = false },
            anchorBounds = frozen,
            materialAnchor = anchor,
            sizing = GlassPopupSizing(minWidth = width),
            backdrop = secondaryBackdrop,
            onDismissFinished = { sub = "" },
        ) {
            // Match the source row exactly at the end of the clip, including its two-line height.
            GlassPopupItem(
                text = sub,
                summary = rows.firstOrNull { it.first == sub }?.second,
                showArrow = true,
                arrowRotation = rotation,
                onClick = { visible = false },
            )
            HorizontalDivider(
                modifier = Modifier.padding(
                    horizontal = GlassPopupDefaults.DividerPaddingHorizontal,
                    vertical = GlassPopupDefaults.DividerPaddingVertical,
                ),
                thickness = GlassPopupDefaults.DividerThickness,
            )
            when (sub) {
                "收支类型" -> typeNames.forEachIndexed { index, label ->
                    GlassPopupItem(text = label, selected = f.kind == index, onClick = {
                        f = f.copy(kind = index)
                        visible = false
                    })
                }
                "分类" -> {
                    val transactions = model.ledger.collectAsStateWithLifecycle().value.rows
                    val categories = remember(transactions) {
                        transactions.map { it.category.substringBefore(" › ") }.distinct()
                    }
                    GlassPopupItem(text = "全部分类", selected = f.groups.isEmpty(), onClick = { f = f.copy(groups = emptySet()) })
                    categories.forEach { group ->
                        val checked = group in f.groups
                        GlassPopupItem(text = group, selected = checked, onClick = {
                            f = f.copy(groups = if (checked) f.groups - group else f.groups + group)
                        })
                    }
                }
                "日期", "金额" -> {
                    val today = LocalDate.now()
                    val choices = if (sub == "日期") listOf(
                        "不限" to f.copy(from = "", to = ""),
                        "今天" to f.copy(from = "$today", to = "$today"),
                        "近 7 天" to f.copy(from = "${today.minusDays(6)}", to = "$today"),
                        "本月" to f.copy(from = "${today.withDayOfMonth(1)}", to = "$today"),
                        "今年" to f.copy(from = "${today.withDayOfYear(1)}", to = "$today"),
                    ) else listOf(
                        "不限" to f.copy(low = "", high = ""),
                        "50 元以内" to f.copy(low = "", high = "50"),
                        "50 至 200 元" to f.copy(low = "50", high = "200"),
                        "200 元及以上" to f.copy(low = "200", high = ""),
                    )
                    choices.forEach { (text, value) ->
                        GlassPopupItem(text = text, selected = f == value, onClick = { f = value; visible = false })
                    }
                    GlassPopupItem(text = "自定义范围", onClick = {
                        draft = f
                        custom = sub
                        visible = false
                        open = false
                    })
                }
            }
        }
        GlassDialog(show = custom.isNotEmpty(), title = "自定义$custom", backdrop = backdrop, onDismissRequest = { custom = "" }) {
            val dates = custom == "日期"
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TextField(value = if (dates) draft.from else draft.low, singleLine = true,
                    label = if (dates) "开始日期 YYYY-MM-DD" else "最低金额",
                    colors = TextFieldDefaults.textFieldColors(backgroundColor = fieldBackground()),
                    onValueChange = { draft = if (dates) draft.copy(from = it) else draft.copy(low = it) })
                TextField(value = if (dates) draft.to else draft.high, singleLine = true,
                    label = if (dates) "结束日期 YYYY-MM-DD" else "最高金额",
                    colors = TextFieldDefaults.textFieldColors(backgroundColor = fieldBackground()),
                    onValueChange = { draft = if (dates) draft.copy(to = it) else draft.copy(high = it) })
                draft.error?.let { Text(it, color = MiuixTheme.colorScheme.error) }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    GlassDialogButton(onClick = { custom = "" }, modifier = Modifier.weight(1f)) { Text("取消") }
                    GlassDialogButton(onClick = { f = draft; custom = "" }, enabled = draft.error == null,
                        role = GlassDialogButtonRole.Primary, modifier = Modifier.weight(1f)) { Text("应用") }
                }
            }
        }
    }
}
