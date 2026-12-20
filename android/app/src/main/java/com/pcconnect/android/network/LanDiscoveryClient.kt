package com.pcconnect.android.network

import com.pcconnect.android.model.DiscoveredPc
import com.pcconnect.android.model.ProtocolDefaults
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException

/**
 * Discovers Windows PC Connect hosts on the local network using directed subnet and broadcast UDP probes.
 */
object LanDiscoveryClient {
    suspend fun discover(
        discoveryPort: Int = ProtocolDefaults.DISCOVERY_PORT,
        timeoutMs: Int = 1500,
    ): List<DiscoveredPc> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, DiscoveredPc>()
        val probe = JSONObject()
            .put("type", "PC_CONNECT_DISCOVER")
            .put("version", 1)
            .toString()
            .toByteArray(Charsets.UTF_8)

        DatagramSocket().use { socket ->
            socket.broadcast = true
            socket.soTimeout = 350

            val targets = collectBroadcastTargets()
            for (target in targets) {
                try {
                    socket.send(DatagramPacket(probe, probe.size, target, discoveryPort))
                } catch (_: Exception) {
                    // Ignore unreachable interfaces.
                }
            }

            val deadline = System.currentTimeMillis() + timeoutMs
            val recvBuf = ByteArray(4096)
            while (System.currentTimeMillis() < deadline) {
                val packet = DatagramPacket(recvBuf, recvBuf.size)
                try {
                    socket.receive(packet)
                    val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    val json = JSONObject(text)
                    if (json.optString("type") != "PC_CONNECT_HOST") continue

                    val hostId = json.optString("hostId").trim()
                    val name = json.optString("hostName").trim()
                    val controlPort = json.optInt("controlPort", ProtocolDefaults.CONTROL_PORT)
                    val mediaPort = json.optInt("mediaPort", ProtocolDefaults.MEDIA_PORT)
                    val certSha256 = json.optString("certSha256").trim().uppercase()
                    val address = packet.address?.hostAddress ?: continue
                    if (hostId.isBlank() || name.isBlank() || certSha256.isBlank()) continue

                    found[hostId] = DiscoveredPc(
                        hostId = hostId,
                        name = name,
                        address = address,
                        controlPort = controlPort,
                        mediaPort = mediaPort,
                        certSha256 = certSha256,
                    )
                } catch (_: SocketTimeoutException) {
                    // Continue until overall deadline elapses.
                } catch (_: Exception) {
                    // Ignore malformed packets.
                }
            }
        }
        found.values.toList()
    }

    private fun collectBroadcastTargets(): List<InetAddress> {
        val targets = LinkedHashSet<InetAddress>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val ni = interfaces.nextElement()
                if (!ni.isUp || ni.isLoopback) continue
                for (addr in ni.interfaceAddresses) {
                    if (addr.address is Inet4Address) {
                        addr.broadcast?.let { targets.add(it) }
                    }
                }
            }
        } catch (_: Exception) {
            // Fall back to global broadcast.
        }
        try {
            targets.add(InetAddress.getByName("255.255.255.255"))
        } catch (_: Exception) {
        }
        return targets.toList()
    }
}
