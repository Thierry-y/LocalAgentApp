package com.yty.localagent.data.gmail

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.openid.appauth.AuthorizationException
import net.openid.appauth.AuthorizationRequest
import net.openid.appauth.AuthorizationResponse
import net.openid.appauth.AuthorizationService
import net.openid.appauth.AuthorizationServiceConfiguration
import net.openid.appauth.ResponseTypeValues
import net.openid.appauth.AuthState

sealed interface GmailAuthState {
    /** 构建时没注入 client ID，登录不可用。 */
    data object NotConfigured : GmailAuthState
    data object Disconnected : GmailAuthState
    data class Connecting(val message: String = "正在等待浏览器授权…") : GmailAuthState
    data class Connected(val email: String) : GmailAuthState

    /** refresh token 过期/被撤销（测试模式 7 天），必须人工重新登录。 */
    data class NeedsReauth(val reason: String) : GmailAuthState
}

class GmailAuthException(message: String, val needsReauth: Boolean = false) : Exception(message)

/**
 * AppAuth 的授权状态 + token 刷新。所有网络/浏览器操作都从这里走，仓库层只拿 access token。
 *
 * 「测试」发布状态的 refresh token 7 天过期，刷新时会收到 invalid_grant；
 * 这时清掉本地状态并进入 [GmailAuthState.NeedsReauth]，UI 引导重新登录。
 */
class GmailAuthManager(context: Context) {

    private val appContext = context.applicationContext
    private val store = GmailCredentialStore(appContext)
    private val service = AuthorizationService(appContext)
    private val profileApi = GmailApi()
    private val refreshMutex = Mutex()

    private var authState: AuthState? = store.loadAuthState()

    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<GmailAuthState> = _state.asStateFlow()

    val accountEmail: String? get() = store.accountEmail()

    val isConfigured: Boolean get() = GmailOAuthConfig.isConfigured

    fun authorizationIntent(): Intent {
        check(GmailOAuthConfig.isConfigured) { "Gmail client ID 未配置" }
        val configuration = AuthorizationServiceConfiguration(
            Uri.parse(GmailOAuthConfig.AUTHORIZATION_ENDPOINT),
            Uri.parse(GmailOAuthConfig.TOKEN_ENDPOINT),
        )
        val request = AuthorizationRequest.Builder(
            configuration,
            GmailOAuthConfig.clientId,
            ResponseTypeValues.CODE,
            GmailOAuthConfig.redirectUri,
        )
            .setScope(GmailOAuthConfig.scopes)
            // offline + consent 才会稳定返回 refresh token；否则第二次登录可能没有。
            .setPromptValues("consent")
            .setAdditionalParameters(mapOf("access_type" to "offline"))
            .build()
        _state.value = GmailAuthState.Connecting()
        return service.getAuthorizationRequestIntent(request)
    }

    /** 浏览器回跳后调用；成功后才把 token 落盘。 */
    suspend fun completeAuthorization(intent: Intent) {
        val response = AuthorizationResponse.fromIntent(intent)
        val authException = AuthorizationException.fromIntent(intent)
        if (response == null) {
            val reason = authException?.errorDescription
                ?: authException?.error
                ?: "授权被取消或回调参数不完整"
            _state.value = if (authException?.code ==
                AuthorizationException.GeneralErrors.USER_CANCELED_AUTH_FLOW.code
            ) {
                GmailAuthState.Disconnected
            } else {
                GmailAuthState.NeedsReauth(reason)
            }
            throw GmailAuthException(reason)
        }

        val tokenResponse = performTokenRequestSuspend(response.createTokenExchangeRequest())
        val newState = AuthState(response, tokenResponse, null)
        val accessToken = tokenResponse.accessToken
            ?: throw GmailAuthException("Google 没有返回 access token")

        // 先把 token 落盘：profile 只是补充邮箱/游标，网络抖动不应该让整次授权白做。
        store.saveAuthState(newState)
        authState = newState
        val profile = runCatching { profileApi.profile(accessToken) }.getOrNull()
        val email = profile?.emailAddress?.takeIf { it.isNotBlank() }
        if (email != null) store.saveAccountEmail(email)
        profile?.historyId?.takeIf { it > 0 }?.let { store.saveHistoryId(it) }
        _state.value = GmailAuthState.Connected(
            email ?: store.accountEmail() ?: "Gmail 账号",
        )
    }

    /** 用户从浏览器返回但没授权。 */
    fun cancelAuthorization() {
        if (_state.value is GmailAuthState.Connecting) {
            _state.value = GmailAuthState.Disconnected
        }
    }

    suspend fun freshAccessToken(): String {
        val current = authState ?: throw GmailAuthException("尚未登录 Gmail", needsReauth = true)
        current.accessToken?.takeIf { !current.needsTokenRefresh }?.let { return it }

        return refreshMutex.withLock {
            val state = authState ?: throw GmailAuthException("尚未登录 Gmail", needsReauth = true)
            state.accessToken?.takeIf { !state.needsTokenRefresh }?.let { return@withLock it }

            suspendCancellableCoroutine { continuation ->
                runCatching {
                    state.performActionWithFreshTokens(service) { accessToken, _, error ->
                        when {
                            error != null -> {
                                if (error.code == AuthorizationException.GeneralErrors.NETWORK_ERROR.code) {
                                    continuation.resumeWithException(
                                        GmailAuthException(
                                            "网络不可用，稍后再试：${error.errorDescription ?: error.error}",
                                        ),
                                    )
                                } else {
                                    clearForReauth(
                                        "Gmail 授权已过期或已被撤销，请重新登录" +
                                            "（${error.errorDescription ?: error.error ?: "invalid_grant"}）",
                                    )
                                    continuation.resumeWithException(
                                        GmailAuthException("Gmail 授权已过期，请重新登录", needsReauth = true),
                                    )
                                }
                            }
                            accessToken.isNullOrBlank() -> {
                                clearForReauth("Google 没有返回有效的 access token，请重新登录")
                                continuation.resumeWithException(
                                    GmailAuthException("Gmail 授权失效，请重新登录", needsReauth = true),
                                )
                            }
                            else -> {
                                authState = state
                                runCatching { store.saveAuthState(state) }
                                continuation.resume(accessToken)
                            }
                        }
                    }
                }.onFailure { error ->
                    clearForReauth("无法刷新 Gmail 授权：${error.message.orEmpty()}")
                    if (continuation.isActive) {
                        continuation.resumeWithException(
                            GmailAuthException("Gmail 授权失效，请重新登录", needsReauth = true),
                        )
                    }
                }
            }
        }
    }

    fun disconnect() {
        authState = null
        store.clear()
        _state.value = GmailAuthState.Disconnected
    }

    /** Gmail API 返回 401 时调用：token 看着还在，但服务端已不认，直接引导重登。 */
    fun invalidateForReauth(reason: String) {
        clearForReauth(reason)
    }

    /** 同步时拿到的邮箱地址回写；重登后邮箱可能变化。 */
    fun updateAccountEmail(email: String) {
        if (email.isBlank()) return
        store.saveAccountEmail(email)
        _state.value = GmailAuthState.Connected(email)
    }

    fun saveHistoryId(historyId: Long) = store.saveHistoryId(historyId)

    private suspend fun performTokenRequestSuspend(
        request: net.openid.appauth.TokenRequest,
    ): net.openid.appauth.TokenResponse = suspendCancellableCoroutine { continuation ->
        service.performTokenRequest(request) { response, error ->
            when {
                error != null || response == null -> continuation.resumeWithException(
                    GmailAuthException(
                        error?.errorDescription ?: error?.error ?: "Google 返回了空的 token 响应",
                    ),
                )
                else -> continuation.resume(response)
            }
        }
    }

    private fun clearForReauth(reason: String) {
        authState = null
        runCatching { store.clear() }
        _state.value = GmailAuthState.NeedsReauth(reason)
    }

    private fun initialState(): GmailAuthState {
        if (!GmailOAuthConfig.isConfigured) return GmailAuthState.NotConfigured
        return if (authState != null) {
            GmailAuthState.Connected(store.accountEmail() ?: "Gmail 账号")
        } else {
            GmailAuthState.Disconnected
        }
    }

    // 目前不需要主动 dispose AuthorizationService：它跟随 App 进程生命周期。
    @Suppress("unused")
    fun release() = service.dispose()
}
