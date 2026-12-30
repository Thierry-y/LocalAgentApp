package com.yty.localagent.domain.qq

/**
 * QQ 的文本接口会把含 URL 的消息整条拒绝（实测错误码 40054010），
 * 因此在发送前清洗明显的链接/域名形式；提示词里也要求不要输出链接。
 */
object QqTextSanitizer {
    private val markdownLink = Regex("""\[([^\]]+)]\((?:https?://|www\.)[^)]*\)""")
    private val url = Regex("""(?i)(?:https?://|www\.)\S+""")
    private const val PLACEHOLDER = "[link omitted]"

    fun sanitize(text: String): String =
        text.replace(markdownLink) { it.groupValues[1] }
            .replace(url, PLACEHOLDER)
}
