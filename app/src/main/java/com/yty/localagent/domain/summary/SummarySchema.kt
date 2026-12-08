package com.yty.localagent.domain.summary

/**
 * 给 LLGuidance 约束解码用的 JSON Schema。按会话输出，字段保持简单。
 */
object SummarySchema {

    fun jsonSchema(): Map<String, Any?> = linkedMapOf(
        "type" to "object",
        "properties" to linkedMapOf(
            "summaries" to linkedMapOf(
                "type" to "array",
                "items" to linkedMapOf(
                    "type" to "object",
                    "properties" to linkedMapOf(
                        "thread_index" to linkedMapOf("type" to "integer"),
                        "summary" to linkedMapOf("type" to "string"),
                        "key_points" to linkedMapOf(
                            "type" to "array",
                            "items" to linkedMapOf("type" to "string"),
                        ),
                        "action_required" to linkedMapOf("type" to "boolean"),
                        "deadline" to linkedMapOf("type" to "string"),
                        "category" to linkedMapOf(
                            "type" to "string",
                            "enum" to SummaryCategory.entries.map { it.wire },
                        ),
                        "urgency" to linkedMapOf(
                            "type" to "string",
                            "enum" to SummaryUrgency.entries.map { it.wire },
                        ),
                    ),
                    "required" to listOf(
                        "thread_index",
                        "summary",
                        "key_points",
                        "action_required",
                        "deadline",
                        "category",
                        "urgency",
                    ),
                ),
            ),
        ),
        "required" to listOf("summaries"),
    )
}
