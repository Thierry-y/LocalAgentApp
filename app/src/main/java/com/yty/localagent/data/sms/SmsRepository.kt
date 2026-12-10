package com.yty.localagent.data.sms

import android.provider.Telephony
import com.yty.localagent.data.db.MessageDao
import com.yty.localagent.data.db.MessageEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class SmsImportResult(
    val candidates: Int,
    val inserted: Int,
)

class SmsRepository(
    private val dao: MessageDao,
    private val reader: SmsReader,
) {

    /** 列表只取最近一批，避免 2000 条全部进 Compose；总条数另走 observeCount。 */
    val recentMessages: Flow<List<MessageEntity>> = dao.observeRecent(LIST_LIMIT)
    fun observeThread(threadId: String): Flow<List<MessageEntity>> = dao.observeThread(threadId)

    val totalCount: Flow<Int> = dao.observeCount()
    val inboxCount: Flow<Int> = dao.observeCountByType(Telephony.Sms.MESSAGE_TYPE_INBOX)
    val sentCount: Flow<Int> = dao.observeCountByType(Telephony.Sms.MESSAGE_TYPE_SENT)

    // 静默同步、手动导入、清空可能并发；串行化写入，避免清空后又被旧任务写回来。
    private val writeMutex = Mutex()

    suspend fun importRecent(
        days: Int,
        limit: Int,
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
    ): SmsImportResult {
        val since = System.currentTimeMillis() - days * DAY_MILLIS
        val raw = reader.readRecent(since, limit)
        return insert(raw, onProgress)
    }

    /** SMS_RECEIVED 直接入库；raw_hash 保证和后续 provider 同步不会重复。 */
    suspend fun importIncoming(messages: List<RawSms>): SmsImportResult =
        insert(messages, onProgress = { _, _ -> })

    /**
     * 打开回复页时补拉该联系人的完整 thread。初始导入只覆盖最近 90 天/2000 条，
     * 老会话要靠这里补齐；重复消息仍由 raw_hash 去重。
     */
    suspend fun importThread(threadId: String): SmsImportResult = withContext(Dispatchers.IO) {
        if (threadId.isBlank()) return@withContext SmsImportResult(0, 0)
        val raw = reader.readThread(threadId, THREAD_LIMIT)
        insert(raw, onProgress = { _, _ -> })
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        writeMutex.withLock { dao.deleteAll() }
    }

    private suspend fun insert(
        raw: List<RawSms>,
        onProgress: (processed: Int, total: Int) -> Unit,
    ): SmsImportResult = withContext(Dispatchers.IO) {
        if (raw.isEmpty()) {
            onProgress(0, 0)
            return@withContext SmsImportResult(candidates = 0, inserted = 0)
        }

        val entities = raw.map { it.toEntity() }
        writeMutex.withLock {
            var inserted = 0
            var processed = 0
            onProgress(0, entities.size)
            entities.chunked(INSERT_CHUNK).forEach { chunk ->
                // insertAll 用 IGNORE，重复消息返回 -1，不计入 inserted。
                inserted += dao.insertAll(chunk).count { rowId -> rowId != -1L }
                processed += chunk.size
                onProgress(processed, entities.size)
            }
            SmsImportResult(candidates = entities.size, inserted = inserted)
        }
    }

    private companion object {
        const val LIST_LIMIT = 2000
        const val THREAD_LIMIT = 1_000
        const val INSERT_CHUNK = 200
        const val DAY_MILLIS = 24L * 60L * 60L * 1000L
    }
}
