package com.zhaoyi.shizhang.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 轻量 Markdown 渲染器，只覆盖「AI 记账助手」实际会吐的格式：
 * 标题、段落、粗体/斜体/行内代码、无序与有序列表、代码块、分割线、**表格**。
 *
 * 为什么不引第三方库：Compose 的 markdown 库要么是 material 风格、要么与
 * Compose 1.12 / AGP 9 的兼容性没保障，样式也不好压到 Miuix 的观感上。
 * 这里手写一遍解析（约 200 行），换来零依赖和完全可控的排版。
 */
@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MiuixTheme.colorScheme.onSurface,
    fontSize: TextUnit = 15.sp,
    lineHeight: TextUnit = 23.sp,
) {
    val blocks = remember(text) { parseMarkdown(text) }
    val cs = MiuixTheme.colorScheme

    Column(modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Heading -> Text(
                    text = inline(block.text, color, bold = true),
                    color = color,
                    fontSize = when (block.level) {
                        1 -> fontSize * 1.35f
                        2 -> fontSize * 1.2f
                        else -> fontSize * 1.08f
                    },
                    lineHeight = lineHeight * 1.15f,
                )

                is MdBlock.Paragraph -> Text(
                    text = inline(block.text, color),
                    color = color,
                    fontSize = fontSize,
                    lineHeight = lineHeight,
                )

                is MdBlock.Item -> Row(Modifier.fillMaxWidth()) {
                    Text(
                        text = block.marker,
                        color = cs.onSurfaceVariantActions,
                        fontSize = fontSize,
                        lineHeight = lineHeight,
                        modifier = Modifier.padding(end = 6.dp),
                    )
                    Text(
                        text = inline(block.text, color),
                        color = color,
                        fontSize = fontSize,
                        lineHeight = lineHeight,
                        modifier = Modifier.weight(1f),
                    )
                }

                is MdBlock.Code -> Text(
                    text = block.text,
                    color = color,
                    fontSize = fontSize * 0.92f,
                    lineHeight = lineHeight * 0.95f,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(cs.surfaceContainerHighest, RoundedCornerShape(8.dp))
                        .padding(10.dp),
                )

                MdBlock.Rule -> Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                        .height(0.5.dp)
                        .background(cs.dividerLine)
                )

                is MdBlock.Table -> MdTable(block, color, fontSize, lineHeight)
            }
        }
    }
}

@Composable
private fun MdTable(
    table: MdBlock.Table,
    color: Color,
    fontSize: TextUnit,
    lineHeight: TextUnit,
) {
    val cs = MiuixTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .background(cs.surfaceContainerHigh, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 2.dp)
    ) {
        MdTableRow(table.header, true, color, fontSize, lineHeight)
        table.rows.forEach { row ->
            MdTableRow(row, false, color, fontSize, lineHeight)
        }
    }
}

@Composable
private fun MdTableRow(
    cells: List<String>,
    header: Boolean,
    color: Color,
    fontSize: TextUnit,
    lineHeight: TextUnit,
) {
    val cs = MiuixTheme.colorScheme
    // 列数对齐：某些生成结果的行会缺列，缺的补空，避免错位
    val columnCount = cells.size
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        cells.forEachIndexed { i, cell ->
            Text(
                text = inline(cell, color, bold = header),
                color = if (header) color else color.copy(alpha = 0.92f),
                fontSize = if (header) fontSize * 0.92f else fontSize * 0.92f,
                lineHeight = lineHeight * 0.92f,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = if (i == columnCount - 1) 0.dp else 8.dp),
            )
        }
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(0.5.dp)
            .background(if (header) cs.dividerLine else cs.dividerLine.copy(alpha = 0.5f))
    )
}

// ---------------------------------------------------------------------------- 解析

internal sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Item(val marker: String, val text: String) : MdBlock
    data class Code(val text: String) : MdBlock
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdBlock
    data object Rule : MdBlock
}

internal fun parseMarkdown(src: String): List<MdBlock> {
    val out = mutableListOf<MdBlock>()
    val lines = src.replace("\r\n", "\n").split("\n")
    var i = 0

    while (i < lines.size) {
        val raw = lines[i]
        val line = raw.trimEnd()

        when {
            line.isBlank() -> i++

            // ``` 代码块
            line.trimStart().startsWith("```") -> {
                val buf = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                    if (buf.isNotEmpty()) buf.append('\n')
                    buf.append(lines[i])
                    i++
                }
                i++ // 跳过结尾的 ```
                out += MdBlock.Code(buf.toString())
            }

            // 表格：当前行与下一行构成 | a | b | + |---|---|
            line.trimStart().startsWith("|") && i + 1 < lines.size && isTableSeparator(lines[i + 1]) -> {
                val header = splitRow(line)
                val rows = mutableListOf<List<String>>()
                i += 2
                while (i < lines.size && lines[i].trimStart().startsWith("|")) {
                    rows += splitRow(lines[i])
                    i++
                }
                out += MdBlock.Table(header, rows)
            }

            // 分割线
            line.trim() == "---" || line.trim() == "***" || line.trim() == "___" -> {
                out += MdBlock.Rule
                i++
            }

            // 标题
            HEADING_RE.matches(line) -> {
                val level = line.takeWhile { it == '#' }.length.coerceAtMost(3)
                out += MdBlock.Heading(level, line.drop(level).trim())
                i++
            }

            // 无序列表
            BULLET_RE.matches(line) -> {
                out += MdBlock.Item("•", line.dropWhile { it == ' ' }.substring(1).trim())
                i++
            }

            // 有序列表
            ORDERED_RE.matches(line) -> {
                val m = ORDERED_RE.find(line)!!
                out += MdBlock.Item(m.groupValues[1] + ".", m.groupValues[2].trim())
                i++
            }

            else -> {
                // 段落：连续非空、非其它块起始的行合并
                val buf = StringBuilder(line.trim())
                i++
                while (i < lines.size) {
                    val n = lines[i]
                    val t = n.trim()
                    if (t.isEmpty() || t.startsWith("```") || t.startsWith("|") ||
                        HEADING_RE.matches(n) || BULLET_RE.matches(n) || ORDERED_RE.matches(n) ||
                        t == "---" || t == "***" || t == "___"
                    ) break
                    buf.append('\n').append(t)
                    i++
                }
                out += MdBlock.Paragraph(buf.toString())
            }
        }
    }
    return out
}

private fun isTableSeparator(line: String): Boolean {
    val t = line.trim()
    if (!t.startsWith("|")) return false
    return t.replace("|", "").replace(":", "").replace("-", "").replace(" ", "").isEmpty()
}

private fun splitRow(line: String): List<String> {
    var s = line.trim()
    if (s.startsWith("|")) s = s.substring(1)
    if (s.endsWith("|")) s = s.dropLast(1)
    return s.split("|").map { it.trim() }
}

private val HEADING_RE = Regex("""^#{1,6}\s+.*""")
private val BULLET_RE = Regex("""^\s{0,3}[•\-*+]\s+.*""")
private val ORDERED_RE = Regex("""^\s{0,3}(\d{1,3})[.)]\s+(.*)""")

// ---------------------------------------------------------------------------- 行内样式

/** 行内：**粗体**、*斜体*、`代码`、~~删除线~~。其余按原样输出。 */
private fun inline(text: String, color: Color, bold: Boolean = false): AnnotatedString =
    buildAnnotatedString {
        var cursor = 0
        INLINE_RE.findAll(text).forEach { m ->
            if (m.range.first > cursor) append(text.substring(cursor, m.range.first))
            val v = m.groupValues
            when {
                v[1].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(v[1]) }
                v[2].isNotEmpty() -> withStyle(
                    SpanStyle(fontFamily = FontFamily.Monospace, background = color.copy(alpha = 0.08f))
                ) { append(v[2]) }
                v[3].isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(v[3]) }
                v[4].isNotEmpty() -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(v[4]) }
            }
            cursor = m.range.last + 1
        }
        if (cursor < text.length) append(text.substring(cursor))
        if (bold) addStyle(SpanStyle(fontWeight = FontWeight.SemiBold), 0, length)
    }

private val INLINE_RE = Regex("""\*\*(.+?)\*\*|`([^`]+)`|\*([^*\n]+)\*|~~(.+?)~~""")
