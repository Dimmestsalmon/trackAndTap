package com.trackandtap.network

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.atomic.AtomicLong
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceInfo
import javax.jmdns.ServiceListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

actual fun createGameDiscovery(): GameDiscovery = DesktopDiscovery()

private fun networkAddresses(): List<InetAddress> = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback && !it.name.startsWith("utun") && !it.name.startsWith("awdl") }
        .flatMap { it.inetAddresses.toList() }
        .filter { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress }
}.getOrDefault(emptyList())

actual fun localHostAddresses(): List<String> = networkAddresses().mapNotNull { it.hostAddress }.distinct()

private class DesktopDiscovery : GameDiscovery {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val generation = AtomicLong()
    private val services = mutableListOf<JmDNS>()
    private val mutableGames = MutableStateFlow<List<DiscoveredGame>>(emptyList())
    private val mutableError = MutableStateFlow<String?>(null)
    override val games = mutableGames.asStateFlow()
    override val error = mutableError.asStateFlow()

    override fun advertise(name: String, port: Int) = start { mdns, _ ->
        mdns.registerService(ServiceInfo.create(TYPE, name, port, 0, 0, mapOf("version" to "1")))
    }

    override fun browse() = start { mdns, token ->
        mdns.addServiceListener(TYPE, object : ServiceListener {
            override fun serviceAdded(event: ServiceEvent) { mdns.requestServiceInfo(event.type, event.name, true) }
            override fun serviceRemoved(event: ServiceEvent) {
                if (generation.get() != token) return
                val id = event.type + event.name
                mutableGames.update { games -> games.filterNot { it.id == id } }
            }
            override fun serviceResolved(event: ServiceEvent) {
                if (generation.get() != token) return
                val host = event.info.inet4Addresses.firstOrNull()?.hostAddress ?: return
                val game = DiscoveredGame(event.type + event.name, event.name, host, event.info.port)
                mutableGames.update { games -> (games.filterNot { it.id == game.id } + game).sortedBy { it.name.lowercase() } }
            }
        })
    }

    private fun start(configure: (JmDNS, Long) -> Unit) {
        stop()
        val token = generation.get()
        scope.launch {
            val addresses = networkAddresses()
            if (addresses.isEmpty()) {
                mutableError.value = "No local network found. Connect to Wi-Fi, or enter a host address manually."
                return@launch
            }
            addresses.forEach { address ->
                try {
                    val mdns = JmDNS.create(address)
                    val keep = synchronized(services) {
                        if (generation.get() == token) { services += mdns; true } else false
                    }
                    if (keep) configure(mdns, token) else mdns.close()
                } catch (exception: Exception) {
                    if (generation.get() == token) mutableError.value = "Automatic discovery is unavailable: ${exception.message ?: "network error"}. You can enter the host address manually."
                }
            }
        }
    }

    override fun stop() {
        generation.incrementAndGet()
        mutableGames.value = emptyList()
        mutableError.value = null
        val old = synchronized(services) { services.toList().also { services.clear() } }
        scope.launch { old.forEach { runCatching { it.unregisterAllServices(); it.close() } } }
    }

    override fun close() {
        stop()
        // Allow already queued JmDNS shutdowns to finish without blocking the UI thread.
    }

    private companion object { const val TYPE = "_tracktap._tcp.local." }
}
