package com.zhaoyi.shizhang.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 输入框在页面/弹窗里的底色。
 *
 * Miuix 的 TextField 默认用 `secondaryContainer`（浅色 #F0F0F0、深色 #434343），
 * 而页面底色是 `background`（浅色 #F7F7F7）、玻璃抽屉/弹窗又叠了一层模糊，
 * 两者只差 7~8 级，输入框看起来"和背景融在一起"。
 *
 * 这里统一跳到更外一档的不透明色：浅色 #E2E2E2（深约 21 级）、深色 #3E3E3E（亮约 36 级）。
 * 用不透明色而不是半透明叠加——玻璃在背后继续参与混合会把差异抹掉一半。
 */
@Composable
internal fun fieldBackground(): Color {
    val isDark = MiuixTheme.colorScheme.background.luminance() < 0.5f
    return if (isDark) Color(0xFF3E3E3E) else Color(0xFFE2E2E2)
}
