package com.yty.localagent.data.gmail

/** RFC 2047 编码字（=?UTF-8?B?...?=）解码。中文主题/发件人名几乎一定会用到。 */
object Rfc2047 {

    private val encodedWord = Regex("=\\?([^?]+)\\?([BbQq])\\?([^?]*)\\?=")

    fun decode(value: String): String {
        if (!value.contains("=?")) return value
        // RFC 2047：相邻编码字之间的折行/空白只是分隔符，不产生空格。
        val normalized = value.replace(Regex("(\\?=)[ \\t\\r\\n]+(=\\?)"), "$1$2")
        return encodedWord.replace(normalized) { match ->
            val charset = match.groupValues[1].substringBefore('*')
            val encoding = match.groupValues[2].uppercase()
            val payload = match.groupValues[3]
            runCatching {
                if (encoding == "B") {
                    String(Base64Codec.decode(payload), charsetOf(charset))
                } else {
                    String(decodeQuotedPrintable(payload), charsetOf(charset))
                }
            }.getOrDefault(match.value)
        }
    }

    private fun charsetOf(name: String): java.nio.charset.Charset =
        runCatching { java.nio.charset.Charset.forName(name) }.getOrDefault(Charsets.UTF_8)

    private fun decodeQuotedPrintable(payload: String): ByteArray {
        val bytes = ArrayList<Byte>(payload.length)
        var index = 0
        while (index < payload.length) {
            val char = payload[index]
            when {
                char == '_' -> {
                    bytes.add(' '.code.toByte())
                    index++
                }
                char == '=' && index + 2 < payload.length -> {
                    val hex = payload.substring(index + 1, index + 3)
                    val value = hex.toIntOrNull(16)
                    if (value == null) {
                        bytes.add(char.code.toByte())
                        index++
                    } else {
                        bytes.add(value.toByte())
                        index += 3
                    }
                }
                else -> {
                    bytes.add(char.code.toByte())
                    index++
                }
            }
        }
        return bytes.toByteArray()
    }
}
