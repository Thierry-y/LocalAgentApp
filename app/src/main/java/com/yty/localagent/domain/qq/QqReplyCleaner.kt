package com.yty.localagent.domain.qq

/**
 * QQ 侧发送前的确定性清洗：模型偶尔会复述用户原话、以 @昵称/“用户：”开头、
 * 每条都先自我介绍，或输出 Markdown 强调符号。提示词约束不够时由这里兜底。
 * 只作用于 QQ 回复，不影响 M6 聊天页的 Markdown 渲染。
 */
object QqReplyCleaner {
    private val codeFenceLine = Regex("""(?m)^\s*```.*$""")
    private val boldStar = Regex("""\*\*(.+?)\*\*""")
    private val boldUnderscore = Regex("""__(.+?)__""")
    private val inlineCode = Regex("""`([^`\n]+)`""")
    private val italicStar = Regex("""(?<!\*)\*(?!\*)([^*\n]+)\*(?!\*)""")
    private val heading = Regex("""(?m)^\s*#{1,6}\s+""")
    private val blockquote = Regex("""(?m)^\s*>\s?""")
    private val leadingMention = Regex("""^(?:@[^\s，。！？,.:：]+\s*)+""")
    private val leadingRoleLabel = Regex("""^(?:用户|助手|User|Assistant)\s*[:：]\s*""")
    private val identityPreamble = Regex(
        "(?i)^\\s*(?:我是|I am|I'm)\\s*(?:" +
            "LocalAgent|DeepSeek|Gemma[^\\s，。,.!！]*|Google[^\\s，。,.!！]*|" +
            "(?:一个)?\\s*(?:AI\\s*)?(?:助手|Agent)|an?\\s*AI\\s*assistant" +
            ")[^。.!！\\n]*[。.!！]?\\s*",
    )
    private val echoTrailingPunctuation = "，。！？,.!?:：;；"

    fun clean(
        reply: String,
        userText: String,
        senderNickname: String?,
    ): String {
        var text = reply.trim()
        text = codeFenceLine.replace(text, "")
        text = boldStar.replace(text) { it.groupValues[1] }
        text = boldUnderscore.replace(text) { it.groupValues[1] }
        text = inlineCode.replace(text) { it.groupValues[1] }
        text = italicStar.replace(text) { it.groupValues[1] }
        // 残留的单个星号也去掉：QQ 侧宁可纯文本，不要“明显是模型生成的”符号。
        text = text.replace("*", "")
        text = heading.replace(text, "")
        text = blockquote.replace(text, "")

        val nickname = senderNickname?.trim().orEmpty()
        while (true) {
            val before = text
            text = text.trimStart()
            text = leadingMention.replaceFirst(text, "")
            if (nickname.isNotEmpty()) {
                text = text.removePrefix("$nickname：").removePrefix("$nickname:")
                text = text.trimStart()
            }
            text = leadingRoleLabel.replaceFirst(text, "")
            if (text == before) break
        }

        val user = userText.trim()
        if (user.length >= MIN_ECHO_USER_LENGTH && text.startsWith(user)) {
            val rest = text.substring(user.length)
            if (rest.isEmpty() || rest.first().isWhitespace() || rest.first() in echoTrailingPunctuation) {
                text = rest.trimStart { it.isWhitespace() || it in echoTrailingPunctuation }
            }
        }

        if (!QqIdentityGuard.isIdentityQuestion(userText)) {
            val stripped = identityPreamble.replaceFirst(text, "")
            // 若整条回复只有“我是 LocalAgent…”式的拒绝/身份说明，删掉会变成空回复、QQ 静默不回。
            // 只有后面还剩正文时才去开场自我介绍；否则保留原文。
            if (stripped.isNotBlank()) text = stripped
        }
        return text.replace(Regex("""\n{3,}"""), "\n\n").trim()
    }

    private const val MIN_ECHO_USER_LENGTH = 8
}
