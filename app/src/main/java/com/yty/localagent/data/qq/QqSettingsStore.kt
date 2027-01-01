package com.yty.localagent.data.qq

import android.content.Context
import androidx.core.content.edit
import com.yty.localagent.domain.qq.QqPrompt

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

    /** 用户自定义的 QQ 人设 Prompt；未设置时回到默认 LocalAgent。 */
    fun persona(): String = QqPrompt.normalizedPersona(prefs.getString(KEY_PERSONA, null))

    fun setPersona(value: String) {
        val normalized = QqPrompt.normalizedPersona(value)
        // 人设是用户显式点保存的，用同步提交确保进程被杀/覆盖安装前已经落盘。
        prefs.edit(commit = true) {
            // 存成默认值等价于没设置，后续默认人设升级时还能跟着变。
            if (normalized == QqPrompt.DEFAULT_PERSONA) remove(KEY_PERSONA)
            else putString(KEY_PERSONA, normalized)
        }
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
        private const val KEY_PERSONA = "persona_prompt"
    }
}
