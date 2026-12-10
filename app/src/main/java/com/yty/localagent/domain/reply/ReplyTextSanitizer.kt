package com.yty.localagent.domain.reply

/**
 * 小模型经常在正文外包一层引号/“回复：”/“我：”/代码块。直接清洗，避免用户点发送时把解释也发出去。
 */
object ReplyTextSanitizer {

    fun sanitize(raw: String): String? {
        var text = raw.trim()
            .removePrefix("```text")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        text = text.removePrefix("回复：")
            .removePrefix("回复:")
            .removePrefix("Reply:")
            .removePrefix("我：")
            .removePrefix("我:")
            .removePrefix("答：")
            .removePrefix("答:")
            .trim()

        if (text.length >= 2) {
            val first = text.first()
            val last = text.last()
            val quotePairs = setOf(
                '"' to '"',
                '“' to '”',
                '‘' to '’',
                '「' to '」',
                '『' to '』',
                '\'' to '\'',
            )
            if (quotePairs.contains(first to last)) {
                text = text.substring(1, text.length - 1).trim()
            }
        }

        return text.takeIf { it.isNotBlank() }
    }
}
