package com.skalda.core.p2p

import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URLDecoder
import java.net.URLEncoder

data class NetworkEndpointInfo(
    val ip: String,
    val interfaceName: String,
    val kind: String,
    val priority: Int
)

data class P2PConnectUri(
    val host: String,
    val port: Int,
    val fingerprint: String?,
    val sectionPageId: String?,
    val sectionTitle: String?
)

/**
 * Discovers active local IPv4 endpoints across Wi-Fi, Mobile Hotspot, and Ethernet/USB tethering,
 * filtering out loopback, link-local (169.254.x.x), and dead/virtual adapters.
 */
object P2PNetworkInterfaceHelper {
    private val virtualKeywords = listOf(
        "vethernet", "hyper-v", "wsl", "virtualbox", "vmware", "loopback",
        "bluetooth", "npcap", "teredo", "isatap", "rmnet", "tun", "dummy"
    )

    fun getActiveLanEndpoints(): List<NetworkEndpointInfo> {
        val results = mutableListOf<NetworkEndpointInfo>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (interfaces.hasMoreElements()) {
                val ni = interfaces.nextElement()
                if (!ni.isUp || ni.isLoopback || ni.isVirtual) continue
                val desc = "${ni.name} ${ni.displayName}".lowercase()
                val isVirtual = virtualKeywords.any { desc.contains(it) }
                val isHotspot = desc.contains("ap") || desc.contains("hotspot") || desc.contains("wi-fi direct") || desc.contains("p2p")
                val isWifi = desc.contains("wlan") || desc.contains("wi-fi") || desc.contains("wifi")

                val addrs = ni.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr !is Inet4Address || addr.isLoopbackAddress) continue
                    val ip = addr.hostAddress ?: continue
                    if (ip.startsWith("169.254.")) continue

                    val priority = when {
                        isHotspot || ip.startsWith("192.168.137.") || ip.startsWith("192.168.43.") -> 0
                        isWifi && !isVirtual -> 1
                        !isVirtual -> 2
                        else -> 10
                    }
                    val kind = when {
                        priority == 0 -> "Hotspot"
                        isWifi -> "Wi-Fi"
                        isVirtual -> "Virtual"
                        else -> "Ethernet"
                    }
                    results.add(NetworkEndpointInfo(ip, ni.name, kind, priority))
                }
            }
        }
        return results
            .filter { it.priority < 10 }
            .sortedWith(compareBy<NetworkEndpointInfo> { it.priority }.thenBy { it.ip })
            .ifEmpty { listOf(NetworkEndpointInfo("127.0.0.1", "Loopback", "Local", 99)) }
    }

    fun getPrimaryLanIp(): String = getActiveLanEndpoints().first().ip
}

/**
 * Builds and parses `skalda-p2p://` URIs 1-to-1 compatible with Windows `v0.2.1-alpha.1`.
 */
object P2PQrPayload {
    const val SCHEME = "skalda-p2p"

    fun buildUri(
        host: String,
        port: Int,
        keyFingerprint: String?,
        sectionPageId: String?,
        sectionTitle: String? = null
    ): String {
        val sb = StringBuilder("$SCHEME://connect?host=${enc(host)}&port=$port")
        if (!keyFingerprint.isNullOrBlank()) sb.append("&fp=${enc(keyFingerprint)}")
        if (!sectionPageId.isNullOrBlank()) sb.append("&section=${enc(sectionPageId)}")
        if (!sectionTitle.isNullOrBlank()) sb.append("&name=${enc(sectionTitle)}")
        return sb.toString()
    }

    fun tryParseUri(input: String?): P2PConnectUri? {
        if (input.isNullOrBlank()) return null
        val trimmed = input.trim()
        if (!trimmed.startsWith("$SCHEME://", ignoreCase = true)) return null
        val queryStart = trimmed.indexOf('?')
        if (queryStart < 0) return null
        val query = trimmed.substring(queryStart + 1)
        val params = mutableMapOf<String, String>()
        for (part in query.split('&')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val k = dec(part.substring(0, eq)).lowercase()
            val v = dec(part.substring(eq + 1))
            params[k] = v
        }
        val host = params["host"]?.takeIf { it.isNotBlank() } ?: return null
        val port = params["port"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        return P2PConnectUri(
            host = host,
            port = port,
            fingerprint = params["fp"],
            sectionPageId = params["section"],
            sectionTitle = params["name"]
        )
    }

    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8").replace("+", "%20")
    private fun dec(v: String): String = URLDecoder.decode(v, "UTF-8")
}
