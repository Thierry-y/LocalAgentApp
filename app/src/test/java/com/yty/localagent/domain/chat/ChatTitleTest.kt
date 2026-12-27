package com.yty.localagent.domain.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatTitleTest {
    @Test
    fun takesFirstNonEmptyLineAndCollapsesWhitespace() {
        assertEquals(
            "帮我写一封邮件",
            ChatTitle.from("\n  帮我写一封邮件  \n第二行"),
        )
        assertEquals("hello", ChatTitle.from("hello\n\n  world"))
    }

    @Test
    fun truncatesLongTitles() {
        val title = ChatTitle.from("一".repeat(100))!!
        assertEquals(29, title.length)
        assertEquals("…", title.last().toString())
    }

    @Test
    fun returnsNullForBlankMessages() {
        assertNull(ChatTitle.from("   \n\t\n"))
    }
}
