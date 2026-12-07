package com.yty.localagent.data.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SmsHasherTest {

    @Test
    fun hash_isStableForSameMessage() {
        val first = SmsHasher.hash("+10000000000", "hello", 1_700_000_000_000L)
        val second = SmsHasher.hash("+10000000000", "hello", 1_700_000_000_000L)

        assertEquals(first, second)
        assertEquals(64, first.length)
    }

    @Test
    fun hash_changesWithAnyPartOfTheMessage() {
        val base = SmsHasher.hash("+10000000000", "hello", 1_700_000_000_000L)

        assertNotEquals(base, SmsHasher.hash("+10000000001", "hello", 1_700_000_000_000L))
        assertNotEquals(base, SmsHasher.hash("+10000000000", "hello!", 1_700_000_000_000L))
        assertNotEquals(base, SmsHasher.hash("+10000000000", "hello", 1_700_000_000_001L))
    }

    @Test
    fun entityId_isDerivedFromRawHash() {
        val raw = RawSms(
            externalId = 42L,
            threadId = "7",
            address = "+10000000000",
            body = "hello",
            date = 1_700_000_000_000L,
            type = 1,
            read = false,
        )

        val entity = raw.toEntity()

        assertEquals("sms:${raw.rawHash}", entity.id)
        assertEquals(raw.rawHash, entity.rawHash)
        assertEquals("7", entity.threadId)
        assertEquals(42L, entity.externalId)
    }
}
