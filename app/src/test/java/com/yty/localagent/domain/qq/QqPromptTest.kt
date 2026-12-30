package com.yty.localagent.domain.qq

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QqPromptTest {

    @Test
    fun groupPromptExplainsSharedMultiUserContext() {
        val prompt = QqPrompt.system(QqScene.GROUP, trimmed = false)
        assertTrue(prompt.contains("DeepSeek"))
        assertTrue(prompt.contains("不要谈论或暗示底层模型"))
        assertTrue(prompt.contains("群聊"))
        assertTrue(prompt.contains("昵称"))
        assertTrue(prompt.contains("[image]"))
        assertFalse(prompt.contains("更早的对话已从当前上下文中省略"))
    }

    @Test
    fun trimmedPromptDocumentsOmittedHistory() {
        val prompt = QqPrompt.system(QqScene.C2C, trimmed = true)
        assertTrue(prompt.contains("单聊"))
        assertTrue(prompt.contains("更早的对话已从当前上下文中省略"))
    }
}
