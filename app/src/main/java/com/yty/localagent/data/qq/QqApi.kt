package com.yty.localagent.data.qq

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class QqAccessToken(
    val token: String,
    val expiresInSeconds: Long,
)

class QqApiException(
    val code: Int?,
    message: String,
    val httpStatus: Int? = null,
) : Exception(message) {
    val isAuthFailure: Boolean
        get() = httpStatus == 401 || httpStatus == 403
}

class QqNotConfiguredException : IllegalStateException("QQ bot credentials are not configured")

/**
 * QQ 开放平台 REST 的最小封装。只覆盖 token、网关地址、群/单聊文本回复和图片下载；
 * 不引入官方 SDK，不引入日志拦截器（正文和 token 不能进日志）。
 */
class QqApi(
    private val client: OkHttpClient,
    private val baseUrl: String = DEFAULT_BASE_URL,
) {

    suspend fun fetchAppAccessToken(appId: String, clientSecret: String): QqAccessToken {
        val payload = JsonObject().apply {
            addProperty("appId", appId)
            addProperty("clientSecret", clientSecret)
        }
        val result = execute(
            Request.Builder()
                .url("$baseUrl/app/getAppAccessToken")
                .post(payload.toString().toRequestBody(JSON))
                .build(),
        )
        val json = result.json()
        ensureSuccess(result, json)
        val token = json.string("access_token")?.takeIf { it.isNotBlank() }
            ?: throw QqApiException(null, "QQ token response has no access_token", result.code)
        val expiresIn = json.string("expires_in")?.toLongOrNull() ?: 7200L
        return QqAccessToken(token = token, expiresInSeconds = expiresIn)
    }

    suspend fun gatewayUrl(accessToken: String): String {
        val result = execute(
            Request.Builder()
                .url("$baseUrl/gateway")
                .header("Authorization", "QQBot $accessToken")
                .get()
                .build(),
        )
        val json = result.json()
        ensureSuccess(result, json)
        return json.string("url")?.takeIf { it.isNotBlank() }
            ?: throw QqApiException(null, "QQ gateway response has no url", result.code)
    }

    suspend fun sendGroupMessage(
        accessToken: String,
        groupOpenId: String,
        content: String,
        msgId: String,
        msgSeq: Int,
    ) {
        sendText(
            accessToken = accessToken,
            path = "/v2/groups/${encodePathSegment(groupOpenId)}/messages",
            content = content,
            msgId = msgId,
            msgSeq = msgSeq,
        )
    }

    suspend fun sendC2cMessage(
        accessToken: String,
        userOpenId: String,
        content: String,
        msgId: String,
        msgSeq: Int,
    ) {
        sendText(
            accessToken = accessToken,
            path = "/v2/users/${encodePathSegment(userOpenId)}/messages",
            content = content,
            msgId = msgId,
            msgSeq = msgSeq,
        )
    }

    /** 把 QQ 图片附件下载到应用私有 cache；不传 Authorization，URL 自带签名参数。 */
    suspend fun downloadAttachment(url: String, destination: File, maxBytes: Long): Long =
        withContext(Dispatchers.IO) {
            if (!url.startsWith("https://")) {
                throw QqApiException(null, "QQ attachment URL must use HTTPS")
            }
            destination.parentFile?.mkdirs()
            try {
                client.newCall(Request.Builder().url(url).get().build()).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw QqApiException(
                            code = null,
                            message = "QQ attachment HTTP ${response.code}",
                            httpStatus = response.code,
                        )
                    }
                    val body = response.body
                    val declared = body.contentLength()
                    if (declared > maxBytes) {
                        throw QqApiException(null, "QQ attachment is too large")
                    }
                    var total = 0L
                    body.byteStream().use { input ->
                        FileOutputStream(destination).use { output ->
                            val buffer = ByteArray(COPY_BUFFER_BYTES)
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                total += read
                                if (total > maxBytes) {
                                    throw QqApiException(null, "QQ attachment is too large")
                                }
                                output.write(buffer, 0, read)
                            }
                        }
                    }
                    if (total == 0L) throw QqApiException(null, "QQ attachment is empty")
                    total
                }
            } catch (e: Throwable) {
                destination.delete()
                throw e
            }
        }

    private suspend fun sendText(
        accessToken: String,
        path: String,
        content: String,
        msgId: String,
        msgSeq: Int,
    ) {
        val payload = JsonObject().apply {
            addProperty("msg_type", 0)
            addProperty("content", content)
            addProperty("msg_id", msgId)
            addProperty("msg_seq", msgSeq)
        }
        val result = execute(
            Request.Builder()
                .url("$baseUrl$path")
                .header("Authorization", "QQBot $accessToken")
                .post(payload.toString().toRequestBody(JSON))
                .build(),
        )
        val json = result.json()
        ensureSuccess(result, json)
    }

    private suspend fun execute(request: Request): QqHttpResult = withContext(Dispatchers.IO) {
        client.newCall(request).execute().use { response ->
            QqHttpResult(
                code = response.code,
                body = response.body.string(),
            )
        }
    }

    private fun ensureSuccess(result: QqHttpResult, json: JsonObject) {
        val code = json.intOrNull("code")
        if (result.code !in 200..299) {
            throw QqApiException(
                code = code,
                message = json.string("message") ?: "QQ API HTTP ${result.code}",
                httpStatus = result.code,
            )
        }
        if (code != null && code != 0) {
            throw QqApiException(
                code = code,
                message = json.string("message") ?: "QQ API error $code",
                httpStatus = result.code,
            )
        }
    }

    private fun QqHttpResult.json(): JsonObject = runCatching {
        JsonParser.parseString(body).takeIf { it.isJsonObject }?.asJsonObject
    }.getOrNull() ?: JsonObject()

    private fun JsonObject.string(name: String): String? {
        val value = get(name) ?: return null
        return if (value.isJsonPrimitive) value.asString else null
    }

    private fun JsonObject.intOrNull(name: String): Int? =
        string(name)?.toIntOrNull()

    private fun encodePathSegment(segment: String): String =
        URLEncoder.encode(segment, Charsets.UTF_8.name()).replace("+", "%20")

    private data class QqHttpResult(val code: Int, val body: String)

    private companion object {
        const val DEFAULT_BASE_URL = "https://api.bot.qq.com"
        const val COPY_BUFFER_BYTES = 64 * 1024
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
