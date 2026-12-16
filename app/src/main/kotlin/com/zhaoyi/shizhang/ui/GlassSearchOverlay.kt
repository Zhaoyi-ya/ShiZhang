// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Adapted from Miuix 0.9.5-rc06 GlassSearchOverlay to add a trailing filter action.
package com.zhaoyi.shizhang.ui

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SearchClearButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurDefaults
import top.yukonga.miuix.kmp.blur.ProgressiveBlur
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.progressiveTextureBlur
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassSearchOverlayDefaults as SearchDefaults
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.glass.glass
import top.yukonga.miuix.kmp.glass.glassSearchBarTransition as miuixBarTransition
import top.yukonga.miuix.kmp.glass.glassShadow
import top.yukonga.miuix.kmp.glass.rememberGlassSearchBarAlpha as miuixBarAlpha
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

// Map one second of spring motion onto the 400ms search transition.
private val SearchModeEasing: Easing = run {
    val omega = 2.0 * PI / 0.75f
    val stiffness = (omega * omega).toFloat()
    val damping = (0.98f * 2.0 * omega).toFloat()
    val decay = -damping / 2f
    val frequency = sqrt(-(damping.toDouble() * damping - stiffness.toDouble() * 4)).toFloat() / 2f
    val sineCoefficient = decay / frequency
    Easing { fraction ->
        (
            1.0 + exp((decay * fraction).toDouble()) *
                (-cos((frequency * fraction).toDouble()) + sineCoefficient * sin((frequency * fraction).toDouble()))
            ).toFloat()
    }
}

@Composable
internal fun GlassSearchOverlay(
    onDismissRequest: () -> Unit,
    expanded: Boolean,
    label: String,
    trailing: @Composable () -> Unit,
    content: @Composable ColumnScope.(String, LazyListState) -> Unit,
) {
    val transition = updateTransition(expanded, label = "glassSearch")
    val progress = transition.animateFloat(
        transitionSpec = { tween(400, easing = SearchModeEasing) },
        label = "glassSearchGeometry",
    ) { if (it) 1f else 0f }
    val cancelAlpha = transition.animateFloat(
        transitionSpec = { tween(150, delayMillis = if (targetState) 100 else 0, easing = LinearEasing) },
        label = "glassSearchCancelMaterial",
    ) { if (it) 1f else 0f }
    val query = rememberTextFieldState()
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val direction = LocalLayoutDirection.current
    val active by remember(expanded, progress) {
        derivedStateOf { expanded || progress.value > 1f / 255f }
    }
    LaunchedEffect(expanded) {
        query.clearText()
        if (expanded) {
            focusRequester.requestFocus()
            keyboard?.show()
        } else if (active) {
            focusManager.clearFocus()
            keyboard?.hide()
        }
    }
    if (!active) return
    val colors = MiuixTheme.colorScheme
    val topInsets = WindowInsets.statusBars
    val list = rememberLazyListState()
    val backdrop = if (isRuntimeShaderSupported()) rememberLayerBackdrop() else null
    val barHeight = SearchDefaults.BarHeight + SearchDefaults.VerticalPadding * 2
    val headerHeight = barHeight + SearchDefaults.ProgressiveBlurOverhang
    // Results start below the progressive band. The two solid controls switch to
    // glass together only once the first row reaches their lower edge.
    val threshold = with(LocalDensity.current) {
        (SearchDefaults.VerticalPadding + SearchDefaults.ProgressiveBlurOverhang).toPx()
    }
    val overlap by remember(list, threshold) {
        derivedStateOf {
            list.layoutInfo.totalItemsCount > 0 &&
                (list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > threshold)
        }
    }
    val materialAlpha = animateFloatAsState(
        targetValue = if (expanded && overlap && backdrop != null) 1f else 0f,
        animationSpec = tween(450, easing = LinearEasing),
        label = "glassSearchPillMaterial",
    )
    val scrolled by remember(list) { derivedStateOf { list.canScrollBackward } }
    val maskAlpha = animateFloatAsState(
        targetValue = if (expanded && scrolled) 1f else 0f,
        animationSpec = tween(100, easing = LinearEasing),
        label = "glassSearchHeaderMask",
    )
    Box(
        Modifier.fillMaxSize()
            .onPreviewKeyEvent {
                if (it.key == Key.Escape && it.type == KeyEventType.KeyUp) {
                    onDismissRequest()
                    true
                } else false
            },
    ) {
        Box(
            Modifier.matchParentSize()
                .drawBehind { drawRect(colors.surface.copy(alpha = progress.value.coerceIn(0f, 1f))) }
                .clickable(interactionSource = null, indication = null) { keyboard?.hide() },
        )
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = progress.value }.imePadding()) {
            Column(
                Modifier.fillMaxSize()
                    .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
                    .background(colors.surface),
            ) {
                val text = query.text.toString()
                LaunchedEffect(text) { if (list.canScrollBackward) list.scrollToItem(0) }
                content(text, list)
            }
            val maskVisible by remember(maskAlpha) { derivedStateOf { maskAlpha.value > 0.001f } }
            Box(
                Modifier.fillMaxWidth()
                    .height(headerHeight + topInsets.asPaddingValues().calculateTopPadding())
                    .graphicsLayer { alpha = maskAlpha.value }
                    .then(
                        if (backdrop != null) {
                            val blend = remember(colors.surface) { listOf(BlendColorEntry(colors.surface.copy(alpha = 0.3f))) }
                            Modifier.progressiveTextureBlur(
                                backdrop = backdrop,
                                shape = RectangleShape,
                                gradient = ProgressiveBlur.Top.copy(curve = 0.5f),
                                blurRadius = GlassTopAppBarDefaults.ProgressiveBlurRadius.value,
                                colors = BlurDefaults.blurColors(blendColors = blend),
                                enabled = maskVisible,
                            )
                        } else {
                            Modifier.background(Brush.verticalGradient(0f to colors.surface, 0.82f to colors.surface.copy(alpha = 0.85f), 1f to Color.Transparent))
                        },
                    ),
            )
            Box(
                Modifier.fillMaxWidth().windowInsetsPadding(topInsets)
                    .padding(horizontal = SearchDefaults.HorizontalPadding, vertical = SearchDefaults.VerticalPadding)
                    .graphicsLayer { translationY = -topInsets.getTop(this) * (1f - progress.value) },
            ) {
                BasicTextField(
                    state = query,
                    enabled = expanded,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = MiuixTheme.textStyles.body1.copy(color = colors.onSurface),
                    cursorBrush = SolidColor(colors.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    onKeyboardAction = { keyboard?.hide() },
                    modifier = Modifier.fillMaxWidth()
                        .layout { measurable, constraints ->
                            val endSpace = (54.dp.toPx() * progress.value).toInt()
                            val width = (constraints.maxWidth - endSpace).coerceAtLeast(0)
                            val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                            layout(constraints.maxWidth, placeable.height) { placeable.placeRelative(0, 0) }
                        }
                        .height(SearchDefaults.BarHeight)
                        .focusRequester(focusRequester),
                    decorator = { field ->
                        Box(Modifier.fillMaxSize()) {
                            SearchPill(backdrop, materialAlpha)
                            Row(
                                Modifier.fillMaxSize().padding(start = 16.dp, end = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(AppIcons.Search, null, Modifier.size(28.dp), tint = colors.onSurfaceContainerHigh)
                                Box(Modifier.weight(1f)) {
                                    if (query.text.isEmpty()) Text(label, color = colors.onSurfaceContainerHigh, style = MiuixTheme.textStyles.body1)
                                    field()
                                }
                                if (query.text.isNotEmpty()) {
                                    SearchClearButton(
                                        onClick = {
                                            query.clearText()
                                            focusRequester.requestFocus()
                                        },
                                        modifier = Modifier.size(24.dp),
                                        contentDescription = "清空",
                                    )
                                }
                                trailing()
                            }
                        }
                    },
                )
                Box(
                    Modifier.align(Alignment.CenterEnd)
                        .graphicsLayer {
                            val fraction = progress.value
                            translationX = 66.dp.toPx() * (1f - fraction) * if (direction == LayoutDirection.Ltr) 1f else -1f
                            scaleX = fraction
                            scaleY = fraction
                            alpha = cancelAlpha.value
                            val blur = 50f * (1f - cancelAlpha.value)
                            renderEffect = if (backdrop != null && blur > 0.5f) BlurEffect(blur, blur, TileMode.Decal) else null
                        },
                ) {
                    SearchPill(backdrop, materialAlpha)
                    IconButton(onClick = onDismissRequest, enabled = expanded, modifier = Modifier.size(SearchDefaults.BarHeight)) {
                        Icon(AppIcons.Close, "取消", Modifier.size(28.dp), tint = colors.onSurface)
                    }
                }
            }
        }
    }
}

@Composable
private fun BoxScope.SearchPill(backdrop: Backdrop?, progress: State<Float>) {
    val shape = remember { GlassShape(SearchDefaults.BarHeight / 2) }
    Box(
        Modifier.matchParentSize()
            .glassShadow(shape, SearchDefaults.shadow(), progress.value)
            .background(MiuixTheme.colorScheme.surfaceContainerHigh, shape),
    ) {
        if (backdrop != null && progress.value > 0.001f) {
            Box(
                Modifier.matchParentSize()
                    .graphicsLayer { alpha = progress.value }
                    .glass(
                        backdrop = backdrop,
                        shape = shape,
                        material = SearchDefaults.material(),
                        stroke = SearchDefaults.stroke(),
                        shading = false,
                    ),
            )
        }
    }
}

@Composable
internal fun rememberGlassSearchBarAlpha(expanded: Boolean) = miuixBarAlpha(expanded)

@Composable
internal fun Modifier.glassSearchBarTransition(expanded: Boolean, barAlpha: () -> Float): Modifier =
    this.miuixBarTransition(expanded, barAlpha = barAlpha)
