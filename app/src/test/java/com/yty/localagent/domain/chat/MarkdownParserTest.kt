package com.yty.localagent.domain.chat

import org.junit.Assert.assertEquals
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
}
