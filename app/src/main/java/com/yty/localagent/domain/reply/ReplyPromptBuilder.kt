package com.yty.localagent.domain.reply

import android.provider.Telephony
import com.yty.localagent.data.db.MessageEntity
import com.yty.localagent.domain.summary.ConversationThread
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ReplyPromptBuilder(
    private val historySelector: ReplyHistorySelector = ReplyHistorySelector(),
) {

    fun systemPrompt(): String = """
        你是 LocalAgent 的短信回复助手。只根据给定会话写一条可以直接发送的中文短信正文。
        要求：
        - 第一人称、口语化，像真人发短信
        - 简短语气：只回一个确认或一句极短答案（2–10 个汉字），例如「好的」「收到」「没问题」「去不了」「明天见」；不要复述对方的话，不要重复时间/地点/物品
        - 正式/友好语气：目标不超过 80 个汉字
        - 只复述会话里出现过的事实，不编造日期、金额、承诺、人名；不确定的信息用 [待确认]
        - 参考示例只示范语气和句式；不要照抄示例里的时间、地点、物品、称呼，回复的事实以最近对话为准
        - 验证码、营销、垃圾短信不要回复
        - 不要输出引号、Markdown、解释、标题或“回复：”前缀，只输出短信正文
    """.trimIndent()

    fun generatePrompt(
        thread: ConversationThread,
        tone: ReplyTone,
        previousDraft: String? = null,
    ): String = buildString {
        val scenario = detectScenario(thread)
        val history = historySelector.select(thread)
        appendLine(toneInstruction(tone))
        appendLine("联系人：${thread.address.ifBlank { "对方" }}")
        appendLine()
        appendScenarioExamples(tone, scenario)
        appendHistory(history)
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
        val scenario = detectScenario(thread)
        val history = historySelector.select(thread)
        appendLine(toneInstruction(tone))
        appendLine("联系人：${thread.address.ifBlank { "对方" }}")
        appendLine()
        appendScenarioExamples(tone, scenario)
        appendHistory(history)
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
        val scenario = detectScenario(thread)
        appendLine("语气：极简。只回一个确认词或一句极短答案（2–10 个汉字），例如「好的」「收到」「没问题」「去不了」「明天见」。")
        appendLine("联系人：${thread.address.ifBlank { "对方" }}")
        appendLine()
        appendScenarioExamples(ReplyTone.SHORT, scenario)
        appendLine("你上一版回复不合格，复述了对方的消息：")
        appendLine(badDraft.trim())
        appendLine()
        appendLine("请只输出一个极短回复，不要包含对方消息里的时间、地点、物品，不要解释、不要寒暄。")
    }

    private fun StringBuilder.appendHistory(history: ReplyHistory) {
        if (history.isEmpty) return
        appendLine("和这个人的历史参考（只学称呼、长度和语气；不要复制其中的人名、数字、地址、承诺；当前回复只能用最近对话里的事实）：")
        history.earlierMessages.forEach { message ->
            val who = if (message.type == Telephony.Sms.MESSAGE_TYPE_SENT) "我" else "对方"
            appendLine("- 更早 $who：${truncate(message.body, HISTORY_MESSAGE_CHARS)}")
        }
        history.pastReplies.forEach { reply ->
            appendLine("- 我以前发过：${truncate(reply, HISTORY_REPLY_CHARS)}")
        }
        appendLine()
    }

    private fun StringBuilder.appendScenarioExamples(tone: ReplyTone, scenario: ReplyScenario) {
        appendLine("参考示例（${scenario.label}场景，只学语气和句式，不要照抄其中的时间、地点、物品、称呼）：")
        REPLY_EXAMPLES.getValue(scenario).getValue(tone).forEach { example ->
            appendLine("- 对方：${example.inbound} → 我：${example.reply}")
        }
        appendLine()
    }

    /**
     * 从最近几条消息里挑一个最像的场景，只放该场景的 few-shot。
     * 小模型对示例很敏感：三种场景全塞进去容易答串，先分类再给同场景的 5 条不同子场景示例更稳。
     */
    private fun detectScenario(thread: ConversationThread): ReplyScenario {
        val text = scenarioText(thread)
        return SCENARIO_KEYWORDS
            .map { (scenario, keywords) -> scenario to keywords.count { text.contains(it, ignoreCase = true) } }
            .maxByOrNull { it.second }
            ?.takeIf { it.second > 0 }
            ?.first
            ?: ReplyScenario.DAILY
    }

    private fun scenarioText(thread: ConversationThread): String {
        val pendingIds = thread.pendingInbound.map { it.id }.toSet()
        val context = thread.messages
            .takeLast(6)
            .filterNot { it.id in pendingIds }
            .takeLast(2)
        return (context + thread.pendingInbound.takeLast(3))
            .joinToString(separator = " ") { it.body }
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

    private companion object {
        const val HISTORY_MESSAGE_CHARS = 120
        const val HISTORY_REPLY_CHARS = 100
    }
}

internal enum class ReplyScenario(val label: String) {
    COURIER("快递"),
    WORK("工作"),
    FAMILY("家人"),
    DAILY("日常"),
}

private data class ReplyExample(val inbound: String, val reply: String)

private fun ex(inbound: String, reply: String) = ReplyExample(inbound, reply)

/**
 * 顺序有意义：多个场景同分时取第一个。家人称呼比「快递/工作」更能决定该用什么口吻，
 * 所以家人排在最前；「妈，快递到了」会走家人示例，而不是快递客服口吻。
 */
private val SCENARIO_KEYWORDS: List<Pair<ReplyScenario, List<String>>> = listOf(
    ReplyScenario.FAMILY to listOf(
        "爸", "妈", "老婆", "老公", "儿子", "女儿", "孩子", "娃", "奶奶", "爷爷",
        "外婆", "外公", "姥姥", "姥爷", "哥", "姐", "弟", "妹", "回家", "到家",
        "吃饭", "做饭", "买菜", "酱油", "家里", "生日", "亲戚",
    ),
    ReplyScenario.COURIER to listOf(
        "快递", "包裹", "快件", "取件", "驿站", "菜鸟", "丰巢", "派送", "配送",
        "签收", "物流", "单号", "上门取件", "代收点", "送到", "放门口",
    ),
    ReplyScenario.WORK to listOf(
        "会议", "开会", "项目", "方案", "客户", "领导", "老板", "同事", "报销",
        "报表", "报告", "周会", "加班", "合同", "需求", "汇报", "截止", "deadline",
        "请假", "调休", "面试", "工作", "公司", "部门", "审批", "对接", "上线",
        "排期", "文档", "邮件", "甲方", "乙方", "工位",
    ),
)

private val REPLY_EXAMPLES: Map<ReplyScenario, Map<ReplyTone, List<ReplyExample>>> = mapOf(
    ReplyScenario.COURIER to mapOf(
        ReplyTone.SHORT to listOf(
            ex("快递放驿站了，记得取", "好的，我去取"),
            ex("下午有快递，家里有人吗", "在家"),
            ex("取件码发你了", "收到"),
            ex("今天来不及派送，明天送可以吗", "可以，没问题"),
            ex("这个件需要退回，方便上门取吗", "方便，来取"),
        ),
        ReplyTone.FRIENDLY to listOf(
            ex("快递放驿站了，记得取", "好嘞，我下班顺路取"),
            ex("下午派送，家里有人吗", "有人，直接送上来就行"),
            ex("明天上午上门取件方便吗", "方便，上午都在家"),
            ex("今天来不及派送，明天送可以吗", "可以，明天送就行"),
            ex("这个件需要退回，方便上门取吗", "方便，上门来取就行"),
        ),
        ReplyTone.FORMAL to listOf(
            ex("您的快件已放至驿站，请及时领取", "好的，我尽快去取，谢谢"),
            ex("您的包裹今日派送，请保持电话畅通", "好的，我在，随时可以联系"),
            ex("明天上午上门取件，请问方便吗", "方便的，上午我在家，辛苦了"),
            ex("今天来不及派送，明天送可以吗", "可以的，明天派送即可，谢谢"),
            ex("这个件需要退回，方便上门取吗", "方便的，上门取件即可，谢谢"),
        ),
    ),
    ReplyScenario.WORK to mapOf(
        ReplyTone.SHORT to listOf(
            ex("会议改到十点半", "收到"),
            ex("方案周五能给吗", "能给"),
            ex("今晚加个班", "行，可以"),
            ex("客户临时加了个需求，今天能出个初版吗", "可以，我赶一下"),
            ex("我下周请假，你能帮我盯一下项目吗", "行，我盯着"),
        ),
        ReplyTone.FRIENDLY to listOf(
            ex("会议改到十点半", "收到，十点半我准时到"),
            ex("方案周五前能发我吗", "可以，我周五上午发你"),
            ex("今晚能加个班吗", "行，我留下来弄完"),
            ex("客户临时加了个需求，今天能出个初版吗", "可以，我今天给你初版"),
            ex("我下周请假，你能帮我盯一下项目吗", "行，我帮你盯着"),
        ),
        ReplyTone.FORMAL to listOf(
            ex("上午的会议改到十点半，地点不变", "收到，我会准时参加"),
            ex("方案请周五前发我", "好的，我周五前发您"),
            ex("今晚需要加班把报表赶出来", "没问题，我今晚完成"),
            ex("客户临时加了个需求，今天能出个初版吗", "可以，我今日提交初版"),
            ex("我下周请假，你能帮我盯一下项目吗", "没问题，我来跟进"),
        ),
    ),
    ReplyScenario.FAMILY to mapOf(
        ReplyTone.SHORT to listOf(
            ex("晚上回家吃饭吗", "回去"),
            ex("周末带孩子过来吧", "好的"),
            ex("回来路上买瓶酱油", "行，买"),
            ex("今天你能去接一下孩子吗", "好，我去接"),
            ex("明天陪我去医院复查吧", "好，我陪你去"),
        ),
        ReplyTone.FRIENDLY to listOf(
            ex("晚上回家吃饭吗", "回，七点左右到家"),
            ex("周末带孩子过来吧", "好，周六上午过去"),
            ex("回来路上买瓶酱油", "好，我顺路买"),
            ex("今天你能去接一下孩子吗", "好，我去接，放心吧"),
            ex("明天陪我去医院复查吧", "好，明天我陪你去"),
        ),
        ReplyTone.FORMAL to listOf(
            ex("周末回来吃饭吗", "好的，我周六中午回去"),
            ex("记得给奶奶打个电话", "好，我今晚就打"),
            ex("回来时带点水果", "好的，我顺路买"),
            ex("今天你能去接一下孩子吗", "好的，我去接，您放心"),
            ex("明天陪我去医院复查吧", "好的，明天我陪您去"),
        ),
    ),
    ReplyScenario.DAILY to mapOf(
        ReplyTone.SHORT to listOf(
            ex("周六一起打球吗", "去啊"),
            ex("文件收到了吗", "收到了"),
            ex("明天有空吗", "有空"),
            ex("周五晚上一起吃饭吗", "去，几点"),
            ex("上次借你的书看完了吗", "看完了，还你"),
        ),
        ReplyTone.FRIENDLY to listOf(
            ex("周六一起打球吗", "去，老地方见"),
            ex("上次那家店还开着吗", "还开着，我上周刚去过"),
            ex("东西收到了吗", "收到了，挺好的"),
            ex("周五晚上一起吃饭吗", "去，几点"),
            ex("上次借你的书看完了吗", "看完了，我带给你"),
        ),
        ReplyTone.FORMAL to listOf(
            ex("下周三的预约还来吗", "来的，我会准时到，谢谢"),
            ex("资料收到了吗", "收到了，我看过后回复您"),
            ex("明天有空吗", "有的，您说时间"),
            ex("周五晚上一起吃饭吗", "好的，请问几点"),
            ex("上次借你的书看完了吗", "看完了，我尽快归还"),
        ),
    ),
)
