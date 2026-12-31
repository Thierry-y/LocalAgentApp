package com.yty.localagent.domain.qq

import com.yty.localagent.domain.chat.ChatHistoryEntry
import com.yty.localagent.domain.chat.ChatRole
import org.junit.Assert.assertTrue
import org.junit.Test

class QqTranscriptTest {

    @Test
    fun embedsHistoryInOrderAndMarksImagesOmitted() {
        val transcript = QqTranscript.build(
            entries = listOf(
                ChatHistoryEntry(ChatRole.USER, "第一句", emptyList()),
                ChatHistoryEntry(ChatRole.ASSISTANT, "第一答", emptyList()),
                ChatHistoryEntry(ChatRole.USER, "[image]", listOf("/tmp/fake.jpg")),
                ChatHistoryEntry(ChatRole.ASSISTANT, "看到图了", emptyList()),
            ),
            currentText = "刚才我说了什么",
        )

        assertTrue(transcript.indexOf("用户：第一句") < transcript.indexOf("助手：第一答"))
        assertTrue(transcript.contains("用户：[image omitted]"))
        assertTrue(transcript.contains("[当前消息]\n刚才我说了什么"))
        assertTrue(transcript.contains("不要复述它"))
        assertTrue(transcript.contains("只有当前消息明确问你是谁时才介绍自己"))
    }

    @Test
    fun noHistoryStillProducesCurrentPrompt() {
        val transcript = QqTranscript.build(
            entries = emptyList(),
            currentText = "你好",
        )

        assertTrue(transcript.contains("（无历史）"))
        assertTrue(transcript.contains("[当前消息]\n你好"))
    }
}
