package com.yty.localagent.data.sms

import com.yty.localagent.data.db.MessageEntity
import java.security.MessageDigest
import java.util.Locale

/** 从 provider 或 SMS_RECEIVED 拿到的一条原始短信。 */
data class RawSms(
    val externalId: Long?,
    val threadId: String?,
    val address: String,
    val body: String,
    val date: Long,
    val type: Int,
    val read: Boolean,
) {
    val rawHash: String get() = SmsHasher.hash(address, body, date)

    fun toEntity(): MessageEntity {
        val hash = rawHash
        return MessageEntity(
            id = "sms:$hash",
            source = "sms",
            threadId = threadId ?: address,
            sender = address,
            body = body,
            receivedAt = date,
            rawHash = hash,
            type = type,
            read = read,
            externalId = externalId,
        )
    }
}

/**
 * 去重键必须只依赖消息本身：address + body + date。
 * SMS_RECEIVED 和 ContentObserver 各自拿到同一条消息时，算出的 hash 必须一致。
 */
object SmsHasher {
    fun hash(address: String, body: String, date: Long): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$address\u0000$body\u0000$date".toByteArray(Charsets.UTF_8))
        return digest.joinToString(separator = "") { byte ->
            String.format(Locale.US, "%02x", byte.toInt() and 0xFF)
        }
    }
}
