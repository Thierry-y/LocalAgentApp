package com.yty.localagent.data.gmail

import com.yty.localagent.data.db.GmailMessageDao
import com.yty.localagent.data.db.MessageDao
import com.yty.localagent.data.db.RecipientDao
import com.yty.localagent.data.db.RecipientEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

data class RecipientCandidate(
    val address: String,
    val displayName: String?,
    val source: String,
    val score: Int,
) {
    val label: String get() = displayName?.takeIf { it.isNotBlank() } ?: address
}

/**
 * 把「张伟」解析成邮箱，不读系统通讯录（不用 READ_CONTACTS）。候选只来自：
 * 1) 以前手输/发过的地址（recipients 表）；2) 本地 Gmail 往来；3) 本地短信往来号码。
 *
 * 因此第一次给陌生人发信必然解析不出来——这是刻意的取舍：宁可让用户手输一次，
 * 也不要把邮件发给猜错的人。多候选时只排序、不自动选中，由 UI 让用户点。
 */
class RecipientRepository(
    private val recipientDao: RecipientDao,
    private val gmailDao: GmailMessageDao,
    private val messageDao: MessageDao,
) {

    fun observeRecent(limit: Int = 20): Flow<List<RecipientEntity>> =
        recipientDao.observeRecent(limit)

    suspend fun resolve(query: String): List<RecipientCandidate> = withContext(Dispatchers.IO) {
        val raw = query.trim()
        if (raw.isEmpty()) return@withContext emptyList()
        val normalized = normalize(raw)
        val digits = raw.filter { it.isDigit() }
        val scored = LinkedHashMap<String, RecipientCandidate>()

        fun offer(candidate: RecipientCandidate) {
            val existing = scored[candidate.address]
            if (existing == null || candidate.score > existing.score) {
                scored[candidate.address] = candidate
            }
        }

        if (MailAddressParser.isEmail(raw)) {
            offer(
                RecipientCandidate(
                    address = raw.lowercase(),
                    displayName = null,
                    source = SOURCE_MANUAL,
                    score = 120,
                ),
            )
        }

        recipientDao.recent(CACHED_LIMIT).forEach { cached ->
            val score = scoreFor(normalized, digits, cached.displayName, cached.address)
            if (score > 0) {
                offer(
                    RecipientCandidate(
                        address = cached.address,
                        displayName = cached.displayName,
                        source = cached.source,
                        score = score + 5,
                    ),
                )
            }
        }

        val since = System.currentTimeMillis() - RECENT_WINDOW_MILLIS
        gmailDao.recentSenders(since, RECENT_LIMIT).forEach { sender ->
            if (!MailAddressParser.isEmail(sender.address)) return@forEach
            val score = scoreFor(normalized, digits, sender.displayName, sender.address)
            if (score > 0) {
                offer(
                    RecipientCandidate(
                        address = sender.address,
                        displayName = sender.displayName,
                        source = SOURCE_GMAIL,
                        score = score - 5,
                    ),
                )
            }
        }

        messageDao.recentSenders(since, RECENT_LIMIT).forEach { number ->
            val numberDigits = number.filter { it.isDigit() }
            if (numberDigits.length < 5) return@forEach
            val matches = (digits.length >= 5 && numberDigits.contains(digits)) ||
                (normalized.length >= 2 && numberDigits.contains(normalized))
            if (matches) {
                offer(
                    RecipientCandidate(
                        address = number,
                        displayName = null,
                        source = SOURCE_SMS,
                        score = 40,
                    ),
                )
            }
        }

        scored.values
            .sortedWith(compareByDescending<RecipientCandidate> { it.score }.thenBy { it.address })
            .take(MAX_CANDIDATES)
    }

    /** 发送/存草稿后记住这个地址，下次「给…写邮件」就能命中。 */
    suspend fun remember(address: String, displayName: String?, source: String) =
        withContext(Dispatchers.IO) {
            val normalized = address.trim().lowercase()
            if (!MailAddressParser.isEmail(normalized)) return@withContext
            val existing = recipientDao.find(normalized)
            recipientDao.upsert(
                RecipientEntity(
                    address = normalized,
                    displayName = displayName?.takeIf { it.isNotBlank() } ?: existing?.displayName,
                    lastUsedAt = System.currentTimeMillis(),
                    source = strongerSource(existing?.source, source),
                    useCount = (existing?.useCount ?: 0) + 1,
                ),
            )
        }

    suspend fun clear() = withContext(Dispatchers.IO) { recipientDao.deleteAll() }

    private fun scoreFor(
        normalizedQuery: String,
        digits: String,
        displayName: String?,
        address: String,
    ): Int {
        val name = displayName?.trim().orEmpty()
        val normalizedName = normalize(name)
        val normalizedAddress = address.lowercase()
        return when {
            normalizedName.isNotEmpty() && normalizedName == normalizedQuery -> 100
            normalizedName.isNotEmpty() && normalizedName.contains(normalizedQuery) -> 85
            normalizedAddress == normalizedQuery -> 95
            normalizedAddress.contains(normalizedQuery) && normalizedQuery.length >= 2 -> 65
            digits.length >= 5 && address.filter { it.isDigit() }.contains(digits) -> 55
            else -> 0
        }
    }

    private fun normalize(value: String): String =
        value.lowercase().replace(Regex("\\s+"), "")

    private fun strongerSource(existing: String?, incoming: String): String {
        val order = listOf(SOURCE_MANUAL, SOURCE_GMAIL, SOURCE_SMS)
        val existingRank = order.indexOf(existing)
        val incomingRank = order.indexOf(incoming)
        return if (existingRank <= incomingRank && existing != null) existing else incoming
    }

    private companion object {
        const val SOURCE_MANUAL = "manual"
        const val SOURCE_GMAIL = "gmail"
        const val SOURCE_SMS = "sms"
        const val CACHED_LIMIT = 200
        const val RECENT_LIMIT = 200
        const val MAX_CANDIDATES = 5
        const val RECENT_WINDOW_MILLIS = 90L * 24 * 60 * 60 * 1000
    }
}
