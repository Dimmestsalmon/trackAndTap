package com.trackandtap.network

import kotlinx.coroutines.flow.StateFlow

const val DEFAULT_PORT = 47652
const val SERVICE_TYPE = "_tracktap._tcp."

data class DiscoveredGame(val id: String, val name: String, val host: String, val port: Int)

/** Discovery is an optional convenience; direct TCP connections remain available. */
interface GameDiscovery {
    val games: StateFlow<List<DiscoveredGame>>
    val error: StateFlow<String?>
    fun advertise(name: String, port: Int)
    fun browse()
    fun stop()
    fun close() = stop()
}

expect fun createGameDiscovery(): GameDiscovery
expect fun localHostAddresses(): List<String>
