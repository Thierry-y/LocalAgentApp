package com.yty.localagent.data.sms

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telephony.SmsManager
import com.yty.localagent.data.db.SendLogRepository
import java.util.ArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface SendResult {
    data class Submitted(val logId: Long) : SendResult
    data class Failed(val error: String) : SendResult
    data object PermissionDenied : SendResult
}

/**
 * 只负责把文本交给系统 SmsManager，并把每段短信的 PendingIntent 接到 SendLog。
 * 回执更新在 SmsStatusReceiver 里完成；是否算「已回复」由 send_log 的 sent 状态决定。
 */
class SmsSender(
    context: Context,
    private val sendLogRepository: SendLogRepository,
) {
    private val appContext = context.applicationContext
    private val smsManager: SmsManager? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            appContext.getSystemService(SmsManager::class.java) ?: legacySmsManager()
        } else {
            legacySmsManager()
        }

    @Suppress("DEPRECATION")
    private fun legacySmsManager(): SmsManager? = SmsManager.getDefault()

    suspend fun send(
        threadId: String,
        address: String,
        body: String,
        draftHash: String,
    ): SendResult = withContext(Dispatchers.IO) {
        if (!SmsPermissions.state(appContext).canSend) {
            return@withContext SendResult.PermissionDenied
        }
        if (body.isBlank()) {
            return@withContext SendResult.Failed("Empty message")
        }
        val sms = smsManager ?: return@withContext SendResult.Failed("SMS service unavailable")

        val parts = try {
            sms.divideMessage(body)
        } catch (e: Exception) {
            return@withContext SendResult.Failed(e.message ?: "Failed to split SMS")
        }
        if (parts.isEmpty()) {
            return@withContext SendResult.Failed("Empty message")
        }

        val logId = sendLogRepository.insert(
            threadId = threadId,
            address = address,
            body = body,
            sentAt = System.currentTimeMillis(),
            draftHash = draftHash,
            partsTotal = parts.size,
        )
        val sentIntents = ArrayList<PendingIntent>(parts.size)
        parts.indices.forEach { index ->
            val intent = Intent(appContext, SmsStatusReceiver::class.java).apply {
                action = SmsStatusReceiver.ACTION_SMS_SENT
                putExtra(SmsStatusReceiver.EXTRA_LOG_ID, logId)
                putExtra(SmsStatusReceiver.EXTRA_PART_INDEX, index)
            }
            sentIntents += PendingIntent.getBroadcast(
                appContext,
                (logId * 100 + index).toInt(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        try {
            if (parts.size == 1) {
                sms.sendTextMessage(address, null, body, sentIntents[0], null)
            } else {
                sms.sendMultipartTextMessage(address, null, parts, sentIntents, null)
            }
            SendResult.Submitted(logId)
        } catch (e: SecurityException) {
            sendLogRepository.markFailed(logId, "SEND_SMS permission denied")
            SendResult.Failed("SEND_SMS permission denied")
        } catch (e: Exception) {
            val error = e.message ?: e.javaClass.simpleName
            sendLogRepository.markFailed(logId, error)
            SendResult.Failed(error)
        }
    }
}
