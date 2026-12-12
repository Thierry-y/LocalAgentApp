package com.yty.localagent.domain.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailBodyFormatterTest {

    @Test
    fun addsGreetingAndClosingToBareBody() {
        val formatted = EmailBodyFormatter.format(
            body = "周五上午十点开会。",
            greetingName = "张伟",
            signatureName = "李明",
        )

        assertEquals(
            "你好张伟，\n\n周五上午十点开会。\n\n此致敬礼，\n李明",
            formatted,
        )
    }

    @Test
    fun rewritesExistingGreetingAndClosing() {
        val raw = """
            你好张伟：

            周五上午十点开会。

            此致
            敬礼！
            张伟
        """.trimIndent()

        val formatted = EmailBodyFormatter.format(raw, "张伟", "李明")

        assertEquals(
            "你好张伟，\n\n周五上午十点开会。\n\n此致敬礼，\n李明",
            formatted,
        )
    }

    @Test
    fun stripsEnglishGreetingAndClosing() {
        val raw = """
            Hi John,

            The meeting moved to Friday.

            Best regards,
            John
        """.trimIndent()

        val formatted = EmailBodyFormatter.format(raw, "John", "Li Ming")

        assertEquals(
            "你好John，\n\nThe meeting moved to Friday.\n\n此致敬礼，\nLi Ming",
            formatted,
        )
    }

    @Test
    fun stripsGreetingWithExclamationMark() {
        val formatted = EmailBodyFormatter.format(
            body = "你好！\n\n周五上午十点开会。",
            greetingName = "张伟",
            signatureName = "李明",
        )
        assertEquals(
            "你好张伟，\n\n周五上午十点开会。\n\n此致敬礼，\n李明",
            formatted,
        )
    }

    @Test
    fun stripsNameFirstGreeting() {
        val formatted = EmailBodyFormatter.format(
            body = "张伟，您好！\n\n材料已经收到。",
            greetingName = "张伟",
            signatureName = "李明",
        )
        assertEquals(
            "你好张伟，\n\n材料已经收到。\n\n此致敬礼，\n李明",
            formatted,
        )
    }

    @Test
    fun stripsClosingWithFullWidthSpaces() {
        val formatted = EmailBodyFormatter.format(
            body = "材料已经收到。\n\n此致　敬礼！",
            greetingName = "张伟",
            signatureName = "李明",
        )
        assertEquals(
            "你好张伟，\n\n材料已经收到。\n\n此致敬礼，\n李明",
            formatted,
        )
    }

    @Test
    fun keepsGreetingLikeSentenceThatIsRealContent() {
        val formatted = EmailBodyFormatter.format(
            body = "你好，关于周五的会议我想确认一下时间。\n\n请回复。",
            greetingName = "张伟",
            signatureName = "李明",
        )
        assertTrue(formatted!!.contains("你好，关于周五的会议我想确认一下时间。"))
        assertEquals(1, Regex("你好张伟，").findAll(formatted).count())
    }

    @Test
    fun preservesParagraphsInBody() {
        val formatted = EmailBodyFormatter.format(
            body = "第一段。\n\n第二段。",
            greetingName = "王芳",
            signatureName = "李明",
        )
        assertTrue(formatted!!.contains("第一段。\n\n第二段。"))
    }

    @Test
    fun singleLineClosingWithSignatureIsRemoved() {
        val formatted = EmailBodyFormatter.format(
            body = "材料已经收到。\n\n此致敬礼，张伟",
            greetingName = "张伟",
            signatureName = "李明",
        )
        assertEquals(
            "你好张伟，\n\n材料已经收到。\n\n此致敬礼，\n李明",
            formatted,
        )
    }

    @Test
    fun fallsBackToGenericGreetingWhenNameIsEmail() {
        val formatted = EmailBodyFormatter.format(
            body = "材料已经收到。",
            greetingName = "zhang@example.com",
            signatureName = "李明",
        )
        assertTrue(formatted!!.startsWith("你好，\n\n"))
        assertFalse(formatted.contains("@"))
    }

    @Test
    fun omitsSignatureLineWhenSignatureBlank() {
        val formatted = EmailBodyFormatter.format("材料已经收到。", "张伟", "  ")
        assertEquals("你好张伟，\n\n材料已经收到。\n\n此致敬礼", formatted)
    }

    @Test
    fun keepsThanksThatIsPartOfBody() {
        val formatted = EmailBodyFormatter.format(
            body = "谢谢你的帮助，材料我下午处理。",
            greetingName = "张伟",
            signatureName = "李明",
        )
        assertTrue(formatted!!.contains("谢谢你的帮助，材料我下午处理。"))
    }

    @Test
    fun returnsNullWhenOnlyGreetingRemains() {
        assertNull(EmailBodyFormatter.format("你好，", "张伟", "李明"))
        assertNull(EmailBodyFormatter.format("", "张伟", "李明"))
    }

    @Test
    fun collapsesExtraBlankLinesInsideBody() {
        val formatted = EmailBodyFormatter.format(
            body = "第一段。\n\n\n\n第二段。",
            greetingName = "张伟",
            signatureName = "李明",
        )
        assertTrue(formatted!!.contains("第一段。\n\n第二段。"))
    }
}
