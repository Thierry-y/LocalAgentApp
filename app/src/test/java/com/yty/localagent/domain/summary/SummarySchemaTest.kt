package com.yty.localagent.domain.summary

import com.google.ai.edge.litertlm.ResponseFormat
import org.junit.Assert.assertTrue
import org.junit.Test

class SummarySchemaTest {

    @Test
    fun schemaConvertsToValidResponseFormatJson() {
        val format = ResponseFormat.json(SummarySchema.jsonSchema())

        assertTrue(format.schemaOrPattern.contains("\"summaries\""))
        assertTrue(format.schemaOrPattern.contains("\"suggested_reply\""))
        assertTrue(format.schemaOrPattern.contains("\"verification\""))
    }
}
