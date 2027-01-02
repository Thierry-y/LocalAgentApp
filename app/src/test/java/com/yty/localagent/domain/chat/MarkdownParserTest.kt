package com.yty.localagent.domain.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParserTest {
    @Test
    fun parsesCommonBlocks() {
        val blocks = MarkdownParser.parseBlocks(
            """
            # 标题

            第一段
            第二行

            - 苹果
            - 香蕉

            1. 第一步
            2. 第二步

            > 引用一句

            ```
            val x = 1
            ```
            """.trimIndent(),
        )
        assertEquals(6, blocks.size)
        assertEquals(MarkdownBlock.Heading(1, "标题"), blocks[0])
        assertEquals(MarkdownBlock.Paragraph("第一段\n第二行"), blocks[1])
        assertEquals(MarkdownBlock.BulletList(listOf("苹果", "香蕉")), blocks[2])
        assertEquals(MarkdownBlock.NumberedList(listOf("第一步", "第二步")), blocks[3])
        assertEquals(MarkdownBlock.Quote("引用一句"), blocks[4])
        assertEquals(MarkdownBlock.CodeBlock("", "val x = 1"), blocks[5])
    }

    @Test
    fun keepsIncompleteCodeFence() {
        val blocks = MarkdownParser.parseBlocks("说明\n```kotlin\nval a = 1")
        assertEquals(2, blocks.size)
        assertEquals(MarkdownBlock.CodeBlock("kotlin", "val a = 1"), blocks[1])
    }

    @Test
    fun parsesInlineStylesAndLinks() {
        val spans = MarkdownParser.parseInline("你好 **粗体** 和 *斜体* 以及 `code` 和 [链接](https://example.com)")
        assertTrue(spans.any { it.text == "粗体" && it.bold })
        assertTrue(spans.any { it.text == "斜体" && it.italic })
        assertTrue(spans.any { it.text == "code" && it.code })
        assertTrue(
            spans.any {
                it.text == "链接" && it.link == "https://example.com"
            },
        )
        assertEquals(
            "你好 粗体 和 斜体 以及 code 和 链接",
            spans.joinToString("") { it.text },
        )
    }

    @Test
    fun doesNotItalicizeUnderscoresInsideWords() {
        val spans = MarkdownParser.parseInline("snake_case_name")
        assertEquals(listOf(InlineSpan("snake_case_name")), spans)
    }

    @Test
    fun incompleteInlineMarkerIsLiteral() {
        assertEquals(
            listOf(InlineSpan("**未闭合")),
            MarkdownParser.parseInline("**未闭合"),
        )
    }

    @Test
    fun parsesTablesWithAlignmentAndMathPipes() {
        val blocks = MarkdownParser.parseBlocks(
            """
            | 特性 | 群环 | 域 |
            | --- | :---: | ---: |
            | 乘法 | ${'$'}R[G]${'$'} | 保证 |
            """.trimIndent(),
        )
        assertEquals(1, blocks.size)
        val table = blocks.single() as MarkdownBlock.Table
        assertEquals(listOf("特性", "群环", "域"), table.headers)
        assertEquals(listOf(listOf("乘法", "\$R[G]\$", "保证")), table.rows)
        assertEquals(
            listOf(
                MarkdownTableAlignment.LEFT,
                MarkdownTableAlignment.CENTER,
                MarkdownTableAlignment.RIGHT,
            ),
            table.alignments,
        )
    }

    @Test
    fun parsesInlineMathDelimiters() {
        val spans = MarkdownParser.parseInline("集合 \$\\mathbb{C}\$，环 \$R[G]\$，域 \$\\mathbb{Q}\$")
        val math = spans.filter { it.math }
        assertEquals(listOf("ℂ", "R[G]", "ℚ"), math.map { it.text })
        assertEquals("集合 ℂ，环 R[G]，域 ℚ", spans.joinToString("") { it.text })

        val parenSpans = MarkdownParser.parseInline("集合 \\(R[G]\\)")
        assertEquals("集合 R[G]", parenSpans.joinToString("") { it.text })
        assertTrue(parenSpans.any { it.math && it.text == "R[G]" })
    }

    @Test
    fun parsesDisplayMathBlock() {
        val blocks = MarkdownParser.parseBlocks("前文\n$$\n\\frac{a}{b}\n$$")
        assertEquals(2, blocks.size)
        assertEquals(MarkdownBlock.Paragraph("前文"), blocks[0])
        val math = blocks[1] as MarkdownBlock.Math
        assertEquals("a/b", math.text)
        assertTrue(math.runs.isNotEmpty())
    }

    @Test
    fun flattensNestedBulletsInsteadOfShowingAsterisks() {
        val blocks = MarkdownParser.parseBlocks("- 外层\n  * 内层\n    + 更内层")
        assertEquals(
            MarkdownBlock.BulletList(listOf("外层", "内层", "更内层")),
            blocks.single(),
        )
    }

    @Test
    fun multiCharacterScriptsUseStructuredRunsNotFallbackUnderscore() {
        val spans = MarkdownParser.parseInline("\$\\lim_{n \\to \\infty}\$")
        val math = spans.single { it.math }
        assertTrue(math.mathRuns.any { it.text.contains("n → ∞") && it.style == MathStyle.SUBSCRIPT })
        assertFalse(math.text.contains("_("))
    }

    @Test
    fun boldWithInnerSpacesIsStillBold() {
        val spans = MarkdownParser.parseInline("通过** 积分近似 **来估计")
        assertTrue(spans.any { it.bold && it.text.contains("积分近似") })
        assertFalse(spans.joinToString("") { it.text }.contains("**"))
    }

    @Test
    fun numberedListKeepsOriginalStartNumberAfterInterruption() {
        val blocks = MarkdownParser.parseBlocks("1. 下界估计\n\n公式\n\n2. 上界估计")
        val last = blocks.last() as MarkdownBlock.NumberedList
        assertEquals(2, last.start)
        assertEquals(listOf("上界估计"), last.items)
    }
}
