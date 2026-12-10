package com.yty.localagent.data.gmail

data class MailAddress(val address: String, val name: String?) {
    val label: String get() = name?.takeIf { it.isNotBlank() } ?: address
}

object MailAddressParser {

    private val angle = Regex("^(.*)<([^<>]+)>$")
    private val email = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")

    fun parse(value: String?): MailAddress? {
        val raw = Rfc2047.decode(value.orEmpty()).trim()
        if (raw.isEmpty()) return null
        val angleMatch = angle.matchEntire(raw)
        if (angleMatch != null) {
            val name = angleMatch.groupValues[1]
                .trim()
                .trim('"')
                .replace(Regex("\\s+"), " ")
                .takeIf { it.isNotEmpty() }
            val address = angleMatch.groupValues[2].trim().lowercase()
            if (!isEmail(address)) return null
            return MailAddress(address, name)
        }
        val emailPart = raw.trim().trim('"')
        if (!isEmail(emailPart)) return null
        return MailAddress(emailPart.lowercase(), null)
    }

    /** 解析 To/Cc 这类逗号分隔的地址串。中文名字里可能有逗号，优先按尖括号切。 */
    fun parseList(value: String?): List<MailAddress> {
        val raw = value.orEmpty()
        if (raw.isBlank()) return emptyList()
        val chunks = splitAddresses(raw)
        return chunks.mapNotNull { parse(it) }
    }

    fun isEmail(value: String): Boolean = email.matches(value.trim())

    private fun splitAddresses(raw: String): List<String> {
        val result = ArrayList<String>()
        val builder = StringBuilder()
        var inQuotes = false
        var inAngle = false
        raw.forEach { char ->
            when (char) {
                '"' -> {
                    inQuotes = !inQuotes
                    builder.append(char)
                }
                '<' -> {
                    inAngle = true
                    builder.append(char)
                }
                '>' -> {
                    inAngle = false
                    builder.append(char)
                }
                ',' -> {
                    if (!inQuotes && !inAngle) {
                        result.add(builder.toString().trim())
                        builder.clear()
                    } else {
                        builder.append(char)
                    }
                }
                else -> builder.append(char)
            }
        }
        if (builder.isNotBlank()) result.add(builder.toString().trim())
        return result.filter { it.isNotEmpty() }
    }
}
