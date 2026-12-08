package com.yty.localagent.domain.reply

/**
 * 简短语气只该回「好的/收到/没问题/去不了」这种确认或极短答案。
 * 小模型容易把对方消息复述一遍，这里用长度 + 原文 8 字连续片段做兜底检测。
 */
object ShortReplyGuard {

    fun repeatsInbound(draft: String, inbound: String): Boolean {
        val text = normalize(draft)
        if (text.length > MAX_SHORT_CHARS) return true

        val source = normalize(inbound)
        if (source.length < REPEAT_NGRAM) return false
        return (0..source.length - REPEAT_NGRAM).any { start ->
            val ngram = source.substring(start, start + REPEAT_NGRAM)
            text.contains(ngram)
        }
    }

    private fun normalize(value: String): String =
        value.filter { it.isLetterOrDigit() }.lowercase()

    private const val MAX_SHORT_CHARS = 16
    private const val REPEAT_NGRAM = 6
}
