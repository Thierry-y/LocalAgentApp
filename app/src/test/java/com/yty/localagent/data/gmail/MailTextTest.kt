package com.yty.localagent.data.gmail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class MailTextTest {

    @Test
    fun rfc2047DecodesBase64Word() {
        val encoded = "=?UTF-8?B?${Base64Codec.encode("会议改到周五".toByteArray())}?="
        assertEquals("会议改到周五", Rfc2047.decode(encoded))
    }

    @Test
    fun rfc2047DecodesQuotedPrintableWord() {
        assertEquals("café", Rfc2047.decode("=?UTF-8?Q?caf=C3=A9?="))
    }

    @Test
    fun parsesDisplayNameAndAddress() {
        val address = MailAddressParser.parse("\"Zhang, Wei\" <Zhang.Wei@Example.com>")
        assertEquals("zhang.wei@example.com", address?.address)
        assertEquals("Zhang, Wei", address?.name)
    }

    @Test
    fun parsesBareAddress() {
        val address = MailAddressParser.parse("a@b.com")
        assertEquals("a@b.com", address?.address)
        assertNull(address?.name)
    }

    @Test
    fun rejectsInvalidAddress() {
        assertNull(MailAddressParser.parse("not-an-email"))
        assertFalse(MailAddressParser.isEmail("not-an-email"))
    }

    @Test
    fun splitsAddressListOutsideQuotes() {
        val list = MailAddressParser.parseList("\"Doe, John\" <john@example.com>, jane@example.com")
        assertEquals(listOf("john@example.com", "jane@example.com"), list.map { it.address })
    }

    @Test
    fun htmlToTextKeepsParagraphsAndDropsScripts() {
        val html = """
            <html><body>
            <p>第一段</p><script>alert('x')</script>
            <p>第二段 &amp; 链接</p>
            </body></html>
        """.trimIndent()
        val text = HtmlText.toPlainText(html)

        assertEquals("第一段\n第二段 & 链接", text)
    }

    @Test
    fun htmlToTextDecodesNumericEntities() {
        assertEquals("你好", HtmlText.toPlainText("&#20320;&#x597d;"))
    }
}
