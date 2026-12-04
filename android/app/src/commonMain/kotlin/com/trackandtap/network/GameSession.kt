package com.trackandtap.network

import com.trackandtap.core.EngineResult
import com.trackandtap.core.GameSnapshot
import com.trackandtap.core.HostGame
import com.trackandtap.core.WireCodec
import com.trackandtap.core.WireMessage
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.ServerSocket
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.readUTF8Line
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlin.random.Random

enum class SessionRole { NONE, HOST, GUEST }

data class SessionView(
    val role: SessionRole = SessionRole.NONE,
    val status: String = "Ready",
    val game: GameSnapshot = GameSnapshot(),
    val assignedPlayerIndex: Int? = null,
    val connected: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
    val address: String = "",
)

/** One host owns all game mutations. Each socket has a bounded, ordered write queue. */
class GameSession(
    private val port: Int = DEFAULT_PORT,
    private val discovery: GameDiscovery = createGameDiscovery(),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lifecycle = Mutex()
    private val active = MutableStateFlow<Run?>(null)
    private val mutableView = MutableStateFlow(SessionView())
    val view: StateFlow<SessionView> = mutableView.asStateFlow()
    val discoveredGames: StateFlow<List<DiscoveredGame>> = discovery.games

    private class Link(val socket: Socket, val id: String) {
        val outgoing = Channel<WireMessage>(64)
        fun send(message: WireMessage) {
            if (outgoing.trySend(message).isFailure) socket.close()
        }
        fun close() {
            outgoing.close()
            socket.close()
        }
    }

    private class Run(parent: Job?, val role: SessionRole, val engine: HostGame? = null) {
        val scope = CoroutineScope(SupervisorJob(parent) + Dispatchers.Default)
        val selector = SelectorManager(Dispatchers.Default)
        val mutex = Mutex()
        val links = mutableMapOf<String, Link>()
        val sockets = MutableStateFlow<Set<Socket>>(emptySet())
        var server: ServerSocket? = null
        var host: Link? = null
        fun close() {
            scope.cancel()
            server?.close()
            sockets.value.forEach { it.close() }
            selector.close()
        }
    }

    init {
        scope.launch {
            discovery.error.collect { error ->
                if (error != null) mutableView.update { it.copy(error = error) }
            }
        }
    }

    fun host(name: String) {
        scope.launch {
            lifecycle.withLock {
                stopCurrent()
                val run = Run(scope.coroutineContext[Job], SessionRole.HOST, HostGame(newID()))
                active.value = run
                mutableView.value = SessionView(role = SessionRole.HOST, status = "Starting game host…", busy = true, game = run.engine!!.snapshot)
                run.scope.launch { runHost(run, name.trim().ifEmpty { "Track & Tap" }.take(64)) }
            }
        }
    }

    fun browse() {
        scope.launch {
            lifecycle.withLock {
                if (active.value == null) {
                    mutableView.value = SessionView(role = SessionRole.GUEST, status = "Looking for games on your network…")
                    discovery.browse()
                }
            }
        }
    }

    fun join(game: DiscoveredGame, name: String) = join(game.host, game.port, name)

    fun join(host: String, port: Int = DEFAULT_PORT, name: String) {
        scope.launch {
            lifecycle.withLock {
                stopCurrent()
                if (host.isBlank() || port !in 1..65535) {
                    mutableView.value = SessionView(role = SessionRole.GUEST, status = "Enter a valid host and port", error = "Enter the host address and a port between 1 and 65535.")
                    return@withLock
                }
                val run = Run(scope.coroutineContext[Job], SessionRole.GUEST)
                active.value = run
                mutableView.value = SessionView(role = SessionRole.GUEST, status = "Connecting…", busy = true, address = "$host:$port")
                run.scope.launch { runGuest(run, host.trim().removeSurrounding("[", "]"), port, name.trim().ifEmpty { "Player" }.take(64)) }
            }
        }
    }

    fun changeLife(index: Int, delta: Int) {
        val run = active.value ?: return
        run.scope.launch {
            run.mutex.withLock {
                if (active.value !== run) return@withLock
                if (run.role == SessionRole.HOST) {
                    when (val result = run.engine!!.hostChange(index, delta)) {
                        EngineResult.Accepted -> publishHost(run)
                        is EngineResult.Rejected -> showError(run, result.message)
                    }
                } else if (view.value.connected && view.value.game.started && index == view.value.assignedPlayerIndex) {
                    run.host?.send(WireMessage(type = "change", requestId = newID(), playerIndex = index, delta = delta))
                }
            }
        }
    }

    fun assign(clientId: String, index: Int) = hostOperation { it.assign(clientId, index) }
    fun startGame() = hostOperation { it.start() }
    fun resetGame() = hostOperation { it.reset() }

    private fun hostOperation(operation: (HostGame) -> EngineResult) {
        val run = active.value?.takeIf { it.role == SessionRole.HOST } ?: return
        run.scope.launch {
            run.mutex.withLock {
                if (active.value !== run) return@withLock
                when (val result = operation(run.engine!!)) {
                    EngineResult.Accepted -> publishHost(run)
                    is EngineResult.Rejected -> showError(run, result.message)
                }
            }
        }
    }

    fun clearError() { mutableView.update { it.copy(error = null) } }

    fun leave() {
        scope.launch {
            lifecycle.withLock {
                stopCurrent()
                mutableView.value = SessionView()
            }
        }
    }

    fun close() {
        active.value?.close()
        active.value = null
        discovery.close()
        scope.cancel()
    }

    private fun stopCurrent() {
        val previous = active.value
        active.value = null
        previous?.close()
        discovery.stop()
    }

    private suspend fun runHost(run: Run, name: String) {
        try {
            val server = aSocket(run.selector).tcp().bind("0.0.0.0", port) { reuseAddress = true }
            run.server = server
            if (active.value !== run) { server.close(); return }
            val boundPort = (server.localAddress as io.ktor.network.sockets.InetSocketAddress).port
            val addresses = runCatching { localHostAddresses() }.getOrDefault(emptyList())
            update(run) { it.copy(busy = false, connected = true, status = "Waiting for players", address = addresses.joinToString("  •  ") { address -> "$address:$boundPort" }.ifEmpty { "Port $boundPort" }) }
            discovery.advertise(name, boundPort)
            while (true) {
                val socket = server.accept()
                if (run.sockets.value.size >= 16) {
                    socket.close()
                    continue
                }
                run.sockets.update { it + socket }
                run.scope.launch { serveGuest(run, socket) }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            update(run) { it.copy(busy = false, connected = false, game = it.game.copy(started = false), status = "Could not host game", error = error.message ?: "Unable to open the host port.") }
            run.close()
        } finally {
            run.server?.close()
        }
    }

    private suspend fun serveGuest(run: Run, socket: Socket) {
        var link: Link? = null
        var writer: Job? = null
        var heartbeat: Job? = null
        try {
            val input = socket.openReadChannel()
            val output = socket.openWriteChannel(autoFlush = true)
            val firstLine = withTimeout(8_000) { input.readUTF8Line(MAX_LINE) } ?: return
            val hello = WireCodec.decode(firstLine)
            if (hello.version != 1 || hello.type != "hello" || hello.clientId.isNullOrBlank() || hello.clientId.length > 128 || hello.name.isNullOrBlank() || hello.name.length > 64) {
                output.writeStringUtf8(WireCodec.encode(WireMessage(type = "error", code = "protocol", message = "Expected a version 1 hello message.")) + "\n")
                return
            }
            val candidate = Link(socket, hello.clientId)
            link = candidate
            val accepted = run.mutex.withLock {
                if (active.value !== run) false
                else if (run.links.containsKey(candidate.id)) {
                    candidate.send(WireMessage(type = "error", code = "duplicate_client", message = "This player is already connected."))
                    false
                } else when (val result = run.engine!!.join(candidate.id, hello.name)) {
                    EngineResult.Accepted -> {
                        run.links[candidate.id] = candidate
                        publishHost(run)
                        true
                    }
                    is EngineResult.Rejected -> {
                        candidate.send(WireMessage(type = "error", code = result.code, message = result.message))
                        false
                    }
                }
            }
            if (!accepted) {
                val rejection = candidate.outgoing.tryReceive().getOrNull()
                if (rejection != null) output.writeStringUtf8(WireCodec.encode(rejection) + "\n")
                return
            }
            writer = run.scope.launch {
                try {
                    for (message in candidate.outgoing) output.writeStringUtf8(WireCodec.encode(message) + "\n")
                } finally { socket.close() }
            }
            heartbeat = run.scope.launch {
                while (true) { delay(5_000); candidate.send(WireMessage(type = "ping")) }
            }
            while (true) {
                val line = withTimeout(25_000) { input.readUTF8Line(MAX_LINE) } ?: break
                val message = WireCodec.decode(line)
                if (message.version != 1) { candidate.send(WireMessage(type = "error", code = "version", message = "Unsupported protocol version.")); break }
                when (message.type) {
                    "ping" -> candidate.send(WireMessage(type = "pong"))
                    "pong" -> Unit
                    "leave" -> break
                    "change" -> run.mutex.withLock {
                        if (active.value !== run || run.links[candidate.id] !== candidate) return@withLock
                        val result = if (message.requestId == null || message.playerIndex == null || message.delta == null) {
                            EngineResult.Rejected("invalid_request", "Missing life change fields.")
                        } else run.engine!!.change(candidate.id, message.requestId, message.playerIndex, message.delta)
                        when (result) {
                            EngineResult.Accepted -> publishHost(run)
                            is EngineResult.Rejected -> candidate.send(WireMessage(type = "error", code = result.code, message = result.message))
                        }
                    }
                    else -> candidate.send(WireMessage(type = "error", code = "message_type", message = "Guests may only request life changes."))
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A malformed, timed out, or closed guest connection cannot mutate the game.
        } finally {
            heartbeat?.cancel()
            writer?.cancel()
            link?.close()
            socket.close()
            run.sockets.update { it - socket }
            val departed = link
            if (departed != null) {
                run.mutex.withLock {
                    if (run.links[departed.id] === departed) {
                        run.links.remove(departed.id)
                        run.engine!!.disconnect(departed.id)
                        if (active.value === run) publishHost(run)
                    }
                }
            }
        }
    }

    private suspend fun runGuest(run: Run, address: String, port: Int, name: String) {
        var writer: Job? = null
        var heartbeat: Job? = null
        try {
            val socket = withTimeout(10_000) { aSocket(run.selector).tcp().connect(address, port) }
            run.sockets.update { it + socket }
            val input = socket.openReadChannel()
            val output = socket.openWriteChannel(autoFlush = true)
            val link = Link(socket, newID())
            run.host = link
            writer = run.scope.launch {
                try {
                    for (message in link.outgoing) output.writeStringUtf8(WireCodec.encode(message) + "\n")
                } finally { socket.close() }
            }
            link.send(WireMessage(type = "hello", clientId = link.id, name = name))
            heartbeat = run.scope.launch {
                while (true) { delay(5_000); link.send(WireMessage(type = "ping")) }
            }
            var sessionId: String? = null
            var revision = -1
            while (true) {
                val line = withTimeout(if (sessionId == null) 10_000L else 25_000L) { input.readUTF8Line(MAX_LINE) } ?: break
                val message = WireCodec.decode(line)
                require(message.version == 1) { "This host uses an unsupported protocol version." }
                when (message.type) {
                    "ping" -> link.send(WireMessage(type = "pong"))
                    "pong" -> Unit
                    "error" -> showError(run, message.message ?: "The host rejected the request.")
                    "snapshot" -> {
                        val snapshot = message.snapshot ?: error("Host sent an empty game state.")
                        require(snapshot.isValid()) { "Invalid host game state." }
                        require(sessionId == null || snapshot.sessionId == sessionId) { "The host changed game sessions. Please reconnect." }
                        val seat = snapshot.peers.firstOrNull { it.id == link.id }?.playerIndex
                        require(seat != null && message.playerIndex == seat) { "The host did not assign your player seat." }
                        if (snapshot.revision < revision) continue
                        sessionId = snapshot.sessionId
                        revision = snapshot.revision
                        update(run) { it.copy(game = snapshot, assignedPlayerIndex = seat, connected = true, busy = false, status = if (snapshot.started) "Connected · Player ${seat + 1}" else "Connected. Waiting for the host…") }
                    }
                    else -> error("The host sent an unsupported message.")
                }
            }
            update(run) { it.copy(connected = false, busy = false, game = it.game.copy(started = false), assignedPlayerIndex = null, status = "Host disconnected", error = it.error ?: "The host ended the connection. Join a game to reconnect.") }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            update(run) { it.copy(connected = false, busy = false, game = it.game.copy(started = false), assignedPlayerIndex = null, status = "Disconnected", error = error.message ?: "Could not connect to the host. Check that both devices use the same network.") }
        } finally {
            heartbeat?.cancel()
            writer?.cancel()
            run.host?.close()
            run.sockets.value.forEach { it.close() }
        }
    }

    /** Must be called while holding the run mutex. */
    private fun publishHost(run: Run) {
        val snapshot = run.engine!!.snapshot
        update(run) { it.copy(game = snapshot, connected = true, busy = false, status = if (snapshot.started) "Hosting · ${snapshot.peers.size} players" else "${snapshot.peers.size} of 4 players joined") }
        run.links.forEach { (id, link) ->
            val seat = snapshot.peers.firstOrNull { it.id == id }?.playerIndex
            link.send(WireMessage(type = "snapshot", snapshot = snapshot, playerIndex = seat))
        }
    }

    private fun showError(run: Run, message: String) = update(run) { it.copy(error = message) }
    private fun update(run: Run, transform: (SessionView) -> SessionView) {
        mutableView.update { current -> if (active.value === run) transform(current) else current }
    }

    private companion object {
        const val MAX_LINE = 16 * 1024
        fun newID(): String = Random.nextBytes(16).joinToString("") { it.toUByte().toString(16).padStart(2, '0') }
    }
}
