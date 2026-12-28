package com.yty.localagent.domain.mail.agent

/**
 * 一次 Agent 运行内允许读取的邮件范围：当前线程 + 当前邮件 + 已批准搜索结果。
 * 它挡在工具执行之前，模型不能凭猜测或邮件正文里的 id 去读任意邮件。
 */
class EmailAgentReadScope {

    private val threads = mutableSetOf<String>()
    private val messages = mutableSetOf<String>()

    fun reset() {
        threads.clear()
        messages.clear()
    }

    fun allowThread(threadId: String?) {
        if (!threadId.isNullOrBlank()) threads += threadId
    }

    fun allowMessage(messageId: String?, threadId: String? = null) {
        if (!messageId.isNullOrBlank()) messages += messageId
        allowThread(threadId)
    }

    fun canReadThread(threadId: String): Boolean =
        threadId.isNotBlank() && threadId in threads

    fun canReadMessage(messageId: String): Boolean =
        messageId.isNotBlank() && messageId in messages
}
