package com.zhaoyi.shizhang.ui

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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.zhaoyi.shizhang.R
import com.zhaoyi.shizhang.util.Library
import com.zhaoyi.shizhang.util.SimpleJsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun LicensePage(onBack: () -> Unit, enableBlur: Boolean = true) {
    val resources = LocalResources.current
    val blurSupported = isRuntimeShaderSupported()
    val blurOn = enableBlur && blurSupported
    val surface = MiuixTheme.colorScheme.surface
    val backdrop = rememberLayerBackdrop(backgroundColor = surface)
    val scrollBehavior = MiuixScrollBehavior()
    val listState = rememberLazyListState()

    val libraries by produceState<List<Library>?>(initialValue = null, key1 = resources) {
        value = withContext(Dispatchers.IO) {
            try {
                val json = resources.openRawResource(R.raw.third_party).bufferedReader().use { it.readText() }
                SimpleJsonParser(json).parseLibs().libraries
            } catch (e: Exception) {
                android.util.Log.w("LicensePage", "无法读取开源许可", e)
                emptyList()
            }
        }
    }

    Scaffold(
        topBar = {
            CollapseTopBar(
                title = "第三方开源许可",
                scrollBehavior = scrollBehavior,
                listState = listState,
                backdrop = backdrop.takeIf { blurOn },
                back = onBack,
            )
        },
    ) { innerPadding ->
        val uriHandler = LocalUriHandler.current
        PageContent(backdrop.takeIf { blurOn }, Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().pageScroll(scrollBehavior),
                    overscrollEffect = null,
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
