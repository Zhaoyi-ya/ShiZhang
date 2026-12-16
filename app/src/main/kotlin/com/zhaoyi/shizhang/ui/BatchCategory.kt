package com.zhaoyi.shizhang.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zhaoyi.shizhang.data.*
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.*

@Composable
internal fun BatchCategory(model: MainViewModel, ids: List<String>, backdrop: Backdrop, close: (Boolean) -> Unit) {
    val all = model.ledger.collectAsStateWithLifecycle().value.rows
    val rows = remember(all, ids) {
        val wanted = ids.toSet()
        all.filter { it.id in wanted }
    }
    val choices = remember(ids) { mutableStateMapOf<TransactionType, String>() }
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    GlassDialog(
        show = true, backdrop = backdrop, title = "修改 ${ids.size} 笔账单分类",
        summary = if (error || rows.size != ids.size) "账单已变化或保存失败，请重新选择" else "仅修改分类，收支类型和金额保持不变",
        onDismissRequest = { if (!saving) close(false) },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for ((type, group) in rows.groupBy { it.type }) {
                val options = listOf("请选择") + categoriesFor(type)
                GlassDropdownPreference(
                    title = (if (type == TransactionType.EXPENSE) "支出" else "收入") + " · ${group.size} 笔",
                    items = options, backdrop = backdrop,
                    selectedIndex = options.indexOf(choices[type]).coerceAtLeast(0),
                    onSelectedIndexChange = { if (it == 0) choices.remove(type) else choices[type] = options[it] },
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassDialogButton(onClick = { if (!saving) close(false) }, modifier = Modifier.weight(1f)) { Text("取消") }
                GlassDialogButton(
                    enabled = !saving && rows.isNotEmpty() && rows.size == ids.size && rows.all { it.type in choices },
                    onClick = {
                        if (!saving) {
                            saving = true
                            val selected = choices.toMap()
                            scope.launch {
                                try {
                                    model.categorize(rows, selected)
                                    close(true)
                                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                catch (_: Exception) { error = true }
                                finally { saving = false }
                            }
                        }
                    },
                    modifier = Modifier.weight(1f), role = GlassDialogButtonRole.Primary,
                ) { Text("确认修改") }
            }
        }
    }
}
