package com.zhaoyi.maji.ui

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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.glass.glass
import top.yukonga.miuix.kmp.material.GlassDefaults
import top.yukonga.miuix.kmp.material.GlassEdgeStrokes
import top.yukonga.miuix.kmp.material.GlassMaterials
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 顶栏圆形按钮（返回 / 搜索 / 全选 / 删除）。
 *
 * 不用 `GlassIconButton`，因为它把描边按 `keepMaterial` 传，而顶栏外 `floating` 恒为 true、
 * `keepMaterial` 恒为 true —— 于是顶部的"无背景"只靠 alpha 缩放，`BlendMode.Plus` 的
 * bloom 描边会留下一圈高光，来回滚动后更明显。
 *
 * 这里改为**自己决定挂不挂玻璃修饰符**：
 * - 顶部（surfaceAlpha 接近 0）→ 完全不挂 `Modifier.glass`，只有一个图标，绝对干净；
 * - 滚动后 → 挂上玻璃，参数逐项对齐官方按钮在顶栏内的渲染
 *   （style = GlassDefaults.Style、puredThinGlass、SmallLight/SmallDark 描边、shading = false）。
 */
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
    val isDark = MiuixTheme.colorScheme.background.luminance() < 0.5f
    val size = GlassTopAppBarDefaults.ButtonSize
    Box(
        modifier = Modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        // 只有玻璃背景跟着滚动淡入淡出；图标始终可见，否则顶部就成了"按钮消失"
        Box(
            modifier = Modifier
            .matchParentSize()
            .graphicsLayer { alpha = surfaceAlpha }
            .clip(CircleShape)
            .then(
                if (backdrop != null) {
                    // 参数固定（alpha 恒为 1）：glass 内部按 remember 缓存渲染管线，
                    // 每帧传变化的 alpha 会让它反复重建，实测会出现"下滑也不出背景"。
                    Modifier.glass(
                        backdrop = backdrop,
                        shape = GlassShape(size / 2),
                        style = GlassDefaults.Style,
                        alpha = 1f,
                        material = GlassMaterials.puredThinGlass(isDark),
                        stroke = GlassEdgeStrokes.forTheme(
                            isDark = isDark,
                            light = GlassEdgeStrokes.SmallLight,
                            dark = GlassEdgeStrokes.SmallDark,
                        ),
                        shading = false,
                    )
                } else {
                    Modifier
                }
            ),
        )
        Box(Modifier.clickable(onClick = onClick), contentAlignment = Alignment.Center) {
            content()
        }
    }
}
