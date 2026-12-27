package com.yty.localagent.domain.chat

/** 计划出来的一段原生上下文，按时间从旧到新。 */
data class ChatHistoryEntry(
    val role: ChatRole,
    val text: String,
    val imagePaths: List<String>,
)

data class ChatHistoryPlan(
    val entries: List<ChatHistoryEntry>,
    /** 有任何历史轮次被省略，或图片被替换成占位文本。 */
    val trimmed: Boolean,
    val omittedImages: Int,
    val historyTokenEstimate: Int,
)

/**
 * 在 4096 上下文下规划要回放给原生 Conversation 的历史。
 *
 * 约束：
 * - 只保留从最新往旧的**完整轮次**（user + 它后面的 assistant），不留下悬空的 assistant；
 * - 图片最多保留 [maxImagesInContext] 张：当前轮有图时优先当前轮，否则保留最近一组历史图；
 * - 更早的消息不删库，只是不再进入原生上下文；
 * - 估算故意偏保守（中文按 1.25 token/字、英文按 3 字符/token、每张图 320 tokens）。
 */
object ChatContextPlanner {
    const val IMAGE_TOKEN_ESTIMATE = 320
    const val MESSAGE_OVERHEAD_TOKENS = 8
    const val OMITTED_IMAGE_MARKER = "[image omitted]"

    fun estimateTokens(text: String): Int {
        var cjk = 0
        var other = 0
        var i = 0
        while (i < text.length) {
            val codePoint = text.codePointAt(i)
            i += Character.charCount(codePoint)
            // 非 BMP 字符（emoji 等）通常至少占 1 个 token，按 CJK 算更保守。
            if (isCjk(codePoint) || codePoint > 0xFFFF) cjk++ else other++
        }
        return (cjk * 5 + 3) / 4 + (other + 2) / 3
    }

    fun plan(
        priorMessages: List<ChatMessage>,
        incomingText: String,
        incomingImagePaths: List<String>,
        maxContextTokens: Int,
        maxOutputTokens: Int,
        overheadTokens: Int,
        maxImagesInContext: Int,
        supportsVision: Boolean = true,
    ): ChatHistoryPlan {
        require(maxContextTokens > 0) { "maxContextTokens must be positive" }
        require(maxImagesInContext >= 0) { "maxImagesInContext must not be negative" }

        // 换到纯文本模型后，历史图片不能再塞进原生上下文；只留占位文本让模型知道
        // 这里曾经有图（否则它会以为用户只发了文字）。
        val incomingImages = if (supportsVision) incomingImagePaths.take(maxImagesInContext) else emptyList()
        val omittedIncomingImages = incomingImagePaths.size - incomingImages.size
        var incomingCost = messageCost(incomingText, incomingImages.size)
        if (omittedIncomingImages > 0) {
            incomingCost += estimateTokens(OMITTED_IMAGE_MARKER)
        }
        val historyBudget = maxContextTokens - maxOutputTokens - overheadTokens - incomingCost

        val units = buildUnits(priorMessages)
        // 当前轮带图时，历史里的图全部让位；否则保留最近一组历史图。
        val keepHistoryImageUnit = if (supportsVision && incomingImages.isEmpty()) {
            units.indexOfLast { unit ->
                unit.any { it.role == ChatRole.USER && it.imagePaths.isNotEmpty() }
            }.takeIf { it >= 0 }
        } else {
            null
        }

        val selected = ArrayDeque<List<ChatHistoryEntry>>()
        var usedTokens = 0
        var omittedImages = omittedIncomingImages
        var trimmed = omittedIncomingImages > 0
        var anyUnitSkipped = false

        for (unitIndex in units.indices.reversed()) {
            val unit = units[unitIndex]
            val imagesAllowed = if (unitIndex == keepHistoryImageUnit) maxImagesInContext else 0
            var imagesUsed = 0
            var unitCost = 0
            var unitOmittedImages = 0
            var valid = true
            val entries = ArrayList<ChatHistoryEntry>(unit.size)

            for (message in unit) {
                // 空助手回复不能进上下文；整轮丢掉，避免 user/assistant 序列断开。
                if (message.role == ChatRole.ASSISTANT && message.text.isBlank()) {
                    valid = false
                    break
                }

                val keptImages: List<String>
                val omittedHere: Int
                if (message.role == ChatRole.USER && message.imagePaths.isNotEmpty()) {
                    val room = (imagesAllowed - imagesUsed).coerceAtLeast(0)
                    val take = minOf(room, message.imagePaths.size)
                    keptImages = message.imagePaths.take(take)
                    omittedHere = message.imagePaths.size - take
                    imagesUsed += take
                } else {
                    keptImages = emptyList()
                    omittedHere = 0
                }

                val text = if (omittedHere > 0) {
                    if (message.text.isBlank()) {
                        OMITTED_IMAGE_MARKER
                    } else {
                        message.text + "\n" + OMITTED_IMAGE_MARKER
                    }
                } else {
                    message.text
                }
                if (text.isBlank() && keptImages.isEmpty()) {
                    valid = false
                    break
                }

                unitOmittedImages += omittedHere
                unitCost += messageCost(text, keptImages.size)
                entries += ChatHistoryEntry(
                    role = message.role,
                    text = text,
                    imagePaths = keptImages,
                )
            }

            if (!valid) {
                trimmed = true
                anyUnitSkipped = true
                continue
            }
            if (historyBudget < 0 || usedTokens + unitCost > historyBudget) {
                trimmed = true
                break
            }
            selected.addFirst(entries)
            usedTokens += unitCost
            omittedImages += unitOmittedImages
            if (unitOmittedImages > 0) trimmed = true
        }

        val includedUnits = selected.size
        if (includedUnits < units.size) trimmed = true
        if (anyUnitSkipped) trimmed = true

        return ChatHistoryPlan(
            entries = selected.flatten(),
            trimmed = trimmed,
            omittedImages = omittedImages,
            historyTokenEstimate = usedTokens,
        )
    }

    private fun buildUnits(messages: List<ChatMessage>): List<List<ChatMessage>> {
        val units = ArrayList<MutableList<ChatMessage>>()
        var current: MutableList<ChatMessage>? = null
        for (message in messages) {
            if (message.role == ChatRole.USER) {
                val unit = ArrayList<ChatMessage>()
                unit += message
                units += unit
                current = unit
            } else {
                // 没有 user 开头的 assistant（异常数据）直接丢弃，不生成畸形历史。
                current?.add(message) ?: continue
            }
        }
        return units
    }

    private fun messageCost(text: String, imageCount: Int): Int =
        estimateTokens(text) + MESSAGE_OVERHEAD_TOKENS + imageCount * IMAGE_TOKEN_ESTIMATE

    private fun isCjk(codePoint: Int): Boolean =
        codePoint in 0x3000..0x30FF ||
            codePoint in 0x3400..0x4DBF ||
            codePoint in 0x4E00..0x9FFF ||
            codePoint in 0xAC00..0xD7AF ||
            codePoint in 0xF900..0xFAFF ||
            codePoint in 0xFF00..0xFFEF ||
            codePoint in 0x20000..0x2FA1F
}
