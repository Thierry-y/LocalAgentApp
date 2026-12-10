package com.yty.localagent.domain.mail

object EmailSchema {

    fun planSchema(): Map<String, Any?> = linkedMapOf(
        "type" to "object",
        "properties" to linkedMapOf(
            "recipient_query" to linkedMapOf("type" to "string"),
            "subject" to linkedMapOf("type" to "string"),
            "intent" to linkedMapOf("type" to "string"),
            "tone" to linkedMapOf(
                "type" to "string",
                "enum" to EmailTone.entries.map { it.wire },
            ),
        ),
        "required" to listOf("recipient_query", "subject", "intent", "tone"),
    )
}
