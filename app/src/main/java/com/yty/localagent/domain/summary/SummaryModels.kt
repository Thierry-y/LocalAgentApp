package com.yty.localagent.domain.summary

import com.yty.localagent.data.db.SummaryEntity

enum class SummaryCategory(val wire: String) {
    WORK("work"),
    PERSONAL("personal"),
    MARKETING("marketing"),
    VERIFICATION("verification"),
    SPAM("spam"),
    OTHER("other");

    companion object {
        fun fromWire(value: String): SummaryCategory =
            entries.firstOrNull { it.wire == value.trim().lowercase() } ?: OTHER
    }
}

enum class SummaryUrgency(val wire: String) {
    LOW("low"),
    MEDIUM("medium"),
    HIGH("high");

    companion object {
        fun fromWire(value: String): SummaryUrgency =
            entries.firstOrNull { it.wire == value.trim().lowercase() } ?: MEDIUM
    }
}

/** 模型/规则解析出的单条摘要，尚未落库。 */
data class ParsedSummary(
    val summary: String,
    val keyPoints: List<String>,
    val actionRequired: Boolean,
    val deadline: Long?,
    val category: SummaryCategory,
    val urgency: SummaryUrgency,
    val suggestedReply: String,
)

/** UI 用的摘要视图模型，key_points 已经从 TEXT 拆成列表。 */
data class MessageSummary(
    val messageId: String,
    val summary: String,
    val keyPoints: List<String>,
    val actionRequired: Boolean,
    val deadline: Long?,
    val category: SummaryCategory,
    val urgency: SummaryUrgency,
    val suggestedReply: String,
)

fun SummaryEntity.toMessageSummary(): MessageSummary = MessageSummary(
    messageId = messageId,
    summary = summary,
    keyPoints = keyPoints.split('\n').map { it.trim() }.filter { it.isNotEmpty() },
    actionRequired = actionRequired,
    deadline = deadline,
    category = SummaryCategory.fromWire(category),
    urgency = SummaryUrgency.fromWire(urgency),
    suggestedReply = suggestedReply,
)

data class SummaryRunResult(
    val attempted: Int,
    val succeeded: Int,
    val failed: Int,
    val cancelled: Boolean,
    val errorMessage: String? = null,
)
