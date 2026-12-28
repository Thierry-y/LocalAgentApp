package com.yty.localagent.domain.mail.agent

import com.yty.localagent.core.llm.LlmToolResult
import com.yty.localagent.data.db.GmailMessageEntity
import com.yty.localagent.domain.mail.EmailTone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 邮件 Agent 的规划循环：只收集证据，不直接产出邮件正文。
 *
 * 决策循环使用原生工具调用（automaticToolCalling=false），由这里执行工具、回传结果，
 * 并负责 5 次工具调用、60 秒活跃时间、用户输入暂停计时和最终生成的时间预留。
 */
class EmailReplyAgentUseCase(
    private val sessionFactory: EmailAgentSessionFactory,
    private val draftGenerator: EmailAgentDraftGenerator,
    private val promptBuilder: EmailAgentPromptBuilder = EmailAgentPromptBuilder(),
    private val clock: EmailAgentClock = EmailAgentClock { System.currentTimeMillis() },
    private val maxToolCalls: Int = DEFAULT_MAX_TOOL_CALLS,
    private val maxActiveMs: Long = DEFAULT_MAX_ACTIVE_MS,
    private val finalReserveMs: Long = DEFAULT_FINAL_RESERVE_MS,
) {

    suspend fun run(
        message: GmailMessageEntity,
        tone: EmailTone,
        instruction: String,
        signatureName: String?,
        toolbox: EmailAgentToolbox,
        onProgress: (EmailAgentProgress) -> Unit = {},
    ): EmailAgentResult {
        val startedAt = clock.nowMs()
        var totalWaitMs = 0L
        var toolCalls = 0
        var stopReason = EmailAgentStopReason.COMPLETED
        val evidenceById = LinkedHashMap<String, EmailEvidence>()
        var session: EmailAgentSession? = null

        fun activeElapsedMs(): Long =
            (clock.nowMs() - startedAt - totalWaitMs).coerceAtLeast(0L)

        fun remainingMs(): Long = maxActiveMs - activeElapsedMs()

        fun addEvidence(items: List<EmailEvidence>) {
            items.forEach { item ->
                if (evidenceById.size < MAX_EVIDENCE_KEPT) {
                    evidenceById.putIfAbsent(item.messageId, item)
                }
            }
        }

        fun report(label: String) {
            onProgress(EmailAgentProgress(toolCalls, activeElapsedMs(), label))
        }

        try {
            report("查看当前线程")
            val prefetch = toolbox.prefetch(message)
            addEvidence(prefetch.evidence)
            report("分析当前邮件")

            if (remainingMs() <= finalReserveMs) {
                stopReason = EmailAgentStopReason.TIME_LIMIT
            } else {
                val opened = sessionFactory.open()
                session = opened
                var response = opened.send(
                    promptBuilder.initialPrompt(
                        message = message,
                        threadContext = prefetch.context,
                        instruction = instruction,
                        tone = tone,
                    ),
                )

                while (true) {
                    if (response.toolCalls.isEmpty()) {
                        stopReason = EmailAgentStopReason.COMPLETED
                        break
                    }
                    if (toolCalls >= maxToolCalls) {
                        stopReason = EmailAgentStopReason.TOOL_LIMIT
                        break
                    }

                    val results = ArrayList<LlmToolResult>()
                    var stopped = false
                    for (call in response.toolCalls) {
                        if (toolCalls >= maxToolCalls) {
                            stopReason = EmailAgentStopReason.TOOL_LIMIT
                            stopped = true
                            break
                        }
                        if (remainingMs() <= finalReserveMs) {
                            stopReason = EmailAgentStopReason.TIME_LIMIT
                            stopped = true
                            break
                        }
                        report(labelForTool(call.name))
                        val outcome = toolbox.execute(call.name, call.arguments)
                        totalWaitMs += outcome.waitedForUserMs.coerceAtLeast(0L)
                        toolCalls++
                        addEvidence(outcome.evidence)
                        results += LlmToolResult(name = call.name, response = outcome.json)
                        if (remainingMs() <= 0L) {
                            stopReason = EmailAgentStopReason.TIME_LIMIT
                            stopped = true
                            break
                        }
                    }
                    if (stopped) break
                    response = opened.sendToolResults(results)
                    if (remainingMs() <= 0L) {
                        stopReason = EmailAgentStopReason.TIME_LIMIT
                        break
                    }
                }
                closeQuietly(session, cancelFirst = false)
                session = null
            }
        } catch (e: CancellationException) {
            closeWithCancel(session)
            throw e
        } catch (e: EmailAgentCancelledException) {
            closeWithCancel(session)
            throw e
        } catch (e: Exception) {
            closeWithCancel(session)
            throw e
        }

        closeQuietly(session, cancelFirst = false)
        session = null

        report("生成回复")
        val remaining = remainingMs()
        if (remaining <= 0L) throw EmailAgentTimeoutException()

        val evidence = evidenceById.values.toList()
        val request = EmailAgentDraftRequest(
            message = message,
            tone = tone,
            instruction = instruction,
            signatureName = signatureName,
            evidence = evidence.take(MAX_EVIDENCE_FOR_PROMPT).map { it.toPromptText() },
        )
        val draft = withTimeoutOrNull(remaining) {
            draftGenerator.generate(request)
        } ?: run {
            try {
                draftGenerator.cancel()
            } catch (_: Exception) {
                // 取消失败不改变「超时」这个结果。
            }
            throw EmailAgentTimeoutException()
        }

        val safety = EmailReplySafetyChecker.check(
            draft = draft,
            currentThreadId = message.threadId,
            evidence = evidence,
        )
        return EmailAgentResult(
            draft = draft,
            evidence = evidence,
            toolCalls = toolCalls,
            elapsedMs = activeElapsedMs(),
            stopReason = stopReason,
            safety = safety,
        )
    }

    private suspend fun closeWithCancel(session: EmailAgentSession?) {
        val active = session ?: return
        withContext(NonCancellable) {
            try {
                active.cancel()
            } catch (_: Exception) {
                // 关闭阶段不再让取消/关闭异常覆盖原始错误。
            }
            try {
                active.close()
            } catch (_: Exception) {
                // 同上。
            }
        }
    }

    private suspend fun closeQuietly(session: EmailAgentSession?, cancelFirst: Boolean) {
        val active = session ?: return
        withContext(NonCancellable) {
            if (cancelFirst) {
                try {
                    active.cancel()
                } catch (_: Exception) {
                    // ignore
                }
            }
            try {
                active.close()
            } catch (_: Exception) {
                // ignore
            }
        }
    }

    private fun labelForTool(name: String): String = when (name) {
        EmailAgentToolNames.SEARCH_MAIL -> "搜索历史邮件"
        EmailAgentToolNames.GET_THREAD -> "查看邮件线程"
        EmailAgentToolNames.GET_MAIL -> "读取邮件"
        EmailAgentToolNames.ASK_USER -> "等待你的补充"
        else -> "调用工具 $name"
    }

    private companion object {
        const val DEFAULT_MAX_TOOL_CALLS = 5
        const val DEFAULT_MAX_ACTIVE_MS = 60_000L
        const val DEFAULT_FINAL_RESERVE_MS = 10_000L
        const val MAX_EVIDENCE_KEPT = 12
        const val MAX_EVIDENCE_FOR_PROMPT = 4
    }
}
