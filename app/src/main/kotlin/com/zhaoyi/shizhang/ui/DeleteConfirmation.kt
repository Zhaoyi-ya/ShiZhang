package com.zhaoyi.shizhang.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonDefaults
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun DeleteConfirmation(
    show: Boolean,
    backdrop: Backdrop?,
    title: String,
    summary: String,
    onDismiss: () -> Unit,
    confirmLabel: String = "删除",
    enabled: Boolean = true,
    onConfirm: () -> Unit,
) {
    GlassDialog(
        show = show,
        backdrop = backdrop,
        title = title,
        summary = summary,
        onDismissRequest = onDismiss,
    ) {
        val style = MiuixTheme.textStyles.button
        // 共用不透明中性底色，文字及禁用态均由 Miuix 的按钮角色决定。
        val background = fieldBackground()
        val normal = GlassDialogButtonDefaults.buttonColors()
        val destructive = GlassDialogButtonDefaults.buttonColors(GlassDialogButtonRole.Destructive)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassDialogButton(
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
                colors = normal.copy(color = background, disabledColor = background),
            ) { Text("取消", style = style) }
            GlassDialogButton(
                onClick = { if (show && enabled) onConfirm() },
                modifier = Modifier.weight(1f),
                enabled = enabled,
                role = GlassDialogButtonRole.Destructive,
                colors = destructive.copy(color = background, disabledColor = background),
            ) { Text(confirmLabel, style = style) }
        }
    }
}
