package com.zhaoyi.shizhang.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import java.time.Year
import java.time.ZoneId
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassFloatingActionButton
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun SectionFab(
    backdrop: Backdrop?,
    label: String,
    onClick: () -> Unit,
    content: @Composable () -> Unit = { Icon(AppIcons.Add, label, Modifier.size(28.dp)) },
) {
    GlassFloatingActionButton(onClick = onClick, backdrop = backdrop, content = content)
}

@Composable
internal fun LedgerSection(
    title: String,
    back: (() -> Unit)? = null,
    listState: LazyListState = rememberLazyListState(),
    actions: @Composable RowScope.() -> Unit = {},
    bottomBarPadding: Dp = 0.dp,
    floatingAction: (@Composable (Backdrop?) -> Unit)? = null,
    overlay: @Composable (Backdrop?) -> Unit = {},
    content: LazyListScope.(Backdrop?) -> Unit,
) {
    val behavior = MiuixScrollBehavior()
    val color = MiuixTheme.colorScheme.surface
    val backdrop = if (isRuntimeShaderSupported()) rememberLayerBackdrop(backgroundColor = color) else null
    // 内层 Scaffold 已计入系统导航栏，再为外层悬浮底栏留出实际高度。
    val extra = (bottomBarPadding - WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())
        .coerceAtLeast(0.dp)
    Scaffold(
        topBar = {
            CollapseTopBar(title, behavior, listState, backdrop, back = back, actions = actions)
        },
        floatingActionButton = {
            if (floatingAction != null) {
                Box(Modifier.padding(bottom = extra)) { floatingAction(backdrop) }
            }
        },
    ) { padding ->
        PageContent(backdrop, Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().pageScroll(behavior),
                overscrollEffect = null,
                contentPadding = PaddingValues(
                    start = 12.dp,
                    top = padding.calculateTopPadding() + 12.dp,
                    end = 12.dp,
                    bottom = padding.calculateBottomPadding() + extra + if (floatingAction != null) 88.dp else 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) { content(backdrop) }
        }
        overlay(backdrop)
    }
}

internal fun yearRange(year: Int): LongRange {
    val start = LocalDate.of(year, 1, 1)
    val zone = ZoneId.systemDefault()
    return start.atStartOfDay(zone).toInstant().toEpochMilli() until start.plusYears(1).atStartOfDay(zone).toInstant().toEpochMilli()
}

@Composable
internal fun MinePage(model: MainViewModel, bottomBarPadding: Dp, settings: () -> Unit, categories: () -> Unit,
                      recurring: () -> Unit, rules: () -> Unit, refunds: () -> Unit, annual: () -> Unit) {
    val rows = model.ledger.collectAsStateWithLifecycle().value.statistics
    var year by rememberSaveable { mutableIntStateOf(Year.now().value) }
    LedgerSection("我的", bottomBarPadding = bottomBarPadding, actions = {
        GlassIconButton(onClick = settings) {
            Icon(AppIcons.Settings, "设置", Modifier.size(28.dp))
        }
    }) {
        item {
            SpendingHeatmap(rows, year) { year += it }
        }
        item { Card(Modifier.fillMaxWidth()) { ArrowPreference(title = "年度账单", onClick = annual) } }
        item {
            SmallTitle("功能管理")
            Card(Modifier.fillMaxWidth()) {
                ArrowPreference(title = "分类管理", onClick = categories)
                ArrowPreference(title = "自动分类规则", onClick = rules)
                ArrowPreference(title = "周期记账", onClick = recurring)
                ArrowPreference(title = "退款关联", onClick = refunds)
            }
        }
    }
}
