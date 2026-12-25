package nanbin.boost.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.UUID
import kotlin.random.Random

/** A hub found on the local network. */
data class DiscoveredHub(
    val deviceId: String?,
    val name: String,
    val host: String,
    val port: Int,
    val source: String,
) {
    val key: String get() = host + ":" + port
}

/**
 * PROTOCOL 5: discovery only finds candidates, it never authenticates.
 *
 * mDNS is tried first, the UDP broadcast fallback second. Every announce is
 * matched against the nonce of this scan, so stale answers are ignored.
 */
class HubDiscovery(private val context: Context) {

    suspend fun discover(): List<DiscoveredHub> {
        val mdns = runCatching { mdnsScan(3_000) }.getOrDefault(emptyList())
        val udp = runCatching { udpScan(2_000) }.getOrDefault(emptyList())
        // Prefer the candidate carrying a hub identity (mDNS may not expose TXT
        // attributes on every OEM NsdManager implementation; UDP announce does).
        val merged = LinkedHashMap<String, DiscoveredHub>()
        for (item in mdns + udp) {
            val key = item.host + ":" + item.port
            val old = merged[key]
            if (old == null || (old.deviceId == null && item.deviceId != null)) merged[key] = item
        }
        return merged.values.toList()
    }

    /** PROTOCOL 5.1: browse the _dsh-remote._tcp domain. */
    suspend fun mdnsScan(timeoutMs: Long): List<DiscoveredHub> = withContext(Dispatchers.IO) {
        val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return@withContext emptyList()
        val found = LinkedHashMap<String, DiscoveredHub>()
        val latch = java.util.concurrent.CountDownLatch(1)

        val resolveListener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo?, errorCode: Int) = Unit

            override fun onServiceResolved(info: NsdServiceInfo?) {
                val resolved = info ?: return
                val host = resolved.host?.hostAddress ?: return
                val txt = resolved.attributes ?: emptyMap()
                fun text(key: String): String? = txt[key]?.toString(Charsets.UTF_8)
                found[host + ":" + resolved.port] = DiscoveredHub(
                    deviceId = text("deviceId"),
                    name = text("name") ?: resolved.serviceName ?: "",
                    host = host,
                    port = resolved.port,
                    source = "mdns",
                )
            }
        }

        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String?) = Unit
            override fun onDiscoveryStopped(serviceType: String?) = Unit
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
                latch.countDown()
            }

            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo?) {
                val info = serviceInfo ?: return
                if (info.serviceType.contains(SERVICE_TYPE)) {
                    nsd.resolveService(info, resolveListener)
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo?) = Unit
        }

        nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
        latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        runCatching { nsd.stopServiceDiscovery(discoveryListener) }
        found.values.toList()
    }

    /** PROTOCOL 5.2: UDP broadcast fallback with a per scan nonce. */
    suspend fun udpScan(timeoutMs: Long): List<DiscoveredHub> = withContext(Dispatchers.IO) {
        val nonce = randomNonce()
        val request = buildJsonObject {
            put("v", 1)
            put("t", "dsh.discover")
            put("nonce", nonce)
        }
        val found = LinkedHashMap<String, DiscoveredHub>()
        try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = 500
                for (target in broadcastTargets()) {
                    val bytes = request.toString().toByteArray(Charsets.UTF_8)
                    val packet = DatagramPacket(bytes, bytes.size, target, DISCOVERY_PORT)
                    runCatching { socket.send(packet) }
                }
                val buffer = ByteArray(1024)
                val deadline = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < deadline) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                    } catch (e: SocketTimeoutException) {
                        continue
                    } catch (e: Exception) {
                        break
                    }
                    val announce = parseAnnounce(String(packet.data, 0, packet.length)) ?: continue
                    if (announce.nonce != nonce) continue
                    val port = announce.port
                    if (port !in 1..65535) continue
                    val host = packet.address?.hostAddress ?: continue
                    found[host + ":" + port] = DiscoveredHub(
                        deviceId = announce.deviceId,
                        name = announce.name,
                        host = host,
                        port = port,
                        source = "udp",
                    )
                }
            }
        } catch (e: Exception) {
            return@withContext emptyList()
        }
        found.values.toList()
    }

    private data class Announce(val deviceId: String?, val name: String, val port: Int, val nonce: String)

    private fun parseAnnounce(raw: String): Announce? {
        return try {
            val obj = Json.parseToJsonElement(raw).jsonObject
            if (obj["t"]?.jsonPrimitive?.content != "dsh.announce") return null
            Announce(
                deviceId = obj["deviceId"]?.jsonPrimitive?.content,
                name = obj["name"]?.jsonPrimitive?.content ?: "",
                port = obj["port"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                nonce = obj["nonce"]?.jsonPrimitive?.content ?: "",
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun randomNonce(): String {
        val bytes = ByteArray(16)
        Random.nextBytes(bytes)
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun broadcastTargets(): List<InetAddress> {
        val targets = LinkedHashSet<InetAddress>()
        runCatching { targets.add(InetAddress.getByName("255.255.255.255")) }
        val interfaces = NetworkInterface.getNetworkInterfaces()
        while (interfaces != null && interfaces.hasMoreElements()) {
            val nic = interfaces.nextElement()
            if (!nic.isUp || nic.isLoopback) continue
            for (address in nic.interfaceAddresses) {
                val ipv4 = address.address as? Inet4Address ?: continue
                val broadcast = broadcastOf(ipv4, address.networkPrefixLength.toInt()) ?: continue
                targets.add(broadcast)
            }
        }
        return targets.toList()
    }

    /** The broadcast address of an interface, derived from its prefix length. */
    private fun broadcastOf(ipv4: Inet4Address, prefixLength: Int): InetAddress? {
        val bytes = ipv4.address ?: return null
        if (prefixLength !in 0..32) return null
        return try {
            val result = ByteArray(4)
            for (i in 0 until 4) {
                val bits = (prefixLength - i * 8).coerceIn(0, 8)
                val hostMask = if (bits == 0) 0x00 else ((1 shl (8 - bits)) - 1) and 0xFF
                result[i] = ((bytes[i].toInt() and 0xFF) or hostMask).toByte()
            }
            InetAddress.getByAddress(result)
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        const val SERVICE_TYPE = "_dsh-remote._tcp."
        const val DISCOVERY_PORT = 18396
    }
}

private fun buildJsonObject(block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonObject =
    kotlinx.serialization.json.buildJsonObject(block)
