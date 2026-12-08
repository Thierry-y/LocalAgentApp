package com.yty.localagent.domain.summary

import android.provider.Telephony
import com.yty.localagent.data.db.MessageEntity
import com.yty.localagent.data.db.ThreadSummaryEntity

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

/** 模型/规则解析出的单个会话摘要，尚未落库。 */
data class ParsedSummary(
    val summary: String,
    val keyPoints: List<String>,
    val actionRequired: Boolean,
    val deadline: Long?,
    val category: SummaryCategory,
    val urgency: SummaryUrgency,
)

/** UI 用的会话摘要，key_points 已经从 TEXT 拆成列表。 */
data class ThreadSummary(
    val threadId: String,
    val summary: String,
    val keyPoints: List<String>,
    val actionRequired: Boolean,
    val deadline: Long?,
    val category: SummaryCategory,
    val urgency: SummaryUrgency,
    val lastMessageId: String,
)

/**
 * 一个联系人的会话聚合。needsReply 表示最后一段是对方发的、还没被我的发送消息闭环；
 * 已回复的会话仍然展示，但不再生成摘要。
 */
data class ConversationThread(
    val threadId: String,
    val address: String,
    val messages: List<MessageEntity>,
    val latestMessage: MessageEntity,
    val latestInbound: MessageEntity?,
    val latestOutbound: MessageEntity?,
    val pendingInbound: List<MessageEntity>,
    val needsReply: Boolean,
    val summary: ThreadSummary?,
    val lastLocalReplyAt: Long? = null,
    val lastLocalReplyBody: String? = null,
) {
    val summaryFresh: Boolean
        get() = summary != null && summary.lastMessageId == latestMessage.id

    val summaryVisible: Boolean
        get() = needsReply && summaryFresh

    val summaryPending: Boolean
        get() = needsReply && !summaryFresh
}

fun ThreadSummaryEntity.toThreadSummary(): ThreadSummary = ThreadSummary(
    threadId = threadId,
    summary = summary,
    keyPoints = keyPoints.split('\n').map { it.trim() }.filter { it.isNotEmpty() },
    actionRequired = actionRequired,
    deadline = deadline,
    category = SummaryCategory.fromWire(category),
    urgency = SummaryUrgency.fromWire(urgency),
    lastMessageId = lastMessageId,
)

data class SummaryRunResult(
    val attempted: Int,
    val succeeded: Int,
    val failed: Int,
    val cancelled: Boolean,
    val errorMessage: String? = null,
)

object ThreadGrouper {

    fun group(
        messages: List<MessageEntity>,
        summaries: Map<String, ThreadSummaryEntity>,
        lastLocalReplyAtByThread: Map<String, Long> = emptyMap(),
        lastLocalReplyBodyByThread: Map<String, String> = emptyMap(),
    ): List<ConversationThread> {
        if (messages.isEmpty()) return emptyList()
        return messages
            .groupBy { message -> message.threadId.ifBlank { message.sender } }
            .map { (threadId, threadMessages) ->
                val sorted = threadMessages.sortedBy { it.receivedAt }
                val latest = sorted.last()
                val latestInbound = sorted.lastOrNull {
                    it.type == Telephony.Sms.MESSAGE_TYPE_INBOX
                }
                val latestOutbound = sorted.lastOrNull {
                    it.type == Telephony.Sms.MESSAGE_TYPE_SENT
                }
                val localReplyAt = lastLocalReplyAtByThread[threadId]
                val lastReplyAt = maxOf(latestOutbound?.receivedAt ?: 0L, localReplyAt ?: 0L)
                val pendingInbound = sorted.filter { message ->
                    message.type == Telephony.Sms.MESSAGE_TYPE_INBOX &&
                        message.receivedAt > lastReplyAt
                }
                ConversationThread(
                    threadId = threadId,
                    address = latestInbound?.sender?.takeIf { it.isNotBlank() }
                        ?: latest.sender,
                    messages = sorted,
                    latestMessage = latest,
                    latestInbound = latestInbound,
                    latestOutbound = latestOutbound,
                    pendingInbound = pendingInbound,
                    needsReply = pendingInbound.isNotEmpty(),
                    summary = summaries[threadId]?.toThreadSummary(),
                    lastLocalReplyAt = localReplyAt,
                    lastLocalReplyBody = lastLocalReplyBodyByThread[threadId],
                )
            }
            .sortedByDescending { it.latestMessage.receivedAt }
    }
}
