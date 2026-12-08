package com.yty.localagent.domain.summary

import com.yty.localagent.data.db.MessageEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class SummaryPromptBuilder {

    fun systemPrompt(): String = """
        你是 LocalAgent 的短信摘要器。只根据给定短信内容输出 JSON，不补充原文没有的事实。
        每条短信输出：
        - summary：一句话中文摘要，不超过 60 字
        - key_points：2-4 条中文要点
        - action_required：用户是否需要回复或操作
        - deadline：原文明确出现日期/时间时填 ISO-8601（例如 2026-12-07T09:00:00+01:00），否则为空字符串
        - category：work / personal / marketing / verification / spam / other
        - urgency：low / medium / high
        - suggested_reply：需要回复时给一句不超过 60 字的中文草稿；验证码、营销、垃圾、无需回复时为空字符串
        不要编造日期、金额、承诺、人名；原文没有的信息不要补。只输出 JSON。
    """.trimIndent()

    fun batchPrompt(messages: List<MessageEntity>): String = buildString {
        appendLine("为下面 ${messages.size} 条短信生成结构化摘要。")
        appendLine("只输出 JSON 对象，不要 Markdown。格式：")
        appendLine(
            """{"summaries":[{"index":0,"summary":"...","key_points":["..."],""" +
                """"action_required":false,"deadline":"","category":"work",""" +
                """"urgency":"low","suggested_reply":""}]}""",
        )
        appendLine("index 从 0 开始，必须与输入编号一致，每条输入都要有一项。")
        appendLine("当前时区：${TimeZone.getDefault().id}")
        messages.forEachIndexed { index, message ->
            appendLine()
            appendLine("[$index]")
            appendLine("发送方：${message.sender.ifBlank { "未知" }}")
            appendLine("时间：${formatDate(message.receivedAt)}")
            appendLine("正文：${truncateBody(message.body)}")
        }
    }

    private fun truncateBody(body: String): String =
        if (body.length <= MAX_BODY_CHARS) body else body.take(MAX_BODY_CHARS) + "…"

    private fun formatDate(timestamp: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm Z", Locale.US).format(Date(timestamp))

    private companion object {
        /** 单条正文上限，避免一条超长短信把 4096 上下文撑爆。 */
        const val MAX_BODY_CHARS = 2_000
    }
}
