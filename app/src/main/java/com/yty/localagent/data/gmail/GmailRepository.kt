package com.yty.localagent.data.gmail

import com.yty.localagent.data.db.GmailMessageDao
import com.yty.localagent.data.db.GmailMessageEntity
import kotlinx.coroutines.flow.Flow

data class GmailSyncResult(
    val unreadFound: Int,
    val fetched: Int,
    val inserted: Int,
)

data class GmailSendResult(
    val draftId: String,
    val messageId: String?,
    val threadId: String?,
)

/**
 * 未读同步与发信。M4 先不做 historyId 增量：每次重新查 is:unread（20 条封顶），
 * 对新消息拉 full 并入库，本地 3 天内不在列表里的未读标已读。个人邮箱配额完全够用，
 * 也避免 history.list 的 label 事件漏处理。historyId 已落盘，留给 M5 再切增量。
 */
class GmailRepository(
    private val auth: GmailAuthManager,
    private val api: GmailApi,
    private val dao: GmailMessageDao,
    private val credentials: GmailCredentialStore,
) {

    // 「未读」页只显示未读；打开邮件标已读后卡片会从列表消失，但详情页仍用 observeMessage。
    val messages: Flow<List<GmailMessageEntity>> = dao.observeUnread(LIST_LIMIT)
    val unreadCount: Flow<Int> = dao.observeUnreadCount()
    val totalCount: Flow<Int> = dao.observeTotalCount()

    val lastSyncAt: Long get() = credentials.lastSyncAt()

    fun observeMessage(id: String): Flow<GmailMessageEntity?> = dao.observeById(id)

    suspend fun syncUnread(): GmailSyncResult {
        val token = auth.freshAccessToken()
        val profile = api.profile(token)
        auth.updateAccountEmail(profile.emailAddress)
        auth.saveHistoryId(profile.historyId)

        val refs = api.listUnread(token, UNREAD_LIMIT)
        val known = if (refs.isEmpty()) {
            emptySet()
        } else {
            dao.existingIds(refs.map { it.id }).toSet()
        }
        val fetched = refs
            .filter { it.id !in known }
            .map { api.getMessage(token, it.id) }
        val inserted = if (fetched.isEmpty()) {
            0
        } else {
            val now = System.currentTimeMillis()
            dao.insertAll(fetched.map { it.toEntity(now) }).count { it != -1L }
        }

        // 查询窗口是 3 天；只在这个窗口内把「本地未读但这次没出现」的标成已读，
        // 避免把掉出窗口的旧未读误标。列表正好打满 20 条时也跳过：可能还有没列出来的未读。
        if (refs.size < UNREAD_LIMIT) {
            val keepIds = refs.map { it.id }
            val since = System.currentTimeMillis() - UNREAD_WINDOW_MILLIS
            if (keepIds.isEmpty()) {
                dao.markReadSince(since)
            } else {
                dao.markReadExcept(since, keepIds)
            }
        }
        credentials.saveLastSyncAt(System.currentTimeMillis())

        return GmailSyncResult(
            unreadFound = refs.size,
            fetched = fetched.size,
            inserted = inserted,
        )
    }

    suspend fun markRead(id: String) {
        dao.markRead(id)
        runCatching {
            val token = auth.freshAccessToken()
            api.markRead(token, id)
        }
    }

    suspend fun sendReply(original: GmailMessageEntity, body: String): GmailSendResult {
        require(body.isNotBlank()) { "回复正文不能为空" }
        val token = auth.freshAccessToken()
        val raw = GmailMimeBuilder.build(
            to = original.fromAddress,
            subject = GmailMimeBuilder.replySubject(original.subject),
            body = body,
            inReplyTo = original.rfcMessageId,
            references = original.references,
            from = auth.accountEmail?.takeIf { MailAddressParser.isEmail(it) },
        )
        val draft = api.createDraft(token, raw, original.threadId)
        val sent = api.sendDraft(token, draft.draftId)
        dao.markRead(original.id)
        return GmailSendResult(draft.draftId, sent.messageId, sent.threadId ?: original.threadId)
    }

    /** 先落 Gmail 草稿；返回后用户还能在 Gmail 里继续改，或由 [sendDraft] 立即发出。 */
    suspend fun createDraft(to: String, subject: String, body: String): GmailDraft {
        require(body.isNotBlank()) { "邮件正文不能为空" }
        val token = auth.freshAccessToken()
        val raw = GmailMimeBuilder.build(
            to = to,
            subject = subject,
            body = body,
            from = auth.accountEmail?.takeIf { MailAddressParser.isEmail(it) },
        )
        return api.createDraft(token, raw)
    }

    suspend fun sendDraft(draftId: String): GmailSendResult {
        val token = auth.freshAccessToken()
        val sent = api.sendDraft(token, draftId)
        return GmailSendResult(draftId, sent.messageId, sent.threadId)
    }

    suspend fun clearLocal() = dao.deleteAll()

    private fun ParsedEmail.toEntity(fetchedAt: Long) = GmailMessageEntity(
        id = id,
        threadId = threadId,
        rfcMessageId = rfcMessageId,
        references = references,
        fromAddress = from.address,
        fromName = from.name,
        toAddresses = toAddresses,
        subject = subject,
        snippet = snippet,
        bodyText = bodyText,
        receivedAt = receivedAt,
        unread = unread,
        labelIds = labelIds.joinToString(","),
        fetchedAt = fetchedAt,
    )

    private companion object {
        const val LIST_LIMIT = 100
        const val UNREAD_LIMIT = 20
        const val UNREAD_WINDOW_MILLIS = 3L * 24 * 60 * 60 * 1000
    }
}
