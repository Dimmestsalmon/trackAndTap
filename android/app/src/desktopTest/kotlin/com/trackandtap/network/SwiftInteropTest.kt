package com.trackandtap.network

import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assume.assumeTrue

/** Opt-in tests execute the actual Swift app connector alongside Kotlin sessions. */
class SwiftInteropTest {
    private class NoDiscovery : GameDiscovery {
        override val games = MutableStateFlow<List<DiscoveredGame>>(emptyList())
        override val error = MutableStateFlow<String?>(null)
        override fun advertise(name: String, port: Int) = Unit
        override fun browse() = Unit
        override fun stop() = Unit
    }
    private class Harness(binary: String, vararg args: String) : AutoCloseable {
        val process = ProcessBuilder(listOf(binary) + args).redirectErrorStream(true).start()
        val output = CopyOnWriteArrayList<String>()
        private val reader = thread(isDaemon = true) {
            process.inputStream.bufferedReader().useLines { lines -> lines.forEach { output += it } }
        }
        override fun close() {
            process.destroy()
            if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly()
            reader.join(1000)
        }
    }
    private fun harnessPath(): String {
        val path = System.getenv("TRACK_AND_TAP_SWIFT_HARNESS")
        assumeTrue("Set TRACK_AND_TAP_SWIFT_HARNESS to the compiled SwiftLANHarness to run cross-language checks", path != null && File(path).canExecute())
        return path!!
    }
    private suspend fun awaitState(condition: () -> Boolean) {
        withTimeout(20_000) { while (!condition()) delay(20) }
    }

    @Test fun kotlinHostSynchronizesSwiftAndKotlinGuestsTogether(): Unit = runBlocking {
        val binary = harnessPath()
        val host = GameSession(discovery = NoDiscovery())
        val kotlinGuest = GameSession(discovery = NoDiscovery())
        var swift: Harness? = null
        try {
            host.host("Kotlin host")
            awaitState { host.view.value.connected }
            swift = Harness(binary, "guest", "--address", "127.0.0.1:47652", "--delta", "-3", "--seconds", "8")
            awaitState { host.view.value.game.peers.size == 1 }
            kotlinGuest.join("127.0.0.1", name = "Kotlin Android-shaped guest")
            awaitState { kotlinGuest.view.value.connected && host.view.value.game.peers.size == 2 }
            host.startGame()
            awaitState { kotlinGuest.view.value.game.started }
            val seat = assertNotNull(kotlinGuest.view.value.assignedPlayerIndex)
            assertEquals(1, seat)
            kotlinGuest.changeLife(seat, -2)
            awaitState { host.view.value.game.totals == listOf(37, 38, 40, 40) }
            awaitState { kotlinGuest.view.value.game == host.view.value.game }
            assertTrue(swift.process.waitFor(15, TimeUnit.SECONDS), swift.output.joinToString("\n"))
            assertEquals(0, swift.process.exitValue(), swift.output.joinToString("\n"))
            assertTrue(swift.output.any { it.startsWith("PASS Swift guest") }, swift.output.joinToString("\n"))
        } finally { swift?.close(); kotlinGuest.close(); host.close() }
    }

    @Test fun swiftHostSynchronizesConcurrentKotlinGuests(): Unit = runBlocking {
        val binary = harnessPath()
        val one = GameSession(discovery = NoDiscovery())
        val two = GameSession(discovery = NoDiscovery())
        Harness(binary, "host", "--seconds", "30", "--players", "2").use { swift ->
            try {
                awaitState { swift.output.any { it.contains("Hosting on port") } }
                one.join("127.0.0.1", name = "Android one")
                awaitState { one.view.value.connected }
                two.join("127.0.0.1", name = "Android two")
                awaitState { one.view.value.game.started && two.view.value.game.started }
                val seatOne = assertNotNull(one.view.value.assignedPlayerIndex)
                val seatTwo = assertNotNull(two.view.value.assignedPlayerIndex)
                assertNotEquals(seatOne, seatTwo)
                coroutineScope {
                    launch { one.changeLife(seatOne, -4) }
                    launch { two.changeLife(seatTwo, -6) }
                }
                awaitState { one.view.value.game.totals[seatOne] == 36 && one.view.value.game.totals[seatTwo] == 34 }
                awaitState { one.view.value.game == two.view.value.game }
                // Remain idle beyond the heartbeat interval to catch ping/pong incompatibility.
                delay(6_000)
                assertTrue(one.view.value.connected, one.view.value.toString())
                assertTrue(two.view.value.connected, two.view.value.toString())
                assertEquals(one.view.value.game, two.view.value.game)
            } finally { one.close(); two.close() }
        }
    }
}
