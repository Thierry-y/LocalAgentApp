package com.yty.localagent.data.gmail

import com.yty.localagent.data.db.GmailMessageDao
import com.yty.localagent.data.db.GmailMessageEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow

data class GmailSyncResult(
    val needsReplyFound: Int,
    val fetched: Int,
    val inserted: Int,
)

data class GmailSendResult(
    val draftId: String,
    val messageId: String?,
    val threadId: String?,
)

/**
 * 收件箱同步与发信。列表是「待回复」而不是「未读」：同步最近 7 天收件箱线程，
 * 比对线程里的 SENT 邮件来计算 needs_reply，已读未回的也会保留。
 * 仍不做 historyId 增量；historyId 已落盘，留给后续再切。
 */
class GmailRepository(
    private val auth: GmailAuthManager,
    private val api: GmailApi,
    private val dao: GmailMessageDao,
    private val credentials: GmailCredentialStore,
) : GmailAgentMailSource {

    // 「待回复」页：已读/未读都在，只要线程里还没有更晚的已发送邮件。
    // 打开邮件只标已读，不再把它从列表里拿掉；发送回复后才清掉 needs_reply。
    val messages: Flow<List<GmailMessageEntity>> = dao.observePending(LIST_LIMIT)
    val needsReplyCount: Flow<Int> = dao.observePendingCount()
    val totalCount: Flow<Int> = dao.observeTotalCount()

    val lastSyncAt: Long get() = credentials.lastSyncAt()

    fun observeMessage(id: String): Flow<GmailMessageEntity?> = dao.observeById(id)

    /**
     * 拉最近 7 天的收件箱线程（含已读）；线程里更晚的 SENT 邮件会让来信不再待回复。
     * 最多 20 个线程，与原来的未读同步量级相当。
     */
    suspend fun syncInbox(): GmailSyncResult {
        val token = auth.freshAccessToken()
        val profile = api.profile(token)
        auth.updateAccountEmail(profile.emailAddress)
        auth.saveHistoryId(profile.historyId)

        val refs = api.searchMessages(token, INBOX_QUERY, INBOX_LIMIT)
        val threadIds = refs.map { it.threadId }.filter { it.isNotBlank() }.distinct()
        var fetched = 0
        var inserted = 0
        threadIds.forEach { threadId ->
            val parsed = api.getThread(token, threadId)
            if (parsed.isEmpty()) return@forEach
            val cached = cacheThread(parsed, asHistory = false)
            inserted += cached.inserted
            fetched += parsed.size
        }
        val pending = dao.countPending()
        credentials.saveLastSyncAt(System.currentTimeMillis())
        return GmailSyncResult(
            needsReplyFound = pending,
            fetched = fetched,
            inserted = inserted,
        )
    }

    /**
     * Agent 工具用的全邮箱搜索。成功结果永久缓存在 gmail_messages（unread=false），
     * 断网/接口错误时退回本地缓存，并告知上层结果可能不完整。
     */
    override suspend fun searchMail(query: MailSearchQuery): GmailHistoryResult {
        val request = MailSearchQueryBuilder.build(query)
        val token = auth.freshAccessToken()
        return try {
            val refs = api.searchMessages(token, request.gmailQuery, request.limit)
            val fetched = refs.mapNotNull { ref ->
                try {
                    api.getMessage(token, ref.id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: GmailAuthException) {
                    throw e
                } catch (e: GmailApiException) {
                    if (e.needsReauth) throw e
                    null
                } catch (e: Exception) {
                    null
                }
            }
            if (fetched.isEmpty() && refs.isNotEmpty()) {
                localSearch(query) ?: return GmailHistoryResult(
                    messages = emptyList(),
                    source = "gmail",
                    note = "Gmail 搜索没有返回可读邮件",
                )
            }
            val now = System.currentTimeMillis()
            val entities = fetched.map { it.toEntity(now, asHistory = true) }
            if (entities.isNotEmpty()) dao.insertAll(entities)
            GmailHistoryResult(entities, source = "gmail")
        } catch (e: CancellationException) {
            throw e
        } catch (e: GmailAuthException) {
            throw e
        } catch (e: GmailApiException) {
            if (e.needsReauth) throw e
            localSearch(query) ?: throw e
        } catch (e: Exception) {
            localSearch(query) ?: throw e
        }
    }

    override suspend fun getThread(threadId: String, limit: Int): GmailHistoryResult {
        if (threadId.isBlank()) return GmailHistoryResult(emptyList(), source = "gmail")
        val token = auth.freshAccessToken()
        return try {
            val parsed = api.getThread(token, threadId)
            val cached = cacheThread(parsed, asHistory = true)
            if (cached.entities.isNotEmpty()) {
                GmailHistoryResult(
                    cached.entities.sortedBy { it.receivedAt }.takeLast(limit),
                    source = "gmail",
                )
            } else {
                localThread(threadId, limit) ?: GmailHistoryResult(emptyList(), source = "gmail")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: GmailAuthException) {
            throw e
        } catch (e: GmailApiException) {
            if (e.needsReauth) throw e
            localThread(threadId, limit) ?: throw e
        } catch (e: Exception) {
            localThread(threadId, limit) ?: throw e
        }
    }

    override suspend fun getMail(id: String): GmailMessageEntity? {
        dao.findById(id)?.let { return it }
        val token = auth.freshAccessToken()
        val parsed = try {
            api.getMessage(token, id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: GmailAuthException) {
            throw e
        } catch (e: GmailApiException) {
            if (e.needsReauth) throw e
            return null
        } catch (e: Exception) {
            return null
        }
        val entity = parsed.toEntity(System.currentTimeMillis(), asHistory = true)
        dao.insertAll(listOf(entity))
        return entity
    }

    /**
     * 缓存一个线程并更新 needs_reply/unread。已读未回的收件箱邮件会因此回到待回复列表；
     * Agent 拉线程时也能纠正「已经在 Gmail 里回复过」的状态。
     */
    private suspend fun cacheThread(
        parsed: List<ParsedEmail>,
        asHistory: Boolean,
    ): CachedThread {
        val now = System.currentTimeMillis()
        val needs = GmailReplyState.compute(parsed)
        val entities = parsed.map { message ->
            message.toEntity(
                fetchedAt = now,
                asHistory = asHistory,
                needsReply = needs[message.id] ?: false,
            )
        }
        var inserted = 0
        if (entities.isNotEmpty()) {
            inserted = dao.insertAll(entities).count { it != -1L }
            parsed.forEach { message ->
                dao.setUnread(message.id, message.unread)
                dao.setNeedsReply(message.id, needs[message.id] ?: false)
            }
        }
        return CachedThread(entities, inserted)
    }

    private data class CachedThread(
        val entities: List<GmailMessageEntity>,
        val inserted: Int,
    )

    private suspend fun localSearch(query: MailSearchQuery): GmailHistoryResult? {
        val keyword = query.query?.trim()?.takeIf { it.isNotEmpty() }
        val from = query.from?.trim()?.takeIf { it.isNotEmpty() }
        val subject = query.subject?.trim()?.takeIf { it.isNotEmpty() }
        val results = dao.searchLocal(
            query = keyword,
            from = from,
            subject = subject,
            limit = query.limit.coerceIn(1, 5),
        )
        return if (results.isEmpty()) {
            null
        } else {
            GmailHistoryResult(
                messages = results,
                source = "local_cache",
                note = "无法访问 Gmail，结果仅来自本地缓存，可能不完整",
            )
        }
    }

    private suspend fun localThread(threadId: String, limit: Int): GmailHistoryResult? {
        val rows = dao.byThread(threadId, limit.coerceIn(1, 10)).reversed()
        return if (rows.isEmpty()) {
            null
        } else {
            GmailHistoryResult(
                messages = rows,
                source = "local_cache",
                note = "无法访问 Gmail，结果仅来自本地缓存，可能不完整",
            )
        }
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
        val until = System.currentTimeMillis()
        dao.markRead(original.id)
        if (original.threadId.isNotBlank()) {
            dao.markThreadReplied(original.threadId, until)
        } else {
            dao.setNeedsReply(original.id, false)
        }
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

    private fun ParsedEmail.toEntity(
        fetchedAt: Long,
        asHistory: Boolean = false,
        needsReply: Boolean = false,
    ) = GmailMessageEntity(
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
        unread = if (asHistory) false else unread,
        labelIds = labelIds.joinToString(","),
        fetchedAt = fetchedAt,
        needsReply = needsReply,
    )

    private companion object {
        const val LIST_LIMIT = 100
        const val INBOX_LIMIT = 20
        const val INBOX_QUERY = "in:inbox newer_than:7d"
    }
}
