package com.yty.localagent.domain.mail.agent

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailAgentToolDefinitionsTest {

    @Test
    fun schemasAreValidJsonAndCoverTheFourTools() {
        val tools = emailAgentToolDefinitions()
        assertEquals(
            setOf("search_mail", "get_thread", "get_mail", "ask_user"),
            tools.map { tool ->
                val json = JsonParser.parseString(tool.getToolDescriptionJsonString()).asJsonObject
                json.get("name").asString
            }.toSet(),
        )
        tools.forEach { tool ->
            val json = JsonParser.parseString(tool.getToolDescriptionJsonString()).asJsonObject
            assertTrue(json.has("description"))
            assertTrue(json.getAsJsonObject("parameters").has("properties"))
        }
    }
}
