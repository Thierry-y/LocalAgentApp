package com.yty.localagent.domain.chat

/**
 * 轻量 Markdown：只覆盖聊天回答里最常见的语法，不引入第三方渲染库。
 * 支持标题、列表、引用、代码块、表格、行内粗斜体/代码/链接，以及 $...$ / $$...$$ / \(...\) / \[...\] 数学片段。
 * 不支持的语法按普通文本显示；解析失败也不能让消息消失。
 */
sealed interface MarkdownBlock {
    data class Paragraph(val text: String) : MarkdownBlock
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class CodeBlock(val language: String, val code: String) : MarkdownBlock
    data class BulletList(val items: List<String>) : MarkdownBlock
    data class NumberedList(val items: List<String>, val start: Int = 1) : MarkdownBlock
    data class Quote(val text: String) : MarkdownBlock
    data class Rule(val marker: Char) : MarkdownBlock
    data class Math(
        val text: String,
        val runs: List<MathSegment> = emptyList(),
    ) : MarkdownBlock
    data class Table(
        val headers: List<String>,
        val rows: List<List<String>>,
        val alignments: List<MarkdownTableAlignment>,
    ) : MarkdownBlock
}

enum class MarkdownTableAlignment { LEFT, CENTER, RIGHT }

/**
 * 行内样式片段。嵌套样式用布尔字段表达，例如粗体里的代码 = bold && code。
 * link 仅在链路里被识别，本期 UI 只做样式、不做点击跳转。
 * math 表示 text 已经是 [MathText] 转好的可读数学文本。
 */
data class InlineSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val link: String? = null,
    val math: Boolean = false,
    val mathRuns: List<MathSegment> = emptyList(),
)

object MarkdownParser {
    private val headingRegex = Regex("^[ \\t]*(#{1,6})[ \\t]+(.*)$")
    // 嵌套列表常见 2/4 空格缩进；这里统一接受任意缩进，先按平铺列表显示，至少不再露出 * 号。
    private val bulletRegex = Regex("^[ \\t]*[-*+][ \\t]+(.*)$")
    private val orderedRegex = Regex("^[ \\t]*(\\d+)[.)][ \\t]+(.*)$")
    private val quoteRegex = Regex("^[ \\t]*>[ \\t]?(.*)$")
    private val ruleRegex = Regex("^[ \\t]*([-*_])(?:[ \\t]*\\1){2,}[ \\t]*$")
    private val tableSeparatorRegex = Regex("^:?-{3,}:?$")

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

            val displayMath = parseDisplayMath(lines, index)
            if (displayMath != null) {
                blocks += displayMath.first
                index = displayMath.second
                continue
            }

            val table = parseTable(lines, index)
            if (table != null) {
                blocks += table.first
                index = table.second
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

            val firstOrdered = orderedRegex.find(line)
            if (firstOrdered != null) {
                val start = firstOrdered.groupValues[1].toIntOrNull() ?: 1
                val items = ArrayList<String>()
                while (index < lines.size) {
                    val match = orderedRegex.find(lines[index]) ?: break
                    items += match.groupValues[2].trim()
                    index++
                }
                blocks += MarkdownBlock.NumberedList(items, start)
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
            while (index < lines.size && lines[index].isNotBlank() && !startsBlock(lines, index)) {
                paragraph += lines[index]
                index++
            }
            // 兜底：避免任何未识别的块起始行导致 index 不前进。
            if (paragraph.isEmpty()) {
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

    private fun startsBlock(lines: List<String>, index: Int): Boolean {
        val line = lines[index]
        val trimmed = line.trimStart()
        return trimmed.startsWith("```") ||
            parseDisplayMath(lines, index) != null ||
            isTableStart(lines, index) ||
            headingRegex.matches(line) ||
            ruleRegex.matches(line) ||
            bulletRegex.matches(line) ||
            orderedRegex.matches(line) ||
            quoteRegex.matches(line)
    }

    // ---------------------------------------------------------------- display math

    /**
     * 只把「整行由 $$/\[ 开始，并在后续行的行尾由 $$/\] 闭合」当成数学块；
     * 同一行闭合的 `$$...$$` 也支持。闭合后还有正文时交给行内解析，避免吞掉回答。
     */
    private fun parseDisplayMath(
        lines: List<String>,
        index: Int,
    ): Pair<MarkdownBlock.Math, Int>? {
        val first = lines[index].trimStart()
        val open: String
        val close: String
        when {
            first.startsWith("$$") -> {
                open = "$$"
                close = "$$"
            }
            first.startsWith("\\[") -> {
                open = "\\["
                close = "\\]"
            }
            else -> return null
        }
        val afterOpen = first.substring(open.length)
        val sameLineEnd = afterOpen.indexOf(close)
        if (sameLineEnd >= 0) {
            if (afterOpen.substring(sameLineEnd + close.length).isNotBlank()) return null
            val raw = afterOpen.substring(0, sameLineEnd)
            if (raw.isBlank()) return null
            val runs = MathText.parse(raw, display = true)
            return MarkdownBlock.Math(runs.joinToString("") { it.text }, runs) to (index + 1)
        }

        val body = StringBuilder()
        if (afterOpen.isNotBlank()) body.append(afterOpen)
        var i = index + 1
        while (i < lines.size) {
            val line = lines[i]
            val end = line.indexOf(close)
            if (end >= 0) {
                if (line.substring(end + close.length).isNotBlank()) return null
                if (body.isNotEmpty()) body.append('\n')
                body.append(line.substring(0, end))
                i++
                val raw = body.toString().trim()
                if (raw.isEmpty()) return null
                val runs = MathText.parse(raw, display = true)
                return MarkdownBlock.Math(runs.joinToString("") { it.text }, runs) to i
            }
            if (body.isNotEmpty()) body.append('\n')
            body.append(line)
            i++
        }
        return null
    }

    // ---------------------------------------------------------------- tables

    private fun parseTable(
        lines: List<String>,
        index: Int,
    ): Pair<MarkdownBlock.Table, Int>? {
        if (!isTableStart(lines, index)) return null
        val headers = splitTableRow(lines[index]).toMutableList()
        val separatorCells = splitTableRow(lines[index + 1])
        val alignments = separatorCells.map(::parseAlignment).toMutableList()
        val rows = ArrayList<List<String>>()
        var columns = headers.size
        var i = index + 2
        while (i < lines.size) {
            val line = lines[i]
            if (line.isBlank() || !line.contains('|')) break
            val cells = splitTableRow(line)
            if (cells.size == 1 && cells[0].isEmpty()) break
            columns = maxOf(columns, cells.size)
            rows += cells
            i++
        }
        while (headers.size < columns) headers += ""
        while (alignments.size < columns) alignments += MarkdownTableAlignment.LEFT
        val normalizedRows = rows.map { row ->
            if (row.size >= columns) {
                row.take(columns)
            } else {
                row + List(columns - row.size) { "" }
            }
        }
        return MarkdownBlock.Table(headers, normalizedRows, alignments) to i
    }

    private fun isTableStart(lines: List<String>, index: Int): Boolean {
        if (index + 1 >= lines.size) return false
        val headerLine = lines[index]
        val separatorLine = lines[index + 1]
        if (!headerLine.contains('|') || !separatorLine.contains('|')) return false
        val header = splitTableRow(headerLine)
        val separator = splitTableRow(separatorLine)
        if (header.isEmpty() || separator.isEmpty()) return false
        if (header.size != separator.size) return false
        return separator.all { tableSeparatorRegex.matches(it.trim()) }
    }

    private fun parseAlignment(cell: String): MarkdownTableAlignment {
        val trimmed = cell.trim()
        return when {
            trimmed.startsWith(":") && trimmed.endsWith(":") -> MarkdownTableAlignment.CENTER
            trimmed.endsWith(":") -> MarkdownTableAlignment.RIGHT
            else -> MarkdownTableAlignment.LEFT
        }
    }

    /**
     * 按未转义的 | 切分表格行；反引号代码和 $...$ 数学片段里的 | 不当分隔符。
     */
    private fun splitTableRow(line: String): List<String> {
        var raw = line.trim()
        if (raw.startsWith("|")) raw = raw.substring(1)
        if (raw.endsWith("|")) raw = raw.dropLast(1)
        val cells = ArrayList<String>()
        val current = StringBuilder()
        var inCode = false
        var inMath = false
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            when {
                c == '\\' && i + 1 < raw.length -> {
                    current.append(c).append(raw[i + 1])
                    i += 2
                }
                c == '`' -> {
                    inCode = !inCode
                    current.append(c)
                    i++
                }
                c == '$' && !inCode -> {
                    inMath = !inMath
                    current.append(c)
                    i++
                }
                c == '|' && !inCode && !inMath -> {
                    cells += current.toString().trim()
                    current.clear()
                    i++
                }
                else -> {
                    current.append(c)
                    i++
                }
            }
        }
        cells += current.toString().trim()
        return cells
    }

    // ---------------------------------------------------------------- inline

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
            val ch = text[i]

            // 数学片段优先于强调/下划线解析，避免 x_1、a*b 被当成 Markdown。
            if (ch == '$') {
                val double = text.startsWith("$$", i)
                val delimiter = if (double) "$$" else "$"
                val start = i + delimiter.length
                val end = findDollarEnd(text, start, delimiter)
                if (end > start) {
                    val raw = text.substring(start, end)
                    if (raw.isNotBlank()) {
                        flush()
                        val runs = MathText.parse(raw, display = double)
                        out += InlineSpan(
                            text = runs.joinToString("") { it.text },
                            bold = bold,
                            italic = italic,
                            link = link,
                            math = true,
                            mathRuns = runs,
                        )
                        i = end + delimiter.length
                        continue
                    }
                }
                buffer.append(ch)
                i++
                continue
            }

            if (ch == '\\' && i + 1 < text.length) {
                val next = text[i + 1]
                if (next == '(' || next == '[') {
                    val close = if (next == '(') "\\)" else "\\]"
                    val end = findCommandMathEnd(text, i + 2, close)
                    if (end > i + 2) {
                        val raw = text.substring(i + 2, end)
                        if (raw.isNotBlank()) {
                            flush()
                            val runs = MathText.parse(raw, display = next == '[')
                            out += InlineSpan(
                                text = runs.joinToString("") { it.text },
                                bold = bold,
                                italic = italic,
                                link = link,
                                math = true,
                                mathRuns = runs,
                            )
                            i = end + 2
                            continue
                        }
                    }
                }
            }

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

    private fun findDollarEnd(text: String, start: Int, delimiter: String): Int {
        var i = start
        while (i < text.length) {
            val c = text[i]
            if (c == '\n') return -1
            if (c == '\\') {
                i += 2
                continue
            }
            if (delimiter == "$$" && text.startsWith("$$", i)) return i
            if (delimiter == "$" && c == '$') {
                if (i + 1 < text.length && text[i + 1] == '$') {
                    i += 2
                    continue
                }
                return i
            }
            i++
        }
        return -1
    }

    private fun findCommandMathEnd(text: String, start: Int, close: String): Int {
        val end = text.indexOf(close, start)
        if (end < 0) return -1
        if (text.substring(start, end).contains('\n')) return -1
        return end
    }

    /**
     * 至少要求内容非空、两端不是空白；单/双下划线还要求不在单词中间，
     * 避免把 snake_case 和路径里的下划线当斜体。
     */
    private fun isValidEmphasis(text: String, open: Int, close: Int, marker: String): Boolean {
        val innerStart = open + marker.length
        if (innerStart >= close) return false
        // 模型常写 ** 文字 **；双/三重强调允许内容两端带空格（单字符 * / _ 仍严格，
        // 避免把乘号或普通文本里的 * 当成斜体）。
        if (marker.length == 1 &&
            (text[innerStart].isWhitespace() || text[close - 1].isWhitespace())
        ) {
            return false
        }
        if (text.substring(innerStart, close).isBlank()) return false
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
