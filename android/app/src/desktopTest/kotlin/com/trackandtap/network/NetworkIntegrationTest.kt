package com.trackandtap.network

import com.trackandtap.core.*
import java.io.BufferedReader
import java.io.BufferedWriter
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

/** Exercises real TCP framing and concurrent guests, independent of platform discovery. */
class NetworkIntegrationTest {
    private class NoDiscovery : GameDiscovery {
        override val games = MutableStateFlow<List<DiscoveredGame>>(emptyList())
        override val error = MutableStateFlow<String?>(null)
        override fun advertise(name: String, port: Int) = Unit
        override fun browse() = Unit
        override fun stop() = Unit
    }

    private class RawPeer(port: Int, val id: String) : AutoCloseable {
        private val socket = Socket("127.0.0.1", port).apply { soTimeout = 15_000 }
        private val output: BufferedWriter = socket.getOutputStream().bufferedWriter()
        val latest = AtomicReference<WireMessage?>()
        val errors = ConcurrentLinkedQueue<WireMessage>()
        private val reader = thread(isDaemon = true, name = "raw-peer-$id") {
            runCatching {
                val input: BufferedReader = socket.getInputStream().bufferedReader()
                while (true) {
                    val line = input.readLine() ?: break
                    val message = WireCodec.decode(line)
                    when (message.type) {
                        "snapshot" -> latest.set(message)
                        "error" -> errors.add(message)
                        "ping" -> send(WireMessage(type = "pong"))
                    }
                }
            }
        }
        init { send(WireMessage(type = "hello", clientId = id, name = "Device $id")) }
        @Synchronized fun send(message: WireMessage) {
            output.write(WireCodec.encode(message)); output.newLine(); output.flush()
        }
        override fun close() { socket.close(); reader.join(1000) }
    }

    private suspend fun awaitState(condition: () -> Boolean) {
        withTimeout(15_000) { while (!condition()) delay(10) }
    }

    private fun unusedPort() = ServerSocket(0).use { it.localPort }

    @Test fun concurrentPortableClientsConvergeAndRejectInvalidRequests(): Unit = runBlocking {
        val port = unusedPort()
        val host = GameSession(port, NoDiscovery())
        val peers = mutableListOf<RawPeer>()
        try {
            host.host("Mixed platform table")
            awaitState { host.view.value.connected && !host.view.value.busy }
            repeat(4) { seat ->
                peers += RawPeer(port, if (seat % 2 == 0) "swift-$seat" else "android-$seat")
                awaitState { host.view.value.game.peers.size == seat + 1 }
            }
            host.startGame()
            awaitState { host.view.value.game.started }
            coroutineScope {
                peers.forEachIndexed { seat, peer -> launch(Dispatchers.IO) {
                    repeat(25) { request ->
                        peer.send(WireMessage(type = "change", requestId = "$seat-$request", playerIndex = seat, delta = -1))
                        delay(2)
                    }
                } }
            }
            awaitState { host.view.value.game.totals == listOf(15, 15, 15, 15) }
            val final = host.view.value.game
            awaitState { peers.all { it.latest.get()?.snapshot == final } }
            peers[0].send(WireMessage(type = "change", requestId = "0-0", playerIndex = 0, delta = -1))
            peers[0].send(WireMessage(type = "change", requestId = "forbidden", playerIndex = 1, delta = -1))
            awaitState { peers[0].errors.any { it.code == "unauthorized" } }
            assertEquals(final, host.view.value.game)
            RawPeer(port, "fifth").use { extra ->
                awaitState { extra.errors.any { it.code == "full" } }
                assertNull(extra.latest.get())
            }
            host.resetGame()
            awaitState { !host.view.value.game.started }
            val reset = host.view.value.game
            awaitState { peers.all { it.latest.get()?.snapshot == reset } }
            assertEquals(listOf(40, 40, 40, 40), reset.totals)
            assertEquals(4, reset.peers.size)
        } finally {
            peers.forEach { it.close() }
            host.close()
        }
    }

    @Test fun kotlinGuestReceivesLateJoinSnapshotAndHandlesHostLoss(): Unit = runBlocking {
        val port = unusedPort()
        val host = GameSession(port, NoDiscovery())
        val guest = GameSession(discovery = NoDiscovery())
        var first: RawPeer? = null
        try {
            host.host("Host")
            awaitState { host.view.value.connected }
            first = RawPeer(port, "swift-shaped-client")
            awaitState { host.view.value.game.peers.size == 1 }
            host.startGame()
            awaitState { host.view.value.game.started }
            host.changeLife(3, -7)
            awaitState { host.view.value.game.totals[3] == 33 }
            guest.join("127.0.0.1", port, "Kotlin guest")
            awaitState { guest.view.value.connected && guest.view.value.game.started }
            assertEquals(host.view.value.game, guest.view.value.game)
            val seat = assertNotNull(guest.view.value.assignedPlayerIndex)
            guest.changeLife(seat, -1)
            awaitState { host.view.value.game.totals[seat] == 39 }
            awaitState { guest.view.value.game == host.view.value.game }
            host.close()
            awaitState { !guest.view.value.connected && !guest.view.value.busy }
            assertFalse(guest.view.value.game.started)
            assertNotNull(guest.view.value.error)
        } finally {
            first?.close(); guest.close(); host.close()
        }
    }

    @Test fun disconnectReleasesSeatAndMalformedGuestCannotMutateGame(): Unit = runBlocking {
        val port = unusedPort()
        val host = GameSession(port, NoDiscovery())
        try {
            host.host("Host")
            awaitState { host.view.value.connected }
            RawPeer(port, "first").use { awaitState { host.view.value.game.peers.size == 1 } }
            awaitState { host.view.value.game.peers.isEmpty() }
            Socket("127.0.0.1", port).use { socket ->
                socket.getOutputStream().write("{invalid json}\n".toByteArray())
                socket.getOutputStream().flush()
                socket.soTimeout = 3000
                assertEquals(-1, socket.getInputStream().read())
            }
            RawPeer(port, "second").use { peer ->
                awaitState { peer.latest.get() != null }
                assertEquals(0, peer.latest.get()!!.playerIndex)
                assertEquals(listOf(40, 40, 40, 40), host.view.value.game.totals)
            }
        } finally { host.close() }
    }

    @Test fun leaveAndRehostReuseThePortWithAFreshSession(): Unit = runBlocking {
        val port = unusedPort()
        val host = GameSession(port, NoDiscovery())
        val guest = GameSession(discovery = NoDiscovery())
        try {
            host.host("First game")
            awaitState { host.view.value.connected }
            guest.join("127.0.0.1", port, "Guest")
            awaitState { guest.view.value.connected }
            val oldSession = host.view.value.game.sessionId
            host.startGame()
            awaitState { guest.view.value.game.started }
            host.changeLife(0, -10)
            awaitState { guest.view.value.game.totals[0] == 30 }
            host.leave()
            awaitState { host.view.value.role == SessionRole.NONE && !guest.view.value.connected }
            host.host("Second game")
            awaitState { host.view.value.connected }
            assertNotEquals(oldSession, host.view.value.game.sessionId)
            guest.join("127.0.0.1", port, "Guest again")
            awaitState { guest.view.value.connected }
            assertEquals(host.view.value.game, guest.view.value.game)
            assertEquals(listOf(40, 40, 40, 40), guest.view.value.game.totals)
            assertFalse(guest.view.value.game.started)
        } finally { guest.close(); host.close() }
    }

    @Test fun guestRejectsUnexpectedHostSessionChange(): Unit = runBlocking {
        val server = ServerSocket(0)
        val guest = GameSession(discovery = NoDiscovery())
        val ready = java.util.concurrent.CountDownLatch(1)
        val sendDifferentSession = java.util.concurrent.CountDownLatch(1)
        val fakeHost = thread(isDaemon = true) {
            server.use { listener -> listener.accept().use { socket ->
                val hello = WireCodec.decode(socket.getInputStream().bufferedReader().readLine())
                val output = socket.getOutputStream().bufferedWriter()
                val state = GameSnapshot(sessionId = "first-session", revision = 1,
                    peers = listOf(Peer(hello.clientId!!, "Guest", 0)))
                output.write(WireCodec.encode(WireMessage(type = "snapshot", snapshot = state, playerIndex = 0)) + "\n")
                output.flush()
                ready.countDown()
                sendDifferentSession.await(5, java.util.concurrent.TimeUnit.SECONDS)
                output.write(WireCodec.encode(WireMessage(type = "snapshot", snapshot = state.copy(sessionId = "different-session", revision = 2), playerIndex = 0)) + "\n")
                output.flush()
                Thread.sleep(100)
            } }
        }
        try {
            guest.join("127.0.0.1", server.localPort, "Guest")
            awaitState { guest.view.value.connected }
            assertEquals("first-session", guest.view.value.game.sessionId)
            sendDifferentSession.countDown()
            awaitState { !guest.view.value.connected && !guest.view.value.busy }
            assertNotNull(guest.view.value.error)
            assertFalse(guest.view.value.game.started)
        } finally {
            sendDifferentSession.countDown(); guest.close(); server.close(); fakeHost.join(1000)
        }
    }

}
