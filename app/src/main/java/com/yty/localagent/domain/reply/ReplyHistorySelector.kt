package com.yty.localagent.domain.reply

import android.provider.Telephony
import com.yty.localagent.data.db.MessageEntity
import com.yty.localagent.domain.summary.ConversationThread

/**
 * 从同一个会话里挑「更早的相关消息」和「我以前发过的回复」，作为语气/称呼的参考。
 *
 * 只取同一个 thread 是刻意的：跨会话示例最容易把别人的人名、称呼、数字带进来。
 * 也不整段注入完整会话——thread 可能很长，整段塞进 prompt 会挤掉最近对话，
 * 反而让小模型忽略当前要回的那条；这里只取有限几条。
 */
data class ReplyHistory(
    val earlierMessages: List<MessageEntity> = emptyList(),
    val pastReplies: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = earlierMessages.isEmpty() && pastReplies.isEmpty()
}

class ReplyHistorySelector {

    fun select(thread: ConversationThread): ReplyHistory {
        val messages = thread.messages.sortedBy { it.receivedAt }
        if (messages.size <= RECENT_WINDOW) return ReplyHistory()

        val recent = messages.takeLast(RECENT_WINDOW)
        val older = messages.dropLast(RECENT_WINDOW)
        val currentText = recent.joinToString(separator = " ") { it.body }
        val currentNames = honorifics(currentText)
        val currentNumbers = numbers(currentText)
        val query = (thread.pendingInbound.takeLast(2) + recent.takeLast(2))
            .joinToString(separator = " ") { it.body }

        val earlier = older
            .asSequence()
            .filter { isSafe(it.body) }
            .filter { namesAllowed(it.body, currentNames) }
            .map { it to score(query, it.body) }
            .filter { it.second > 0 }
            .sortedWith(
                compareByDescending<Pair<MessageEntity, Int>> { it.second }
                    .thenByDescending { it.first.receivedAt },
            )
            .take(MAX_EARLIER_MESSAGES)
            .map { it.first }
            .sortedBy { it.receivedAt }
            .toList()

        val earlierIds = earlier.map { it.id }.toSet()
        val pastReplies = older
            .asSequence()
            .filter { it.type == Telephony.Sms.MESSAGE_TYPE_SENT }
            .filter { it.id !in earlierIds }
            .filter { isSafe(it.body) }
            .filter { namesAllowed(it.body, currentNames) }
            .filter { numbersAllowed(it.body, currentNumbers) }
            .map { it.body.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .toList()
            .takeLast(MAX_PAST_REPLIES)

        return ReplyHistory(earlierMessages = earlier, pastReplies = pastReplies)
    }

    /** 用中文字符 bigram 做很轻的相关性检索；短信很短，词法重叠已经够用。 */
    private fun score(query: String, body: String): Int {
        val queryGrams = bigrams(query)
        if (queryGrams.isEmpty()) return 0
        val bodyGrams = bigrams(body)
        return queryGrams.count { it in bodyGrams }
    }

    private fun bigrams(text: String): Set<String> {
        val normalized = normalize(text)
        if (normalized.length < 2) return emptySet()
        return normalized.windowed(2).toSet()
    }

    private fun normalize(text: String): String =
        text.filter { it.isLetterOrDigit() }.lowercase()

    private fun honorifics(text: String): Set<String> =
        HONORIFIC.findAll(text).map { it.value }.toSet()

    private fun numbers(text: String): Set<String> =
        NUMBER.findAll(text).map { it.value }.toSet()

    /** 历史里出现的称呼必须在最近对话里也出现，避免「发给张总却写成李总」。 */
    private fun namesAllowed(text: String, currentNames: Set<String>): Boolean =
        honorifics(text).all { it in currentNames }

    /** 历史回复里的数字也必须在最近对话里出现，避免把旧金额/日期带进新回复。 */
    private fun numbersAllowed(text: String, currentNumbers: Set<String>): Boolean =
        numbers(text).all { it in currentNumbers }

    /**
     * 历史只做语气参考，验证码、金额、卡号、地址、医疗信息一律不进 prompt。
     * 4 位以上数字一并跳过，避免把旧日期/金额当示例。
     */
    private fun isSafe(text: String): Boolean = !SENSITIVE.containsMatchIn(text)

    private companion object {
        const val RECENT_WINDOW = 8
        const val MAX_EARLIER_MESSAGES = 3
        const val MAX_PAST_REPLIES = 2

        val HONORIFIC = Regex(
            "[\\u4e00-\\u9fa5]{1,2}(?:总|经理|老师|主任|老板|医生|哥|姐|叔|姨|先生|女士)",
        )
        val NUMBER = Regex("[0-9]+")
        val SENSITIVE = Regex(
            "验证码|校验码|密码|银行卡|信用卡|身份证|卡号|转账|收款|支付|账单|欠费|地址|住址|" +
                "医院|病历|http|www\\.|@|[0-9]{4,}",
            RegexOption.IGNORE_CASE,
        )
    }
}
