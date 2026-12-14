package dev.omnibeam

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.net.*
import java.util.Locale
import kotlin.coroutines.resume

data class Found(val name: String, val kind: String, val host: String)

@Suppress("DEPRECATION")
suspend fun discover(ctx: Context, found: (Found) -> Unit) = coroutineScope {
    val nsd = ctx.getSystemService(NsdManager::class.java)
    val lock = ctx.getSystemService(WifiManager::class.java).createMulticastLock("omnibeam")
    val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    val pending = Channel<Pair<String, NsdServiceInfo>>(64)
    val services = mapOf("_androidtvremote2._tcp." to "Google TV", "_roku-ecp._tcp." to "Roku",
        "_mqtt._tcp." to "MQTT", "_lgsmarttv._tcp." to "LG webOS", "_samsungmsf._tcp." to "Samsung")
    lock.acquire()
    try {
        for ((service, kind) in services) {
            val listener = object : NsdManager.DiscoveryListener {
                override fun onServiceFound(info: NsdServiceInfo) { pending.trySend(kind to info) }
                override fun onServiceLost(info: NsdServiceInfo) {}
                override fun onDiscoveryStarted(type: String) {}
                override fun onDiscoveryStopped(type: String) {}
                override fun onStartDiscoveryFailed(type: String, code: Int) {}
                override fun onStopDiscoveryFailed(type: String, code: Int) {}
            }
            nsd.discoverServices(service, NsdManager.PROTOCOL_DNS_SD, listener)
            listeners.add(listener)
        }
        val resolver = launch {
            for ((kind, info) in pending) {
                val result = suspendCancellableCoroutine<NsdServiceInfo?> { c ->
                    nsd.resolveService(info, object : NsdManager.ResolveListener {
                        override fun onServiceResolved(s: NsdServiceInfo) { c.resume(s) }
                        override fun onResolveFailed(s: NsdServiceInfo, code: Int) { c.resume(null) }
                    })
                }
                val host = result?.host?.hostAddress ?: continue
                if (host.contains(':')) continue
                found(Found(result.serviceName, kind, if (kind == "MQTT") "tcp://$host:${result.port}" else host))
            }
        }
        try { withContext(Dispatchers.IO) { ssdp { item -> launch(Dispatchers.Main) { found(item) } } } }
        finally { resolver.cancel() }
    } finally {
        listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
        pending.close()
        lock.release()
    }
}

private suspend fun ssdp(found: (Found) -> Unit) {
    DatagramSocket().use { socket ->
        socket.soTimeout = 400
        val target = InetAddress.getByName("239.255.255.250")
        for (st in listOf("ssdp:all", "roku:ecp", "urn:lge-com:service:webos-second-screen:1")) {
            val msg = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $st\r\n\r\n".toByteArray()
            socket.send(DatagramPacket(msg, msg.size, target, 1900))
        }
        val end = android.os.SystemClock.elapsedRealtime() + 5500
        val data = ByteArray(8192)
        while (android.os.SystemClock.elapsedRealtime() < end) {
            currentCoroutineContext().ensureActive()
            val packet = DatagramPacket(data, data.size)
            try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
            val reply = String(data, 0, packet.length).lowercase(Locale.ROOT)
            val kind = when {
                "roku:ecp" in reply -> "Roku"
                "webos" in reply || "lge-com:service" in reply -> "LG webOS"
                "samsung" in reply -> "Samsung"
                else -> continue
            }
            found(Found(kind, kind, packet.address.hostAddress ?: continue))
        }
    }
}
