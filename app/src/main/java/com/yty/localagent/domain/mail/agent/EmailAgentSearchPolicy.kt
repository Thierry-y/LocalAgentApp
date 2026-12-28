package com.yty.localagent.domain.mail.agent

import com.yty.localagent.data.gmail.MailAddressParser

/**
 * 跨发件人搜索的硬范围判定。
 *
 * 只有 from 解析出的地址精确等于当前发件人地址时，搜索才可以不打扰用户。显示名搜索
 * 可能命中同名的其他发件人，因此也一律要求批准；不带 from 的全邮箱查询同样需要批准。
 * 关键词逐词加引号，防止用 Gmail 的 OR/from: 语法把范围扩展到其他发件人。
 */
object EmailAgentSearchPolicy {

    fun isSameSender(from: String?, currentAddress: String): Boolean {
        val value = from?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val address = currentAddress.trim().lowercase()
        if (address.isEmpty()) return false
        val parsed = MailAddressParser.parse(value) ?: return false
        return parsed.address.equals(address, ignoreCase = true)
    }

    fun sanitizeKeywords(raw: String?): String? {
        val cleaned = raw
            ?.replace(Regex("[\\r\\n\\t]+"), " ")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        val tokens = cleaned.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val builder = StringBuilder()
        for (token in tokens) {
            val quoted = "\"" +
                token.replace("\\", "\\\\").replace("\"", "\\\"") +
                "\""
            if (builder.isNotEmpty() && builder.length + 1 + quoted.length > MAX_QUERY_CHARS) break
            if (builder.isNotEmpty()) builder.append(' ')
            builder.append(quoted)
            if (builder.length >= MAX_QUERY_CHARS) break
        }
        return builder.toString().ifEmpty { null }
    }

    private const val MAX_QUERY_CHARS = 200
}
