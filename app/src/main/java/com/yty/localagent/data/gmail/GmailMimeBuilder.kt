package com.yty.localagent.data.gmail

/**
 * 构造 RFC 5322 纯文本邮件。Gmail API 的 `raw` 字段要整封消息做 base64url，
 * 所以这里只产出 ASCII（中文主题/正文都先编码）。
 *
 * 回复必须带 In-Reply-To / References + threadId，否则 Gmail 会另起一个会话。
 */
object GmailMimeBuilder {

    fun build(
        to: String,
        subject: String,
        body: String,
        inReplyTo: String? = null,
        references: String? = null,
        from: String? = null,
    ): String {
        require(MailAddressParser.isEmail(to)) { "Invalid recipient: $to" }
        val builder = StringBuilder()
        if (!from.isNullOrBlank()) {
            appendHeader(builder, "From", cleanHeader(from))
        }
        appendHeader(builder, "To", cleanHeader(to))
        appendHeader(builder, "Subject", encodeHeader(subject.ifBlank { "(无主题)" }))
        appendHeader(builder, "MIME-Version", "1.0")
        appendHeader(builder, "Content-Type", "text/plain; charset=\"UTF-8\"")
        appendHeader(builder, "Content-Transfer-Encoding", "base64")
        inReplyTo?.takeIf { it.isNotBlank() }?.let {
            appendHeader(builder, "In-Reply-To", cleanHeader(it))
        }
        val referencesHeader = buildList {
            references?.split(Regex("\\s+"))?.filter { it.isNotBlank() }?.let { addAll(it) }
            inReplyTo?.takeIf { it.isNotBlank() }?.let { value ->
                if (none { it == value.trim() }) add(value.trim())
            }
        }.joinToString(" ")
        if (referencesHeader.isNotEmpty()) {
            appendHeader(builder, "References", cleanHeader(referencesHeader))
        }
        builder.append("\r\n")
        builder.append(Base64Codec.encodeMime(body.trimEnd().toByteArray(Charsets.UTF_8)))
        builder.append("\r\n")
        return builder.toString()
    }

    fun replySubject(subject: String): String {
        val trimmed = subject.trim().ifBlank { "(无主题)" }
        return if (trimmed.length >= 3 && trimmed.substring(0, 3).equals("re:", ignoreCase = true)) {
            "Re:" + trimmed.substring(3)
        } else {
            "Re: $trimmed"
        }
    }

    /** 非 ASCII 用 RFC 2047 base64；每个编码字单独解，不能在 UTF-8 字符中间切开。 */
    fun encodeHeader(value: String): String {
        val sanitized = value.replace(Regex("[\\r\\n]+"), " ").trim()
        if (sanitized.all { it.code in 32..126 }) return sanitized

        val words = ArrayList<String>()
        val current = StringBuilder()
        var currentBytes = 0
        sanitized.forEach { char ->
            val bytes = char.toString().toByteArray(Charsets.UTF_8).size
            if (current.isNotEmpty() && currentBytes + bytes > 45) {
                words.add(encodedWord(current.toString()))
                current.clear()
                currentBytes = 0
            }
            current.append(char)
            currentBytes += bytes
        }
        if (current.isNotEmpty()) words.add(encodedWord(current.toString()))
        return words.joinToString("\r\n ")
    }

    private fun encodedWord(text: String): String =
        "=?UTF-8?B?${Base64Codec.encode(text.toByteArray(Charsets.UTF_8))}?="

    private fun appendHeader(builder: StringBuilder, name: String, value: String) {
        builder.append(name).append(": ").append(value).append("\r\n")
    }

    /** 防止从邮件头带进来的折行变成新的 header（Bcc 之类）。 */
    private fun cleanHeader(value: String): String =
        value.replace(Regex("[\\r\\n]+"), " ").trim()
}
