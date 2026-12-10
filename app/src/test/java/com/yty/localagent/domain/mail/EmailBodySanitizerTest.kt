package com.yty.localagent.domain.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailBodySanitizerTest {

    @Test
    fun stripsSubjectPrefixAndFence() {
        val raw = """
            ```text
            主题：会议改期
            张伟，你好：

            周四的评审改到周五上午十点，会议室不变。

            谢谢！
            ```
        """.trimIndent()
        val cleaned = EmailBodySanitizer.sanitize(raw)

        assertTrue(cleaned!!.startsWith("张伟，你好："))
        assertTrue(cleaned.contains("周五上午十点"))
        assertTrue(!cleaned.contains("主题："))
        assertTrue(!cleaned.contains("```"))
    }

    @Test
    fun removesMarkdownBold() {
        val cleaned = EmailBodySanitizer.sanitize("**收到**，谢谢。")
        assertEquals("收到，谢谢。", cleaned)
    }

    @Test
    fun rejectsTooShortOutput() {
        assertNull(EmailBodySanitizer.sanitize(""))
        assertNull(EmailBodySanitizer.sanitize("好"))
    }

    @Test
    fun keepsOrdinaryGreeting() {
        val text = "张伟，你好：\n资料已收到，我周五处理。\n谢谢！"
        assertEquals(text, EmailBodySanitizer.sanitize(text))
    }
}
