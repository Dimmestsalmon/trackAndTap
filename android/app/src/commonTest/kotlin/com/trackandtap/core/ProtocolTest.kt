package com.trackandtap.core

import kotlin.test.*

class ProtocolTest {
    @Test fun swiftCompatibleMessagesDecodeAndRoundTrip() {
        val hello = WireCodec.decode("""{"version":1,"type":"hello","clientId":"ios-client","name":"iPhone"}""")
        assertEquals("ios-client", hello.clientId)
        val snapshot = WireMessage(type = "snapshot", playerIndex = 2, snapshot = GameSnapshot(
            sessionId = "swift-host", revision = 7, totals = listOf(39, 40, 41, -2), started = true,
            peers = listOf(Peer("ios-client", "iPhone", 2)),
        ))
        assertEquals(snapshot, WireCodec.decode(WireCodec.encode(snapshot)))
    }

    @Test fun protocolLimitsAndVersionAreEnforced() {
        assertFails { WireCodec.decode("""{"version":2,"type":"hello"}""") }
        assertFails { WireCodec.decode("{}") }
        assertFails { WireCodec.decode("""{"type":"hello"}""" + "\n") }
        assertFails { WireCodec.decode("x".repeat(MAX_MESSAGE_BYTES + 1)) }
    }

    @Test fun snapshotRejectsAmbiguousOrInvalidSeatAssignments() {
        val valid = GameSnapshot(sessionId = "game", peers = listOf(Peer("one", "One", 0)))
        assertTrue(valid.isValid())
        assertFalse(valid.copy(peers = valid.peers + Peer("two", "Two", 0)).isValid())
        assertFalse(valid.copy(peers = valid.peers + Peer("one", "One again", 1)).isValid())
        assertFalse(valid.copy(totals = listOf(40)).isValid())
        assertFalse(valid.copy(revision = -1).isValid())
    }
}
