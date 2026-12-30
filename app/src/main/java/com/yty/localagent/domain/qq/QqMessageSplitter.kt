package com.yty.localagent.domain.qq

/**
 * QQ 文本消息没有可靠的长度文档，但社区实测存在 2000 字节级别的拒绝。
 * 这里按 UTF-8 字节保守切 1800，尽量在换行/空白处断，且不切裂代理对。
 */
object QqMessageSplitter {
    const val MAX_BYTES = 1800
    const val MAX_PARTS = 3
    private const val TRUNCATION_SUFFIX = "…"

    fun split(
        text: String,
        maxBytes: Int = MAX_BYTES,
        maxParts: Int = MAX_PARTS,
    ): List<String> {
        require(maxBytes > 0) { "maxBytes must be positive" }
        require(maxParts > 0) { "maxParts must be positive" }
        val normalized = text.trim()
        if (normalized.isEmpty()) return emptyList()

        val parts = ArrayList<String>(maxParts)
        var start = 0
        while (start < normalized.length && parts.size < maxParts) {
            var index = start
            var bytes = 0
            var end = start
            var lastBreakAfter = -1
            while (index < normalized.length) {
                val codePoint = normalized.codePointAt(index)
                val cpBytes = utf8Bytes(codePoint)
                if (bytes + cpBytes > maxBytes) break
                val next = index + Character.charCount(codePoint)
                bytes += cpBytes
                end = next
                if (isBreak(codePoint) && bytes >= maxBytes / 2) {
                    lastBreakAfter = next
                }
                index = next
            }
            if (end == start) {
                // 单个 code point 就超过预算：至少前进一个完整字符，避免死循环。
                val codePoint = normalized.codePointAt(start)
                end = start + Character.charCount(codePoint)
            }
            val cut = if (lastBreakAfter > start) lastBreakAfter else end
            val piece = normalized.substring(start, cut).trim()
            if (piece.isNotEmpty()) parts += piece
            start = cut
        }
        if (parts.isEmpty()) return emptyList()
        if (start < normalized.length) {
            val suffixBytes = TRUNCATION_SUFFIX.toByteArray(Charsets.UTF_8).size
            val last = truncateToBytes(
                text = parts.last().trimEnd(),
                maxBytes = (maxBytes - suffixBytes).coerceAtLeast(0),
            )
            parts[parts.lastIndex] = last + TRUNCATION_SUFFIX
        }
        return parts
    }

    private fun isBreak(codePoint: Int): Boolean =
        codePoint == '\n'.code || codePoint == '\r'.code || Character.isWhitespace(codePoint)

    private fun utf8Bytes(codePoint: Int): Int = when {
        codePoint <= 0x7F -> 1
        codePoint <= 0x7FF -> 2
        codePoint <= 0xFFFF -> 3
        else -> 4
    }

    private fun truncateToBytes(text: String, maxBytes: Int): String {
        var bytes = 0
        var end = 0
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            val cpBytes = utf8Bytes(codePoint)
            if (bytes + cpBytes > maxBytes) break
            bytes += cpBytes
            end = index + Character.charCount(codePoint)
            index = end
        }
        return text.substring(0, end)
    }
}
