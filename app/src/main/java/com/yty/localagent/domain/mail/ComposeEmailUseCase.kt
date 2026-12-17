package com.yty.localagent.domain.mail

import com.yty.localagent.core.llm.LocalLlm
import kotlin.random.Random
import kotlinx.coroutines.CancellationException

/**
 * 「说一句话 → 收件人查询串 → 正文」两段式：
 * 1. 模型只解析意图，收件人地址由本地 [com.yty.localagent.data.gmail.RecipientRepository] 决定；
 * 2. 用户确认收件人后，再让模型写正文，prompt 里只出现已选中的地址。
 *
 * 先拆两步而不是一次生成，是为了避免模型在正文里臆造一个邮箱，或把「张伟」写成
 * zhangwei@example.com 这类看似合理但错误的地址。
 */
class ComposeEmailUseCase(
    private val llm: LocalLlm,
    private val promptBuilder: EmailPromptBuilder = EmailPromptBuilder(),
    private val parser: EmailPlanParser = EmailPlanParser(),
) {

    suspend fun plan(instruction: String): EmailPlan {
        require(instruction.isNotBlank()) { "指令为空" }
        val systemPrompt = promptBuilder.planSystemPrompt()
        val prompt = promptBuilder.planPrompt(instruction)

        var structuredError: Throwable? = null
        val structured = try {
            llm.generateStructured(
                systemPrompt = systemPrompt,
                prompt = prompt,
                schema = EmailSchema.planSchema(),
                maxOutputTokens = PLAN_OUTPUT_TOKENS,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            structuredError = e
            null
        }
        parser.parse(structured.orEmpty())?.let { return it }

        val fallback = try {
            llm.generateJsonText(systemPrompt, prompt, PLAN_OUTPUT_TOKENS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            structuredError?.let { e.addSuppressed(it) }
            throw e
        }
        return parser.parse(fallback)
            ?: throw EmailDraftException("没听懂收件人和要写的内容，请换个说法再试一次。")
    }

    suspend fun writeBody(
        plan: EmailPlan,
        recipientLabel: String?,
        address: String?,
        signatureName: String? = null,
    ): String {
        val prompt = promptBuilder.bodyPrompt(plan, recipientLabel, address)
        return generateBody(
            systemPrompt = promptBuilder.bodySystemPrompt(),
            prompt = prompt,
            temperature = 0.4,
            greetingName = recipientLabel,
            signatureName = signatureName,
        )
    }

    suspend fun writeReply(
        fromLabel: String,
        subject: String,
        originalBody: String,
        instruction: String,
        tone: EmailTone,
        signatureName: String? = null,
        evidence: List<String> = emptyList(),
    ): String {
        val prompt = promptBuilder.replyPrompt(
            fromLabel = fromLabel,
            subject = subject,
            originalBody = originalBody,
            instruction = instruction,
            tone = tone,
            evidence = evidence,
        )
        return generateBody(
            systemPrompt = promptBuilder.replySystemPrompt(),
            prompt = prompt,
            temperature = 0.45,
            greetingName = fromLabel,
            signatureName = signatureName,
        )
    }

    private suspend fun generateBody(
        systemPrompt: String,
        prompt: String,
        temperature: Double,
        greetingName: String?,
        signatureName: String?,
    ): String {
        var last: String? = null
        repeat(2) { attempt ->
            val raw = llm.generateText(
                systemPrompt = systemPrompt,
                prompt = prompt,
                maxOutputTokens = BODY_OUTPUT_TOKENS,
                temperature = temperature + attempt * 0.2,
                seed = Random.nextInt(),
            )
            val sanitized = EmailBodySanitizer.sanitize(raw) ?: return@repeat
            // 模型只负责正文主体；称呼/落款统一在这里拼，保证每封格式一致。
            val formatted = EmailBodyFormatter.format(sanitized, greetingName, signatureName)
                ?: return@repeat
            if (formatted != last) return formatted
            last = formatted
        }
        throw EmailDraftException("模型没有生成有效的邮件正文，请补充一点内容再试。")
    }

    private companion object {
        const val PLAN_OUTPUT_TOKENS = 512
        const val BODY_OUTPUT_TOKENS = 768
    }
}
