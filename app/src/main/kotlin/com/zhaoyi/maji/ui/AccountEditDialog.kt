package com.zhaoyi.maji.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.zhaoyi.maji.data.Account
import com.zhaoyi.maji.data.AccountType
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.LocalDismissState
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * 新建 / 编辑账户。
 *
 * 写法对齐 Miuix 官方示例（example/.../DialogSection.kt）：
 *  - 关闭统一走 `LocalDismissState`，不直接调 onDismissRequest —— 这样退出动画才会完整播完；
 *  - 取消 / 保存两个按钮 `weight(1f)` 平分宽度、中间 20dp，只有主操作用 primary 配色；
 *  - 删除是破坏性操作，单独一行铺满、用 error 底色，不和主操作挤在同一排；
 *  - 字段之间 12dp，最后一块与按钮区间隔 20dp。
 *
 * 余额不存字段，只存初始余额；当前余额 = 初始余额 + 该账户流水合计。
 */
@Composable
fun AccountEditDialog(
    show: Boolean,
    editing: Account? = null,
    onDismiss: () -> Unit,
    onSave: (Account) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var balanceText by remember { mutableStateOf("") }
    var typeIndex by remember { mutableStateOf(ACCOUNT_TYPE_VALUES.lastIndex) }

    LaunchedEffect(show, editing) {
        if (!show) return@LaunchedEffect
        name = editing?.name.orEmpty()
        balanceText = editing?.initialBalance
            ?.takeIf { it != 0.0 }
            ?.let { "%.2f".format(it) }
            .orEmpty()
        typeIndex = ACCOUNT_TYPE_VALUES.indexOf(editing?.type ?: AccountType.OTHER).coerceAtLeast(0)
    }

    WindowDialog(
        show = show,
        title = if (editing == null) "添加账户" else "编辑账户",
        summary = if (editing == null) "余额 = 初始余额 + 该账户流水" else "改名或调初始余额不影响已有流水",
        onDismissRequest = onDismiss,
        content = {
            val dismiss = LocalDismissState.current
            Column {
                TextField(
                    value = name,
                    onValueChange = { name = it },
                    label = "账户名称",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                TextField(
                    value = balanceText,
                    onValueChange = { balanceText = it },
                    label = "初始余额（元，可空）",
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                Card {
                    IconValueSpinnerPreference(
                        title = "类型",
                        items = ACCOUNT_TYPE_LABELS.map { DropdownItem(text = it) },
                        selectedIndex = typeIndex,
                        onSelectedIndexChange = { typeIndex = it },
                    )
                }

                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(
                        text = "取消",
                        onClick = { dismiss?.invoke() },
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(20.dp))
                    TextButton(
                        text = "保存",
                        onClick = {
                            val n = name.trim()
                            if (n.isNotEmpty()) {
                                onSave(
                                    (editing ?: Account(name = n)).copy(
                                        name = n,
                                        type = ACCOUNT_TYPE_VALUES[typeIndex],
                                        initialBalance = balanceText.toDoubleOrNull() ?: 0.0,
                                    ),
                                )
                                dismiss?.invoke()
                            }
                        },
                        modifier = Modifier.weight(1f),
                        enabled = name.isNotBlank(),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                }
            }
        },
    )
}
