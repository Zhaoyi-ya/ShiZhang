package com.zhaoyi.shizhang.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.zhaoyi.shizhang.data.CustomCategories
import com.zhaoyi.shizhang.data.TransactionType
import com.zhaoyi.shizhang.data.categoriesFor
import kotlin.math.abs
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.DrawerListHandle
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 拖动期间只调整预览。手指松开后再写入一次，系统中断手势时保留原顺序。 */
@Stable
internal class CategoryDrag(private val type: TransactionType, private val list: LazyListState) {
    private var preview by mutableStateOf<List<String>?>(null)
    val rows get() = preview ?: categoriesFor(type)
    var active by mutableStateOf<String?>(null)
        private set
    private var center by mutableFloatStateOf(0f)
    private var released by mutableStateOf<String?>(null)
    private var residual by mutableStateOf(Animatable(0f))

    private fun row(name: String) = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == name }

    fun begin(name: String) {
        val item = row(name) ?: return
        released = null
        center = item.offset + item.size / 2f
        active = name
    }

    fun move(delta: Float) {
        val key = active ?: return
        val layout = list.layoutInfo
        center = (center + delta).coerceIn(layout.viewportStartOffset.toFloat(), layout.viewportEndOffset.toFloat())
        val source = row(key) ?: return
        val order = rows
        val from = order.indexOf(key)
        // 列表第一项是收支切换。等待刚才的换位完成布局后再判断，不重复交换。
        if (from < 0 || source.index != from + 1) return
        val target = layout.visibleItemsInfo.filter { it.key is String }
            .minByOrNull { abs(it.offset + it.size / 2f - center) } ?: return
        if (target.key == key) return
        val to = order.indexOf(target.key as String)
        if (to < 0) return
        // 首个可见项改变位置时固定视口，避免 LazyColumn 自动跟随该项跳动。
        val first = list.firstVisibleItemIndex
        if (first == source.index || first == target.index) {
            list.requestScrollToItem(first, list.firstVisibleItemScrollOffset)
        }
        preview = order.toMutableList().apply { add(to, removeAt(from)) }
    }

    fun finish(commit: Boolean) {
        val name = active ?: return
        if (commit) {
            val order = rows
            val targetIndex = order.indexOf(name) + 1
            val target = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == targetIndex }
            if (target != null) {
                residual = Animatable(center - target.offset - target.size / 2f)
                released = name
            }
            CustomCategories.save(type, order)
        }
        preview = null
        active = null
    }

    fun shift(name: String, delta: Int): Boolean {
        val order = rows
        val from = order.indexOf(name)
        val to = from + delta
        if (active != null || from < 0 || to !in order.indices) return false
        CustomCategories.save(type, order.toMutableList().apply { add(to, removeAt(from)) })
        return true
    }

    fun Modifier.categoryMotion(scope: LazyItemScope, name: String): Modifier = when (name) {
        active -> zIndex(1f).graphicsLayer {
            val item = row(name)
            translationY = if (item != null) center - item.offset - item.size / 2f else 0f
        }
        released -> zIndex(1f).graphicsLayer { translationY = residual.value }
        else -> with(scope) { this@categoryMotion.animateItem() }
    }

    @Composable
    fun Motion() {
        val density = LocalDensity.current
        LaunchedEffect(released) {
            if (released != null) {
                residual.animateTo(0f, spring())
                released = null
            }
        }
        LaunchedEffect(active, density) {
            val key = active ?: return@LaunchedEffect
            val edge = with(density) { 64.dp.toPx() }
            val speed = with(density) { 620.dp.toPx() }
            var last = withFrameNanos { it }
            while (active == key) {
                val now = withFrameNanos { it }
                val dt = ((now - last) / 1_000_000_000f).coerceAtMost(0.04f)
                last = now
                val layout = list.layoutInfo
                val bottom = layout.viewportEndOffset - layout.afterContentPadding
                val pressure = when {
                    center < edge -> (center - edge) / edge
                    center > bottom - edge -> (center - bottom + edge) / edge
                    else -> 0f
                }.coerceIn(-1f, 1f)
                if (pressure != 0f) list.scrollBy(pressure * speed * dt)
                move(0f)
            }
        }
    }
}

private val categoryHandle by lazy { MiuixIcons.Symbol.DrawerListHandle.toImageVector() }

@Composable
internal fun CategoryHandle(name: String, drag: CategoryDrag) {
    Box(
        Modifier.size(44.dp).semantics {
            customActions = listOf(
                CustomAccessibilityAction("上移") { drag.shift(name, -1) },
                CustomAccessibilityAction("下移") { drag.shift(name, 1) },
            )
        }.pointerInput(name, drag) {
            detectVerticalDragGestures(
                onDragStart = { drag.begin(name) },
                onDragEnd = { drag.finish(commit = true) },
                onDragCancel = { drag.finish(commit = false) },
            ) { change, delta ->
                change.consume()
                drag.move(delta)
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        Icon(categoryHandle, "拖动排序", Modifier.size(26.dp), tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}
