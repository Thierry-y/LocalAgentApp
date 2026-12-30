package com.yty.localagent.data.qq

import android.content.Context
import androidx.core.content.edit
import com.yty.localagent.core.security.KeystoreCipher

/**
 * AppSecret 只由用户在 QQ 页手动输入并存在 Keystore 加密的 prefs 里；
 * 不进 BuildConfig、仓库、日志。UI 只通过 [hasSecret] 知道是否已保存。
 */
class QqCredentialStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun secret(): String? =
        KeystoreCipher.decrypt(prefs.getString(KEY_SECRET, null), ALIAS)
            ?.takeIf { it.isNotBlank() }

    fun hasSecret(): Boolean = secret() != null

    fun saveSecret(secret: String) {
        val trimmed = secret.trim()
        if (trimmed.isEmpty()) return
        prefs.edit { putString(KEY_SECRET, KeystoreCipher.encrypt(trimmed, ALIAS)) }
    }

    fun clearSecret() {
        prefs.edit { remove(KEY_SECRET) }
    }

    private companion object {
        const val PREFS = "qq_credentials"
        const val KEY_SECRET = "app_secret"
        const val ALIAS = "localagent.qq.bot.secret"
    }
}
