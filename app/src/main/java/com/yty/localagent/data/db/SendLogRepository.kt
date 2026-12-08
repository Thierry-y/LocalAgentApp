package com.yty.localagent.data.db

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class SendLogRepository(private val dao: SendLogDao) {

    private val mutex = Mutex()

    fun observeSent(): Flow<List<SendLogEntity>> = dao.observeSent()

    fun observeLatestForThread(threadId: String): Flow<SendLogEntity?> =
        dao.observeLatestForThread(threadId)

    suspend fun insert(
        threadId: String,
        address: String,
        body: String,
        sentAt: Long,
        draftHash: String,
        partsTotal: Int,
    ): Long = dao.insert(
        SendLogEntity(
            threadId = threadId,
            address = address,
            body = body,
            sentAt = sentAt,
            status = STATUS_SENDING,
            error = null,
            draftHash = draftHash,
            partsTotal = partsTotal,
        ),
    )

    /** 多段短信每段一个回执；用 Mutex 串行累加，避免并发回执把状态写乱。 */
    suspend fun markPart(id: Long, success: Boolean, error: String?) = mutex.withLock {
        val log = dao.get(id) ?: return@withLock
        val ok = log.partsOk + if (success) 1 else 0
        val failed = log.partsFailed + if (success) 0 else 1
        val status = when {
            failed > 0 -> STATUS_FAILED
            ok >= log.partsTotal -> STATUS_SENT
            else -> STATUS_SENDING
        }
        dao.updateProgress(
            id = id,
            ok = ok,
            failed = failed,
            status = status,
            error = if (failed > 0) (error ?: log.error) else log.error,
        )
    }

    suspend fun markFailed(id: Long, error: String) = dao.markFailed(id, error)

    suspend fun clearAll() = dao.deleteAll()

    companion object {
        const val STATUS_SENDING = "sending"
        const val STATUS_SENT = "sent"
        const val STATUS_FAILED = "failed"
    }
}
