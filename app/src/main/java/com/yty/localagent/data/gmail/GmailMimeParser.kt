package com.yty.localagent.data.gmail

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

data class ParsedEmail(
    val id: String,
    val threadId: String,
    val rfcMessageId: String?,
    val references: String?,
    val from: MailAddress,
    val toAddresses: String,
    val subject: String,
    val snippet: String,
    val bodyText: String,
    val receivedAt: Long,
    val unread: Boolean,
    val labelIds: List<String>,
)

/**
 * 解析 Gmail `messages.get(format=full)` 的 payload。只保留 text/plain / text/html，
 * 附件不下载。HTML 走 [HtmlText] 降级；两者都没有时退回 snippet，保证列表不会空。
 *
 * 用 Gson（项目已有依赖）而不是 org.json：org.json 在 JVM 单测里是 android.jar 的空壳，
 * 这样 MIME 解析器可以直接用真实 JSON 测。
 */
object GmailMimeParser {

    private const val MAX_BODY_CHARS = 20_000

    fun parse(json: JsonObject): ParsedEmail {
        val payload = json.obj("payload")
        val headers = headersOf(payload)
        val from = MailAddressParser.parse(headers["from"])
            ?: MailAddress(address = "unknown@unknown", name = null)
        val snippet = json.string("snippet").orEmpty()
        val body = payload?.let { extractBody(it) }?.takeIf { it.isNotBlank() } ?: snippet
        val internalDate = json.string("internalDate")?.toLongOrNull()
        val labels = json.array("labelIds").toStringList()

        return ParsedEmail(
            id = json.string("id").orEmpty(),
            threadId = json.string("threadId").orEmpty(),
            rfcMessageId = headers["message-id"]?.trim()?.takeIf { it.isNotEmpty() },
            references = headers["references"]?.trim()?.takeIf { it.isNotEmpty() },
            from = from,
            toAddresses = MailAddressParser.parseList(headers["to"])
                .joinToString(", ") { it.address }
                .ifBlank { headers["to"].orEmpty() },
            subject = headers["subject"]?.ifBlank { null } ?: "(无主题)",
            snippet = snippet,
            bodyText = body.take(MAX_BODY_CHARS),
            receivedAt = internalDate ?: parseDate(headers["date"]),
            unread = labels.contains("UNREAD"),
            labelIds = labels,
        )
    }

    fun extractBody(payload: JsonObject): String {
        val plain = ArrayList<String>()
        val html = ArrayList<String>()
        collect(payload, plain, html)
        val plainText = plain.joinToString("\n\n").trim()
        if (plainText.isNotEmpty()) return plainText
        val htmlText = html.joinToString("\n\n")
        return if (htmlText.isBlank()) "" else HtmlText.toPlainText(htmlText)
    }

    private fun collect(payload: JsonObject, plain: MutableList<String>, html: MutableList<String>) {
        val mimeType = payload.string("mimeType")?.lowercase(Locale.US).orEmpty()
        val data = payload.obj("body")?.string("data").orEmpty()
        if (data.isNotEmpty()) {
            when {
                mimeType == "text/plain" -> plain.add(Base64Codec.decodeToString(data))
                mimeType == "text/html" -> html.add(Base64Codec.decodeToString(data))
            }
        }
        val parts = payload.array("parts") ?: return
        for (index in 0 until parts.size()) {
            parts.get(index)?.takeIf { it.isJsonObject }?.asJsonObject?.let { child ->
                // multipart/alternative 的 text/plain 与 text/html 是同一内容的两份表示；
                // 两份都收集，最后 text/plain 优先，不会被重复拼进结果。
                collect(child, plain, html)
            }
        }
    }

    private fun headersOf(payload: JsonObject?): Map<String, String> {
        val headers = payload?.array("headers") ?: return emptyMap()
        val result = HashMap<String, String>()
        for (index in 0 until headers.size()) {
            val header = headers.get(index)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val name = header.string("name")?.lowercase(Locale.US) ?: continue
            val value = Rfc2047.decode(header.string("value").orEmpty())
            result.putIfAbsent(name, value)
        }
        return result
    }

    private fun JsonObject.string(name: String): String? =
        runCatching { get(name)?.takeIf { !it.isJsonNull }?.asString }.getOrNull()

    private fun JsonObject.obj(name: String): JsonObject? =
        runCatching { get(name)?.takeIf { it.isJsonObject }?.asJsonObject }.getOrNull()

    private fun JsonObject.array(name: String): JsonArray? =
        runCatching { get(name)?.takeIf { it.isJsonArray }?.asJsonArray }.getOrNull()

    private fun JsonArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return (0 until size()).mapNotNull { index ->
            runCatching { get(index).asString }.getOrNull()?.takeIf { it.isNotBlank() }
        }
    }

    private val datePatterns = listOf(
        "EEE, d MMM yyyy HH:mm:ss Z",
        "EEE, d MMM yyyy HH:mm:ss z",
        "d MMM yyyy HH:mm:ss Z",
        "EEE, d MMM yyyy HH:mm Z",
    )

    private fun parseDate(raw: String?): Long {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return System.currentTimeMillis()
        datePatterns.forEach { pattern ->
            val format = SimpleDateFormat(pattern, Locale.US).apply {
                isLenient = true
                timeZone = TimeZone.getDefault()
            }
            val position = ParsePosition(0)
            val parsed = format.parse(value, position)
            if (parsed != null && position.index > 0) return parsed.time
        }
        return System.currentTimeMillis()
    }
}
