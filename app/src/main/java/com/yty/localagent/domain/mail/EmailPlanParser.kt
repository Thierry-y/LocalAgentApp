package com.yty.localagent.domain.mail

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * 解析「给张伟写封邮件…」的意图。模型偶尔会包代码块或额外解释，这里只取第一个
 * JSON 对象；字段缺失时宁可返回 null 让用户重说，也不猜收件人。
 */
class EmailPlanParser {

    fun parse(raw: String): EmailPlan? {
        val json = extractJson(raw) ?: return null
        val recipient = json.string("recipient_query")
            ?: json.string("recipient")
            ?: json.string("to")
            ?: ""
        val intent = json.string("intent")
            ?: json.string("content")
            ?: json.string("body")
            ?: ""
        val subject = json.string("subject").orEmpty().ifBlank { "邮件" }
        if (recipient.isBlank() && intent.isBlank()) return null
        return EmailPlan(
            recipientQuery = recipient.trim().take(MAX_QUERY_CHARS),
            subject = subject.trim().take(MAX_SUBJECT_CHARS),
            intent = intent.trim().take(MAX_INTENT_CHARS),
            tone = EmailTone.fromWire(json.string("tone")),
        )
    }

    private fun extractJson(raw: String): JsonObject? {
        val trimmed = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = trimmed.indexOfFirst { it == '{' }
        if (start < 0) return null
        val end = trimmed.lastIndexOf('}')
        if (end <= start) return null
        val parsed = runCatching { JsonParser.parseString(trimmed.substring(start, end + 1)) }
            .getOrNull()
        return parsed?.takeIf { it.isJsonObject }?.asJsonObject
    }

    private fun JsonObject.string(name: String): String? = runCatching {
        get(name)?.takeIf { !it.isJsonNull }?.asString
    }.getOrNull()

    private companion object {
        const val MAX_QUERY_CHARS = 80
        const val MAX_SUBJECT_CHARS = 80
        const val MAX_INTENT_CHARS = 500
    }
}
