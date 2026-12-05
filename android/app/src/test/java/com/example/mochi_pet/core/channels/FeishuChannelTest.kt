package com.example.mochi_pet.core.channels

import org.junit.Assert.*
import org.junit.Test

class FeishuChannelTest {
    @Test fun `published pbbp2 binary fixture preserves uint64 IDs and unknown fields`() {
        // Required seq=1 log=2 service=3 method=1, type=event, payload={}, unknown field 10.
        val wire = byteArrayOf(8, 1, 16, 2, 24, 3, 32, 1, 42, 13, 10, 4, 116, 121, 112, 101,
            18, 5, 101, 118, 101, 110, 116, 66, 2, 123, 125, 80, 7)
        val frame = FeishuFrame.decode(wire)
        assertEquals("event", frame.headers["type"])
        assertEquals("{}", frame.payload.decodeToString())
        val largeId = frame.copy(seq = -1L)
        val roundTrip = FeishuFrame.decode(largeId.encode())
        assertEquals(-1L, roundTrip.seq)
        assertEquals(frame.headers, roundTrip.headers)
    }

    @Test fun `truncated oversized malformed and missing required protobuf fields fail closed`() {
        for (bytes in listOf(byteArrayOf(8), byteArrayOf(8, 1), byteArrayOf(0),
            byteArrayOf(8, -128, -128, -128, -128, -128, -128, -128, -128, -128, 2),
            ByteArray(MAX_CHANNEL_BODY + 1))) {
            assertTrue(runCatching { FeishuFrame.decode(bytes) }.isFailure)
        }
    }

    @Test fun `multipart reorders duplicate fragments but rejects conflicting content`() {
        val fragments = FeishuFragments()
        val first = FeishuFrame(headers = mapOf("message_id" to "fixture", "sum" to "2", "seq" to "1"),
            payload = "world".toByteArray())
        assertNull(fragments.accept(first))
        assertNull(fragments.accept(first))
        assertTrue(runCatching { fragments.accept(first.copy(payload = "different".toByteArray())) }.isFailure)
        val combined = fragments.accept(first.copy(headers = first.headers + ("seq" to "0"), payload = "hello ".toByteArray()))
        assertEquals("hello world", combined!!.decodeToString())
    }
}
