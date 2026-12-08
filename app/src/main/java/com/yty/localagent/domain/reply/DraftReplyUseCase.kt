package com.yty.localagent.domain.reply

import com.yty.localagent.core.llm.LocalLlm
import com.yty.localagent.domain.summary.ConversationThread

class DraftReplyUseCase(
    private val llm: LocalLlm,
    private val promptBuilder: ReplyPromptBuilder = ReplyPromptBuilder(),
) {

    suspend fun generate(thread: ConversationThread, tone: ReplyTone): String {
        val raw = llm.generateText(
            systemPrompt = promptBuilder.systemPrompt(),
            prompt = promptBuilder.generatePrompt(thread, tone),
            maxOutputTokens = 256,
            temperature = 0.35,
        )
        return ReplyTextSanitizer.sanitize(raw)
            ?: error("模型没有生成有效回复")
    }

    suspend fun revise(
        thread: ConversationThread,
        tone: ReplyTone,
        currentDraft: String,
        instruction: String,
    ): String {
        require(currentDraft.isNotBlank()) { "Draft is empty" }
        require(instruction.isNotBlank()) { "Instruction is empty" }
        val raw = llm.generateText(
            systemPrompt = promptBuilder.systemPrompt(),
            prompt = promptBuilder.revisePrompt(thread, tone, currentDraft, instruction),
            maxOutputTokens = 256,
            temperature = 0.3,
        )
        return ReplyTextSanitizer.sanitize(raw)
            ?: error("模型没有生成有效回复")
    }
}
