package com.yty.localagent.data.gmail

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GmailMimeParserTest {

    @Test
    fun parsesMultipartAlternativeWithPlainTextPreferred() {
        val json = messageJson(
            headers = listOf(
                "Subject" to encoded("会议改期"),
                "From" to "${encoded("张伟")} <zhang@example.com>",
                "To" to "me@example.com",
                "Message-ID" to "<abc@mail.gmail.com>",
                "References" to "<root@mail.gmail.com>",
                "Date" to "Wed, 10 Dec 2026 12:00:00 +0100",
            ),
            parts = listOf(
                "text/plain" to "周五上午十点见。",
                "text/html" to "<p>周五上午<strong>十点</strong>见。</p>",
            ),
            internalDate = "1765364400000",
            labels = listOf("UNREAD", "INBOX"),
        )

        val parsed = GmailMimeParser.parse(json)

        assertEquals("会议改期", parsed.subject)
        assertEquals("zhang@example.com", parsed.from.address)
        assertEquals("张伟", parsed.from.name)
        assertEquals("周五上午十点见。", parsed.bodyText)
        assertEquals("me@example.com", parsed.toAddresses)
        assertEquals("<abc@mail.gmail.com>", parsed.rfcMessageId)
        assertEquals("<root@mail.gmail.com>", parsed.references)
        assertEquals(1765364400000L, parsed.receivedAt)
        assertTrue(parsed.unread)
    }

    @Test
    fun fallsBackToHtmlWhenNoPlainPart() {
        val json = messageJson(
            headers = emptyList(),
            parts = listOf("text/html" to "<div>第一段</div><div>第二段</div>"),
        )

        val parsed = GmailMimeParser.parse(json)

        assertEquals("第一段\n第二段", parsed.bodyText)
        assertEquals("(无主题)", parsed.subject)
        assertEquals("unknown@unknown", parsed.from.address)
    }

    @Test
    fun fallsBackToSnippetWhenNoBodyData() {
        val json = messageJson(headers = emptyList(), parts = emptyList(), snippet = "只有摘要")
        val parsed = GmailMimeParser.parse(json)
        assertEquals("只有摘要", parsed.bodyText)
        assertFalse(parsed.unread)
        assertNull(parsed.rfcMessageId)
    }

    @Test
    fun parsesNestedParts() {
        val nested = JsonObject().apply {
            addProperty("mimeType", "multipart/mixed")
            add(
                "parts",
                JsonArray().apply {
                    add(
                        JsonObject().apply {
                            addProperty("mimeType", "text/plain")
                            add(
                                "body",
                                JsonObject().apply {
                                    addProperty(
                                        "data",
                                        Base64Codec.encodeUrlSafeNoPadding(
                                            "嵌套正文".toByteArray(),
                                        ),
                                    )
                                },
                            )
                        },
                    )
                },
            )
        }
        val json = JsonObject().apply {
            addProperty("id", "m2")
            addProperty("threadId", "t1")
            addProperty("snippet", "snippet")
            add(
                "payload",
                JsonObject().apply {
                    addProperty("mimeType", "multipart/mixed")
                    add(
                        "parts",
                        JsonArray().apply {
                            add(nested)
                            add(
                                JsonObject().apply {
                                    addProperty("mimeType", "application/pdf")
                                    add("body", JsonObject().apply { addProperty("attachmentId", "x") })
                                },
                            )
                        },
                    )
                },
            )
        }

        assertEquals("嵌套正文", GmailMimeParser.parse(json).bodyText)
    }

    private fun encoded(text: String): String =
        "=?UTF-8?B?${Base64Codec.encode(text.toByteArray())}?="

    private fun messageJson(
        headers: List<Pair<String, String>>,
        parts: List<Pair<String, String>>,
        internalDate: String? = null,
        snippet: String = "snippet",
        labels: List<String> = emptyList(),
    ): JsonObject {
        val headerArray = JsonArray().apply {
            headers.forEach { (name, value) ->
                add(
                    JsonObject().apply {
                        addProperty("name", name)
                        addProperty("value", value)
                    },
                )
            }
        }
        val partArray = JsonArray().apply {
            parts.forEach { (mime, text) ->
                add(
                    JsonObject().apply {
                        addProperty("mimeType", mime)
                        add(
                            "body",
                            JsonObject().apply {
                                addProperty(
                                    "data",
                                    Base64Codec.encodeUrlSafeNoPadding(text.toByteArray()),
                                )
                            },
                        )
                    },
                )
            }
        }
        val payload = JsonObject().apply {
            addProperty("mimeType", "multipart/alternative")
            add("headers", headerArray)
            add("parts", partArray)
        }
        return JsonObject().apply {
            addProperty("id", "m1")
            addProperty("threadId", "t1")
            addProperty("snippet", snippet)
            internalDate?.let { addProperty("internalDate", it) }
            add("payload", payload)
            add("labelIds", JsonArray().apply { labels.forEach { add(it) } })
        }
    }
}
