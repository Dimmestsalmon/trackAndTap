package com.trackandtap.core

import kotlin.test.*

class HostGameTest {
    private fun game(): HostGame = HostGame("session-a").also {
        repeat(4) { n -> assertEquals(EngineResult.Accepted, it.join("client-$n", "Player $n")) }
        assertEquals(EngineResult.Accepted, it.start())
    }

    @Test fun interleavedGuestUpdatesKeepEveryChange() {
        val game = game()
        repeat(500) { turn ->
            repeat(4) { seat ->
                assertEquals(EngineResult.Accepted, game.change("client-$seat", "$turn", seat, if (seat % 2 == 0) 1 else -1))
            }
        }
        assertEquals(listOf(540, -460, 540, -460), game.snapshot.totals)
        assertEquals(2005, game.snapshot.revision)
        assertTrue(game.snapshot.isValid())
    }

    @Test fun retriesApplyOnceAndIdsAreScopedToClients() {
        val game = game()
        game.change("client-0", "same", 0, -1)
        val revision = game.snapshot.revision
        game.change("client-0", "same", 0, -1)
        assertEquals(revision, game.snapshot.revision)
        game.change("client-1", "same", 1, -1)
        assertEquals(listOf(39, 39, 40, 40), game.snapshot.totals)
    }

    @Test fun invalidRequestsCannotChangeStateOrPoisonValidRetries() {
        val game = game()
        val before = game.snapshot
        assertIs<EngineResult.Rejected>(game.change("client-0", "request", 1, -1))
        assertIs<EngineResult.Rejected>(game.change("intruder", "request", 0, -1))
        assertIs<EngineResult.Rejected>(game.change("client-0", "request", 0, 101))
        assertIs<EngineResult.Rejected>(game.change("client-0", "request", 0, 0))
        assertEquals(before, game.snapshot)
        assertEquals(EngineResult.Accepted, game.change("client-0", "request", 0, -1))
        assertEquals(39, game.snapshot.totals[0])
    }

    @Test fun fullLobbyRejectsFifthPlayerAndDisconnectReleasesSeat() {
        val game = game()
        assertEquals("full", assertIs<EngineResult.Rejected>(game.join("fifth", "Fifth")).code)
        assertEquals("duplicate_client", assertIs<EngineResult.Rejected>(game.join("client-0", "Copy")).code)
        game.disconnect("client-2")
        assertEquals(EngineResult.Accepted, game.join("replacement", "Replacement"))
        assertEquals(2, game.snapshot.peers.single { it.id == "replacement" }.playerIndex)
        assertTrue(game.snapshot.started)
    }

    @Test fun startResetAndReassignmentStayConsistent() {
        val game = HostGame("session-a")
        assertEquals("no_players", assertIs<EngineResult.Rejected>(game.start()).code)
        game.join("one", "One"); game.join("two", "Two")
        assertIs<EngineResult.Rejected>(game.hostChange(0, 1))
        assertEquals("seat_taken", assertIs<EngineResult.Rejected>(game.assign("one", 1)).code)
        game.assign("one", 3)
        assertEquals(3, game.snapshot.peers.first { it.id == "one" }.playerIndex)
        game.start(); game.change("one", "tap", 3, -10)
        val revision = game.snapshot.revision
        game.reset()
        assertEquals(listOf(40, 40, 40, 40), game.snapshot.totals)
        assertFalse(game.snapshot.started)
        assertEquals(revision + 1, game.snapshot.revision)
        assertEquals(2, game.snapshot.peers.size)
        game.start(); game.change("one", "tap", 3, -10)
        assertEquals(40, game.snapshot.totals[3])
    }
}
