package com.zhaoyi.shizhang.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.LayerOutsets
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.material.GlassDefaults
import top.yukonga.miuix.kmp.material.GlassShadows

private val TopButtonShadow = GlassShadows.Regular
private val TopButtonLayerOutsets = with(TopButtonShadow) {
    val sourceDensity = GlassDefaults.SourceDensity
    LayerOutsets(
        left = ((radius - offsetX) / sourceDensity).dp,
        top = ((radius - offsetY) / sourceDensity).dp,
        right = ((radius + offsetX) / sourceDensity).dp,
        bottom = ((radius + offsetY) / sourceDensity).dp,
    )
}

/** 顶栏圆形按钮。标题折叠时，玻璃背景跟随滚动状态淡入淡出。 */
@Composable
internal fun GlassTopIconButton(
    onClick: () -> Unit,
    backdrop: Backdrop?,
    scrolled: Boolean,
    content: @Composable () -> Unit,
) {
    val surfaceAlpha by animateFloatAsState(
        targetValue = if (scrolled) 1f else 0f,
        label = "glassTopButtonAlpha",
    )
    val size = GlassTopAppBarDefaults.ButtonSize
    Box(Modifier.size(size)) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer {
                    alpha = surfaceAlpha
                    // 淡入淡出时的离屏缓冲区需要容纳完整的圆形阴影。
                    outsets = TopButtonLayerOutsets
                },
        ) {
            if (backdrop != null) {
                GlassIconButton(
                    onClick = {},
                    backdrop = backdrop,
                    size = size,
                    shadow = TopButtonShadow,
                ) {}
            }
        }
        // 圆形点击区域在背景淡入淡出时始终可用。
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}
