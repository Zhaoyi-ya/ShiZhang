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
import androidx.compose.ui.graphics.graphicsLayer
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.material.GlassDefaults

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
    Box(Modifier.size(size)) {
        // 背景层：只在标题折叠后显现，纯绘制。它内部的 clickable(onClick={}) 在下方，
        // 点击会被上层前景的点击层拦截，所以这里不会吃掉点击。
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
        // 点击与按压反馈跟着图标走：始终存在的整块圆形区域，与背景是否显现无关。
        // 按圆形裁剪，避免只包图标时出现"正方形、仅图标大小"的 ripple。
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
