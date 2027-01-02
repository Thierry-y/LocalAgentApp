package com.yty.localagent.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yty.localagent.R
import com.yty.localagent.domain.chat.MarkdownBlock
import com.yty.localagent.domain.chat.MarkdownParser
import com.yty.localagent.domain.chat.MarkdownTableAlignment
import com.yty.localagent.domain.chat.MathSegment
import com.yty.localagent.domain.chat.MathStyle

/**
 * 轻量 Markdown 渲染：标题、列表、引用、代码、表格和常见 LaTeX 数学片段。
 * 表格按列宽估算后可横向滚动；数学片段用 Unicode 近似排版（见 [MathText]），
 * 不引入第三方渲染库。流式时每来一个 chunk 都会重新解析，文本量很小。
 */
@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
) {
    val blocks = remember(markdown) { MarkdownParser.parseBlocks(markdown) }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (block in blocks) {
            MarkdownBlockView(block)
        }
    }
}

@Composable
private fun MarkdownBlockView(block: MarkdownBlock) {
    when (block) {
        is MarkdownBlock.Paragraph -> InlineMarkdown(
            text = block.text,
            style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
        )
        is MarkdownBlock.Heading -> InlineMarkdown(
            text = block.text,
            style = when (block.level) {
                1 -> MaterialTheme.typography.headlineSmall
                2 -> MaterialTheme.typography.titleLarge
                else -> MaterialTheme.typography.titleMedium
            }.copy(fontWeight = FontWeight.SemiBold),
        )
        is MarkdownBlock.CodeBlock -> CodeBlockView(block)
        is MarkdownBlock.BulletList -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (item in block.items) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(text = "•", style = MaterialTheme.typography.bodyLarge)
                    InlineMarkdown(
                        text = item,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
                    )
                }
            }
        }
        is MarkdownBlock.NumberedList -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            block.items.forEachIndexed { index, item ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "${block.start + index}.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    InlineMarkdown(
                        text = item,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
                    )
                }
            }
        }
        is MarkdownBlock.Quote -> Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .background(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                        RoundedCornerShape(2.dp),
                    ),
            )
            InlineMarkdown(
                text = block.text,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        is MarkdownBlock.Rule -> HorizontalDivider(
            modifier = Modifier.padding(vertical = 4.dp),
        )
        is MarkdownBlock.Math -> MathBlockView(block)
        is MarkdownBlock.Table -> TableView(block)
    }
}

@Composable
private fun MathBlockView(block: MarkdownBlock.Math) {
    val annotated = remember(block.runs, block.text) {
        buildAnnotatedString {
            if (block.runs.isNotEmpty()) {
                appendMathRuns(block.runs, 16.sp)
            } else {
                append(block.text)
            }
        }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        SelectionContainer {
            Text(
                text = annotated,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontFamily = FontFamily.Serif,
                    lineHeight = 28.sp,
                ),
            )
        }
    }
}

@Composable
private fun TableView(block: MarkdownBlock.Table) {
    val columnWidths = remember(block.headers, block.rows) {
        val columns = block.headers.size
        val maxUnits = IntArray(columns)
        fun consider(row: List<String>) {
            row.forEachIndexed { index, cell ->
                if (index < columns) {
                    maxUnits[index] = maxOf(maxUnits[index], displayUnits(cell))
                }
            }
        }
        consider(block.headers)
        block.rows.forEach { consider(it) }
        maxUnits.map { units -> (units * 7.5f).coerceIn(88f, 240f).dp }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
    ) {
        Column(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(10.dp),
                ),
        ) {
            TableRow(
                cells = block.headers,
                alignments = block.alignments,
                widths = columnWidths,
                header = true,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            block.rows.forEachIndexed { index, row ->
                TableRow(
                    cells = row,
                    alignments = block.alignments,
                    widths = columnWidths,
                    header = false,
                )
                if (index < block.rows.lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

@Composable
private fun TableRow(
    cells: List<String>,
    alignments: List<MarkdownTableAlignment>,
    widths: List<Dp>,
    header: Boolean,
) {
    Row(
        modifier = Modifier.background(
            if (header) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent,
        ),
    ) {
        cells.forEachIndexed { index, cell ->
            val width = widths.getOrNull(index) ?: 120.dp
            val alignment = when (alignments.getOrNull(index)) {
                MarkdownTableAlignment.CENTER -> TextAlign.Center
                MarkdownTableAlignment.RIGHT -> TextAlign.Right
                else -> TextAlign.Left
            }
            val style = if (header) {
                MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
            } else {
                MaterialTheme.typography.bodySmall.copy(lineHeight = 20.sp)
            }
            Box(
                modifier = Modifier
                    .width(width)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
            ) {
                InlineMarkdown(
                    text = cell,
                    modifier = Modifier.fillMaxWidth(),
                    style = style,
                    textAlign = alignment,
                )
            }
        }
    }
}

/** 估算列宽：中文按 2 个字符宽，英文/数字 1 个；够用即可，表格本身可横向滚动。 */
private fun displayUnits(text: String): Int = text.sumOf { ch ->
    if (ch.code > 0x2E80) 2 else 1
}

@Composable
private fun CodeBlockView(block: MarkdownBlock.CodeBlock) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = block.language,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.weight(1f))
            TextButton(onClick = { copyPlainText(context, block.code) }) {
                Text(stringResource(R.string.chat_copy_code))
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
        ) {
            SelectionContainer {
                Text(
                    text = block.code,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 20.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun InlineMarkdown(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    textAlign: TextAlign? = null,
) {
    val codeBackground = MaterialTheme.colorScheme.surfaceVariant
    val linkColor = MaterialTheme.colorScheme.primary
    val annotated = remember(text, codeBackground, linkColor, style.fontSize) {
        buildAnnotatedString {
            val baseFontSize = style.fontSize
            for (span in MarkdownParser.parseInline(text)) {
                if (span.math) {
                    withStyle(
                        SpanStyle(
                            fontWeight = if (span.bold) FontWeight.Bold else null,
                            fontStyle = if (span.italic) FontStyle.Italic else null,
                            fontFamily = FontFamily.Serif,
                            color = if (span.link != null) linkColor else Color.Unspecified,
                            textDecoration = if (span.link != null) {
                                TextDecoration.Underline
                            } else {
                                null
                            },
                        ),
                    ) {
                        if (span.mathRuns.isNotEmpty()) {
                            appendMathRuns(span.mathRuns, baseFontSize)
                        } else {
                            append(span.text)
                        }
                    }
                    continue
                }
                val spanStyle = SpanStyle(
                    fontWeight = if (span.bold) FontWeight.Bold else null,
                    fontStyle = if (span.italic) FontStyle.Italic else null,
                    fontFamily = if (span.code) FontFamily.Monospace else null,
                    background = if (span.code) codeBackground else Color.Unspecified,
                    color = if (span.link != null) linkColor else Color.Unspecified,
                    textDecoration = if (span.link != null) TextDecoration.Underline else null,
                )
                withStyle(spanStyle) { append(span.text) }
            }
        }
    }
    SelectionContainer {
        Text(
            text = annotated,
            modifier = modifier,
            style = style,
            color = color,
            textAlign = textAlign,
        )
    }
}

/** 把数学片段追加成带上下标样式的 AnnotatedString，避免依赖字体里可能缺失的 Unicode 上下标。 */
private fun AnnotatedString.Builder.appendMathRuns(
    runs: List<MathSegment>,
    baseFontSize: TextUnit,
) {
    for (run in runs) {
        when (run.style) {
            MathStyle.NORMAL -> append(run.text)
            MathStyle.SUPERSCRIPT -> withStyle(
                SpanStyle(
                    baselineShift = BaselineShift.Superscript,
                    fontSize = scriptSize(baseFontSize),
                ),
            ) { append(run.text) }
            MathStyle.SUBSCRIPT -> withStyle(
                SpanStyle(
                    baselineShift = BaselineShift.Subscript,
                    fontSize = scriptSize(baseFontSize),
                ),
            ) { append(run.text) }
        }
    }
}

private fun scriptSize(base: TextUnit): TextUnit =
    if (base.isSp) (base.value * 0.68f).sp else 11.sp
