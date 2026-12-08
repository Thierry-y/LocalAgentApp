package com.yty.localagent.domain.summary

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

data class SummaryParseResult(
    val byIndex: Map<Int, ParsedSummary>,
    val errors: Int,
)

/**
 * 解析约束解码输出的 JSON。约束解码理论上只会产出合法结构，但小模型仍可能
 * 给出空字段/缺 index；这里逐项校验，坏项跳过，交给上层做单条兜底。
 */
class SummaryResponseParser {

    fun parse(raw: String): SummaryParseResult {
        val json = extractJson(raw) ?: return SummaryParseResult(emptyMap(), errors = 1)
        val array = when {
            json.isJsonArray -> json.asJsonArray
            json.isJsonObject -> json.asJsonObject.getAsJsonArray("summaries")
            else -> null
        } ?: return SummaryParseResult(emptyMap(), errors = 1)

        val result = LinkedHashMap<Int, ParsedSummary>()
        var errors = 0
        array.forEachIndexed { position, element ->
            val item = runCatching { parseItem(element, position) }.getOrNull()
            if (item == null) {
                errors++
            } else {
                result[item.first] = item.second
            }
        }
        return SummaryParseResult(result, errors)
    }

    private fun parseItem(element: JsonElement, position: Int): Pair<Int, ParsedSummary>? {
        if (!element.isJsonObject) return null
        val obj = element.asJsonObject
        val summary = obj.string("summary").orEmpty().trim()
        if (summary.isEmpty()) return null
        val index = obj.int("index") ?: position
        if (index < 0) return null

        return index to ParsedSummary(
            summary = summary,
            keyPoints = obj.stringList("key_points").take(4),
            actionRequired = obj.boolean("action_required") ?: false,
            deadline = DeadlineParser.parse(obj.string("deadline")),
            category = SummaryCategory.fromWire(obj.string("category").orEmpty()),
            urgency = SummaryUrgency.fromWire(obj.string("urgency").orEmpty()),
            suggestedReply = obj.string("suggested_reply").orEmpty().trim(),
        )
    }

    private fun extractJson(raw: String): JsonElement? {
        val trimmed = raw.trim()
        val withoutFence = trimmed
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = withoutFence.indexOfFirst { it == '{' || it == '[' }
        if (start < 0) return null
        val end = if (withoutFence[start] == '[') {
            withoutFence.lastIndexOf(']')
        } else {
            withoutFence.lastIndexOf('}')
        }
        if (end <= start) return null
        val candidate = withoutFence.substring(start, end + 1)
        return runCatching { JsonParser.parseString(candidate) }.getOrNull()
    }

    private fun JsonObject.string(name: String): String? =
        runCatching { get(name)?.takeIf { !it.isJsonNull }?.asString }.getOrNull()

    private fun JsonObject.int(name: String): Int? =
        runCatching { get(name)?.takeIf { !it.isJsonNull }?.asInt }.getOrNull()

    private fun JsonObject.boolean(name: String): Boolean? =
        runCatching { get(name)?.takeIf { !it.isJsonNull }?.asBoolean }.getOrNull()

    private fun JsonObject.stringList(name: String): List<String> {
        val value: JsonArray = runCatching { getAsJsonArray(name) }.getOrNull() ?: return emptyList()
        return value.mapNotNull { element ->
            runCatching { element.asString.trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
        }
    }
}

object DeadlineParser {

    private val patterns = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ssZ",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ss",
        "yyyy-MM-dd'T'HH:mm",
        "yyyy-MM-dd HH:mm",
        "yyyy-MM-dd",
    )

    fun parse(raw: String?): Long? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        patterns.forEach { pattern ->
            val parsed = runCatching {
                val format = SimpleDateFormat(pattern, Locale.US).apply {
                    isLenient = false
                    timeZone = if (pattern.endsWith("'Z'")) TimeZone.getTimeZone("UTC") else TimeZone.getDefault()
                }
                val position = ParsePosition(0)
                val date = format.parse(value, position)
                if (date != null && position.index == value.length) date.time else null
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }
}

/**
 * 小模型容易把「明天/周五」脑补成具体日期。原文没有任何日期/时间线索时，
 * 宁可把 deadline 置空，也不把幻觉写进卡片。
 */
object DeadlineSanitizer {

    private val dateHint = Regex("""\d{4}-\d{1,2}-\d{1,2}|\d{1,2}[/-]\d{1,2}|\d{1,2}月\d{1,2}日""")
    private val timeHint = Regex("""\d{1,2}[:：]\d{2}|\d{1,2}\s*点""")
    private val relativeHint = Regex("""今天|明天|后天|本周|下周|这周|周[一二三四五六日天]|上午|下午|晚上|今晚""")

    fun sanitize(source: String, deadline: Long?): Long? {
        if (deadline == null) return null
        val hasHint = dateHint.containsMatchIn(source) ||
            timeHint.containsMatchIn(source) ||
            relativeHint.containsMatchIn(source)
        return if (hasHint) deadline else null
    }
}
