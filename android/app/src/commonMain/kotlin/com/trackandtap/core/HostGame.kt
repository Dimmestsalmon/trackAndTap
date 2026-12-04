package com.trackandtap.core

sealed interface EngineResult {
    data object Accepted : EngineResult
    data class Rejected(val code: String, val message: String) : EngineResult
}

/** Pure host-authoritative rules. The session serializes access to this engine. */
class HostGame(sessionId: String) {
    var snapshot: GameSnapshot = GameSnapshot(sessionId = sessionId)
        private set
    private val processedRequests = LinkedHashSet<Pair<String, String>>()

    init { require(sessionId.isNotBlank() && sessionId.length <= 128) }

    fun join(id: String, name: String): EngineResult {
        if (id.isBlank() || id.length > 128 || name.isBlank() || name.length > 64)
            return reject("invalid_hello", "Choose a player name of 1 to 64 characters.")
        if (snapshot.peers.any { it.id == id })
            return reject("duplicate_client", "This player is already connected.")
        val seat = (0..3).firstOrNull { seat -> snapshot.peers.none { it.playerIndex == seat } }
            ?: return reject("full", "This game already has four players.")
        return update { copy(peers = peers + Peer(id, name.trim(), seat)) }
    }

    fun disconnect(id: String) {
        if (snapshot.peers.any { it.id == id }) update { copy(peers = peers.filterNot { it.id == id }) }
    }

    fun change(id: String, requestId: String, index: Int, delta: Int): EngineResult {
        val peer = snapshot.peers.firstOrNull { it.id == id }
            ?: return reject("not_connected", "Join a game first.")
        if (peer.playerIndex != index) return reject("unauthorized", "You may change only your assigned seat.")
        if (requestId.isBlank() || requestId.length > 128)
            return reject("invalid_request", "A request ID is required.")
        val key = id to requestId
        if (key in processedRequests) return EngineResult.Accepted
        val result = hostChange(index, delta)
        if (result == EngineResult.Accepted) {
            processedRequests += key
            if (processedRequests.size > 2048) processedRequests.remove(processedRequests.first())
        }
        return result
    }

    fun hostChange(index: Int, delta: Int): EngineResult {
        if (!snapshot.started) return reject("not_started", "Wait for the host to start the game.")
        if (index !in 0..3) return reject("invalid_player", "That seat does not exist.")
        if (delta == 0 || delta !in -100..100) return reject("invalid_delta", "Life changes must be between -100 and 100, excluding zero.")
        val total = snapshot.totals[index].toLong() + delta
        if (total !in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong())
            return reject("overflow", "The life total is outside the supported range.")
        return update { copy(totals = totals.mapIndexed { seat, life -> if (seat == index) total.toInt() else life }) }
    }

    fun assign(id: String, index: Int): EngineResult {
        val peer = snapshot.peers.firstOrNull { it.id == id }
            ?: return reject("not_connected", "That player has disconnected.")
        if (index !in 0..3) return reject("invalid_player", "That seat does not exist.")
        if (snapshot.peers.any { it.id != id && it.playerIndex == index })
            return reject("seat_taken", "That seat is already assigned.")
        if (peer.playerIndex == index) return EngineResult.Accepted
        return update { copy(peers = peers.map { if (it.id == id) it.copy(playerIndex = index) else it }) }
    }

    fun start(): EngineResult {
        if (snapshot.started) return EngineResult.Accepted
        if (snapshot.peers.isEmpty()) return reject("no_players", "At least one player must join before starting.")
        return update { copy(started = true) }
    }

    fun reset(): EngineResult = update { copy(totals = listOf(40, 40, 40, 40), started = false) }

    private fun update(change: GameSnapshot.() -> GameSnapshot): EngineResult {
        if (snapshot.revision == Int.MAX_VALUE) return reject("overflow", "Create a new game to continue.")
        snapshot = snapshot.change().copy(revision = snapshot.revision + 1)
        return EngineResult.Accepted
    }

    private fun reject(code: String, message: String) = EngineResult.Rejected(code, message)
}
