package com.yty.localagent.domain.chat

/**
 * 轻量 Markdown：只覆盖聊天回答里最常见的语法，不引入第三方渲染库。
 * 不支持的语法按普通文本显示；解析失败也不能让消息消失。
 */
sealed interface MarkdownBlock {
    data class Paragraph(val text: String) : MarkdownBlock
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class CodeBlock(val language: String, val code: String) : MarkdownBlock
    data class BulletList(val items: List<String>) : MarkdownBlock
    data class NumberedList(val items: List<String>) : MarkdownBlock
    data class Quote(val text: String) : MarkdownBlock
    data class Rule(val marker: Char) : MarkdownBlock
}

/**
 * 行内样式片段。嵌套样式用布尔字段表达，例如粗体里的代码 = bold && code。
 * link 仅在链路里被识别，本期 UI 只做样式、不做点击跳转。
 */
data class InlineSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val link: String? = null,
)

object MarkdownParser {
    private val headingRegex = Regex("^[ \\t]*(#{1,6})[ \\t]+(.*)$")
    private val bulletRegex = Regex("^[ \\t]{0,3}[-*+][ \\t]+(.*)$")
    private val orderedRegex = Regex("^[ \\t]{0,3}\\d+[.)][ \\t]+(.*)$")
    private val quoteRegex = Regex("^[ \\t]{0,3}>[ \\t]?(.*)$")
    private val ruleRegex = Regex("^[ \\t]{0,3}([-*_])(?:[ \\t]*\\1){2,}[ \\t]*$")

    fun parseBlocks(markdown: String): List<MarkdownBlock> {
        val normalized = markdown.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n')
        val blocks = ArrayList<MarkdownBlock>()
        var index = 0

        while (index < lines.size) {
            val line = lines[index]
            if (line.isBlank()) {
                index++
                continue
            }

            val trimmedStart = line.trimStart()
            if (trimmedStart.startsWith("```")) {
                val language = trimmedStart.removePrefix("```").trim()
                index++
                val codeLines = ArrayList<String>()
                while (index < lines.size && !lines[index].trimStart().startsWith("```")) {
                    codeLines += lines[index]
                    index++
                }
                // 流式输出还没给出结束围栏时，把剩余内容当代码块显示，避免整段消失。
                if (index < lines.size) index++
                blocks += MarkdownBlock.CodeBlock(
                    language = language,
                    code = codeLines.joinToString("\n"),
                )
                continue
            }

            val heading = headingRegex.find(line)
            if (heading != null) {
                blocks += MarkdownBlock.Heading(
                    level = heading.groupValues[1].length,
                    text = heading.groupValues[2].trimEnd().trimEnd('#').trimEnd(),
                )
                index++
                continue
            }

            if (ruleRegex.matches(line)) {
                blocks += MarkdownBlock.Rule(line.trim().first())
                index++
                continue
            }

            if (bulletRegex.matches(line)) {
                val items = ArrayList<String>()
                while (index < lines.size) {
                    val match = bulletRegex.find(lines[index]) ?: break
                    items += match.groupValues[1].trim()
                    index++
                }
                blocks += MarkdownBlock.BulletList(items)
                continue
            }

            if (orderedRegex.matches(line)) {
                val items = ArrayList<String>()
                while (index < lines.size) {
                    val match = orderedRegex.find(lines[index]) ?: break
                    items += match.groupValues[1].trim()
                    index++
                }
                blocks += MarkdownBlock.NumberedList(items)
                continue
            }

            if (quoteRegex.matches(line)) {
                val quoted = ArrayList<String>()
                while (index < lines.size) {
                    val match = quoteRegex.find(lines[index]) ?: break
                    quoted += match.groupValues[1].trimStart()
                    index++
                }
                blocks += MarkdownBlock.Quote(quoted.joinToString("\n"))
                continue
            }

            val paragraph = ArrayList<String>()
            while (index < lines.size && lines[index].isNotBlank() && !startsBlock(lines[index])) {
                paragraph += lines[index]
                index++
            }
            blocks += MarkdownBlock.Paragraph(paragraph.joinToString("\n"))
        }
        return blocks
    }

    fun parseInline(text: String): List<InlineSpan> {
        val raw = ArrayList<InlineSpan>()
        parseInto(text, raw, bold = false, italic = false, link = null)
        return merge(raw)
    }

    private fun startsBlock(line: String): Boolean =
        line.trimStart().startsWith("```") ||
            headingRegex.matches(line) ||
            ruleRegex.matches(line) ||
            bulletRegex.matches(line) ||
            orderedRegex.matches(line) ||
            quoteRegex.matches(line)

    private fun parseInto(
        text: String,
        out: MutableList<InlineSpan>,
        bold: Boolean,
        italic: Boolean,
        link: String?,
    ) {
        val buffer = StringBuilder()
        fun flush() {
            if (buffer.isNotEmpty()) {
                out += InlineSpan(
                    text = buffer.toString(),
                    bold = bold,
                    italic = italic,
                    link = link,
                )
                buffer.clear()
            }
        }

        var i = 0
        while (i < text.length) {
            val triple = if (text.startsWith("***", i) || text.startsWith("___", i)) {
                text.substring(i, i + 3)
            } else {
                null
            }
            if (triple != null) {
                val end = text.indexOf(triple, i + 3)
                if (end > i + 3 && isValidEmphasis(text, i, end, triple)) {
                    flush()
                    parseInto(text.substring(i + 3, end), out, bold = true, italic = true, link = link)
                    i = end + 3
                    continue
                }
            }

            val double = if (text.startsWith("**", i) || text.startsWith("__", i)) {
                text.substring(i, i + 2)
            } else {
                null
            }
            if (double != null) {
                val end = text.indexOf(double, i + 2)
                if (end > i + 2 && isValidEmphasis(text, i, end, double)) {
                    flush()
                    parseInto(
                        text.substring(i + 2, end),
                        out,
                        bold = true,
                        italic = italic,
                        link = link,
                    )
                    i = end + 2
                    continue
                }
            }

            val ch = text[i]
            if (ch == '*' || ch == '_') {
                val end = text.indexOf(ch, i + 1)
                if (end > i + 1 && isValidEmphasis(text, i, end, ch.toString())) {
                    flush()
                    parseInto(
                        text.substring(i + 1, end),
                        out,
                        bold = bold,
                        italic = true,
                        link = link,
                    )
                    i = end + 1
                    continue
                }
            }

            if (ch == '`') {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    flush()
                    out += InlineSpan(
                        text = text.substring(i + 1, end),
                        bold = bold,
                        italic = italic,
                        code = true,
                        link = link,
                    )
                    i = end + 1
                    continue
                }
            }

            if (ch == '[') {
                val labelEnd = text.indexOf(']', i + 1)
                if (labelEnd > i + 1 && labelEnd + 1 < text.length && text[labelEnd + 1] == '(') {
                    val urlEnd = text.indexOf(')', labelEnd + 2)
                    if (urlEnd > labelEnd + 2) {
                        flush()
                        parseInto(
                            text.substring(i + 1, labelEnd),
                            out,
                            bold = bold,
                            italic = italic,
                            link = text.substring(labelEnd + 2, urlEnd),
                        )
                        i = urlEnd + 1
                        continue
                    }
                }
            }

            buffer.append(ch)
            i++
        }
        flush()
    }

    /**
     * 至少要求内容非空、两端不是空白；单/双下划线还要求不在单词中间，
     * 避免把 snake_case 和路径里的下划线当斜体。
     */
    private fun isValidEmphasis(text: String, open: Int, close: Int, marker: String): Boolean {
        val innerStart = open + marker.length
        if (innerStart >= close) return false
        if (text[innerStart].isWhitespace() || text[close - 1].isWhitespace()) return false
        if (marker.all { it == '_' }) {
            val before = text.getOrNull(open - 1)
            val after = text.getOrNull(close + marker.length)
            if (before?.isLetterOrDigit() == true || after?.isLetterOrDigit() == true) return false
        }
        return true
    }

    private fun merge(spans: List<InlineSpan>): List<InlineSpan> {
        val merged = ArrayList<InlineSpan>(spans.size)
        for (span in spans) {
            if (span.text.isEmpty()) continue
            val last = merged.lastOrNull()
            if (last != null && last.copy(text = span.text) == span) {
                merged[merged.lastIndex] = last.copy(text = last.text + span.text)
            } else {
                merged += span
            }
        }
        return merged
    }
}
