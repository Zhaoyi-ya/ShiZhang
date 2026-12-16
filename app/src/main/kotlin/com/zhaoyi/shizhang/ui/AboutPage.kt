package com.zhaoyi.shizhang.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode as ComposeBlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zhaoyi.shizhang.R
import com.zhaoyi.shizhang.ui.effect.BgEffectBackground
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurBlendMode
import top.yukonga.miuix.kmp.blur.BlurDefaults
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.blur.textureBlur
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.zhaoyi.shizhang.BuildConfig

private const val AUTHOR = "Zhaoyi-ya"
private const val AUTHOR_URL = "https://github.com/$AUTHOR"
private const val REPOSITORY_URL = "$AUTHOR_URL/ShiZhang"

@Composable
fun AboutPage(onBack: () -> Unit, enableBlur: Boolean = true, onLicenseClick: () -> Unit) {
    val ctx = LocalContext.current
    val uriHandler = LocalUriHandler.current
    fun openLink(url: String) {
        try {
            uriHandler.openUri(url)
        } catch (_: IllegalArgumentException) {
            android.widget.Toast.makeText(ctx, "没有可打开链接的应用", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    val versionName = BuildConfig.VERSION_NAME
    val isDark = isSystemInDarkTheme()
    val blurOn = enableBlur && isRuntimeShaderSupported()
    val surface = MiuixTheme.colorScheme.surface

    val scrollBehavior = MiuixScrollBehavior()
    val lazyListState = rememberLazyListState()
    val density = LocalDensity.current

    val scrollProgress by remember {
        derivedStateOf {
            when {
                lazyListState.firstVisibleItemIndex > 0 -> 1f
                else -> {
                    val spacer = lazyListState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "spacer" }
                    if (spacer != null && spacer.size > 0) {
                        (lazyListState.firstVisibleItemScrollOffset.toFloat() / spacer.size).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                }
            }
        }
    }

    val backdrop = rememberLayerBackdrop(backgroundColor = surface)

    // 对齐 Miuix 示例：深色用 Overlay_Thin_Light、浅色用 Pured_Regular_Light，
    // 远高于原先 0.70f 不透明表面，卡片因此呈现高透毛玻璃质感。
    val cardBlend = if (isDark) {
        BlurDefaults.blurColors(
            blendColors = listOf(
                BlendColorEntry(Color(0x4DA9A9A9), BlurBlendMode.Luminosity),
                BlendColorEntry(Color(0x1A9C9C9C), BlurBlendMode.PlusDarker),
            )
        )
    } else {
        BlurDefaults.blurColors(
            blendColors = listOf(
                BlendColorEntry(Color(0x340034F9), BlurBlendMode.Overlay),
                BlendColorEntry(Color(0xB3FFFFFF), BlurBlendMode.HardLight),
            )
        )
    }
    val logoBlend = remember(isDark) {
        if (isDark) {
            listOf(
                BlendColorEntry(Color(0xe6a1a1a1), BlurBlendMode.ColorDodge),
                BlendColorEntry(Color(0x4de6e6e6), BlurBlendMode.LinearLight),
                BlendColorEntry(Color(0xff1af500), BlurBlendMode.Lab),
            )
        } else {
            listOf(
                BlendColorEntry(Color(0xcc4a4a4a), BlurBlendMode.ColorBurn),
                BlendColorEntry(Color(0xff4f4f4f), BlurBlendMode.LinearLight),
                BlendColorEntry(Color(0xff1af200), BlurBlendMode.Lab),
            )
        }
    }

    var headerHeightDp by remember { mutableStateOf(300.dp) }

    Scaffold(
        topBar = {
            CollapseTopBar(
                title = "关于",
                scrollBehavior = scrollBehavior,
                listState = lazyListState,
                backdrop = backdrop.takeIf { blurOn },
                back = onBack,
                expandable = false,
                titleAlpha = { ((scrollProgress - 0.35f) / 0.65f).coerceIn(0f, 1f) },
            )
        },
    ) { innerPadding ->
                BgEffectBackground(
                    dynamicBackground = blurOn,
                    modifier = Modifier.fillMaxSize(),
                    bgModifier = if (blurOn) Modifier.layerBackdrop(backdrop) else Modifier,
                    isFullSize = true,
                    isDarkTheme = isDark,
                ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 52.dp)
                        .onGloballyPositioned { coordinates ->
                            headerHeightDp = with(density) { coordinates.size.height.toDp() }
                        }
                        .graphicsLayer {
                            alpha = 1f - (scrollProgress / 0.35f).coerceIn(0f, 1f)
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(88.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color.White),
                    ) {
                        Image(
                            painter = painterResource(R.mipmap.ic_launcher),
                            contentDescription = null,
                            modifier = Modifier.size(74.dp),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "拾账",
                        color = MiuixTheme.colorScheme.onBackground,
                        fontWeight = FontWeight.Bold,
                        fontSize = 35.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (blurOn) {
                                    Modifier.textureBlur(
                                        backdrop = backdrop,
                                        shape = RoundedCornerShape(16.dp),
                                        blurRadius = 150f,
                                        colors = BlurDefaults.blurColors(blendColors = logoBlend),
                                        contentBlendMode = ComposeBlendMode.DstIn,
                                    )
                                } else {
                                    Modifier
                                },
                            ),
                    )
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = "v$versionName",
                        fontSize = 14.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                LazyColumn(
                    state = lazyListState,
                    modifier = Modifier.fillMaxSize().pageScroll(scrollBehavior),
                    overscrollEffect = null,
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
                ) {
                    item(key = "spacer") {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                // 卡片整体下移，定位对齐 Miuix 示例关于页：
                                // 除 logo 高度外再让出「顶栏 52dp + logo 额外留白 40dp」
                                .height(headerHeightDp + 92.dp + 126.dp),
                        )
                    }
                    item(key = "cards") {
                        val valueStyle = MiuixTheme.textStyles.body2.fontSize
                        val valueColor = MiuixTheme.colorScheme.onSurfaceVariantActions
                        Card(
                            modifier = Modifier.fillMaxWidth().then(
                                if (blurOn) {
                                    Modifier.textureBlur(
                                        backdrop = backdrop,
                                        shape = RoundedCornerShape(16.dp),
                                        blurRadius = 60f,
                                        colors = cardBlend,
                                    )
                                } else {
                                    Modifier
                                },
                            ),
                            colors = if (blurOn) {
                                CardDefaults.defaultColors(Color.Transparent, Color.Transparent)
                            } else {
                                CardDefaults.defaultColors(MiuixTheme.colorScheme.surfaceContainer, Color.Transparent)
                            },
                        ) {
                            ArrowPreference(
                                title = "作者",
                                endActions = {
                                    Text(AUTHOR, fontSize = valueStyle, color = valueColor)
                                },
                                onClick = { openLink(AUTHOR_URL) },
                            )
                            ArrowPreference(
                                title = "版本",
                                endActions = {
                                    Text(versionName, fontSize = valueStyle, color = valueColor)
                                },
                                onClick = { openLink("$REPOSITORY_URL/releases") },
                            )
                            ArrowPreference(
                                title = "开源地址",
                                endActions = {
                                    Text("GitHub", fontSize = valueStyle, color = valueColor)
                                },
                                onClick = { openLink(REPOSITORY_URL) },
                            )
                            ArrowPreference(
                                title = "第三方开源许可",
                                summary = "所用开源项目与许可",
                                onClick = onLicenseClick,
                            )
                        }

                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        }
    }
}
