package com.yty.localagent.domain.mail

/**
 * 模型偶尔会带「主题：」「正文：」前缀、Markdown 加粗或整段引号；发信前统一清掉，
 * 避免用户在一封正式邮件里看到模型自己的脚手架。
 */
object EmailBodySanitizer {

    fun sanitize(raw: String): String? {
        var text = raw.trim()
        text = text
            .removePrefix("```text")
            .removePrefix("```markdown")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        val lines = text.lines().toMutableList()
        while (lines.isNotEmpty()) {
            val first = lines.first().trim()
            val stripped = first
                .removePrefix("主题：")
                .removePrefix("主题:")
                .removePrefix("Subject:")
                .removePrefix("Subject：")
                .removePrefix("正文：")
                .removePrefix("正文:")
                .removePrefix("Body:")
                .removePrefix("Body：")
                .trim()
            if (stripped == first && !first.matches(Regex("(?i)^(re|fwd)\\s*:.*"))) break
            lines.removeAt(0)
        }
        text = lines.joinToString("\n").trim()
        text = text.replace("**", "").replace("__", "")
        text = text.trim().trim('"', '“', '”', '\'')

        if (text.length < MIN_LENGTH) return null
        return text.take(MAX_LENGTH)
    }

    private const val MIN_LENGTH = 2
    private const val MAX_LENGTH = 4_000
}
