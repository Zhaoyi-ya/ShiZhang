package com.zhaoyi.maji.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zhaoyi.maji.data.LedgerActions
import com.zhaoyi.maji.data.Transaction
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Album
import top.yukonga.miuix.kmp.icon.extended.Send
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 「问问」页：对话形态的自然语言问账。
 *
 * 版式参考超级小爱：
 *  - 顶部只有一行居中小标题，不放折叠大标题，避免抢视线；
 *  - 空状态居中一句问候，把「能问什么」变成引导而不是表单标签；
 *  - 底部一颗胶囊输入框 + 圆形发送键，键盘弹起时整体上移。
 *
 * 会话状态在 [AskViewModel] 里（切 tab 不丢），支持多轮追问：
 * 历史只回放「问句 + 最终答复」，工具调用细节每轮重新发生。
 * 数据链路不变：[com.zhaoyi.maji.data.LedgerTools] 在本地做聚合与写入，模型只决定查什么、怎么说。
 */
@Composable
fun AskPage(
    transactions: List<Transaction>,
    onSettingsClick: () -> Unit = {},
    onInsert: (suspend (Transaction) -> Unit)? = null,
    onUpdate: (suspend (Transaction) -> Unit)? = null,
    onDelete: (suspend (String) -> Unit)? = null,
    askViewModel: AskViewModel = viewModel(),
) {
    val turns by askViewModel.turns.collectAsState()
    val loading by askViewModel.loading.collectAsState()
    var question by remember { mutableStateOf("") }

    // 三个写操作有任意一个才构造通道；都没有时 LedgerTools 会返回"只读模式"
    val actions = remember(onInsert, onUpdate, onDelete) {
        if (onInsert == null && onUpdate == null && onDelete == null) {
            null
        } else {
            LedgerActions(insert = onInsert, update = onUpdate, delete = onDelete)
        }
    }

    val listState = rememberLazyListState()
    val lastAnswerLength = turns.lastOrNull()?.answer?.length ?: 0
    // 新问题 / 新增量到达时贴到底部，跟随流式输出
    LaunchedEffect(turns.size, lastAnswerLength, loading) {
        if (turns.isNotEmpty()) {
            runCatching { listState.animateScrollToItem(turns.lastIndex) }
        }
    }

    val cs = MiuixTheme.colorScheme

    // 底部为悬浮底栏让位：底栏留白（26dp + 导航栏，或 36dp）+ 药丸 52dp + 间距 12dp。
    // 关键：把这段内边距「声明为已消费」，随后 imePadding() 只会补足键盘超出它的部分，
    // 于是实际内边距恒为 max(底栏占位, 键盘高度)；不会像二值判断那样在键盘收起动画里跳变。
    val navBarInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val floatingBarBottom = if (navBarInset > 0.dp) 26.dp + navBarInset else 36.dp
    val barInset = floatingBarBottom + 52.dp + 12.dp

    Column(
        Modifier
            .fillMaxSize()
            .padding(bottom = barInset)
            .consumeWindowInsets(PaddingValues(bottom = barInset))
            .imePadding()
            .padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding())
    ) {
        AskHeader(
            onSettingsClick = onSettingsClick,
            showNewChat = turns.isNotEmpty(),
            onNewChat = { if (!loading) askViewModel.clear() },
        )

        // ---- 主区域 ----
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = if (turns.isEmpty()) Alignment.Center else Alignment.TopStart,
        ) {
            if (turns.isEmpty()) {
                Box(Modifier.padding(horizontal = 20.dp)) { Greeting() }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    itemsIndexed(turns) { _, turn -> TurnBlock(turn) }
                    item {
                        Text(
                            text = "只发送本次查询到的数据，不上传完整账本",
                            color = cs.onSurfaceVariantActions,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
        }

        // ---- 输入胶囊（紧贴悬浮底栏上方）----
        AskInputBar(
            value = question,
            onValueChange = { question = it },
            loading = loading,
            onSend = {
                val q = question
                question = ""
                askViewModel.send(q, transactions, actions)
            },
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
        )
    }
}

/** 一轮问答：右侧问句气泡 + 左侧答复（流式时逐字增长，失败时显示错误）。 */
@Composable
private fun TurnBlock(turn: AskViewModel.Turn) {
    val cs = MiuixTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Text(
                text = turn.question,
                color = cs.onSurface,
                fontSize = 15.sp,
                lineHeight = 21.sp,
                modifier = Modifier
                    .widthIn(max = 280.dp)
                    .background(cs.primary.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
        when {
            turn.error != null -> Text(
                text = turn.error,
                color = cs.error,
                fontSize = 15.sp,
                lineHeight = 22.sp,
            )

            turn.answer.isNotBlank() -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                MarkdownText(
                    text = turn.answer,
                    color = cs.onSurface,
                    fontSize = 15.sp,
                    lineHeight = 23.sp,
                )
                // 还在流式输出时给个光标，避免正文看起来已经结束
                if (turn.pending) {
                    Text(text = "▍", color = cs.primary, fontSize = 13.sp)
                }
            }

            turn.pending -> Text(
                text = turn.status ?: "正在查账…",
                color = cs.onSurfaceVariantActions,
                fontSize = 14.sp,
            )
        }
    }
}

@Composable
private fun AskHeader(
    onSettingsClick: () -> Unit,
    showNewChat: Boolean,
    onNewChat: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(horizontal = 12.dp),
    ) {
        Column(
            Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "问问",
                color = MiuixTheme.colorScheme.onBackground,
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "内容由 AI 生成",
                color = MiuixTheme.colorScheme.onSurfaceVariantActions,
                fontSize = 11.sp,
            )
        }
        if (showNewChat) {
            Text(
                text = "新对话",
                color = MiuixTheme.colorScheme.primary,
                fontSize = 13.sp,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .clickable(onClick = onNewChat)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
        IconButton(
            onClick = onSettingsClick,
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            Icon(
                imageVector = MiuixIcons.Settings,
                contentDescription = "设置",
                tint = MiuixTheme.colorScheme.onBackground,
            )
        }
    }
}

/** 空状态问候：品牌行 + 一句引导，先给一个可以开口的语境。 */
@Composable
private fun Greeting() {
    val cs = MiuixTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = MiuixIcons.Album,
                contentDescription = null,
                tint = cs.primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "码记账本",
                color = cs.onSurfaceVariantActions,
                fontSize = 13.sp,
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = "有事尽管问，\n想查哪一笔？",
            color = cs.onSurface,
            fontSize = 27.sp,
            lineHeight = 36.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Start,
        )
    }
}

/** 底部胶囊输入框：占位文案常驻、圆形发送键在右。 */
@Composable
private fun AskInputBar(
    value: String,
    onValueChange: (String) -> Unit,
    loading: Boolean,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MiuixTheme.colorScheme
    val canSend = value.isNotBlank() && !loading
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .background(cs.surfaceContainerHigh, RoundedCornerShape(26.dp))
            .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = TextStyle(color = cs.onSurface, fontSize = 15.sp),
            cursorBrush = SolidColor(cs.primary),
            maxLines = 3,
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text(
                        text = if (loading) "正在回答上一条…" else "问点什么，比如这个月花了多少",
                        color = cs.onSurfaceVariantActions,
                        fontSize = 15.sp,
                    )
                }
                inner()
            },
        )
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(if (canSend) cs.primary else cs.surfaceContainerHighest)
                .clickable(enabled = canSend, onClick = onSend),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = MiuixIcons.Send,
                contentDescription = "发送",
                tint = if (canSend) Color.White else cs.onSurfaceVariantActions,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
