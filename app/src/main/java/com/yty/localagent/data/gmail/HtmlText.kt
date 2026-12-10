package com.yty.localagent.data.gmail

/**
 * 把 HTML 邮件降级成纯文本。只做摘要/回复需要的最小转换：去标签、保留段落换行、
 * 解常见实体、丢掉 script/style。不追求浏览器级渲染，M4 的正文只用于本地推理。
 */
object HtmlText {

    private val script = Regex("(?is)<(script|style)[^>]*>.*?</\\1>")
    private val comment = Regex("(?s)<!--.*?-->")
    private val blockTag = Regex("(?i)</?(p|div|br|tr|li|h[1-6]|table|section|article)[^>]*>")
    private val anyTag = Regex("(?s)<[^>]+>")
    private val extraBlankLines = Regex("\n{2,}")

    fun toPlainText(html: String): String {
        if (html.isBlank()) return ""
        var text = html
            .replace(comment, "")
            .replace(script, "")
            .replace(blockTag, "\n")
            .replace(anyTag, "")
        text = decodeEntities(text)
        return text
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace(Regex("[\\t\\u00A0 ]+"), " ")
            .lines()
            .joinToString("\n") { it.trim() }
            .replace(extraBlankLines, "\n")
            .trim()
    }

    fun decodeEntities(text: String): String {
        val numeric = Regex("&#(x?)([0-9a-fA-F]+);")
        var result = numeric.replace(text) { match ->
            val radix = if (match.groupValues[1].isNotEmpty()) 16 else 10
            val codePoint = match.groupValues[2].toIntOrNull(radix)
            if (codePoint != null && codePoint in 1..0x10FFFF) {
                runCatching { String(Character.toChars(codePoint)) }.getOrDefault(match.value)
            } else {
                match.value
            }
        }
        val named = mapOf(
            "&nbsp;" to " ",
            "&amp;" to "&",
            "&lt;" to "<",
            "&gt;" to ">",
            "&quot;" to "\"",
            "&apos;" to "'",
            "&copy;" to "©",
            "&reg;" to "®",
            "&hellip;" to "…",
            "&mdash;" to "—",
            "&ndash;" to "–",
            "&rsquo;" to "’",
            "&lsquo;" to "‘",
            "&ldquo;" to "“",
            "&rdquo;" to "”",
        )
        named.forEach { (entity, replacement) ->
            result = result.replace(entity, replacement)
        }
        return result
    }
}
