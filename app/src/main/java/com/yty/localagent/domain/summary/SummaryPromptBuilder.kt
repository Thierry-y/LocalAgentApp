package com.yty.localagent.domain.summary

import android.provider.Telephony
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class SummaryPromptBuilder {

    fun systemPrompt(): String = """
        你是 LocalAgent 的短信会话摘要器。输入是按联系人聚合的会话，只处理尚未回复的会话。
        每个会话输出：
        - summary：一句话中文摘要，说明这个会话当前需要我处理什么，不超过 60 字
        - key_points：2-3 条中文要点
        - action_required：我是否需要回复或操作
        - deadline：原文明确出现日期/时间时填 ISO-8601（例如 2026-12-07T09:00:00+01:00），否则为空字符串
        - category：work / personal / marketing / verification / spam / other
        - urgency：low / medium / high
        分类规则：
        - work：同事、客户、项目、会议、工作安排、公司/业务通知
        - personal：亲友、快递/包裹/配送、保险、银行/账单、医疗、预约、生活服务
        - marketing：促销/推广/退订
        - verification：验证码
        - spam：诈骗/垃圾
        快递、包裹、保险、账单、医疗、预约等生活事务归 personal，不要归 work；只有明确的工作/公司业务才归 work。
        不要生成回复草稿，不要输出 suggested_reply。
        不要把已经回复过的内容当成待办；只关注最后一段对方还没被回复的消息。
        不要编造日期、金额、承诺、人名；原文没有的信息不要补。只输出 JSON。
    """.trimIndent()

    fun batchPrompt(threads: List<ConversationThread>): String = buildString {
        appendLine("为下面 ${threads.size} 个未闭环短信会话生成摘要。")
        appendLine("只输出 JSON 对象，不要 Markdown。格式：")
        appendLine(
            """{"summaries":[{"thread_index":0,"summary":"...","key_points":["..."],""" +
                """"action_required":false,"deadline":"","category":"work",""" +
                """"urgency":"low"}]}""",
        )
        appendLine("thread_index 从 0 开始，必须与输入编号一致。")
        appendLine("当前时区：${TimeZone.getDefault().id}")
        threads.forEachIndexed { index, thread ->
            appendLine()
            appendLine("[$index]")
            appendLine("联系人：${thread.address.ifBlank { "未知" }}")
            appendLine("未回复消息：")
            thread.pendingInbound.takeLast(3).forEach { message ->
                appendLine("- ${formatDate(message.receivedAt)} ${truncate(message.body, PENDING_BODY_CHARS)}")
            }
            appendLine("最近上下文（不含上面未回复消息）：")
            val pendingIds = thread.pendingInbound.map { it.id }.toSet()
            thread.messages
                .takeLast(CONTEXT_MESSAGES + 3)
                .filterNot { it.id in pendingIds }
                .takeLast(CONTEXT_MESSAGES)
                .forEach { message ->
                    val who = if (message.type == Telephony.Sms.MESSAGE_TYPE_SENT) "我" else "对方"
                    appendLine(
                        "- ${formatDate(message.receivedAt)} $who：${truncate(message.body, CONTEXT_BODY_CHARS)}",
                    )
                }
        }
    }

    private fun truncate(body: String, max: Int): String =
        if (body.length <= max) body else body.take(max) + "…"

    private fun formatDate(timestamp: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm Z", Locale.US).format(Date(timestamp))

    private companion object {
        const val PENDING_BODY_CHARS = 300
        const val CONTEXT_BODY_CHARS = 120
        const val CONTEXT_MESSAGES = 3
    }
}
