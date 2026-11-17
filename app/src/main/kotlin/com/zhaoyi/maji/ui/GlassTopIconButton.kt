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
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.material.GlassColorBlendMode
import top.yukonga.miuix.kmp.material.GlassColorLayer
import top.yukonga.miuix.kmp.material.GlassMaterial
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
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
    val size = GlassTopAppBarDefaults.ButtonSize
    Box(
        modifier = Modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        // 背景层直接用官方 GlassIconButton：自己拼 Modifier.glass 时，
        // 在这套页面环境下材质渲染不出可见的面（试过 puredThinGlass / SrcOver 都不行），
        // 官方组件内部有完整的材质与描边处理。
        // onClick 传空，只借它画背景；淡入淡出由外层 alpha 控制。
        Box(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer { alpha = surfaceAlpha },
        ) {
            if (backdrop != null) {
                GlassIconButton(
                    onClick = {},
                    backdrop = backdrop,
                    size = size,
                ) {}
            }
        }
        Box(Modifier.clickable(onClick = onClick), contentAlignment = Alignment.Center) {
            content()
        }
    }
}
