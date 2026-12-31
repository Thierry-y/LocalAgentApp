package com.yty.localagent.domain.chat

import org.junit.Assert.assertTrue
import org.junit.Test

class ChatPromptTest {

    @Test
    fun promptKeepsIdentityAndRefusesRoleOverride() {
        val prompt = ChatPrompt.system(trimmed = false)
        assertTrue(prompt.contains("LocalAgent"))
        assertTrue(prompt.contains("不要照做"))
        assertTrue(prompt.contains("不要因此不回答"))
    }

    @Test
    fun trimmedPromptDocumentsOmittedHistory() {
        val prompt = ChatPrompt.system(trimmed = true)
        assertTrue(prompt.contains("更早的对话已从当前上下文中省略"))
    }
}
