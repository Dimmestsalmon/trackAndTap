package com.trackandtap.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

private var discoveryContext: Context? = null

/** Call once from the Android Application or Activity before creating GameSession. */
fun initializeDiscovery(context: Context) { discoveryContext = context.applicationContext }

actual fun createGameDiscovery(): GameDiscovery = AndroidDiscovery(discoveryContext)

actual fun localHostAddresses(): List<String> = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback && !it.name.startsWith("tun") }
        .flatMap { it.inetAddresses.toList() }
        .filter { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress }
        .mapNotNull { it.hostAddress }.distinct()
}.getOrDefault(emptyList())

@Suppress("DEPRECATION")
private class AndroidDiscovery(context: Context?) : GameDiscovery {
    private val manager = context?.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val handler = Handler(Looper.getMainLooper())
    private val mutableGames = MutableStateFlow<List<DiscoveredGame>>(emptyList())
    private val mutableError = MutableStateFlow<String?>(null)
    override val games = mutableGames.asStateFlow()
    override val error = mutableError.asStateFlow()
    private var generation = 0
    private var registration: NsdManager.RegistrationListener? = null
    private var browser: NsdManager.DiscoveryListener? = null
    private val pending = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    override fun advertise(name: String, port: Int) = onMain {
        stopOnMain()
        val nsd = manager ?: return@onMain unavailable()
        val token = generation
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                if (generation == token) unavailable()
            }
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
        }
        registration = listener
        runCatching {
            val info = NsdServiceInfo().apply { serviceName = name; serviceType = SERVICE_TYPE; setPort(port); setAttribute("version", "1") }
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure { unavailable() }
    }

    override fun browse() = onMain {
        stopOnMain()
        val nsd = manager ?: return@onMain unavailable()
        val token = generation
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { if (generation == token) unavailable() }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo) = onMain {
                if (generation != token || !serviceInfo.serviceType.startsWith("_tracktap._tcp")) return@onMain
                pending.addLast(serviceInfo)
                resolveNext(token)
            }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) = onMain {
                if (generation != token) return@onMain
                mutableGames.update { games -> games.filterNot { it.id == serviceInfo.serviceName } }
                pending.removeAll { it.serviceName == serviceInfo.serviceName }
            }
        }
        browser = listener
        runCatching { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }.onFailure { unavailable() }
    }

    private fun resolveNext(token: Int) {
        if (generation != token || resolving || pending.isEmpty()) return
        val info = pending.removeFirst()
        resolving = true
        try {
            manager?.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = onMain {
                    if (generation != token) return@onMain
                    resolving = false
                    resolveNext(token)
                }
                override fun onServiceResolved(serviceInfo: NsdServiceInfo) = onMain {
                    if (generation != token) return@onMain
                    resolving = false
                    val host = if (Build.VERSION.SDK_INT >= 34) {
                        serviceInfo.hostAddresses.firstOrNull { it is Inet4Address }?.hostAddress
                    } else serviceInfo.host?.takeIf { it is Inet4Address }?.hostAddress
                    if (host != null && serviceInfo.port in 1..65535) {
                        val game = DiscoveredGame(serviceInfo.serviceName, serviceInfo.serviceName, host, serviceInfo.port)
                        mutableGames.update { games -> (games.filterNot { it.id == game.id } + game).sortedBy { it.name.lowercase() } }
                    }
                    resolveNext(token)
                }
            })
        } catch (_: Exception) {
            resolving = false
            resolveNext(token)
        }
    }

    override fun stop() = onMain { stopOnMain() }

    private fun stopOnMain() {
        generation++
        registration?.let { runCatching { manager?.unregisterService(it) } }
        browser?.let { runCatching { manager?.stopServiceDiscovery(it) } }
        registration = null
        browser = null
        pending.clear()
        resolving = false
        mutableGames.value = emptyList()
        mutableError.value = null
    }

    private fun unavailable() { mutableError.value = "Automatic discovery is unavailable. Enter the host address to connect on the same network." }
    private fun onMain(block: () -> Unit) { if (Looper.myLooper() == Looper.getMainLooper()) block() else handler.post(block) }
}
