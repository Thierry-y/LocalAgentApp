package com.yty.localagent.domain.summary

/**
 * 先跑规则再交给模型：验证码和强营销/垃圾短信不需要浪费一次推理，
 * 而且验证码由正则提取比模型抄写更可靠。只处理未闭环会话。
 */
class RuleSummarizer {

    fun summarize(thread: ConversationThread): ParsedSummary? {
        val body = thread.pendingInbound.lastOrNull()?.body
            ?: thread.latestInbound?.body
            ?: return null

        otpCode(body)?.let { code ->
            return ParsedSummary(
                summary = "验证码：$code",
                keyPoints = listOf("验证码 $code"),
                actionRequired = false,
                deadline = null,
                category = SummaryCategory.VERIFICATION,
                urgency = SummaryUrgency.HIGH,
            )
        }

        if (isSpam(body)) {
            return ParsedSummary(
                summary = "疑似垃圾/诈骗短信：${body.take(60)}",
                keyPoints = listOf("疑似垃圾或诈骗内容"),
                actionRequired = false,
                deadline = null,
                category = SummaryCategory.SPAM,
                urgency = SummaryUrgency.LOW,
            )
        }

        if (isMarketing(body)) {
            return ParsedSummary(
                summary = "营销短信：${body.take(60)}",
                keyPoints = listOf("营销/推广内容"),
                actionRequired = false,
                deadline = null,
                category = SummaryCategory.MARKETING,
                urgency = SummaryUrgency.LOW,
            )
        }

        return null
    }

    private fun otpCode(body: String): String? {
        OTP_BEFORE.find(body)?.groupValues?.getOrNull(1)?.let { return it }
        OTP_AFTER.find(body)?.groupValues?.getOrNull(1)?.let { return it }
        return null
    }

    private fun isSpam(body: String): Boolean {
        val lower = body.lowercase()
        val strong = listOf("中奖", "刷单", "博彩", "赌博", "贷款额度", "无抵押贷款", "返利")
        return strong.any { lower.contains(it) }
    }

    private fun isMarketing(body: String): Boolean {
        val lower = body.lowercase()
        val hasUnsubscribe = lower.contains("退订") || lower.contains("unsubscribe")
        val promo = listOf("促销", "优惠", "折扣", "限时", "活动", "领取", "promo", "sale", "discount")
        return hasUnsubscribe && promo.any { lower.contains(it) }
    }

    private companion object {
        val OTP_BEFORE = Regex(
            """(?i)(?:验证码|校验码|动态码|动态密码|verification\s*code|otp)[^\d]{0,12}(\d{4,8})""",
        )
        val OTP_AFTER = Regex(
            """(?i)(\d{4,8})\s*(?:(?:is|est)\s*)?(?:your|votre|您的|你的)?\s*""" +
                """(?:verification\s*code|code\s*de\s*v[ée]rification|otp|验证码|校验码|动态码)""",
        )
    }
}
