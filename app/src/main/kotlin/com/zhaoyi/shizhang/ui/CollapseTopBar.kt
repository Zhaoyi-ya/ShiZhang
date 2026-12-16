package com.zhaoyi.shizhang.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.utils.overScrollVertical

/** 由 GlassTopAppBar 统一驱动按钮材质、阴影与按压动画。 */
@Composable
internal fun CollapseTopBar(
    title: String,
    scrollBehavior: ScrollBehavior,
    listState: LazyListState,
    backdrop: LayerBackdrop?,
    modifier: Modifier = Modifier,
    back: (() -> Unit)? = null,
    progressiveBlur: Boolean = backdrop != null,
    expandable: Boolean = true,
    titleAlpha: () -> Float = { 1f },
    actions: @Composable RowScope.() -> Unit = {},
) {
    GlassTopAppBar(
        title = title,
        scrollBehavior = scrollBehavior,
        // 弹性位移的判断由 GlassTopAppBar 内部补上。
        isContentScrolled = listState.canScrollBackward,
        backdrop = backdrop,
        progressiveBlur = progressiveBlur,
        expandable = expandable,
        titleAlpha = titleAlpha,
        contentModifier = modifier,
        navigationIcon = {
            if (back != null) {
                GlassIconButton(onClick = back) {
                    Icon(AppIcons.ChevronBackward, "返回", Modifier.size(28.dp))
                }
            }
        },
        actions = actions,
    )
}

// 先接入边界回弹，再嵌套顶栏滚动。对应列表需关闭 Compose 自带的拉伸效果。
@Composable
internal fun Modifier.pageScroll(behavior: ScrollBehavior): Modifier {
    val state = behavior.state
    val updateOffset: (Float) -> Unit = remember(state) { { state.overscrollOffset = it } }
    return overScrollVertical(onOffsetChanged = updateOffset)
        .nestedScroll(behavior.nestedScrollConnection)
}

/** 只采集页面内容。顶栏和悬浮按钮在采样层外绘制，避免循环采样。 */
@Composable
internal fun PageContent(
    backdrop: LayerBackdrop?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(if (backdrop == null) modifier else modifier.layerBackdrop(backdrop)) { content() }
}

// 与 Miuix GlassBottomSheetDemo 保持一致，使用 Symbol 默认字重、尺寸和 onSurface。
@Composable
internal fun SheetClose(onClick: () -> Unit) {
    SheetAction(AppIcons.Close, "关闭", true, onClick)
}

@Composable
internal fun SheetConfirm(
    enabled: Boolean = true,
    label: String = "保存",
    onClick: () -> Unit,
) {
    SheetAction(AppIcons.Ok, label, enabled, onClick)
}

@Composable
private fun SheetAction(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    GlassIconButton(
        onClick = { if (enabled) onClick() },
        modifier = Modifier.semantics { if (!enabled) disabled() },
    ) {
        Icon(icon, label, tint = if (enabled) colors.onSurface else colors.disabledOnSurface)
    }
}
