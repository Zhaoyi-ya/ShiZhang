package com.zhaoyi.maji.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.zhaoyi.maji.R
import com.zhaoyi.maji.util.Library
import com.zhaoyi.maji.util.SimpleJsonParser
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.utils.overScrollVertical
import dev.chrisbanes.haze.rememberHazeState
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronBackward
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun LicensePage(onBack: () -> Unit, enableBlur: Boolean = true) {
    val context = LocalContext.current
    val blurSupported = isRuntimeShaderSupported()
    val blurOn = enableBlur && blurSupported
    val surface = MiuixTheme.colorScheme.surface
    val backdrop = rememberLayerBackdrop {
        drawRect(surface)
        drawContent()
    }
    val barColor = if (blurOn) Color.Transparent else surface
    val hazeState = rememberHazeState()
    val useProgressive = blurOn
    val scrollBehavior = MiuixScrollBehavior()
    // 与通知识别一致：TopAppBar 没有大标题，scrollBehavior.contentOffset 恒为 0，
    // 「是否滚动过」必须以列表状态为准
    val listState = rememberLazyListState()

    val libraries by produceState<List<Library>?>(initialValue = null) {
        try {
            val json = context.resources.openRawResource(R.raw.third_party)
                .bufferedReader()
                .readText()
            value = SimpleJsonParser(json).parseLibs().libraries
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    Scaffold(
        topBar = {
            BlurTopBar(backdrop, blurOn, useProgressive, hazeState) {
                // 必须用带 largeTitle 的折叠顶栏：没有大标题就不会折叠，
                // collapsedFraction 恒为 0，按钮背景永远不出现
                CollapseTopBar(
                    title = "第三方开源许可",
                    scrollBehavior = scrollBehavior,
                    barColor = barColor,
                    navigationIcon = {
                        GlassTopIconButton(
                            onClick = onBack,
                            backdrop = backdrop,
                            // 与 Miuix 一致：只要标题栏开始折叠就给按钮加背景，
                            // 与内容能否撑满一页无关
                            scrolled = scrollBehavior.state.collapsedFraction > 0.01f,
                        ) { Icon(MiuixIcons.ChevronBackward, "返回") }
                    },
                )
            }
        },
    ) { innerPadding ->
        val uriHandler = LocalUriHandler.current
        BlurContentBox(
            backdrop = backdrop,
            useProgressive = useProgressive,
            hazeState = hazeState,
            modifier = Modifier.fillMaxSize(),
        ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .overScrollVertical()
                        .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = innerPadding.calculateTopPadding() + 12.dp, bottom = innerPadding.calculateBottomPadding() + 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                items(libraries ?: emptyList(), key = { it.uniqueId }) { library ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp),
                    ) {
                        ArrowPreference(
                            title = library.name,
                            summary = library.licenses.firstOrNull() ?: "",
                            onClick = {
                                library.website?.let { uriHandler.openUri(it) }
                            },
                        )
                    }
                }
            }
        }
    }
}
