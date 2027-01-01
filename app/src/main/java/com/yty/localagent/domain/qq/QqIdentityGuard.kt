package com.yty.localagent.domain.qq

/**
 * Gemma 4 在被问身份时可能绕过 system prompt，直接自称基础模型。
 * 这层只处理“你是谁/介绍自己”类问题，避免正常技术问答被误伤。
 */
object QqIdentityGuard {
    private val identityQuestion = Regex(
        "(?i)(" + listOf(
            // 中文：你是谁 / 你谁 / 你到底谁 / 你究竟是谁
            """你(?:到底|究竟)?(?:是)?谁""",
            """你是?哪位""",
            """你叫(?:什么|啥)""",
            """你的?名字""",
            """你(?:叫)?(?:什么|啥)名字""",
            // 模型/身份类问题；不要把“哪个模型更好”这类泛问误判
            """你(?:是|用|用的|使用|使用的)?(?:什么|哪个|哪款)(?:模型|ai|人工智能)""",
            """你(?:是不是|是)?(?:一个|个)?(?:ai|人工智能|机器人|真人|模型|助手|agent)(?:吗|嘛|吧)?""",
            """你(?:的)?身份""",
            """你是什么人""",
            """你是什么(?:东西|玩意|机器人|助手)""",
            """你是什么(?=${'$'}|[?？!！。,.，])""",
            """你是啥(?=${'$'}|[?？!！。,.，])""",
            """介绍.{0,4}自己""",
            // English
            """who(?:\s+are|'re|\s+r)?\s+you""",
            """who\s+am\s+i\s+(?:talking|speaking)\s+to""",
            """what\s+are\s+you(?:\s+(?:exactly|then|really|actually|even|anyway|supposed\s+to\s+be))?(?=${'$'}|[?？!！。,.，])""",
            """what(?:'s|\s+is)?\s+your\s+name""",
            """what\s+model\s+(?:are\s+you|do\s+you\s+use)""",
            """which\s+model\s+(?:are\s+you|do\s+you\s+use)""",
            """what\s+(?:kind\s+of\s+)?(?:ai|model|assistant|bot)\s+are\s+you""",
            """are\s+you\s+(?:an?\s+)?(?:ai|bot|robot|human|model|assistant|agent)""",
            """introduce\s+yourself""",
            """tell\s+me\s+about\s+yourself""",
            """what\s+are\s+you\s+based\s+on""",
            """your\s+identity""",
            """what\s+(?:should|do)\s+i\s+call\s+you""",
        ).joinToString("|") + ")",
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
