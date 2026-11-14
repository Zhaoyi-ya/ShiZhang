package com.zhaoyi.maji.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zhaoyi.maji.data.Transaction
import com.zhaoyi.maji.island.AskClient
import kotlinx.coroutines.launch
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
 *  - 快捷词贴在输入框上方，随时能点；
 *  - 底部一颗胶囊输入框 + 圆形发送键，键盘弹起时整体上移。
 *
 * 数据链路不变：本地 [com.zhaoyi.maji.data.LedgerTools] 提供只读聚合，模型自己决定查哪一段。
 */
@Composable
fun AskPage(
    transactions: List<Transaction>,
    onSettingsClick: () -> Unit = {},
    onInsert: (suspend (Transaction) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var question by remember { mutableStateOf("") }
    var asked by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun ask(text: String) {
        val q = text.trim()
        if (q.isBlank() || loading) return
        asked = q
        question = ""
        loading = true
        error = null
        answer = ""
        scope.launch {
            try {
                answer = AskClient.ask(context, q, transactions, onInsert).answer
            } catch (e: Exception) {
                error = friendlyError(e.message)
            } finally {
                loading = false
            }
        }
    }

    val cs = MiuixTheme.colorScheme
    val hasResult = answer.isNotBlank() || error != null || loading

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
        AskHeader(onSettingsClick)

        // ---- 主区域 ----
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            contentAlignment = if (hasResult) Alignment.TopStart else Alignment.Center,
        ) {
            if (!hasResult) {
                Greeting()
            } else {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(top = 8.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // 用户问句：右对齐气泡
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Text(
                            text = asked,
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
                        loading -> Text(
                            text = "正在查账…",
                            color = cs.onSurfaceVariantActions,
                            fontSize = 15.sp,
                        )

                        error != null -> Text(
                            text = error!!,
                            color = cs.error,
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                        )

                        else -> {
                            MarkdownText(
                                text = answer,
                                color = cs.onSurface,
                                fontSize = 15.sp,
                                lineHeight = 23.sp,
                            )
                            Text(
                                text = "数据在本地统计，只把本次查询的汇总发给模型",
                                color = cs.onSurfaceVariantActions,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }
            }
        }

        // ---- 输入胶囊（紧贴悬浮底栏上方）----
        AskInputBar(
            value = question,
            onValueChange = { question = it },
            loading = loading,
            onSend = { ask(question) },
            modifier = Modifier.padding(
                start = 20.dp,
                end = 20.dp,
                bottom = 8.dp,
            ),
        )
    }
}

@Composable
private fun AskHeader(onSettingsClick: () -> Unit) {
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
                        text = "问点什么，比如这个月花了多少",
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

/**
 * 把后端抛出的原始异常整理成用户能看懂的一句话。
 * 完整堆栈/响应体已经写进 AppLog，界面上不需要暴露。
 */
private fun friendlyError(raw: String?): String {
    val m = raw.orEmpty()
    return when {
        m.contains("未登录") || m.contains("登录已过期") -> "还没有登录小米 MiMo，请先到设置页登录。"
        m.contains("未配置 API") || m.contains("未配置模型") -> "OpenAI 兼容后端还没配置完整，请到设置页填写。"
        m.contains("HTTP 401") -> "登录状态已失效，请到设置页重新登录 MiMo。"
        m.contains("HTTP 400") -> "模型接口拒绝了这次请求，稍后重试或换个问法。"
        m.contains("timeout", true) || m.contains("超时") -> "网络超时了，检查一下网络再试。"
        m.contains("HTTP 5") -> "模型服务暂时不可用，稍后再试。"
        m.isBlank() -> "查询失败，请稍后再试。"
        else -> m.take(160)
    }
}
