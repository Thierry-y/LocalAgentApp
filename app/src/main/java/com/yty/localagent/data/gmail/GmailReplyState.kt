package com.yty.localagent.data.gmail

/**
 * 「未回」判定：只看线程里比这封来信更晚（或同一时刻）的 SENT 邮件。
 * 仍待回复 = 在收件箱、不是自己发的、且后面没有已发送邮件。
 */
object GmailReplyState {

    fun compute(messages: List<ParsedEmail>): Map<String, Boolean> {
        val sentTimes = messages
            .filter { it.labelIds.contains("SENT") }
            .map { it.receivedAt }
        return messages.associate { message ->
            val isSent = message.labelIds.contains("SENT")
            val inInbox = message.labelIds.contains("INBOX")
            val replied = sentTimes.any { it >= message.receivedAt }
            message.id to (!isSent && inInbox && !replied)
        }
    }
}
