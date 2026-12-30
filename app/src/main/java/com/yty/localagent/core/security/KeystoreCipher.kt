package com.yty.localagent.core.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 用 Android Keystore 里的 AES-256-GCM 密钥加密本地凭据再落 SharedPreferences。
 *
 * 不用 EncryptedSharedPreferences：那个库已停止维护；这里只需要保护少量字符串，
 * 直接把「密钥不出 Keystore、密文 + IV 落盘」做出来即可。Gmail/QQ 各用各的 alias，
 * 互不影响；Gmail 的默认 alias 保持不变，避免升级后旧 token 解不开。
 */
internal object KeystoreCipher {

    private const val KEYSTORE = "AndroidKeyStore"
    private const val DEFAULT_ALIAS = "localagent.gmail.oauth"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128

    fun encrypt(plain: String, alias: String = DEFAULT_ALIAS): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey(alias))
        val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return "v1:" +
            Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(ciphertext, Base64.NO_WRAP)
    }

    fun decrypt(encoded: String?, alias: String = DEFAULT_ALIAS): String? {
        if (encoded.isNullOrBlank()) return null
        val parts = encoded.split(':')
        if (parts.size != 3 || parts[0] != "v1") return null
        return runCatching {
            val iv = Base64.decode(parts[1], Base64.NO_WRAP)
            val ciphertext = Base64.decode(parts[2], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(alias), GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun secretKey(alias: String): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }
}
