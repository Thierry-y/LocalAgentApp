package com.yty.localagent.data.gmail

/**
 * 纯 Kotlin 的 base64 实现。不用 java.util.Base64：它是 API 26，项目 minSdk 24。
 * 也不用 android.util.Base64：那样 MIME 解析就没法在 JVM 单测里跑。
 */
object Base64Codec {

    private const val ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    private val decodeTable = IntArray(128) { -1 }.also { table ->
        ALPHABET.forEachIndexed { index, char -> table[char.code] = index }
        table['-'.code] = 62
        table['_'.code] = 63
    }

    /** 同时接受标准与 URL-safe 字母表，忽略空白和填充；遇到非法字符直接跳过。 */
    fun decode(input: String): ByteArray {
        val output = ByteArray(input.length * 3 / 4 + 3)
        var buffer = 0
        var bits = 0
        var size = 0
        input.forEach { char ->
            val code = char.code
            if (code >= decodeTable.size) return@forEach
            val value = decodeTable[code]
            if (value < 0 || char == '=') return@forEach
            buffer = (buffer shl 6) or value
            bits += 6
            if (bits >= 8) {
                bits -= 8
                output[size++] = ((buffer shr bits) and 0xFF).toByte()
            }
        }
        return output.copyOf(size)
    }

    fun decodeToString(input: String, charset: java.nio.charset.Charset = Charsets.UTF_8): String =
        String(decode(input), charset)

    fun encodeMime(bytes: ByteArray, lineLength: Int = 76): String {
        val encoded = encode(bytes)
        if (encoded.length <= lineLength) return encoded
        val builder = StringBuilder(encoded.length + encoded.length / lineLength * 2)
        var index = 0
        while (index < encoded.length) {
            val end = minOf(index + lineLength, encoded.length)
            builder.append(encoded, index, end)
            if (end < encoded.length) builder.append("\r\n")
            index = end
        }
        return builder.toString()
    }

    fun encode(bytes: ByteArray): String {
        val builder = StringBuilder((bytes.size + 2) / 3 * 4)
        var index = 0
        while (index < bytes.size) {
            val b0 = bytes[index].toInt() and 0xFF
            val b1 = if (index + 1 < bytes.size) bytes[index + 1].toInt() and 0xFF else 0
            val b2 = if (index + 2 < bytes.size) bytes[index + 2].toInt() and 0xFF else 0
            val triple = (b0 shl 16) or (b1 shl 8) or b2
            builder.append(ALPHABET[(triple shr 18) and 0x3F])
            builder.append(ALPHABET[(triple shr 12) and 0x3F])
            builder.append(if (index + 1 < bytes.size) ALPHABET[(triple shr 6) and 0x3F] else '=')
            builder.append(if (index + 2 < bytes.size) ALPHABET[triple and 0x3F] else '=')
            index += 3
        }
        return builder.toString()
    }

    /** Gmail raw 字段用 URL-safe 且不带填充，避免 +/= 在 JSON 里转义出问题。 */
    fun encodeUrlSafeNoPadding(bytes: ByteArray): String =
        encode(bytes).trimEnd('=').replace('+', '-').replace('/', '_')
}
