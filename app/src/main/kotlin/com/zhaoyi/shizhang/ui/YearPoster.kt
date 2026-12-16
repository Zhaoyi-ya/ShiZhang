package com.zhaoyi.shizhang.ui

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zhaoyi.shizhang.data.Transaction
import com.zhaoyi.shizhang.data.TransactionType
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.Year
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Download
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun AnnualPage(model: MainViewModel, back: () -> Unit) {
    val rows = model.ledger.collectAsStateWithLifecycle().value.statistics
    val currentYear = Year.now().value
    var year by rememberSaveable { mutableIntStateOf(currentYear) }
    val report = remember(rows, year) { annualTotals(rows, yearRange(year)) }
    val layer = rememberGraphicsLayer()
    val surface = MiuixTheme.colorScheme.surface
    val save = rememberSavePoster(layer, year)

    LedgerSection("年度账单", back, floatingAction = { backdrop ->
        if (report.hasEntries) {
            SectionFab(backdrop, "保存年度长图", onClick = save) {
                Icon(remember { MiuixIcons.Symbol.Download.toImageVector() }, "保存年度长图", Modifier.size(28.dp))
            }
        }
    }) {
        item {
            Box(Modifier.fillMaxWidth()) {
                // 两张卡片在同一个列表项内完整绘制。导出保留页面边距，不包含翻年按钮和悬浮按钮。
                Column(
                    Modifier.fillMaxWidth().drawWithContent {
                        val inset = 12.dp.roundToPx()
                        val width = size.width.toInt() + 2 * inset
                        val height = size.height.toInt() + 2 * inset
                        layer.record(size = IntSize(width, height)) {
                            drawRect(surface)
                            translate(inset.toFloat(), inset.toFloat()) {
                                this@drawWithContent.drawContent()
                            }
                        }
                        translate(-inset.toFloat(), -inset.toFloat()) { drawLayer(layer) }
                    },
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.fillMaxWidth().heightIn(min = 40.dp), contentAlignment = Alignment.Center) {
                        Text("${year} 年", style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Medium)
                    }
                    AnnualTotalsCard(report)
                    if (report.topCategories.isNotEmpty()) TopExpensesCard(report)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    IconButton(onClick = { year-- }, enabled = year > 1) {
                        Icon(AppIcons.ChevronBackward, "上一年")
                    }
                    IconButton(onClick = { year++ }, enabled = year < currentYear) {
                        Icon(
                            AppIcons.ChevronForward, "下一年",
                            tint = if (year < currentYear) MiuixTheme.colorScheme.onSurface
                            else MiuixTheme.colorScheme.disabledOnSurface,
                        )
                    }
                }
            }
        }
    }
}

private data class AnnualTotals(
    val income: BigDecimal,
    val expense: BigDecimal,
    val topCategories: List<Map.Entry<String, BigDecimal>>,
    val hasEntries: Boolean,
)

// 调用方已按原支出净额抵扣退款，并剔除了不计入统计的账单。
private fun annualTotals(rows: List<Transaction>, range: LongRange): AnnualTotals {
    var income = BigDecimal.ZERO
    var expense = BigDecimal.ZERO
    var hasEntries = false
    val categories = mutableMapOf<String, BigDecimal>()
    for (row in rows) {
        if (row.date !in range) continue
        hasEntries = true
        val amount = BigDecimal.valueOf(row.amount)
        if (row.type == TransactionType.INCOME) {
            income += amount
        } else {
            expense += amount
            val category = row.category.substringBefore(" › ")
            categories[category] = categories.getOrDefault(category, BigDecimal.ZERO) + amount
        }
    }
    val top = categories.entries.filter { it.value.signum() > 0 }.sortedByDescending { it.value }.take(3)
    return AnnualTotals(income, expense, top, hasEntries)
}

// 报表页已有分类详情，只复用年度收支卡片。
@Composable
internal fun AnnualSummary(rows: List<Transaction>, range: LongRange) {
    AnnualTotalsCard(remember(rows, range) { annualTotals(rows, range) })
}

@Composable
private fun AnnualTotalsCard(report: AnnualTotals) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (report.hasEntries) {
                AmountRow("全年收入", report.income)
                AmountRow("全年支出", report.expense)
                HorizontalDivider()
                AmountRow("全年结余", report.income - report.expense, highlight = true)
            } else {
                Text("这一年暂无账单", style = MiuixTheme.textStyles.body1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
    }
}

@Composable
private fun TopExpensesCard(report: AnnualTotals) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text("主要支出", style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Medium)
            report.topCategories.forEach { (name, amount) ->
                val visual = categoryVisual(name)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(visual.icon, null, modifier = Modifier.size(22.dp), tint = visual.color)
                        AmountRow(name, amount)
                    }
                    LinearProgressIndicator(
                        progress = { (amount.toDouble() / report.expense.toDouble()).toFloat() },
                        colors = ProgressIndicatorDefaults.progressIndicatorColors(foregroundColor = visual.color),
                    )
                }
            }
        }
    }
}

@Composable
private fun AmountRow(label: String, amount: BigDecimal, highlight: Boolean = false) {
    val style = MiuixTheme.textStyles.body1
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = style, modifier = Modifier.weight(1f).padding(end = 8.dp),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("¥ %,.2f".format(Locale.CHINA, amount), style = style, fontWeight = FontWeight.Medium,
            color = if (highlight) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface)
    }
}

@Composable
private fun rememberSavePoster(layer: GraphicsLayer, year: Int): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var png by remember { mutableStateOf<ByteArray?>(null) }
    fun notify(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val bytes = png
        png = null
        if (uri == null || bytes == null) {
            saving = false
            if (uri != null) notify("请重新保存年度长图")
        } else {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        requireNotNull(context.contentResolver.openOutputStream(uri, "w")).use { it.write(bytes) }
                    }
                    notify("年度长图已保存")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    notify("长图保存失败")
                } finally {
                    saving = false
                }
            }
        }
    }

    return {
        if (!saving) {
            saving = true
            scope.launch {
                try {
                    // 打开系统选择器前生成快照，避免应用退到后台后丢失绘图层。
                    val bitmap = layer.toImageBitmap().asAndroidBitmap()
                    png = try {
                        withContext(Dispatchers.IO) {
                            ByteArrayOutputStream().use {
                                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                                it.toByteArray()
                            }
                        }
                    } finally {
                        bitmap.recycle()
                    }
                    picker.launch("拾账-$year.png")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    png = null
                    saving = false
                    notify("长图生成失败")
                }
            }
        }
    }
}
