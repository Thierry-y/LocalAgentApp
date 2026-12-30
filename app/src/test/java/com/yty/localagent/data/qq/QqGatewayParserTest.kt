package com.yty.localagent.data.qq

import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QqGatewayParserTest {

    @Test
    fun parsesHelloWithNumericOrStringInterval() {
        val numeric = QqGatewayParser.parseFrame("""{"op":10,"d":{"heartbeat_interval":45000}}""")
        assertEquals(QqGatewayFrame.Hello(45_000L), numeric)

        val string = QqGatewayParser.parseFrame("""{"op":10,"d":{"heartbeat_interval":"30000"}}""")
        assertEquals(QqGatewayFrame.Hello(30_000L), string)
    }

    @Test
    fun parsesReadyDispatch() {
        val frame = QqGatewayParser.parseFrame(
            """{"op":0,"s":7,"t":"READY","d":{"session_id":"SESSION_FAKE","user":{"id":"BOT_FAKE"}}}""",
        )
        assertTrue(frame is QqGatewayFrame.Dispatch)
        frame as QqGatewayFrame.Dispatch
        assertEquals("READY", frame.eventName)
        assertEquals(7L, frame.sequence)
        val data = frame.data as JsonObject
        assertEquals("SESSION_FAKE", data.get("session_id").asString)
    }

    @Test
    fun parsesHeartbeatAckAndInvalidSession() {
        assertEquals(QqGatewayFrame.HeartbeatAck, QqGatewayParser.parseFrame("""{"op":11}"""))
        assertEquals(
            QqGatewayFrame.InvalidSession(true),
            QqGatewayParser.parseFrame("""{"op":9,"d":true}"""),
        )
        assertEquals(
            QqGatewayFrame.Heartbeat,
            QqGatewayParser.parseFrame("""{"op":1,"d":3}"""),
        )
    }

    @Test
    fun malformedOrUnknownFramesAreIgnored() {
        assertEquals(QqGatewayFrame.Unknown(-1), QqGatewayParser.parseFrame("not json"))
        assertEquals(QqGatewayFrame.Unknown(99), QqGatewayParser.parseFrame("""{"op":99}"""))
        val dispatchWithoutName = QqGatewayParser.parseFrame("""{"op":0,"s":1,"d":{}}""")
        assertTrue(dispatchWithoutName is QqGatewayFrame.Unknown)
        assertEquals(QqGatewayFrame.Unknown(-1), QqGatewayParser.parseFrame(""))
    }

    @Test
    fun resumedDispatchMayHaveStringData() {
        val frame = QqGatewayParser.parseFrame("""{"op":0,"s":8,"t":"RESUMED","d":""}""")
        assertTrue(frame is QqGatewayFrame.Dispatch)
        frame as QqGatewayFrame.Dispatch
        assertEquals("RESUMED", frame.eventName)
        assertEquals(8L, frame.sequence)
        assertTrue(frame.data.isJsonPrimitive)
    }

    @Test
    fun resumeDispatchWithoutSequenceStillParses() {
        val frame = QqGatewayParser.parseFrame("""{"op":0,"t":"RESUMED","d":""}""")
        assertTrue(frame is QqGatewayFrame.Dispatch)
        assertNull((frame as QqGatewayFrame.Dispatch).sequence)
    }
}
