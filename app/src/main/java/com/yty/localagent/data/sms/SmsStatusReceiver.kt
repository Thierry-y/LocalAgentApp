package com.yty.localagent.data.sms

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import com.yty.localagent.LocalAgentApplication
import com.yty.localagent.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * SmsManager 的 sent PendingIntent 落到这里。多段短信每段一条回执，
 * 全部成功才把 send_log 标成 sent；任一段失败则 failed。
 */
class SmsStatusReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_SMS_SENT) return
        val logId = intent.getLongExtra(EXTRA_LOG_ID, -1L)
        if (logId <= 0L) return

        val app = context.applicationContext as? LocalAgentApplication ?: return
        val success = resultCode == Activity.RESULT_OK
        val error = if (success) null else smsError(context, resultCode)
        val pendingResult = goAsync()
        app.container.appScope.launch(Dispatchers.IO) {
            try {
                app.container.sendLogRepository.markPart(logId, success, error)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun smsError(context: Context, resultCode: Int): String = when (resultCode) {
        SmsManager.RESULT_ERROR_NO_SERVICE -> context.getString(R.string.sms_error_no_service)
        SmsManager.RESULT_ERROR_RADIO_OFF -> context.getString(R.string.sms_error_radio_off)
        SmsManager.RESULT_ERROR_NULL_PDU -> context.getString(R.string.sms_error_null_pdu)
        SmsManager.RESULT_ERROR_GENERIC_FAILURE -> context.getString(R.string.sms_error_generic)
        else -> context.getString(R.string.sms_error_code, resultCode)
    }

    companion object {
        const val ACTION_SMS_SENT = "com.yty.localagent.action.SMS_SENT"
        const val EXTRA_LOG_ID = "log_id"
        const val EXTRA_PART_INDEX = "part_index"
    }
}
