package com.yty.localagent.domain.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatContextPlannerTest {
    private fun user(id: Long, text: String, images: List<String> = emptyList()) = ChatMessage(
        id = id,
        conversationId = 1,
        role = ChatRole.USER,
        text = text,
        imagePaths = images,
        createdAt = id,
        status = ChatMessageStatus.COMPLETE,
        tokenCount = null,
    )

    private fun assistant(id: Long, text: String) = ChatMessage(
        id = id,
        conversationId = 1,
        role = ChatRole.ASSISTANT,
        text = text,
        imagePaths = emptyList(),
        createdAt = id,
        status = ChatMessageStatus.COMPLETE,
        tokenCount = null,
    )

    private fun plan(
        history: List<ChatMessage>,
        incomingText: String = "新问题",
        incomingImages: List<String> = emptyList(),
        maxContext: Int = 2000,
        maxOutput: Int = 200,
        overhead: Int = 100,
        maxImages: Int = 2,
    ) = ChatContextPlanner.plan(
        priorMessages = history,
        incomingText = incomingText,
        incomingImagePaths = incomingImages,
        maxContextTokens = maxContext,
        maxOutputTokens = maxOutput,
        overheadTokens = overhead,
        maxImagesInContext = maxImages,
    )

    private fun large(text: String, chars: Int = 120) = text + "字".repeat(chars)

    @Test
    fun keepsAllHistoryWhenItFits() {
        val history = listOf(
            user(1, "第一问"),
            assistant(2, "第一答"),
            user(3, "第二问"),
            assistant(4, "第二答"),
        )
        val result = plan(history, maxContext = 10_000)
        assertEquals(4, result.entries.size)
        assertFalse(result.trimmed)
        assertEquals(ChatRole.USER, result.entries.first().role)
        assertEquals("第一问", result.entries.first().text)
    }

    @Test
    fun trimsOldestCompleteTurns() {
        val oldQuestion = large("旧问")
        val oldAnswer = large("旧答")
        val newQuestion = large("新问")
        val newAnswer = large("新答")
        val history = listOf(
            user(1, oldQuestion),
            assistant(2, oldAnswer),
            user(3, newQuestion),
            assistant(4, newAnswer),
        )
        val result = plan(history, maxContext = 600, maxOutput = 100, overhead = 50)
        assertTrue(result.trimmed)
        assertEquals(listOf(newQuestion, newAnswer), result.entries.map { it.text })
        assertEquals(ChatRole.USER, result.entries.first().role)
        assertFalse(result.entries.any { it.text.contains("旧") })
    }

    @Test
    fun dropsAssistantWithoutUserAndEmptyAssistantTurn() {
        val history = listOf(
            assistant(1, "孤立助手"),
            user(2, "有问题"),
            assistant(3, ""),
        )
        val result = plan(history, maxContext = 10_000)
        assertTrue(result.entries.isEmpty())
        assertTrue(result.trimmed)
    }

    @Test
    fun keepsIncomingImagesAndOmitsHistoryImages() {
        val history = listOf(
            user(1, "看图", listOf("old.jpg")),
            assistant(2, "看到了"),
        )
        val result = plan(
            history,
            incomingText = "再看这张",
            incomingImages = listOf("new.jpg"),
            maxContext = 10_000,
        )
        assertEquals(2, result.entries.size)
        assertEquals("看图\n" + ChatContextPlanner.OMITTED_IMAGE_MARKER, result.entries[0].text)
        assertTrue(result.entries.none { it.imagePaths.isNotEmpty() })
        assertEquals(1, result.omittedImages)
        assertTrue(result.trimmed)
    }

    @Test
    fun keepsLatestHistoryImageWhenIncomingHasNoImage() {
        val history = listOf(
            user(1, "旧图", listOf("old.jpg")),
            assistant(2, "旧答"),
            user(3, "新图", listOf("new.jpg")),
            assistant(4, "新答"),
        )
        val result = plan(history, incomingText = "继续解释", maxContext = 10_000)
        assertEquals(
            "旧图\n" + ChatContextPlanner.OMITTED_IMAGE_MARKER,
            result.entries.first().text,
        )
        assertEquals(listOf("new.jpg"), result.entries.first { it.imagePaths.isNotEmpty() }.imagePaths)
        assertEquals(1, result.omittedImages)
        assertTrue(result.trimmed)
        // 顺序从旧到新
        assertEquals(ChatRole.USER, result.entries.first().role)
        assertEquals("新答", result.entries.last().text)
    }

    @Test
    fun omitsAllImagesWhenModelHasNoVision() {
        val history = listOf(
            user(1, "看图", listOf("old.jpg")),
            assistant(2, "看到了"),
        )
        val result = ChatContextPlanner.plan(
            priorMessages = history,
            incomingText = "继续",
            incomingImagePaths = emptyList(),
            maxContextTokens = 10_000,
            maxOutputTokens = 200,
            overheadTokens = 100,
            maxImagesInContext = 2,
            supportsVision = false,
        )
        assertEquals(
            "看图\n" + ChatContextPlanner.OMITTED_IMAGE_MARKER,
            result.entries.first().text,
        )
        assertTrue(result.entries.none { it.imagePaths.isNotEmpty() })
        assertEquals(1, result.omittedImages)
        assertTrue(result.trimmed)
    }

    @Test
    fun incomingTooLargeProducesEmptyHistory() {
        val history = listOf(user(1, "旧问"), assistant(2, "旧答"))
        val result = plan(
            history,
            incomingText = "字".repeat(5000),
            maxContext = 1000,
            maxOutput = 200,
            overhead = 100,
        )
        assertTrue(result.entries.isEmpty())
        assertTrue(result.trimmed)
    }
}
