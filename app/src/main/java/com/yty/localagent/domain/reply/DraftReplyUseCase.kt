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
        val raw = llm.generateText(
            systemPrompt = promptBuilder.systemPrompt(),
            prompt = promptBuilder.generatePrompt(thread, tone, previousDraft),
            maxOutputTokens = 256,
            temperature = 0.45,
            seed = Random.nextInt(),
        )
        val first = ReplyTextSanitizer.sanitize(raw)
            ?: error("模型没有生成有效回复")
        val previous = previousDraft?.trim()?.takeIf { it.isNotEmpty() }
        if (previous == null || first != previous) return first

        // 小模型偶尔会原样抄回上一版；换 seed 和更明确的“必须改写”提示再试一次。
        val retryRaw = llm.generateText(
            systemPrompt = promptBuilder.systemPrompt(),
            prompt = promptBuilder.generatePrompt(thread, tone, previous),
            maxOutputTokens = 256,
            temperature = 0.6,
            seed = Random.nextInt(),
        )
        val retry = ReplyTextSanitizer.sanitize(retryRaw)
            ?: throw ReplyUnchangedException()
        if (retry == previous) throw ReplyUnchangedException()
        return retry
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
            temperature = 0.4,
            seed = Random.nextInt(),
        )
        val first = ReplyTextSanitizer.sanitize(raw)
            ?: error("模型没有生成有效回复")
        if (first != currentDraft.trim()) return first

        val retryRaw = llm.generateText(
            systemPrompt = promptBuilder.systemPrompt(),
            prompt = promptBuilder.revisePrompt(
                thread = thread,
                tone = tone,
                currentDraft = currentDraft,
                instruction = "$instruction\n上一次修改没有生效，请务必改写，不能原样返回当前草稿。",
            ),
            maxOutputTokens = 256,
            temperature = 0.6,
            seed = Random.nextInt(),
        )
        val retry = ReplyTextSanitizer.sanitize(retryRaw)
            ?: throw ReplyUnchangedException()
        if (retry == currentDraft.trim()) throw ReplyUnchangedException()
        return retry
    }
}
