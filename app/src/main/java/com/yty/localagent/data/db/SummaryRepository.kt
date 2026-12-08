package com.yty.localagent.data.db

import kotlinx.coroutines.flow.Flow

/** 摘要缓存的读写入口。message_id 来自 raw_hash，同一条短信重导入也不会重复推理。 */
class SummaryRepository(private val dao: SummaryDao) {

    fun observeAll(): Flow<List<SummaryEntity>> = dao.observeAll()

    suspend fun cachedIds(messageIds: List<String>): Set<String> {
        if (messageIds.isEmpty()) return emptySet()
        return dao.forMessages(messageIds).map { it.messageId }.toSet()
    }

    suspend fun saveAll(summaries: List<SummaryEntity>) {
        if (summaries.isNotEmpty()) dao.upsertAll(summaries)
    }

    suspend fun delete(messageId: String) = dao.delete(messageId)

    suspend fun clearAll() = dao.deleteAll()
}
