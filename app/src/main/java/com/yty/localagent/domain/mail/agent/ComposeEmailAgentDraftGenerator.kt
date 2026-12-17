package com.yty.localagent.domain.mail.agent

import com.yty.localagent.core.llm.LocalLlm
import com.yty.localagent.domain.mail.ComposeEmailUseCase

/** Agent 收集完证据后，仍用普通回复的 prompt + 统一版式生成最终草稿。 */
class ComposeEmailAgentDraftGenerator(
    private val useCase: ComposeEmailUseCase,
    private val llm: LocalLlm,
) : EmailAgentDraftGenerator {

    override suspend fun generate(request: EmailAgentDraftRequest): String = useCase.writeReply(
        fromLabel = request.message.fromName ?: request.message.fromAddress,
        subject = request.message.subject,
        originalBody = request.message.bodyText,
        instruction = request.instruction,
        tone = request.tone,
        signatureName = request.signatureName,
        evidence = request.evidence,
    )

    override suspend fun cancel() {
        llm.cancel()
    }
}
