package com.yty.localagent.data.gmail

import android.content.Context
import net.openid.appauth.AuthState

/**
 * OAuth 状态的落盘位置。AuthState JSON 里有 access/refresh token，必须密文存储；
 * 账号邮箱和历史游标也一起放进来，卸载 App 或换机时自然清空。
 */
class GmailCredentialStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun loadAuthState(): AuthState? {
        val json = KeystoreCipher.decrypt(prefs.getString(KEY_AUTH_STATE, null)) ?: return null
        return runCatching { AuthState.jsonDeserialize(json) }.getOrNull()
    }

    fun saveAuthState(state: AuthState) {
        prefs.edit().putString(KEY_AUTH_STATE, KeystoreCipher.encrypt(state.jsonSerializeString())).apply()
    }

    fun accountEmail(): String? =
        KeystoreCipher.decrypt(prefs.getString(KEY_ACCOUNT_EMAIL, null))?.takeIf { it.isNotBlank() }

    fun saveAccountEmail(email: String) {
        prefs.edit().putString(KEY_ACCOUNT_EMAIL, KeystoreCipher.encrypt(email)).apply()
    }

    fun historyId(): Long? =
        KeystoreCipher.decrypt(prefs.getString(KEY_HISTORY_ID, null))?.toLongOrNull()

    fun saveHistoryId(historyId: Long) {
        if (historyId <= 0) return
        prefs.edit().putString(KEY_HISTORY_ID, KeystoreCipher.encrypt(historyId.toString())).apply()
    }

    fun lastSyncAt(): Long = prefs.getLong(KEY_LAST_SYNC_AT, 0L)

    fun saveLastSyncAt(timestamp: Long) {
        prefs.edit().putLong(KEY_LAST_SYNC_AT, timestamp).apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private companion object {
        const val PREFS = "gmail_credentials"
        const val KEY_AUTH_STATE = "auth_state"
        const val KEY_ACCOUNT_EMAIL = "account_email"
        const val KEY_HISTORY_ID = "history_id"
        const val KEY_LAST_SYNC_AT = "last_sync_at"
    }
}
