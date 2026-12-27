package com.yty.localagent.domain.chat

/**
 * 会话标题不额外调模型：第一条用户消息的前一小段就够判断上下文。
 * 真正的标题生成要再跑一次推理，在端侧既慢又耗上下文，本期不做。
 */
object ChatTitle {
    private const val MAX_LENGTH = 28
    private val whitespace = Regex("\\s+")

    /** 标题取第一条非空行的开头；空消息返回 null，由调用方回退到本地化占位标题。 */
    fun from(text: String): String? {
        val firstLine = text.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            ?: return null
        val normalized = firstLine.replace(whitespace, " ")
        if (normalized.length <= MAX_LENGTH) return normalized
        var end = MAX_LENGTH
        if (normalized[end - 1].isHighSurrogate()) end--
        return normalized.substring(0, end).trimEnd() + "…"
    }
}
