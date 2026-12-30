package com.yty.localagent.data.qq

import com.google.gson.JsonParser
import com.yty.localagent.domain.qq.QqScene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QqInboundEventParserTest {

    @Test
    fun parsesGroupAtWithImage() {
        val event = parse(
            QqInboundEventParser.EVENT_GROUP_AT,
            """
            {
              "id": "MSG_FAKE_1",
              "content": " 看看这张图 ",
              "group_openid": "GROUP_FAKE_1",
              "message_type": 0,
              "author": {
                "member_openid": "USER_FAKE_1",
                "member_nickname": "测试甲",
                "username": "测试甲",
                "bot": false
              },
              "attachments": [{
                "content_type": "image/jpeg",
                "url": "https://example.invalid/photo.jpg",
                "filename": "photo.jpg",
                "size": 256000
              }]
            }
            """.trimIndent(),
        )

        assertNotNull(event)
        assertEquals(QqScene.GROUP, event?.scene)
        assertEquals("MSG_FAKE_1", event?.messageId)
        assertEquals("GROUP_FAKE_1", event?.targetOpenId)
        assertEquals("USER_FAKE_1", event?.senderOpenId)
        assertEquals("测试甲", event?.senderNickname)
        assertEquals("看看这张图", event?.text)
        assertEquals(1, event?.images?.size)
        assertEquals("image/jpeg", event?.images?.single()?.contentType)
        assertFalse(event!!.hasUnsupportedAttachments)
        assertFalse(event.fromBot)
    }

    @Test
    fun parsesC2cMessage() {
        val event = parse(
            QqInboundEventParser.EVENT_C2C,
            """
            {
              "id": "MSG_FAKE_2",
              "content": "你好",
              "message_type": 0,
              "author": {
                "user_openid": "USER_FAKE_2",
                "username": "测试乙",
                "bot": false
              }
            }
            """.trimIndent(),
        )

        assertNotNull(event)
        assertEquals(QqScene.C2C, event?.scene)
        assertEquals("USER_FAKE_2", event?.targetOpenId)
        assertEquals("USER_FAKE_2", event?.senderOpenId)
        assertEquals("测试乙", event?.senderNickname)
        assertEquals("你好", event?.text)
        assertTrue(event!!.images.isEmpty())
    }

    @Test
    fun ignoresFullGroupModeEvenIfDelivered() {
        assertNull(
            parse(
                "GROUP_MESSAGE_CREATE",
                """
                {
                  "id": "MSG_FAKE_3",
                  "content": "随便聊",
                  "group_openid": "GROUP_FAKE_1",
                  "message_type": 0,
                  "author": {"member_openid": "USER_FAKE_1"}
                }
                """.trimIndent(),
            ),
        )
    }

    @Test
    fun ignoresNudgeMessages() {
        assertNull(
            parse(
                QqInboundEventParser.EVENT_GROUP_AT,
                """
                {
                  "id": "MSG_FAKE_4",
                  "content": "测试甲戳了戳你",
                  "group_openid": "GROUP_FAKE_1",
                  "message_type": 104,
                  "author": {"member_openid": "USER_FAKE_1"}
                }
                """.trimIndent(),
            ),
        )
    }

    @Test
    fun marksUnsupportedAndNonHttpsAttachments() {
        val event = parse(
            QqInboundEventParser.EVENT_GROUP_AT,
            """
            {
              "id": "MSG_FAKE_5",
              "content": "",
              "group_openid": "GROUP_FAKE_1",
              "message_type": 0,
              "author": {"member_openid": "USER_FAKE_1", "member_nickname": "测试甲"},
              "attachments": [
                {"content_type": "voice", "url": "https://example.invalid/a.silk"},
                {"content_type": "image/png", "url": "http://example.invalid/photo.png"}
              ]
            }
            """.trimIndent(),
        )

        assertNotNull(event)
        assertTrue(event!!.images.isEmpty())
        assertTrue(event.hasUnsupportedAttachments)
    }

    @Test
    fun flagsBotAuthors() {
        val event = parse(
            QqInboundEventParser.EVENT_GROUP_AT,
            """
            {
              "id": "MSG_FAKE_6",
              "content": "hi",
              "group_openid": "GROUP_FAKE_1",
              "message_type": 0,
              "author": {"member_openid": "BOT_FAKE_1", "bot": true}
            }
            """.trimIndent(),
        )
        assertNotNull(event)
        assertTrue(event!!.fromBot)
    }

    private fun parse(eventName: String, json: String): QqInboundEvent? =
        QqInboundEventParser.parse(eventName, JsonParser.parseString(json))
}
