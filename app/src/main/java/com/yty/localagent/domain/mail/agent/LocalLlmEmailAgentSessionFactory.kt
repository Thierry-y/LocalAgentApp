package com.yty.localagent.domain.mail.agent

import com.google.ai.edge.litertlm.OpenApiTool
import com.google.ai.edge.litertlm.tool
import com.yty.localagent.core.llm.LlmToolMessage
import com.yty.localagent.core.llm.LlmToolResult
import com.yty.localagent.core.llm.LlmToolSession
import com.yty.localagent.core.llm.LocalLlm

class LocalLlmEmailAgentSessionFactory(
    private val llm: LocalLlm,
    private val promptBuilder: EmailAgentPromptBuilder = EmailAgentPromptBuilder(),
    private val toolDefinitions: List<OpenApiTool> = emailAgentToolDefinitions(),
) : EmailAgentSessionFactory {

    override suspend fun open(): EmailAgentSession {
        val session = llm.openToolSession(
            systemPrompt = promptBuilder.systemPrompt(),
            tools = toolDefinitions.map { tool(it) },
            maxOutputTokens = AGENT_OUTPUT_TOKENS,
            temperature = 0.2,
            automaticToolCalling = false,
        )
        return LocalLlmEmailAgentSession(session)
    }

    private companion object {
        const val AGENT_OUTPUT_TOKENS = 512
    }
}

private class LocalLlmEmailAgentSession(
    private val delegate: LlmToolSession,
) : EmailAgentSession {

    override suspend fun send(text: String): LlmToolMessage = delegate.send(text)

    override suspend fun sendToolResults(results: List<LlmToolResult>): LlmToolMessage =
        delegate.sendToolResults(results)

    override suspend fun cancel() {
        delegate.cancel()
    }

    override suspend fun close() = delegate.close()
}
