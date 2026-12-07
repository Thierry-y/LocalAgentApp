package com.yty.localagent.data.sms

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.Telephony
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SmsAccessException(message: String, cause: Throwable? = null) : Exception(message, cause)

sealed interface SmsReadProbe {
    data class Ok(val count: Int) : SmsReadProbe
    data class Failed(val reason: String) : SmsReadProbe
}

/**
 * 只读系统短信 provider。M1 不写 provider、不接管默认短信应用，也不做后台监听。
 *
 * 列表要包含「已发送」：content://sms 通常已含收件/已发送，再单独查
 * content://sms/sent 兜底某些 OEM provider，按 provider _id / raw_hash 去重。
 */
class SmsReader(context: Context) {

    private val resolver = context.applicationContext.contentResolver

    suspend fun readRecent(sinceMillis: Long, limit: Int): List<RawSms> = withContext(Dispatchers.IO) {
        val base = queryMessages(Telephony.Sms.CONTENT_URI, sinceMillis, limit)
        // 已发送必须稳定可见：即使 base 里混有已发送，也单独查一次 /sent 兜底 OEM provider。
        val sent = runCatching {
            queryMessages(Telephony.Sms.Sent.CONTENT_URI, sinceMillis, limit)
        }.getOrDefault(emptyList())

        (base + sent)
            // 用 raw_hash 合并而不是 provider _id：不同 URI 的 _id 可能属于不同表。
            .distinctBy { raw -> raw.rawHash }
            .sortedByDescending { it.date }
            .take(limit)
    }

    /**
     * 向导里的「实测读取」：checkSelfPermission 为 true 但 provider 仍读不到，
     * 通常是 ROM 的二级开关没开。这里只数最近 90 天的条数，不读正文。
     */
    suspend fun probeRead(): SmsReadProbe = withContext(Dispatchers.IO) {
        try {
            val since = System.currentTimeMillis() - 90L * DAY_MILLIS
            resolver.query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(Telephony.Sms._ID),
                "${Telephony.Sms.DATE} >= ?",
                arrayOf(since.toString()),
                null,
            )?.use { cursor: Cursor ->
                SmsReadProbe.Ok(cursor.count)
            } ?: SmsReadProbe.Failed("provider returned null")
        } catch (e: SecurityException) {
            SmsReadProbe.Failed("SecurityException: ${e.message.orEmpty()}")
        } catch (e: Exception) {
            SmsReadProbe.Failed(e.javaClass.simpleName + ": " + e.message.orEmpty())
        }
    }

    private fun queryMessages(uri: Uri, sinceMillis: Long, limit: Int): List<RawSms> {
        val projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.THREAD_ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.TYPE,
            Telephony.Sms.READ,
        )
        val selection =
            "${Telephony.Sms.DATE} >= ? AND ${Telephony.Sms.BODY} IS NOT NULL " +
                "AND ${Telephony.Sms.TYPE} != ${Telephony.Sms.MESSAGE_TYPE_DRAFT}"
        val cursor = try {
            resolver.query(
                uri,
                projection,
                selection,
                arrayOf(sinceMillis.toString()),
                "${Telephony.Sms.DATE} DESC",
            )
        } catch (e: SecurityException) {
            throw SmsAccessException("READ_SMS permission denied", e)
        } catch (e: Exception) {
            throw SmsAccessException("SMS provider query failed", e)
        } ?: throw SmsAccessException("SMS provider returned null")

        cursor.use {
            val idIndex = it.getColumnIndex(Telephony.Sms._ID)
            val threadIndex = it.getColumnIndex(Telephony.Sms.THREAD_ID)
            val addressIndex = it.getColumnIndex(Telephony.Sms.ADDRESS)
            val bodyIndex = it.getColumnIndex(Telephony.Sms.BODY)
            val dateIndex = it.getColumnIndex(Telephony.Sms.DATE)
            val typeIndex = it.getColumnIndex(Telephony.Sms.TYPE)
            val readIndex = it.getColumnIndex(Telephony.Sms.READ)

            val result = ArrayList<RawSms>(minOf(limit, 256))
            while (result.size < limit && it.moveToNext()) {
                val body = if (bodyIndex >= 0) it.getString(bodyIndex) else null
                if (body.isNullOrBlank()) continue
                result += RawSms(
                    externalId = if (idIndex >= 0 && !it.isNull(idIndex)) it.getLong(idIndex) else null,
                    threadId = if (threadIndex >= 0 && !it.isNull(threadIndex)) {
                        it.getLong(threadIndex).toString()
                    } else {
                        null
                    },
                    address = if (addressIndex >= 0) it.getString(addressIndex).orEmpty() else "",
                    body = body,
                    date = if (dateIndex >= 0) it.getLong(dateIndex) else 0L,
                    type = if (typeIndex >= 0) it.getInt(typeIndex) else Telephony.Sms.MESSAGE_TYPE_INBOX,
                    read = if (readIndex >= 0) it.getInt(readIndex) != 0 else true,
                )
            }
            return result
        }
    }

    private companion object {
        const val DAY_MILLIS = 24L * 60L * 60L * 1000L
    }
}
