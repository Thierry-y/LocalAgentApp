package com.yty.localagent.core.llm

/** 模型元数据里声明的输入能力 + 本次真正初始化成功的视觉状态。 */
data class ModelCapabilities(
    val vision: Boolean = false,
    val audio: Boolean = false,
    val modelMaxContextTokens: Int = 0,
)

enum class LlmChatRole {
    USER,
    ASSISTANT,
}

/** 重建原生会话时的一条历史消息；图片按 `Content.ImageFile(path)` 传入。 */
data class LlmChatMessage(
    val role: LlmChatRole,
    val text: String,
    val imagePaths: List<String> = emptyList(),
)

data class LlmChatSessionHandle(
    val id: Long,
    val tokenCount: Int?,
)

data class LlmChatReply(
    val text: String,
    val cancelled: Boolean,
    val tokenCount: Int?,
)

/** 聊天会话被其它功能（模型重载/工具会话/发送异常）关闭后，旧 session id 会抛这个。 */
class ChatSessionNotActiveException(message: String) : IllegalStateException(message)
