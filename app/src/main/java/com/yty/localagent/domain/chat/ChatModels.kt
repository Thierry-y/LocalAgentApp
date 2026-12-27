package com.yty.localagent.domain.chat

/** 聊天消息的两种角色。System 消息不进 Room，由 ChatPrompt 生成。 */
enum class ChatRole {
    USER,
    ASSISTANT,
}

/**
 * STREAMING 只在生成中的占位行出现；进程被杀后会由 ChatRepository 标成 CANCELLED。
 * 这样 UI 不需要猜「为什么有一行空气泡」。
 */
enum class ChatMessageStatus {
    COMPLETE,
    STREAMING,
    CANCELLED,
    ERROR,
}

data class ChatConversation(
    val id: Long,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val model: String,
    val contextTokens: Int?,
    val contextTrimmed: Boolean,
)

data class ChatMessage(
    val id: Long,
    val conversationId: Long,
    val role: ChatRole,
    val text: String,
    val imagePaths: List<String>,
    val createdAt: Long,
    val status: ChatMessageStatus,
    val tokenCount: Int?,
)
