package com.yty.localagent.data.gmail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Base64CodecTest {

    @Test
    fun encodesKnownValue() {
        assertEquals("aGVsbG8=", Base64Codec.encode("hello".toByteArray()))
    }

    @Test
    fun decodesStandardAndUrlSafe() {
        val bytes = "邮件正文".toByteArray()
        val standard = Base64Codec.encode(bytes)
        val urlSafe = standard.replace('+', '-').replace('/', '_')

        assertEquals("邮件正文", Base64Codec.decodeToString(standard))
        assertEquals("邮件正文", Base64Codec.decodeToString(urlSafe))
    }

    @Test
    fun decodeIgnoresWhitespaceAndPadding() {
        assertEquals("hi", Base64Codec.decodeToString("a G k =\r\n"))
    }

    @Test
    fun mimeEncodingWrapsLongLines() {
        val encoded = Base64Codec.encodeMime(ByteArray(200) { it.toByte() })
        assertTrue(encoded.contains("\r\n"))
        encoded.lines().forEach { line ->
            assertTrue("line too long: ${line.length}", line.length <= 76)
        }
    }

    @Test
    fun urlSafeEncodingHasNoPadding() {
        val encoded = Base64Codec.encodeUrlSafeNoPadding(byteArrayOf(1, 2))
        assertEquals(-1, encoded.indexOf('='))
        assertEquals(-1, encoded.indexOf('+'))
        assertEquals(-1, encoded.indexOf('/'))
    }
}
