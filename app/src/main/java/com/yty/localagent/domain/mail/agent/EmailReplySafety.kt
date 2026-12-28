package com.yty.localagent.domain.mail.agent

enum class EmailReplySafetyReason {
    PASSWORD,
    VERIFICATION_CODE,
    CARD_NUMBER,
    CVV,
    PRIVATE_KEY,
    API_KEY,
    BANK_ACCOUNT,
}

enum class EmailReplySafetyWarning {
    CROSS_THREAD_EVIDENCE,
}

data class EmailReplySafetyReport(
    val blockedReasons: List<EmailReplySafetyReason> = emptyList(),
    val warnings: List<EmailReplySafetyWarning> = emptyList(),
) {
    val blocked: Boolean get() = blockedReasons.isNotEmpty()
}

/**
 * 回复草稿的确定性敏感信息检查。不依赖模型自评：密码/验证码/卡号/密钥命中时直接拦截，
 * 使用其他线程证据时只给警告，由用户核对。
 */
object EmailReplySafetyChecker {

    private val password = Regex(
        "(?i)(密码|口令|passcode|password|pwd)\\s*(?:是|为|:|：|=|is)\\s*\\S+",
    )
    private val verificationCode = Regex(
        "(?i)(验证码|动态码|校验码|otp|one[- ]time code|verification code)" +
            "[^\\n]{0,16}(?<!\\d)\\d{4,8}(?!\\d)",
    )
    private val cvv = Regex(
        "(?i)(cvv|cvc|安全码|卡背面后三位|卡背面三位)[^\\n]{0,8}(?<!\\d)\\d{3,4}(?!\\d)",
    )
    private val cardCandidate = Regex("(?<!\\d)(?:\\d[ -]?){12,18}\\d(?!\\d)")
    private val privateKey = Regex(
        "-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----",
        RegexOption.IGNORE_CASE,
    )
    private val privateKeyValue = Regex(
        "(?i)private[ _-]?key\\s*(?:is|:|：|=)\\s*\\S+",
    )
    private val apiKey = Regex(
        "(?i)(api[_-]?key|secret[_-]?key|access[_-]?token|refresh[_-]?token|bearer)" +
            "\\s*(?:is|:|：|=)?\\s*[A-Za-z0-9_\\-\\.]{16,}",
    )
    private val apiKeyPrefix = Regex(
        "\\b(?:sk-[A-Za-z0-9]{16,}|AKIA[0-9A-Z]{16}|ghp_[A-Za-z0-9]{20,}|xox[baprs]-[A-Za-z0-9-]{10,})\\b",
    )
    private val bankAccount = Regex(
        "(?i)(银行卡号|银行账号|bank account|account number)\\s*(?:是|为|:|：|=|is)?" +
            "\\s*[0-9][0-9 -]{7,}",
    )

    private val sensitiveRequest = Regex(
        "(?i)(提供|告诉|输入|发送|发我|给我|填写|说出|回复一下|回复|请把|" +
            "please (?:provide|enter|share|send|tell me)|share|provide|enter|tell me|what is|what's)" +
            "[^\\n]{0,24}(密码|验证码|动态码|校验码|银行卡号|卡号|cvv|cvc|api[_-]?key|密钥|私钥|" +
            "token|otp|password|passcode|verification code|card number|private key)",
    )
    private val secretQuestion = Regex(
        "(?i)(密码|验证码|动态码|校验码|password|passcode|otp|verification code|card number|cvv|cvc|" +
            "api[_-]?key|private key)\\s*(?:是|为|is|:|：)?\\s*(?:什么|多少|几)",
    )

    fun check(
        draft: String,
        currentThreadId: String,
        evidence: List<EmailEvidence>,
    ): EmailReplySafetyReport {
        val reasons = findSecrets(draft)
        val warnings = if (evidence.any { it.threadId != currentThreadId }) {
            listOf(EmailReplySafetyWarning.CROSS_THREAD_EVIDENCE)
        } else {
            emptyList()
        }
        return EmailReplySafetyReport(blockedReasons = reasons, warnings = warnings)
    }

    /** ask_user 不能变成向用户索要凭据/验证码的通道。 */
    fun asksForSensitiveInfo(question: String, suggestions: List<String> = emptyList()): Boolean {
        // 问题和建议选项拼成一行：跨行匹配会漏掉「问题 + 建议选项里出现敏感词」的社会工程。
        val text = (listOf(question) + suggestions).joinToString(" ")
        if (sensitiveRequest.containsMatchIn(text)) return true
        if (secretQuestion.containsMatchIn(text)) return true
        return findSecrets(text).isNotEmpty()
    }

    private fun findSecrets(text: String): List<EmailReplySafetyReason> {
        val reasons = LinkedHashSet<EmailReplySafetyReason>()
        if (password.containsMatchIn(text)) reasons += EmailReplySafetyReason.PASSWORD
        if (verificationCode.containsMatchIn(text)) reasons += EmailReplySafetyReason.VERIFICATION_CODE
        if (hasCardNumber(text)) reasons += EmailReplySafetyReason.CARD_NUMBER
        if (cvv.containsMatchIn(text)) reasons += EmailReplySafetyReason.CVV
        if (privateKey.containsMatchIn(text) || privateKeyValue.containsMatchIn(text)) {
            reasons += EmailReplySafetyReason.PRIVATE_KEY
        }
        if (apiKey.containsMatchIn(text) || apiKeyPrefix.containsMatchIn(text)) {
            reasons += EmailReplySafetyReason.API_KEY
        }
        if (bankAccount.containsMatchIn(text)) reasons += EmailReplySafetyReason.BANK_ACCOUNT
        return reasons.toList()
    }

    private fun hasCardNumber(text: String): Boolean =
        cardCandidate.findAll(text).any { match ->
            val digits = match.value.filter { it.isDigit() }
            digits.length in 13..19 && luhn(digits)
        }

    private fun luhn(digits: String): Boolean {
        var sum = 0
        var alternate = false
        for (index in digits.lastIndex downTo 0) {
            var value = digits[index] - '0'
            if (alternate) {
                value *= 2
                if (value > 9) value -= 9
            }
            sum += value
            alternate = !alternate
        }
        return sum % 10 == 0
    }
}
