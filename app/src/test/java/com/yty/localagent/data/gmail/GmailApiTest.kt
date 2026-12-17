package com.yty.localagent.data.gmail

import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GmailApiTest {

    @Test
    fun profileParsesAccountAndQuotaFields() = runBlocking {
        val transport = FakeTransport(
            """{"emailAddress":"me@example.com","historyId":"12345","messagesTotal":42}""",
        )
        val profile = GmailApi(transport).profile("token")

        assertEquals("me@example.com", profile.emailAddress)
        assertEquals(12345L, profile.historyId)
        assertEquals(42, profile.messagesTotal)
        assertEquals("Bearer token", transport.lastHeaders["Authorization"])
    }

    @Test
    fun listUnreadEncodesQuery() = runBlocking {
        val transport = FakeTransport(
            """{"messages":[{"id":"m1","threadId":"t1"},{"id":"m2","threadId":"t2"}]}""",
        )
        val refs = GmailApi(transport).listUnread("token", limit = 5)

        assertEquals(listOf("m1", "m2"), refs.map { it.id })
        assertTrue(transport.lastUrl.contains("q=is%3Aunread+newer_than%3A3d"))
        assertTrue(transport.lastUrl.endsWith("maxResults=5"))
        assertEquals("GET", transport.lastMethod)
    }

    @Test
    fun searchMessagesEncodesCustomQuery() = runBlocking {
        val transport = FakeTransport("""{"messages":[{"id":"m1","threadId":"t1"}]}""")
        val refs = GmailApi(transport).searchMessages("token", "from:\"a@b.com\" 报价", maxResults = 3)

        assertEquals(listOf("m1"), refs.map { it.id })
        assertTrue(transport.lastUrl.contains("q=from%3A%22a%40b.com%22+%E6%8A%A5%E4%BB%B7"))
        assertTrue(transport.lastUrl.endsWith("maxResults=3"))
    }

    @Test
    fun getThreadParsesAllMessages() = runBlocking {
        val body = Base64Codec.encodeUrlSafeNoPadding("线程正文".toByteArray())
        val transport = FakeTransport(
            """{"messages":[
                {"id":"m1","threadId":"t1","labelIds":["UNREAD"],"payload":{
                  "mimeType":"text/plain",
                  "headers":[{"name":"From","value":"a@example.com"},{"name":"Subject","value":"主题"},{"name":"Message-ID","value":"<m1@example.com>"}],
                  "body":{"data":"$body"}}},
                {"id":"m2","threadId":"t1","labelIds":[],"payload":{
                  "mimeType":"text/plain",
                  "headers":[{"name":"From","value":"b@example.com"},{"name":"Subject","value":"Re: 主题"}],
                  "body":{"data":"$body"}}}
            ]}""",
        )
        val messages = GmailApi(transport).getThread("token", "t1")

        assertEquals(2, messages.size)
        assertEquals("m1", messages[0].id)
        assertEquals("a@example.com", messages[0].from.address)
        assertEquals("线程正文", messages[0].bodyText)
        assertTrue(transport.lastUrl.endsWith("/threads/t1?format=full"))
    }

    @Test
    fun createDraftSendsUrlSafeRawMime() = runBlocking {
        val transport = FakeTransport(
            """{"id":"d1","message":{"id":"m1","threadId":"t1"}}""",
        )
        val draft = GmailApi(transport).createDraft(
            accessToken = "token",
            rawMessage = "To: friend@example.com\r\nSubject: hi\r\n\r\nbody",
            threadId = "t1",
        )

        assertEquals("d1", draft.draftId)
        assertEquals("m1", draft.messageId)
        assertEquals("t1", draft.threadId)

        val body = JsonParser.parseString(transport.lastBody).asJsonObject
        val message = body.getAsJsonObject("message")
        assertEquals("t1", message.get("threadId").asString)
        val raw = message.get("raw").asString
        assertTrue(!raw.contains('+'))
        assertTrue(Base64Codec.decodeToString(raw).contains("To: friend@example.com"))
    }

    @Test
    fun sendDraftReturnsSentMessage() = runBlocking {
        val transport = FakeTransport("""{"id":"m9","threadId":"t9"}""")
        val sent = GmailApi(transport).sendDraft("token", "d1")

        assertEquals("d1", sent.draftId)
        assertEquals("m9", sent.messageId)
        assertTrue(transport.lastUrl.endsWith("/drafts/d1/send"))
        assertEquals("{}", transport.lastBody)
    }

    @Test
    fun unauthorizedIsMarkedAsNeedsReauth() = runBlocking {
        val transport = FakeTransport(
            """{"error":{"message":"Invalid Credentials"}}""",
            code = 401,
        )
        val error = runCatching { GmailApi(transport).profile("expired") }.exceptionOrNull()

        assertTrue(error is GmailApiException)
        error as GmailApiException
        assertEquals(401, error.status)
        assertTrue(error.needsReauth)
        assertEquals("Invalid Credentials", error.message)
    }

    @Test
    fun emptyListIsAllowed() = runBlocking {
        val transport = FakeTransport("""{}""")
        assertEquals(emptyList<GmailMessageRef>(), GmailApi(transport).listUnread("token"))
    }

    @Test
    fun profileToleratesMissingHistoryId() = runBlocking {
        val transport = FakeTransport("""{"emailAddress":"me@example.com"}""")
        val profile = GmailApi(transport).profile("token")
        assertEquals(0L, profile.historyId)
        assertEquals(0, profile.messagesTotal)
        assertNull(profile.emailAddress.takeIf { it.isBlank() })
    }

    private class FakeTransport(
        private val body: String,
        private val code: Int = 200,
    ) : HttpTransport {
        var lastUrl: String = ""
        var lastMethod: String = ""
        var lastHeaders: Map<String, String> = emptyMap()
        var lastBody: String = ""

        override suspend fun execute(
            method: String,
            url: String,
            headers: Map<String, String>,
            body: ByteArray?,
        ): HttpResult {
            lastUrl = url
            lastMethod = method
            lastHeaders = headers
            lastBody = body?.toString(Charsets.UTF_8).orEmpty()
            return HttpResult(code, this.body)
        }
    }
}
