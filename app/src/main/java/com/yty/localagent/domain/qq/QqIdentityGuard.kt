package com.yty.localagent.domain.qq

/**
 * Gemma 4 在被问身份时可能绕过 system prompt，直接自称基础模型。
 * 这层只处理“你是谁/介绍自己”类问题，避免正常技术问答被误伤。
 */
object QqIdentityGuard {
    private val identityQuestion = Regex(
        "(?i)(你是谁|你是哪位|你叫什么|你的名字|你是什么模型|什么模型|你是什么ai|" +
            "介绍.{0,4}自己|介绍.{0,4}你自己|who are you|what model|introduce yourself|your name|what are you)",
    )
    private val otherModelPattern = Regex(
        "(?i)(gemma|google|deepmind|gemini|openai|chatgpt|gpt-|claude|llama|qwen|" +
            "通义|千问|文心|meta\\s*ai)",
    )

    fun maybeRewrite(
        userText: String,
        reply: String,
        identityName: String = QqPrompt.IDENTITY_NAME,
    ): String {
        if (!identityQuestion.containsMatchIn(userText)) return reply
        val leaked = otherModelPattern.containsMatchIn(reply) ||
            !reply.contains(identityName, ignoreCase = true)
        if (!leaked) return reply
        return if (containsCjk(userText)) {
            "我是 $identityName，一个运行在手机本地的 AI 助手。"
        } else {
            "I'm $identityName, an AI assistant running locally on this phone."
        }
    }

    private fun containsCjk(text: String): Boolean =
        text.any { it.code in 0x4E00..0x9FFF || it.code in 0x3400..0x4DBF }
}
