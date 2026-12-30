package com.yty.localagent.domain.qq

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QqMessageSplitterTest {

    @Test
    fun shortTextStaysOneChunk() {
        assertEquals(listOf("你好"), QqMessageSplitter.split("你好"))
        assertTrue(QqMessageSplitter.split("   ").isEmpty())
    }

    @Test
    fun asciiLongTextSplitsAtByteLimit() {
        val text = "a".repeat(2000)
        val parts = QqMessageSplitter.split(text)

        assertEquals(2, parts.size)
        assertTrue(parts.all { it.toByteArray(Charsets.UTF_8).size <= QqMessageSplitter.MAX_BYTES })
        assertEquals(text, parts.joinToString(""))
    }

    @Test
    fun chineseTextCountsUtf8Bytes() {
        val text = "你".repeat(1000)
        val parts = QqMessageSplitter.split(text)

        assertEquals(2, parts.size)
        assertEquals(600, parts[0].length)
        assertEquals(400, parts[1].length)
        assertTrue(parts.all { it.toByteArray(Charsets.UTF_8).size <= QqMessageSplitter.MAX_BYTES })
    }

    @Test
    fun emojiSurrogatePairsAreNotSplit() {
        val emoji = "😀"
        val parts = QqMessageSplitter.split(emoji.repeat(500))

        assertEquals(2, parts.size)
        assertEquals(450, parts[0].codePointCount(0, parts[0].length))
        assertEquals(50, parts[1].codePointCount(0, parts[1].length))
        assertTrue(parts.all { it.toByteArray(Charsets.UTF_8).size <= QqMessageSplitter.MAX_BYTES })
    }

    @Test
    fun prefersWhitespaceWhenNearLimit() {
        val first = "a".repeat(900)
        val second = "b".repeat(900)
        val parts = QqMessageSplitter.split("$first $second")

        assertEquals(2, parts.size)
        assertEquals(first, parts[0])
        assertEquals(second, parts[1])
    }

    @Test
    fun truncatesAfterMaxPartsAndKeepsByteLimit() {
        val parts = QqMessageSplitter.split("x".repeat(6000))

        assertEquals(QqMessageSplitter.MAX_PARTS, parts.size)
        assertTrue(parts.last().endsWith("…"))
        assertTrue(parts.all { it.toByteArray(Charsets.UTF_8).size <= QqMessageSplitter.MAX_BYTES })
    }
}
