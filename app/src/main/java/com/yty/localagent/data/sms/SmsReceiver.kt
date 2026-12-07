package com.yty.localagent.data.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log
import com.yty.localagent.LocalAgentApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 实时短信入口。系统在写入 provider 后发 SMS_RECEIVED，这里直接入库，
 * 不依赖下次打开 App；ContentObserver 只作为系统短信 App 变更的补充。
 *
 * 多段短信必须把各段 messageBody 拼起来，不能只取第一段。
 */
class SmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (parts.isNullOrEmpty()) return

        val body = parts.mapNotNull { it.messageBody }.joinToString(separator = "")
        if (body.isBlank()) return

        val address = parts.firstOrNull { !it.originatingAddress.isNullOrBlank() }
            ?.originatingAddress.orEmpty()
        val date = parts.firstOrNull()?.timestampMillis?.takeIf { it > 0 }
            ?: System.currentTimeMillis()

        val raw = RawSms(
            externalId = null,
            threadId = null,
            address = address,
            body = body,
            date = date,
            type = Telephony.Sms.MESSAGE_TYPE_INBOX,
            read = false,
        )

        val pendingResult = goAsync()
        val app = context.applicationContext as? LocalAgentApplication
        if (app == null) {
            pendingResult.finish()
            return
        }

        app.container.appScope.launch(Dispatchers.IO) {
            try {
                app.container.smsRepository.importIncoming(listOf(raw))
            } catch (e: Exception) {
                // 不打印正文；只记录失败类型，方便排查权限/数据库问题。
                Log.w(TAG, "SMS_RECEIVED insert failed: ${e.javaClass.simpleName}")
            } finally {
                pendingResult.finish()
            }
        }
    }

    private companion object {
        const val TAG = "SmsReceiver"
    }
}
