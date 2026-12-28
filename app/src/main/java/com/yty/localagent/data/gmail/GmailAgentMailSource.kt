package com.yty.localagent.data.gmail

import com.yty.localagent.data.db.GmailMessageEntity

/**
 * Agent 只读邮件工具需要的最小仓库能力。抽成接口是为了在 JVM 单测里锁住
 * 搜索授权、读取 allowlist 和 ask_user 过滤这些安全边界，避免只靠人工审查。
 */
interface GmailAgentMailSource {
    suspend fun searchMail(query: MailSearchQuery): GmailHistoryResult

    suspend fun getThread(threadId: String, limit: Int = 5): GmailHistoryResult

    suspend fun getMail(id: String): GmailMessageEntity?
}
