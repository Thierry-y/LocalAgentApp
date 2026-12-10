package com.yty.localagent.data.gmail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GmailMimeBuilderTest {

    @Test
    fun buildsPlainTextMessageWithBase64Body() {
        val raw = GmailMimeBuilder.build(
            to = "friend@example.com",
            subject = "会议改期",
            body = "周五上午十点见。",
            from = "me@example.com",
        )

        val headers = raw.substringBefore("\r\n\r\n")
        val body = raw.substringAfter("\r\n\r\n").trim()
        assertTrue(headers.startsWith("From: me@example.com\r\nTo: friend@example.com\r\n"))
        assertTrue(headers.contains("Content-Type: text/plain; charset=\"UTF-8\""))
        assertEquals("周五上午十点见。", Base64Codec.decodeToString(body))
    }

    @Test
    fun encodesNonAsciiSubjectAsRfc2047() {
        val raw = GmailMimeBuilder.build("friend@example.com", "会议改期", "正文")
        val subjectLine = raw.lines().first { it.startsWith("Subject: ") }
        val decoded = Rfc2047.decode(subjectLine.removePrefix("Subject: ").trim())
        assertEquals("会议改期", decoded)
    }

    @Test
    fun splitsLongSubjectIntoDecodableWords() {
        val subject = "关于本季度项目评审会议时间调整的说明".repeat(3)
        val encoded = GmailMimeBuilder.encodeHeader(subject)
        assertEquals(subject, Rfc2047.decode(encoded))
        encoded.lines().forEach { line -> assertTrue(line.length <= 78) }
    }

    @Test
    fun replyCarriesThreadingHeaders() {
        val raw = GmailMimeBuilder.build(
            to = "friend@example.com",
            subject = "Re: 会议",
            body = "收到",
            inReplyTo = "<abc@mail.gmail.com>",
            references = "<root@mail.gmail.com>",
        )
        assertTrue(raw.contains("In-Reply-To: <abc@mail.gmail.com>"))
        assertTrue(raw.contains("References: <root@mail.gmail.com> <abc@mail.gmail.com>"))
    }

    @Test
    fun referencesDoNotDuplicateInReplyTo() {
        val raw = GmailMimeBuilder.build(
            to = "friend@example.com",
            subject = "Re: 会议",
            body = "收到",
            inReplyTo = "<abc@mail.gmail.com>",
            references = "<abc@mail.gmail.com>",
        )
        val references = raw.lines().first { it.startsWith("References: ") }
        assertEquals(1, Regex("<abc@mail.gmail.com>").findAll(references).count())
    }

    @Test
    fun replySubjectAddsPrefixOnlyOnce() {
        assertEquals("Re: 会议", GmailMimeBuilder.replySubject("会议"))
        assertEquals("Re: 会议", GmailMimeBuilder.replySubject("Re: 会议"))
        assertEquals("Re: 会议", GmailMimeBuilder.replySubject("RE: 会议"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidRecipient() {
        GmailMimeBuilder.build("not-an-email", "主题", "正文")
    }

    @Test
    fun omitsFromWhenNotProvided() {
        val raw = GmailMimeBuilder.build("friend@example.com", "主题", "正文")
        assertFalse(raw.startsWith("From:"))
    }
}
