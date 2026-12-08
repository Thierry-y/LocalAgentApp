package com.yty.localagent.data.db

import kotlinx.coroutines.flow.Flow

/** 会话摘要缓存的读写入口。 */
class ThreadSummaryRepository(private val dao: ThreadSummaryDao) {

    fun observeAll(): Flow<List<ThreadSummaryEntity>> = dao.observeAll()

    suspend fun forThreads(threadIds: List<String>): Map<String, ThreadSummaryEntity> {
        if (threadIds.isEmpty()) return emptyMap()
        return dao.forThreads(threadIds).associateBy { it.threadId }
    }

    suspend fun saveAll(summaries: List<ThreadSummaryEntity>) {
        if (summaries.isNotEmpty()) dao.upsertAll(summaries)
    }

    suspend fun delete(threadId: String) = dao.delete(threadId)

    suspend fun clearAll() = dao.deleteAll()
}
