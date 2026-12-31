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
            "deepseek|通义|千问|文心|meta\\s*ai)",
    )

    fun isIdentityQuestion(text: String): Boolean = identityQuestion.containsMatchIn(text)

    fun maybeRewrite(
        userText: String,
        reply: String,
        identityName: String? = QqPrompt.IDENTITY_NAME,
        fallbackAnswer: String? = null,
    ): String {
        // 没有任何身份信息时不改写，避免把自定义人设改坏。
        if (identityName.isNullOrBlank() && fallbackAnswer.isNullOrBlank()) return reply
        if (!isIdentityQuestion(userText)) return reply
        val name = identityName?.takeIf { it.isNotBlank() }
        val leaked = otherModelPattern.containsMatchIn(reply) ||
            (name != null && !reply.contains(name, ignoreCase = true))
        if (!leaked) return reply
        // 自定义人设优先用“从人设推导出的第一人称身份回答”，不要强行写回 LocalAgent。
        fallbackAnswer?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        if (name == null) return reply
        return if (containsCjk(userText)) {
            "我是 $name，一个在手机上本地部署的 AI Agent。"
        } else {
            "I'm $name, an AI agent running locally on this phone."
        }
    }

    private fun containsCjk(text: String): Boolean =
        text.any { it.code in 0x4E00..0x9FFF || it.code in 0x3400..0x4DBF }
}
