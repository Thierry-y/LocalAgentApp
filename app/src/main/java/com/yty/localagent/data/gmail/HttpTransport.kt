package com.yty.localagent.data.gmail

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class HttpResult(val code: Int, val body: String)

/**
 * 只抽一个最小的 HTTP 接口：Gmail REST 只用 GET/POST + JSON，没必要为它引入
 * OkHttp/Retrofit；同时让 GmailApi 可以在 JVM 单测里用假 transport 跑。
 */
interface HttpTransport {
    suspend fun execute(
        method: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
    ): HttpResult
}

class UrlConnectionTransport : HttpTransport {

    override suspend fun execute(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
    ): HttpResult = withContext(Dispatchers.IO) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 20_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = false
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            if (body != null) {
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.use { input ->
                ByteArrayOutputStream().use { output ->
                    input.copyTo(output)
                    output.toString(Charsets.UTF_8.name())
                }
            }.orEmpty()
            HttpResult(code = code, body = text)
        } finally {
            connection.disconnect()
        }
    }
}
