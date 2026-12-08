package com.yty.localagent.domain.reply

import com.yty.localagent.core.llm.LocalLlm
import com.yty.localagent.domain.summary.ConversationThread
import kotlin.random.Random

class DraftReplyUseCase(
    private val llm: LocalLlm,
    private val promptBuilder: ReplyPromptBuilder = ReplyPromptBuilder(),
) {

    suspend fun generate(
        thread: ConversationThread,
        tone: ReplyTone,
        previousDraft: String? = null,
    ): String {
        val previous = previousDraft?.trim()?.takeIf { it.isNotEmpty() }
        var text = generateOnce(
            prompt = promptBuilder.generatePrompt(thread, tone, previous),
            tone = tone,
            temperature = 0.45,
        )

        if (previous != null && text == previous) {
            text = generateOnce(
                prompt = promptBuilder.generatePrompt(thread, tone, previous),
                tone = tone,
                temperature = 0.6,
            )
        }

        if (tone == ReplyTone.SHORT && ShortReplyGuard.repeatsInbound(text, inboundBody(thread))) {
            text = generateOnce(
                prompt = promptBuilder.shortRetryPrompt(thread, text),
                tone = tone,
                temperature = 0.7,
            )
        }

        if (previous != null && text == previous) throw ReplyUnchangedException()
        if (tone == ReplyTone.SHORT && ShortReplyGuard.repeatsInbound(text, inboundBody(thread))) {
            throw ReplyTooSimilarException()
        }
        return text
    }

    suspend fun revise(
        thread: ConversationThread,
        tone: ReplyTone,
        currentDraft: String,
        instruction: String,
    ): String {
        require(currentDraft.isNotBlank()) { "Draft is empty" }
        require(instruction.isNotBlank()) { "Instruction is empty" }
        var revised = generateOnce(
            prompt = promptBuilder.revisePrompt(thread, tone, currentDraft, instruction),
            tone = tone,
            temperature = 0.4,
        )
        if (revised == currentDraft.trim()) {
            revised = generateOnce(
                prompt = promptBuilder.revisePrompt(
                    thread = thread,
                    tone = tone,
                    currentDraft = currentDraft,
                    instruction = "$instruction\n上一次修改没有生效，请务必改写，不能原样返回当前草稿。",
                ),
                tone = tone,
                temperature = 0.6,
            )
            if (revised == currentDraft.trim()) throw ReplyUnchangedException()
        }

        if (tone == ReplyTone.SHORT && ShortReplyGuard.repeatsInbound(revised, inboundBody(thread))) {
            revised = generateOnce(
                prompt = promptBuilder.revisePrompt(
                    thread = thread,
                    tone = tone,
                    currentDraft = currentDraft,
                    instruction = "$instruction\n保持极简，不要复述对方消息，不要包含时间/地点/物品。",
                ),
                tone = tone,
                temperature = 0.7,
            )
            if (revised == currentDraft.trim()) throw ReplyUnchangedException()
            if (ShortReplyGuard.repeatsInbound(revised, inboundBody(thread))) {
                throw ReplyTooSimilarException()
            }
        }
        return revised
    }

    private suspend fun generateOnce(
        prompt: String,
        tone: ReplyTone,
        temperature: Double,
    ): String {
        val raw = llm.generateText(
            systemPrompt = promptBuilder.systemPrompt(),
            prompt = prompt,
            maxOutputTokens = if (tone == ReplyTone.SHORT) SHORT_OUTPUT_TOKENS else OUTPUT_TOKENS,
            temperature = temperature,
            seed = Random.nextInt(),
        )
        return ReplyTextSanitizer.sanitize(raw)
            ?: error("模型没有生成有效回复")
    }

    private fun inboundBody(thread: ConversationThread): String =
        thread.pendingInbound.lastOrNull()?.body
            ?: thread.latestInbound?.body
            ?: thread.latestMessage.body

    private companion object {
        const val OUTPUT_TOKENS = 256
        const val SHORT_OUTPUT_TOKENS = 32
    }
}
