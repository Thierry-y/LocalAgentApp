package com.yty.localagent.data.qq

import java.io.File
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QqApiTest {

    @Test
    fun tokenRequestParsesStringExpiryAndOmitsAuthHeader() = runBlocking {
        val transport = FakeTransport(
            """{"access_token":"fake-token","expires_in":"7200"}""",
        )
        val token = QqApi(transport.client(), "https://fake.invalid")
            .fetchAppAccessToken("fake-app", "fake-secret")

        assertEquals("fake-token", token.token)
        assertEquals(7200L, token.expiresInSeconds)
        val request = transport.recorded.single()
        assertEquals("POST", request.method)
        assertEquals("/app/getAppAccessToken", request.path)
        assertNull(request.authorization)
        assertTrue(request.body.contains("\"appId\":\"fake-app\""))
        assertTrue(request.body.contains("\"clientSecret\":\"fake-secret\""))
    }

    @Test
    fun tokenErrorUsesBusinessCode() = runBlocking {
        val transport = FakeTransport(
            """{"code":100016,"message":"invalid appid or secret"}""",
        )
        val error = try {
            QqApi(transport.client(), "https://fake.invalid")
                .fetchAppAccessToken("fake-app", "bad-secret")
            null
        } catch (e: QqApiException) {
            e
        }
        assertEquals(100016, error?.code)
    }

    @Test
    fun gatewayRequestCarriesQqBotAuthorization() = runBlocking {
        val transport = FakeTransport("""{"url":"wss://fake.invalid/websocket"}""")
        val url = QqApi(transport.client(), "https://fake.invalid").gatewayUrl("fake-token")

        assertEquals("wss://fake.invalid/websocket", url)
        val request = transport.recorded.single()
        assertEquals("GET", request.method)
        assertEquals("/gateway", request.path)
        assertEquals("QQBot fake-token", request.authorization)
    }

    @Test
    fun groupSendUsesPassiveReplyFields() = runBlocking {
        val transport = FakeTransport("""{"id":"sent-fake"}""")
        QqApi(transport.client(), "https://fake.invalid").sendGroupMessage(
            accessToken = "fake-token",
            groupOpenId = "GROUP_FAKE",
            content = "你好",
            msgId = "MSG_FAKE",
            msgSeq = 1,
        )

        val request = transport.recorded.single()
        assertEquals("POST", request.method)
        assertEquals("/v2/groups/GROUP_FAKE/messages", request.path)
        assertEquals("QQBot fake-token", request.authorization)
        assertTrue(request.body.contains("\"msg_type\":0"))
        assertTrue(request.body.contains("\"content\":\"你好\""))
        assertTrue(request.body.contains("\"msg_id\":\"MSG_FAKE\""))
        assertTrue(request.body.contains("\"msg_seq\":1"))
    }

    @Test
    fun c2cSendTargetsUserPath() = runBlocking {
        val transport = FakeTransport("""{"id":"sent-fake"}""")
        QqApi(transport.client(), "https://fake.invalid").sendC2cMessage(
            accessToken = "fake-token",
            userOpenId = "USER_FAKE",
            content = "hi",
            msgId = "MSG_FAKE",
            msgSeq = 2,
        )

        val request = transport.recorded.single()
        assertEquals("/v2/users/USER_FAKE/messages", request.path)
        assertTrue(request.body.contains("\"msg_seq\":2"))
    }

    @Test
    fun sendErrorCarriesHttpAndBusinessCode() = runBlocking {
        val transport = FakeTransport(
            """{"code":40054010,"message":"url not allowed"}""",
            status = 400,
        )
        val error = try {
            QqApi(transport.client(), "https://fake.invalid").sendGroupMessage(
                accessToken = "fake-token",
                groupOpenId = "GROUP_FAKE",
                content = "https://example.invalid",
                msgId = "MSG_FAKE",
                msgSeq = 1,
            )
            null
        } catch (e: QqApiException) {
            e
        }
        assertEquals(400, error?.httpStatus)
        assertEquals(40054010, error?.code)
    }

    @Test
    fun downloadWritesBytesWithoutAuthorization() = runBlocking {
        val transport = FakeTransport("abc")
        val temp = File.createTempFile("qq-attachment", ".img")
        try {
            val written = QqApi(transport.client(), "https://fake.invalid")
                .downloadAttachment("https://fake.invalid/file", temp, maxBytes = 100)

            assertEquals(3L, written)
            assertEquals("abc", temp.readText())
            assertNull(transport.recorded.single().authorization)
        } finally {
            temp.delete()
        }
    }

    @Test
    fun downloadRejectsOversizedBody() = runBlocking {
        val transport = FakeTransport("abcd")
        val temp = File.createTempFile("qq-attachment", ".img")
        try {
            val error = try {
                QqApi(transport.client(), "https://fake.invalid")
                    .downloadAttachment("https://fake.invalid/file", temp, maxBytes = 3)
                null
            } catch (e: QqApiException) {
                e
            }
            assertTrue(error?.message?.contains("too large") == true)
            assertTrue(!temp.exists())
        } finally {
            temp.delete()
        }
    }

    private data class Recorded(
        val method: String,
        val path: String,
        val authorization: String?,
        val body: String,
    )

    private class FakeTransport(
        private val responseBody: String,
        private val status: Int = 200,
    ) : Interceptor {
        val recorded = mutableListOf<Recorded>()

        fun client(): OkHttpClient = OkHttpClient.Builder()
            .addInterceptor(this)
            .build()

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val buffer = Buffer()
            request.body?.writeTo(buffer)
            recorded += Recorded(
                method = request.method,
                path = request.url.encodedPath,
                authorization = request.header("Authorization"),
                body = buffer.readUtf8(),
            )
            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(status)
                .message(if (status in 200..299) "OK" else "Error")
                .body(responseBody.toResponseBody("application/json".toMediaType()))
                .build()
        }
    }
}
