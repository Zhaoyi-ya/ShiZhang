package com.zhaoyi.shizhang.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle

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
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import androidx.compose.ui.graphics.luminance
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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
import com.zhaoyi.shizhang.data.LedgerActions
import com.zhaoyi.shizhang.data.Transaction
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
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
 * 数据链路不变：[com.zhaoyi.shizhang.data.LedgerTools] 在本地做聚合与写入，模型只决定查什么、怎么说。
 */
@Composable
fun AskPage(
    onInsert: (suspend (Transaction) -> Unit)? = null,
    onUpdate: (suspend (Transaction) -> Unit)? = null,
    onDelete: (suspend (String) -> Unit)? = null,
    askViewModel: AskViewModel = viewModel(),
    mainViewModel: MainViewModel = viewModel(),
    isVisible: Boolean = true,
) {
    // 自己收集账单：若由 MainScreen 顶层收集再传入，任何一次账单变化都会重组整个 Pager
    // （连带 4 个 tab 的内容 lambda），切页时的卡顿会明显放大。
    val transactions by mainViewModel.transactions.collectAsStateWithLifecycle()
    val turns by askViewModel.turns.collectAsState()
    val loading by askViewModel.loading.collectAsState()
    val host = androidx.compose.ui.platform.LocalContext.current as? com.zhaoyi.shizhang.MainActivity
    androidx.compose.runtime.SideEffect { host?.hasConversation = turns.isNotEmpty() || loading }
    var question by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }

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
    LaunchedEffect(isVisible, turns.size, lastAnswerLength, loading) {
        if (isVisible && turns.isNotEmpty()) {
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

    // 与主页一致：layerBackdrop 供 glass 采样，hazeState 供渐进模糊采样
    val surfaceColor = MiuixTheme.colorScheme.surface
    val blurOn = isRuntimeShaderSupported()
    val backdrop = if (blurOn) {
        rememberLayerBackdrop(backgroundColor = surfaceColor)
    } else null
    val blurActive = backdrop != null
    val useProgressive = blurActive
    val hazeState = rememberHazeState()
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // 切走这一页时主动清焦点：否则输入框仍持有焦点，键盘会在别的页面弹出来
    LaunchedEffect(isVisible) {
        if (!isVisible) {
            focusManager.clearFocus()
            keyboard?.hide()
        }
    }

    // imePadding 挂在最外层：输入框是浮层，不跟着键盘走就会停在屏幕底部
    Box(
        Modifier
            .fillMaxSize()
            // 只声明已消费底栏高度，不整体 padding：
            // 否则输入框以下会露出 Scaffold 底色，形成一块不透明背景板
            .consumeWindowInsets(PaddingValues(bottom = barInset))
            .imePadding()
    ) {
        BlurContentBox(
            backdrop = backdrop,
            useProgressive = useProgressive,
            hazeState = hazeState,
            modifier = Modifier.fillMaxSize(),
        ) {
        Column(Modifier.fillMaxSize()) {
            // ---- 主区域：从屏幕顶部铺满，顶部留白交给列表 contentPadding ----
            // （不能用 Spacer 让位：那样列表绘制区域到不了 header 背后，haze 采不到东西）
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = if (turns.isEmpty()) Alignment.Center else Alignment.TopStart,
            ) {
                if (turns.isEmpty()) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .padding(top = 56.dp + statusTop)
                            .padding(horizontal = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) { Greeting() }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 20.dp,
                            end = 20.dp,
                            top = 56.dp + statusTop + 8.dp,
                            // 内容可以滚到输入框和底栏之下（透过玻璃可见）
                            // 输入框(52) + 间距(12) + 其上 8dp + 底栏占位 + 底部 8dp
                            bottom = barInset + 52.dp + 12.dp + 16.dp,
                        ),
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
        }
        }

        // 悬浮标题栏：与主页同一个 BlurTopBar（渐进模糊 / 普通模糊按设置切换）
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth(),
        ) {
            BlurTopBar(
                backdrop = backdrop,
                blurActive = blurActive,
                useProgressive = useProgressive,
                hazeState = hazeState,
            ) {
                AskHeader(
                    showNewChat = turns.isNotEmpty(),
                    onNewChat = { if (!loading) askViewModel.clear() },
                    modifier = Modifier.padding(top = statusTop),
                )
            }
        }

        // ---- 输入胶囊：浮在内容之上，与底栏保持间距 ----
        AskInputBar(
            value = question,
            onValueChange = { question = it },
            loading = loading,
            onSend = {
                val q = question
                question = ""
                askViewModel.send(q, transactions, actions)
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                // 内容铺到屏幕底，输入框自己让出底栏（+8dp 间距）
                .padding(start = 20.dp, end = 20.dp, bottom = barInset + 8.dp),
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
    showNewChat: Boolean,
    onNewChat: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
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
            IconButton(
                onClick = onNewChat,
                modifier = Modifier.align(Alignment.CenterStart),
            ) {
                Icon(
                    imageVector = AppIcons.AddCircle,
                    contentDescription = "新对话",
                    tint = MiuixTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
            }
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
                imageVector = AppIcons.Album,
                contentDescription = null,
                tint = cs.primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "拾账账本",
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
    val isDark = cs.background.luminance() < 0.5f
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(26.dp))
            // 只做配色区分，不加模糊：比页面底色深一档，不透明才能稳定拉开边界
            .background(
                if (isDark) Color(0xFF3E3E3E) else Color(0xFFE2E2E2),
                RoundedCornerShape(26.dp),
            )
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
                imageVector = AppIcons.Send,
                contentDescription = "发送",
                tint = if (canSend) Color.White else cs.onSurfaceVariantActions,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
