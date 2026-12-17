package com.yty.localagent.data.gmail

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URLEncoder

data class GmailProfile(val emailAddress: String, val historyId: Long, val messagesTotal: Int)

data class GmailMessageRef(val id: String, val threadId: String)

data class GmailDraft(val draftId: String, val messageId: String?, val threadId: String?)

class GmailApiException(val status: Int, message: String) : Exception(message) {
    val needsReauth: Boolean get() = status == 401
}

/**
 * Gmail REST 的最小封装。不引入 google-api-client：这几个端点用 GET/POST + JSON
 * 足够，依赖越少，和 Kotlin 2.4 / AGP 9.5 的兼容风险越小。
 */
class GmailApi(
    private val transport: HttpTransport = UrlConnectionTransport(),
    private val baseUrl: String = DEFAULT_BASE_URL,
) {

    suspend fun profile(accessToken: String): GmailProfile {
        val json = getJson(accessToken, "$baseUrl/profile")
        return GmailProfile(
            emailAddress = json.string("emailAddress").orEmpty(),
            historyId = json.string("historyId")?.toLongOrNull() ?: 0L,
            messagesTotal = json.string("messagesTotal")?.toIntOrNull() ?: 0,
        )
    }

    suspend fun listUnread(accessToken: String, limit: Int = 20): List<GmailMessageRef> =
        searchMessages(accessToken, UNREAD_QUERY, limit)

    /** 全邮箱搜索（含已发送）；q 由调用方按结构化字段拼好，避免让模型直接写语法。 */
    suspend fun searchMessages(
        accessToken: String,
        query: String,
        maxResults: Int = 5,
    ): List<GmailMessageRef> {
        val encoded = URLEncoder.encode(query, Charsets.UTF_8.name())
        val json = getJson(accessToken, "$baseUrl/messages?q=$encoded&maxResults=$maxResults")
        val array = json.array("messages") ?: return emptyList()
        return (0 until array.size()).mapNotNull { index ->
            val item = array.get(index)?.takeIf { it.isJsonObject }?.asJsonObject
                ?: return@mapNotNull null
            val id = item.string("id").orEmpty()
            if (id.isBlank()) return@mapNotNull null
            GmailMessageRef(id = id, threadId = item.string("threadId").orEmpty())
        }
    }

    suspend fun getThread(accessToken: String, threadId: String): List<ParsedEmail> {
        val json = getJson(accessToken, "$baseUrl/threads/${encodePath(threadId)}?format=full")
        val array = json.array("messages") ?: return emptyList()
        return (0 until array.size()).mapNotNull { index ->
            array.get(index)?.takeIf { it.isJsonObject }?.asJsonObject?.let { message ->
                runCatching { GmailMimeParser.parse(message) }.getOrNull()
            }
        }
    }

    suspend fun getMessage(accessToken: String, id: String): ParsedEmail {
        val json = getJson(accessToken, "$baseUrl/messages/${encodePath(id)}?format=full")
        return GmailMimeParser.parse(json)
    }

    /**
     * 全部发送都先建草稿再发送：确认卡片上的收件人/正文与实际发出的内容一致，
     * 中途失败也能在 Gmail 草稿箱里找回。
     */
    suspend fun createDraft(
        accessToken: String,
        rawMessage: String,
        threadId: String? = null,
    ): GmailDraft {
        val message = JsonObject().apply {
            addProperty(
                "raw",
                Base64Codec.encodeUrlSafeNoPadding(rawMessage.toByteArray(Charsets.UTF_8)),
            )
            if (!threadId.isNullOrBlank()) addProperty("threadId", threadId)
        }
        val body = JsonObject().apply { add("message", message) }
        // drafts.create 的响应体就是 Draft 本身（不是 {"draft": {...}}），drafts.send 返回 Message。
        val json = postJson(accessToken, "$baseUrl/drafts", body.toString())
        val messageJson = json.obj("message")
        val draftId = json.string("id").orEmpty()
        if (draftId.isBlank()) {
            throw GmailApiException(200, "Gmail 没有返回草稿 ID")
        }
        return GmailDraft(
            draftId = draftId,
            messageId = messageJson?.string("id")?.takeIf { it.isNotBlank() },
            threadId = messageJson?.string("threadId")?.takeIf { it.isNotBlank() },
        )
    }

    suspend fun sendDraft(accessToken: String, draftId: String): GmailDraft {
        val json = postJson(accessToken, "$baseUrl/drafts/${encodePath(draftId)}/send", "{}")
        return GmailDraft(
            draftId = draftId,
            messageId = json.string("id")?.takeIf { it.isNotBlank() },
            threadId = json.string("threadId")?.takeIf { it.isNotBlank() },
        )
    }

    suspend fun markRead(accessToken: String, messageId: String) {
        val body = JsonObject().apply {
            add("removeLabelIds", JsonArray().apply { add("UNREAD") })
        }
        postJson(
            accessToken,
            "$baseUrl/messages/${encodePath(messageId)}/modify",
            body.toString(),
            allowEmpty = true,
        )
    }

    private suspend fun getJson(accessToken: String, url: String): JsonObject =
        request(accessToken, "GET", url, body = null)

    private suspend fun postJson(
        accessToken: String,
        url: String,
        body: String,
        allowEmpty: Boolean = false,
    ): JsonObject = request(accessToken, "POST", url, body, allowEmpty)

    private suspend fun request(
        accessToken: String,
        method: String,
        url: String,
        body: String?,
        allowEmpty: Boolean = false,
    ): JsonObject {
        val result = transport.execute(
            method = method,
            url = url,
            headers = mapOf(
                "Authorization" to "Bearer $accessToken",
                "Accept" to "application/json",
                "Content-Type" to "application/json; charset=UTF-8",
            ),
            body = body?.toByteArray(Charsets.UTF_8),
        )
        if (result.code !in 200..299) {
            throw GmailApiException(result.code, errorMessage(result.body, result.code))
        }
        if (result.body.isBlank() && allowEmpty) return JsonObject()
        return runCatching { JsonParser.parseString(result.body).asJsonObject }.getOrElse {
            throw GmailApiException(result.code, "Gmail 返回了无法解析的响应")
        }
    }

    private fun errorMessage(body: String, code: Int): String {
        val parsed = runCatching {
            JsonParser.parseString(body).asJsonObject
                .obj("error")
                ?.string("message")
        }.getOrNull()
        return parsed?.takeIf { it.isNotBlank() } ?: "Gmail API 请求失败（HTTP $code）"
    }

    private fun JsonObject.string(name: String): String? =
        runCatching { get(name)?.takeIf { !it.isJsonNull }?.asString }.getOrNull()

    private fun JsonObject.obj(name: String): JsonObject? =
        runCatching { get(name)?.takeIf { it.isJsonObject }?.asJsonObject }.getOrNull()

    private fun JsonObject.array(name: String): JsonArray? =
        runCatching { get(name)?.takeIf { it.isJsonArray }?.asJsonArray }.getOrNull()

    private fun encodePath(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())

    companion object {
        private const val DEFAULT_BASE_URL = "https://gmail.googleapis.com/gmail/v1/users/me"
        private const val UNREAD_QUERY = "is:unread newer_than:3d"
    }
}
