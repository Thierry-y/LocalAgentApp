package com.yty.localagent.domain.mail

/**
 * 统一邮件版式：模型只写正文主体，称呼和落款由这里固定拼。
 *
 * 模型有时自带「你好…」「此致 敬礼」「XXX」有时不带，直接发出去格式会漂；
 * 这里把首尾这些脚手架剥掉，再统一追加：
 *
 * 你好<收件人>，
 *
 * <正文>
 *
 * 此致敬礼，
 * <署名>
 *
 * 只处理首尾，不重排正文中间的段落。
 */
object EmailBodyFormatter {

    fun format(body: String, greetingName: String?, signatureName: String?): String? {
        val lines = body
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .lines()
            .map { it.trimEnd() }
            .toMutableList()

        removeLeadingGreeting(lines)
        removeTrailingClosing(lines)
        trimBlankEdges(lines)

        val content = lines.joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
        if (content.length < MIN_CONTENT_LENGTH) return null

        val greeting = buildGreeting(greetingName)
        val closing = buildClosing(signatureName)
        return buildString {
            append(greeting)
            append("\n\n")
            append(content)
            append("\n\n")
            append(closing)
        }
    }

    private fun buildGreeting(rawName: String?): String {
        val name = cleanName(rawName)
        return if (name == null) "你好，" else "你好$name，"
    }

    private fun buildClosing(rawSignature: String?): String {
        val signature = cleanSignature(rawSignature)
        return if (signature == null) "此致敬礼" else "此致敬礼，\n$signature"
    }

    private fun cleanName(raw: String?): String? {
        var name = raw.orEmpty()
            .substringBefore('<')
            .replace(Regex("[\\r\\n]+"), " ")
            .trim()
            .trim('"', '\'', '“', '”')
            .trim()
        if (name.isEmpty()) return null
        if (name.contains('@')) return null
        if (name.length > MAX_NAME_LENGTH) name = name.take(MAX_NAME_LENGTH)
        return name.takeIf { it.isNotBlank() }
    }

    private fun cleanSignature(raw: String?): String? =
        raw.orEmpty()
            .replace(Regex("[\\r\\n]+"), " ")
            .trim()
            .take(MAX_SIGNATURE_LENGTH)
            .takeIf { it.isNotBlank() }

    private fun removeLeadingGreeting(lines: MutableList<String>) {
        var removed = 0
        while (lines.isNotEmpty() && removed < MAX_GREETING_LINES) {
            val first = lines.first().trim()
            if (first.isEmpty()) {
                lines.removeAt(0)
                continue
            }
            if (!isGreeting(first)) break
            lines.removeAt(0)
            removed++
        }
    }

    private fun isGreeting(line: String): Boolean {
        if (line.length > MAX_GREETING_LENGTH) return false
        // 首行可能是「你好，关于周五会议…」这种正文；没有标点且偏长时不当称呼删，
        // 宁可留一个「你好」也不要吃掉实际内容。
        if (line.length > SHORT_GREETING_LENGTH && line.last() !in GREETING_TRAILING_PUNCTUATION) {
            return false
        }
        if (greetingPrefix.matches(line)) return true
        // 「张伟，你好：」这类把名字放前面的写法。
        return greetingSuffix.matches(line)
    }

    private fun removeTrailingClosing(lines: MutableList<String>) {
        trimBlankEdges(lines)
        val last = lines.indexOfLast { it.isNotBlank() }
        if (last < 0) return
        val from = maxOf(0, last - MAX_CLOSING_SCAN)
        // 取最后几行里最靠上的落款标记，才能把「此致 / 敬礼 / 署名」整块删掉；
        // 只取最后一个标记会留下「此致」这样的半截。
        val closingIndex = (from..last).firstOrNull { index ->
            isClosing(lines[index].trim())
        } ?: return
        while (lines.size > closingIndex) lines.removeAt(lines.size - 1)
    }

    private fun isClosing(line: String): Boolean =
        closingLine.matches(line) || closingWithSignature.matches(line)

    private fun trimBlankEdges(lines: MutableList<String>) {
        while (lines.isNotEmpty() && lines.first().isBlank()) lines.removeAt(0)
        while (lines.isNotEmpty() && lines.last().isBlank()) lines.removeAt(lines.size - 1)
    }

    private val greetingPrefix = Regex(
        "(?i)^(你好|您好|亲爱的|尊敬的|嗨|hi|hello|dear)[\\s\\u3000]*[，,：:]?[\\s\\u3000]*" +
            "[^。！？!?；;，,：:]{0,12}[，,：:！!。.]?$",
    )
    private val greetingSuffix = Regex("^.{1,12}[，,][\\s\\u3000]*(你好|您好)[：:，,！!。.]?$")

    private val closingLine = Regex(
        "(?i)^(此致[\\s\\u3000]*敬礼|此致敬礼|此致|敬礼|祝好|顺颂\\S{0,4}|商祺|敬颂\\S{0,4}|" +
            "祝一切顺利|谢谢|感谢|thanks|thank you|best regards|kind regards|best wishes|" +
            "yours sincerely|yours faithfully|regards|sincerely|cheers)" +
            "[，,。.!！\\s\\u3000]*$",
    )
    private val closingWithSignature = Regex(
        "(?i)^(此致[\\s\\u3000]*敬礼|此致敬礼|此致|敬礼|祝好|顺颂\\S{0,4}|商祺|敬颂\\S{0,4}|" +
            "best regards|kind regards|best wishes|yours sincerely|yours faithfully|regards|sincerely|cheers)" +
            "[，,。.!！\\s\\u3000]+.{1,20}$",
    )

    private const val MIN_CONTENT_LENGTH = 2
    private const val MAX_NAME_LENGTH = 20
    private const val MAX_SIGNATURE_LENGTH = 30
    private const val MAX_GREETING_LENGTH = 24
    private const val SHORT_GREETING_LENGTH = 8
    private const val MAX_GREETING_LINES = 2
    private const val GREETING_TRAILING_PUNCTUATION = "，,：:！!。." 
    private const val MAX_CLOSING_SCAN = 4
}
