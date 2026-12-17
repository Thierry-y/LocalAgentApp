package com.yty.localagent.core.llm

/**
 * 一次 Agent 运行独占的 LiteRT-LM 工具会话。
 *
 * 必须在同一 Conversation 上跨轮 send，否则工具调用上下文会丢；会话关闭前其他
 * 文本/结构化生成会被 [LocalLlm] 拒绝，避免两个 Conversation 抢 cancel/close。
 */
class LlmToolSession internal constructor(
    private val llm: LocalLlm,
    private val sessionId: Long,
) {
    @Volatile
    private var closed = false

    suspend fun send(text: String): LlmToolMessage {
        check(!closed) { "Tool session is closed" }
        return llm.sendToolSession(sessionId, text = text, toolResults = null)
    }

    suspend fun sendToolResults(results: List<LlmToolResult>): LlmToolMessage {
        check(!closed) { "Tool session is closed" }
        return llm.sendToolSession(sessionId, text = null, toolResults = results)
    }

    suspend fun cancel() {
        llm.cancel()
    }

    suspend fun close() {
        if (closed) return
        closed = true
        llm.closeToolSession(sessionId)
    }
}

data class LlmToolCall(
    val name: String,
    val arguments: Map<String, Any?>,
)

data class LlmToolResult(
    val name: String,
    val response: String,
)

data class LlmToolMessage(
    val text: String,
    val toolCalls: List<LlmToolCall>,
)

/** 工具会话期间调用普通生成会抛这个，UI 应显示「模型正忙」。 */
class LlmBusyException(message: String = "Model is busy with an active tool session") : Exception(message)
