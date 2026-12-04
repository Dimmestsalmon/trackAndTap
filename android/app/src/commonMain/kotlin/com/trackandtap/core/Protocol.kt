package com.trackandtap.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val PROTOCOL_VERSION = 1
const val GAME_PORT = 47652
const val MAX_MESSAGE_BYTES = 16_384

@Serializable
data class Peer(val id: String, val name: String, val playerIndex: Int)

@Serializable
data class GameSnapshot(
    val sessionId: String = "",
    val revision: Int = 0,
    val totals: List<Int> = listOf(40, 40, 40, 40),
    val started: Boolean = false,
    val peers: List<Peer> = emptyList(),
) {
    fun isValid(): Boolean = sessionId.isNotBlank() && sessionId.length <= 128 &&
        revision >= 0 && totals.size == 4 && peers.size <= 4 &&
        peers.all { it.id.isNotBlank() && it.id.length <= 128 && it.name.isNotBlank() &&
            it.name.length <= 64 && it.playerIndex in 0..3 } &&
        peers.map { it.id }.distinct().size == peers.size &&
        peers.map { it.playerIndex }.distinct().size == peers.size
}

/** A portable, versioned JSON object. Each object occupies one UTF-8 TCP line. */
@Serializable
data class WireMessage(
    val version: Int = PROTOCOL_VERSION,
    val type: String,
    val clientId: String? = null,
    val name: String? = null,
    val requestId: String? = null,
    val playerIndex: Int? = null,
    val delta: Int? = null,
    val snapshot: GameSnapshot? = null,
    val code: String? = null,
    val message: String? = null,
)

object WireCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    fun encode(message: WireMessage): String = json.encodeToString(WireMessage.serializer(), message).also {
        require(it.encodeToByteArray().size <= MAX_MESSAGE_BYTES) { "Message is too large" }
    }

    fun decode(line: String): WireMessage {
        require(line.encodeToByteArray().size <= MAX_MESSAGE_BYTES) { "Message is too large" }
        require(!line.contains('\n') && !line.contains('\r')) { "Expected one JSON line" }
        return json.decodeFromString(WireMessage.serializer(), line).also {
            require(it.version == PROTOCOL_VERSION) { "Unsupported protocol version" }
            require(it.type.length in 1..32) { "Invalid message type" }
        }
    }
}
