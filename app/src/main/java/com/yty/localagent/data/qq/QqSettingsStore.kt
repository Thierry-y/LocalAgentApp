package com.yty.localagent.data.qq

import android.content.Context
import androidx.core.content.edit

/**
 * QQ 机器人的非密设置。AppSecret 不在这里，见 [QqCredentialStore]。
 */
class QqSettingsStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun appId(): String =
        prefs.getString(KEY_APP_ID, null)?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_APP_ID

    fun saveAppId(value: String) {
        prefs.edit { putString(KEY_APP_ID, value.trim()) }
    }

    fun enabled(): Boolean = prefs.getBoolean(KEY_ENABLED, false)

    fun setEnabled(value: Boolean) {
        prefs.edit { putBoolean(KEY_ENABLED, value) }
    }

    fun replyLimitPerMinute(): Int =
        prefs.getInt(KEY_REPLY_LIMIT, DEFAULT_REPLY_LIMIT).coerceIn(MIN_REPLY_LIMIT, MAX_REPLY_LIMIT)

    fun setReplyLimitPerMinute(value: Int) {
        prefs.edit { putInt(KEY_REPLY_LIMIT, value.coerceIn(MIN_REPLY_LIMIT, MAX_REPLY_LIMIT)) }
    }

    companion object {
        const val DEFAULT_APP_ID = "1906859639"
        const val DEFAULT_REPLY_LIMIT = 6
        const val MIN_REPLY_LIMIT = 1
        const val MAX_REPLY_LIMIT = 60
        private const val PREFS = "qq_bot"
        private const val KEY_APP_ID = "app_id"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_REPLY_LIMIT = "reply_limit_per_minute"
    }
}
