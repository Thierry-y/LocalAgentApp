package com.yty.localagent.data.gmail

import android.net.Uri
import com.yty.localagent.BuildConfig

/**
 * Gmail OAuth 的构建期配置。
 *
 * Android OAuth client 的 redirect URI 由 client ID 反推：
 *   <client-id>.apps.googleusercontent.com  →  com.googleusercontent.apps.<client-id>:/oauth2redirect
 * scheme 必须静态写进 manifest（AppAuth 用 appAuthRedirectScheme 占位符），所以 client ID
 * 只能通过 local.properties / 环境变量在构建期注入，改完必须重装 APK。
 */
object GmailOAuthConfig {

    const val SCOPE_READONLY = "https://www.googleapis.com/auth/gmail.readonly"
    const val SCOPE_COMPOSE = "https://www.googleapis.com/auth/gmail.compose"

    val clientId: String = BuildConfig.GMAIL_OAUTH_CLIENT_ID

    val isConfigured: Boolean
        get() = clientId.endsWith(CLIENT_ID_SUFFIX) && clientId.length > CLIENT_ID_SUFFIX.length

    val redirectUri: Uri
        get() = Uri.parse("$redirectScheme:/oauth2redirect")

    private val redirectScheme: String
        get() {
            val prefix = clientId.removeSuffix(CLIENT_ID_SUFFIX)
            return if (isConfigured) {
                "com.googleusercontent.apps.$prefix"
            } else {
                // 和 build.gradle.kts 里的占位 scheme 保持一致；未配置时登录按钮会被禁用。
                "com.yty.localagent.oauth.placeholder"
            }
        }

    const val AUTHORIZATION_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
    const val TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"

    val scopes: String = "$SCOPE_READONLY $SCOPE_COMPOSE openid email"

    const val PRIVACY_NOTE =
        "邮件正文只进入本机数据库。联网只用于 Google OAuth 和 Gmail API，不经过任何第三方服务器。"

    private const val CLIENT_ID_SUFFIX = ".apps.googleusercontent.com"
}
