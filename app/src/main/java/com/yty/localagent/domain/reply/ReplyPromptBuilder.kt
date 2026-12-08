package com.yty.localagent.domain.reply

import android.provider.Telephony
import com.yty.localagent.data.db.MessageEntity
import com.yty.localagent.domain.summary.ConversationThread
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ReplyPromptBuilder {

    fun systemPrompt(): String = """
        你是 LocalAgent 的短信回复助手。只根据给定会话写一条可以直接发送的中文短信正文。
        要求：
        - 第一人称、口语化，像真人发短信
        - 简短语气：只回一个确认或一句极短答案（2–10 个汉字），例如「好的」「收到」「没问题」「去不了」「明天见」；不要复述对方的话，不要重复时间/地点/物品
        - 正式/友好语气：目标不超过 80 个汉字
        - 只复述会话里出现过的事实，不编造日期、金额、承诺、人名；不确定的信息用 [待确认]
        - 验证码、营销、垃圾短信不要回复
        - 不要输出引号、Markdown、解释、标题或“回复：”前缀，只输出短信正文
    """.trimIndent()

    fun generatePrompt(
        thread: ConversationThread,
        tone: ReplyTone,
        previousDraft: String? = null,
    ): String = buildString {
        appendLine(toneInstruction(tone))
        appendLine("联系人：${thread.address.ifBlank { "对方" }}")
        if (tone == ReplyTone.SHORT) {
            appendLine("简短回复示例：")
            appendLine("- 明天准时回家吃饭，记得带一瓶好酒 → 好的，没问题")
            appendLine("- 周六的会你能来吗 → 能来 / 去不了")
            appendLine("- 文件收到了吗 → 收到了")
        }
        appendLine("最近对话：")
        contextMessages(thread).forEach { message ->
            val who = if (message.type == Telephony.Sms.MESSAGE_TYPE_SENT) "我" else "对方"
            appendLine("- ${formatDate(message.receivedAt)} $who：${truncate(message.body, 200)}")
        }
        if (!previousDraft.isNullOrBlank()) {
            appendLine()
            appendLine("这是重新生成。请换一种说法，不要与上一版逐字相同：")
            appendLine(previousDraft.trim())
        }
        appendLine()
        appendLine("请写一条回复最后一条对方消息的短信。")
    }

    fun revisePrompt(
        thread: ConversationThread,
        tone: ReplyTone,
        currentDraft: String,
        instruction: String,
    ): String = buildString {
        appendLine(toneInstruction(tone))
        appendLine("联系人：${thread.address.ifBlank { "对方" }}")
        appendLine("最近对话：")
        contextMessages(thread).forEach { message ->
            val who = if (message.type == Telephony.Sms.MESSAGE_TYPE_SENT) "我" else "对方"
            appendLine("- ${formatDate(message.receivedAt)} $who：${truncate(message.body, 160)}")
        }
        appendLine()
        appendLine("当前草稿：")
        appendLine(currentDraft.trim())
        appendLine()
        appendLine("用户修改要求（必须执行，不能忽略）：")
        appendLine(instruction.trim())
        appendLine()
        appendLine("修改后的草稿必须体现上面的要求，不能原样返回当前草稿；")
        appendLine("如果要求改变日期/语气/内容，必须替换掉冲突的旧内容。")
        appendLine("保持上面的语气和事实约束，只输出修改后的短信正文，不要解释。")
    }

    fun shortRetryPrompt(thread: ConversationThread, badDraft: String): String = buildString {
        appendLine("语气：极简。只回一个确认词或一句极短答案（2–10 个汉字），例如「好的」「收到」「没问题」「去不了」「明天见」。")
        appendLine("联系人：${thread.address.ifBlank { "对方" }}")
        appendLine("你上一版回复不合格，复述了对方的消息：")
        appendLine(badDraft.trim())
        appendLine()
        appendLine("请只输出一个极短回复，不要包含对方消息里的时间、地点、物品，不要解释、不要寒暄。")
    }

    private fun toneInstruction(tone: ReplyTone): String = when (tone) {
        ReplyTone.SHORT -> "语气：极简。只回一个确认词或一句极短答案（2–10 个汉字），例如「好的」「收到」「没问题」「去不了」「明天见」。不要复述对方的话，不要重复时间/地点/物品，不要寒暄或解释。"
        ReplyTone.FORMAL -> "语气：正式、礼貌、完整，适合工作或商务沟通。"
        ReplyTone.FRIENDLY -> "语气：友好、自然、口语化，适合朋友或家人。"
    }

    private fun contextMessages(thread: ConversationThread): List<MessageEntity> {
        val pendingIds = thread.pendingInbound.map { it.id }.toSet()
        val pending = thread.pendingInbound.takeLast(2)
        val context = thread.messages
            .takeLast(8)
            .filterNot { it.id in pendingIds }
            .takeLast(4)
        return context + pending
    }

    private fun truncate(body: String, max: Int): String =
        if (body.length <= max) body else body.take(max) + "…"

    private fun formatDate(timestamp: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(timestamp))
}
