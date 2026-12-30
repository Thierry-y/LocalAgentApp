package com.yty.localagent.data.qq

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * access_token 只放内存（约 2 小时有效），过期前 60 秒刷新；不落盘、不打印。
 * 401/网关 4004 时可以 [invalidate] 后强制刷新。
 */
class QqAccessTokenProvider(
    private val api: QqApi,
    private val settings: QqSettingsStore,
    private val credentials: QqCredentialStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()

    @Volatile
    private var cached: Cached? = null

    suspend fun accessToken(forceRefresh: Boolean = false): String = mutex.withLock {
        val now = clock()
        val current = cached
        if (!forceRefresh && current != null && current.refreshAt > now) {
            return@withLock current.value
        }
        val appId = settings.appId()
        val secret = credentials.secret()
        if (appId.isBlank() || secret.isNullOrBlank()) throw QqNotConfiguredException()
        val token = api.fetchAppAccessToken(appId, secret)
        val lifetime = token.expiresInSeconds.coerceAtLeast(60L) * 1000L
        cached = Cached(
            value = token.token,
            refreshAt = now + lifetime - REFRESH_MARGIN_MS,
        )
        token.token
    }

    fun invalidate() {
        cached = null
    }

    private data class Cached(val value: String, val refreshAt: Long)

    private companion object {
        const val REFRESH_MARGIN_MS = 60_000L
    }
}
