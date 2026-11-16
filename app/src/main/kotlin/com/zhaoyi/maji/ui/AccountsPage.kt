package com.zhaoyi.maji.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zhaoyi.maji.data.Account
import com.zhaoyi.maji.data.AccountType
import com.zhaoyi.maji.data.TransactionType
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

/** 账户类型的中文标签，编辑弹窗与列表共用同一套顺序。 */
internal fun AccountType.label(): String = when (this) {
    AccountType.CASH -> "现金"
    AccountType.ALIPAY -> "支付宝"
    AccountType.WECHAT -> "微信"
    AccountType.BANK -> "银行卡"
    AccountType.OTHER -> "其他"
}

/**
 * 账户页（第二个 tab）。
 *
 * 交互与记账页对齐：单击进入编辑，长按进入多选（底部栏换成 取消 / 删除(N)）。
 * 新增账户走右下角的「+」——那个按钮按页承担不同角色，在记账页是「记一笔」，
 * 在账户页是「添加账户」，所以这里不再放一张占位的添加卡。
 *
 * 余额不落库，实时算：初始余额 + 该账户流水净额（收入 +、支出 −）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AccountsPage(
    viewModel: MainViewModel,
    bottomPadding: Dp = 72.dp,
    multiSelect: Boolean = false,
    selectedIds: androidx.compose.runtime.snapshots.SnapshotStateList<String> =
        remember { mutableStateListOf() },
    onEnterMultiSelect: (String) -> Unit = {},
    onExitMultiSelect: () -> Unit = {},
    onEdit: (Account) -> Unit = {},
) {
    val accounts by viewModel.accounts.collectAsState()
    val allAccounts by viewModel.allAccounts.collectAsState()
    val transactions by viewModel.transactions.collectAsState()

    // 无账户 = 流水没指定账户，或指向已不存在的账户。
    // 已归档账户不算无账户，所以要用含归档的全量列表来判断。
    val knownIds = remember(allAccounts) { allAccounts.map { it.id }.toSet() }
    val orphanTxns = remember(transactions, knownIds) {
        transactions.filter { it.accountId == null || it.accountId !in knownIds }
    }
    val orphanNet = orphanTxns.sumOf { if (it.type == TransactionType.INCOME) it.amount else -it.amount }

    val balances = remember(accounts, transactions) {
        accounts.associate { acc ->
            acc.id to acc.initialBalance + transactions
                .filter { it.accountId == acc.id }
                .sumOf { if (it.type == TransactionType.INCOME) it.amount else -it.amount }
        }
    }
    val counts = remember(accounts, transactions) {
        accounts.associate { acc -> acc.id to transactions.count { it.accountId == acc.id } }
    }
    val total = balances.values.sum()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp,
            bottom = bottomPadding + 80.dp,
        ),
    ) {
        item(key = "title") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(
                    text = "账户",
                    style = MiuixTheme.textStyles.title1,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onBackground,
                )
                if (multiSelect) {
                    Text(
                        text = "已选 ${selectedIds.size} 项",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.primary,
                    )
                }
            }
        }

        // 总览：沿用首页「今日支出」那张卡的结构
        item(key = "total") {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                cornerRadius = 18.dp,
                insideMargin = PaddingValues(18.dp),
                colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
                pressFeedbackType = PressFeedbackType.Sink,
            ) {
                Column {
                    Text(
                        "总余额（元）",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "¥%.2f".format(total),
                        style = MiuixTheme.textStyles.title1,
                        color = MiuixTheme.colorScheme.onBackground,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        buildString {
                            append(if (accounts.isEmpty()) "还没有账户，点右下角 +" else "${accounts.size} 个账户")
                            if (orphanTxns.isNotEmpty()) append(" · ${orphanTxns.size} 笔未指定账户")
                        },
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }

        if (accounts.isEmpty()) {
            item(key = "empty") {
                Text(
                    "点右下角 + 添加第一个账户\n记账时就能选它了",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 40.dp, start = 32.dp, end = 32.dp),
                )
            }
        }

        items(accounts, key = { it.id }) { acc ->
            AccountRow(
                account = acc,
                balance = balances[acc.id] ?: acc.initialBalance,
                count = counts[acc.id] ?: 0,
                showCheckbox = multiSelect,
                selected = acc.id in selectedIds,
                onClick = {
                    if (multiSelect) {
                        if (acc.id in selectedIds) selectedIds.remove(acc.id) else selectedIds.add(acc.id)
                    } else {
                        onEdit(acc)
                    }
                },
                onLongPress = { if (!multiSelect) onEnterMultiSelect(acc.id) },
            )
        }

        if (orphanTxns.isNotEmpty()) {
            item(key = "orphan") {
                OrphanAccountRow(count = orphanTxns.size, net = orphanNet)
            }
        }
    }
}

/**
 * 「无账户」汇总卡：通知、截图、问问自动记的账默认都没有账户，全部落在这里。
 * 它不是真实账户，所以不参与余额合计，也不能多选删除；点它没反应是故意的，
 * 想让某笔归到账户里去，到记账页编辑那一笔即可。
 */
@Composable
private fun OrphanAccountRow(count: Int, net: Double) {
    val cs = MiuixTheme.colorScheme
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp),
        cornerRadius = 18.dp,
        insideMargin = PaddingValues(0.dp),
        colors = CardDefaults.defaultColors(color = cs.surfaceContainer),
        pressFeedbackType = PressFeedbackType.None,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(cs.onSurfaceVariantSummary.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center,
            ) {
                Text("无", color = cs.onSurfaceVariantSummary, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "无账户",
                    style = MiuixTheme.textStyles.body1,
                    fontWeight = FontWeight.Medium,
                    color = cs.onBackground,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "$count 笔 · 未指定账户",
                    style = MiuixTheme.textStyles.footnote1,
                    color = cs.onSurfaceVariantSummary,
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = "¥%.2f".format(net),
                color = cs.onSurfaceVariantSummary,
                fontSize = 19.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/**
 * 一条账户。左侧是首字圆形头像（多选时换成勾选框），中间名称 + 类型与笔数，右侧余额。
 * 余额为负时用 error 色，正负一眼分得开。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AccountRow(
    account: Account,
    balance: Double,
    count: Int,
    showCheckbox: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp),
        cornerRadius = 18.dp,
        insideMargin = PaddingValues(0.dp),
        colors = CardDefaults.defaultColors(color = cs.surfaceContainer),
        pressFeedbackType = PressFeedbackType.Sink,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = onLongPress)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showCheckbox) {
                Checkbox(
                    state = if (selected) androidx.compose.ui.state.ToggleableState.On
                    else androidx.compose.ui.state.ToggleableState.Off,
                    onClick = onClick,
                )
                Spacer(Modifier.width(8.dp))
            } else {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(cs.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        account.name.take(1),
                        color = cs.primary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Spacer(Modifier.width(12.dp))
            }

            Column(Modifier.weight(1f)) {
                Text(
                    text = account.name,
                    style = MiuixTheme.textStyles.body1,
                    fontWeight = FontWeight.Medium,
                    color = cs.onBackground,
                    maxLines = 1,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = buildString {
                        val type = account.type.label()
                        if (type != account.name) append(type).append(" · ")
                        append("$count 笔")
                    },
                    style = MiuixTheme.textStyles.footnote1,
                    color = cs.onSurfaceVariantSummary,
                    maxLines = 1,
                )
            }

            Spacer(Modifier.width(12.dp))
            Text(
                text = "¥%.2f".format(balance),
                color = if (balance < 0) cs.error else cs.onBackground,
                fontSize = 19.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

/** 类型下拉的选项顺序，编辑弹窗用它。 */
internal val ACCOUNT_TYPE_LABELS = listOf("现金", "支付宝", "微信", "银行卡", "其他")
internal val ACCOUNT_TYPE_VALUES = listOf(
    AccountType.CASH, AccountType.ALIPAY, AccountType.WECHAT, AccountType.BANK, AccountType.OTHER,
)
