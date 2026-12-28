package com.yty.localagent.domain.mail

/**
 * 邮件/证据属于不可信数据。用显式标签包起来，并去掉可能冒充标签的尖括号、双向控制符和
 * 零宽字符，减少把邮件正文伪装成新的系统/用户指令的机会。
 */
object UntrustedText {

    private val invisibles = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2064\\u2066-\\u2069]")
    private val controls = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]")

    fun clean(text: String): String =
        text.replace(invisibles, "")
            .replace(controls, " ")
            .replace("<", "‹")
            .replace(">", "›")

    fun wrap(tag: String, content: String): String =
        "<$tag>\n${clean(content)}\n</$tag>"
}
