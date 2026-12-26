package com.skalda.core.p2p

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicReference

data class NetworkEndpointInfo(
    val ip: String,
    val interfaceName: String,
    val kind: String,
    val priority: Int
)

data class LanNetworkSnapshot(
    val endpoints: List<NetworkEndpointInfo>,
    val primaryIp: String,
    val isVpnActive: Boolean,
    val wifiNetwork: Network? = null
)

data class RawInterfaceAddress(
    val interfaceName: String,
    val displayName: String,
    val ip: String,
    val isUp: Boolean = true,
    val isLoopback: Boolean = false,
    val isVirtual: Boolean = false
)

data class P2PConnectUri(
    val host: String,
    val port: Int,
    val fingerprint: String?,
    val sectionPageId: String?,
    val sectionTitle: String?
)

/**
 * Discovers and ranks active local IPv4 LAN endpoints across Wi-Fi, Hotspot, and Ethernet,
 * strictly filtering out VPN/cellular tunnels (`tun*`, `ppp*`, `rmnet*`, `ccmni*`, `clat*`),
 * loopback (`127.*`), and link-local (`169.254.*`), and cross-checking live `ConnectivityManager`
 * `LinkProperties` so stale Wi-Fi addresses never linger after switching networks.
 */
object P2PNetworkInterfaceHelper {
    private val forbiddenPrefixes = listOf(
        "tun", "tap", "ppp", "pptp", "l2tp", "ipsec", "wg",
        "rmnet", "ccmni", "pdp", "clat", "v4-rmnet", "v4-ccmni",
        "dummy", "sit", "ip6tnl", "epdg", "lo", "docker", "virbr", "br-", "bnep"
    )

    private val forbiddenKeywords = listOf(
        "vethernet", "hyper-v", "wsl", "virtualbox", "vmware", "loopback",
        "bluetooth", "npcap", "teredo", "isatap", "rmnet", "tun", "ppp", "dummy", "vpn"
    )

    internal val liveSnapshotRef = AtomicReference<LanNetworkSnapshot?>(null)

    @Volatile
    var defaultSocketBinder: ((Socket) -> Unit)? = null

    @Volatile
    var defaultDatagramBinder: ((DatagramSocket) -> Unit)? = null

    fun isForbiddenInterface(name: String, displayName: String = ""): Boolean {
        val n = name.trim().lowercase()
        val full = "$n ${displayName.trim().lowercase()}"
        if (n.isEmpty()) return true
        if (forbiddenPrefixes.any { n == it || n.startsWith(it) }) return true
        if (forbiddenKeywords.any { full.contains(it) }) return true
        return false
    }

    fun isHotspotInterface(name: String, displayName: String = "", ip: String = ""): Boolean {
        val n = name.trim().lowercase()
        val full = "$n ${displayName.trim().lowercase()}"
        return n.startsWith("ap") ||
            n.startsWith("swlan") ||
            n.startsWith("softap") ||
            n.startsWith("p2p") ||
            full.contains("hotspot") ||
            full.contains("wi-fi direct") ||
            ip.startsWith("192.168.43.") ||
            ip.startsWith("192.168.137.") ||
            ip.startsWith("192.168.49.")
    }

    fun isWifiInterface(name: String, displayName: String = ""): Boolean {
        val n = name.trim().lowercase()
        val full = "$n ${displayName.trim().lowercase()}"
        return n.startsWith("wlan") || n.startsWith("wifi") || full.contains("wi-fi") || full.contains("wifi")
    }

    fun filterAndRankCandidates(
        candidates: List<RawInterfaceAddress>,
        activeCmWifiIps: Set<String> = emptySet(),
        activeCmWifiInterfaces: Set<String> = emptySet()
    ): List<NetworkEndpointInfo> {
        val seenIps = HashSet<String>()
        val results = mutableListOf<NetworkEndpointInfo>()

        for (c in candidates) {
            if (!c.isUp || c.isLoopback || c.isVirtual) continue
            val ip = c.ip.trim()
            if (ip.isEmpty() || ip == "0.0.0.0" || ip.startsWith("127.") || ip.startsWith("169.254.")) continue
            if (isForbiddenInterface(c.interfaceName, c.displayName)) continue

            // If ConnectivityManager reports active LinkProperties for this Wi-Fi interface, drop stale old IPs
            val ifaceLower = c.interfaceName.lowercase()
            if (activeCmWifiInterfaces.contains(ifaceLower) && activeCmWifiIps.isNotEmpty() && !activeCmWifiIps.contains(ip)) {
                continue
            }

            if (!seenIps.add(ip)) continue

            val isHotspot = isHotspotInterface(c.interfaceName, c.displayName, ip)
            val isWifi = isWifiInterface(c.interfaceName, c.displayName) || activeCmWifiIps.contains(ip)
            val isConfirmedCmWifi = activeCmWifiIps.contains(ip)

            val priority = when {
                isConfirmedCmWifi -> 0
                isHotspot -> 1
                isWifi -> 2
                else -> 3
            }
            val kind = when {
                isHotspot && !isConfirmedCmWifi -> "Hotspot"
                isWifi -> "Wi-Fi"
                else -> "Ethernet"
            }
            results.add(NetworkEndpointInfo(ip, c.interfaceName, kind, priority))
        }

        return results
            .sortedWith(compareBy<NetworkEndpointInfo> { it.priority }.thenBy { it.ip })
            .ifEmpty { listOf(NetworkEndpointInfo("127.0.0.1", "Loopback", "Local", 99)) }
    }

    private fun collectRawSystemInterfaces(): List<RawInterfaceAddress> {
        val raw = mutableListOf<RawInterfaceAddress>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (interfaces.hasMoreElements()) {
                val ni = interfaces.nextElement()
                val up = runCatching { ni.isUp }.getOrDefault(false)
                val lo = runCatching { ni.isLoopback }.getOrDefault(false)
                val virt = runCatching { ni.isVirtual }.getOrDefault(false)
                if (!up || lo || virt) continue
                val addrs = ni.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr !is Inet4Address || addr.isLoopbackAddress) continue
                    val ip = addr.hostAddress ?: continue
                    raw.add(
                        RawInterfaceAddress(
                            interfaceName = ni.name ?: "",
                            displayName = ni.displayName ?: "",
                            ip = ip,
                            isUp = up,
                            isLoopback = lo,
                            isVirtual = virt
                        )
                    )
                }
            }
        }
        return raw
    }

    fun getActiveLanEndpoints(): List<NetworkEndpointInfo> {
        liveSnapshotRef.get()?.let { snap ->
            if (snap.endpoints.isNotEmpty()) return snap.endpoints
        }
        return filterAndRankCandidates(collectRawSystemInterfaces())
    }

    fun getAllActiveLanIps(): List<String> =
        getActiveLanEndpoints().map { it.ip }.filter { it != "127.0.0.1" }.distinct()

    fun getPrimaryLanIp(): String = getActiveLanEndpoints().first().ip

    fun isLikelyTunnelSubnet(ip: String): Boolean {
        val parts = ip.split('.')
        if (parts.size != 4) return false
        val b0 = parts[0].toIntOrNull() ?: return false
        val b1 = parts[1].toIntOrNull() ?: return false
        if (b0 == 100 && (b1 and 0xC0) == 64) return true // 100.64.0.0/10 CGNAT/VPN
        if (b0 == 198 && (b1 == 18 || b1 == 19)) return true // 198.18.0.0/15 TUN fake-IP
        return false
    }

    /**
     * Orders candidate remote hosts so addresses on the same /24 LAN subnet as our active physical
     * interfaces are tried first, matching Windows `P2PNetworkInterfaceHelper.OrderCandidateHostsForLan`.
     */
    fun orderCandidateHostsForLan(
        candidateHosts: Iterable<String?>,
        localLanIps: Iterable<String>? = null
    ): List<String> {
        val localList = (localLanIps ?: getAllActiveLanIps())
            .filter { it.isNotBlank() && it != "127.0.0.1" }
        val localPrefixes24 = localList.mapNotNull { subnet24Prefix(it) }.toSet()
        val localPrefixes16 = localList.mapNotNull { subnet16Prefix(it) }.toSet()

        fun score(host: String): Int {
            if (host == "127.0.0.1" || host.equals("localhost", ignoreCase = true)) return 1
            val parts = host.split('.')
            if (parts.size != 4) return 50
            val b0 = parts[0].toIntOrNull() ?: return 50
            val b1 = parts[1].toIntOrNull() ?: return 50
            if (parts[2].toIntOrNull() == null || parts[3].toIntOrNull() == null) return 50
            if (host == "0.0.0.0") return 999
            if (isLikelyTunnelSubnet(host)) return 80
            val p24 = subnet24Prefix(host)
            if (p24 != null && localPrefixes24.contains(p24)) return 0
            val p16 = subnet16Prefix(host)
            if (p16 != null && localPrefixes16.contains(p16)) return 10
            if (b0 == 192 && b1 == 168) return 20
            if (b0 == 172 && b1 in 16..31) return 25
            if (b0 == 10) return 35
            return 60
        }

        val seen = LinkedHashSet<String>()
        val deduped = mutableListOf<String>()
        for (raw in candidateHosts) {
            val h = raw?.trim().orEmpty()
            if (h.isEmpty() || h == "0.0.0.0") continue
            if (seen.add(h.lowercase())) deduped.add(h)
        }
        return deduped.sortedBy { score(it) }
    }

    fun pickBestLocalIpForTarget(targetHost: String): String {
        if (targetHost == "127.0.0.1" || targetHost.equals("localhost", ignoreCase = true)) return "127.0.0.1"
        val localIps = getAllActiveLanIps()
        if (localIps.isEmpty()) return getPrimaryLanIp()
        val target24 = subnet24Prefix(targetHost)
        if (target24 != null) {
            localIps.firstOrNull { subnet24Prefix(it) == target24 }?.let { return it }
        }
        return localIps.first()
    }

    private fun subnet24Prefix(ip: String): String? {
        val parts = ip.split('.')
        return if (parts.size == 4) "${parts[0]}.${parts[1]}.${parts[2]}" else null
    }

    private fun subnet16Prefix(ip: String): String? {
        val parts = ip.split('.')
        return if (parts.size == 4) "${parts[0]}.${parts[1]}" else null
    }

    fun findLanNetworkInterface(preferredIp: String? = null): NetworkInterface? = runCatching {
        val targetIp = preferredIp ?: getPrimaryLanIp()
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
        var fallbackWifi: NetworkInterface? = null
        while (interfaces.hasMoreElements()) {
            val ni = interfaces.nextElement()
            if (!ni.isUp || ni.isLoopback || ni.isVirtual) continue
            if (isForbiddenInterface(ni.name ?: "", ni.displayName ?: "")) continue
            val hasTarget = ni.inetAddresses.toList().any { it is Inet4Address && it.hostAddress == targetIp }
            if (hasTarget) return ni
            if (fallbackWifi == null && (isWifiInterface(ni.name ?: "") || isHotspotInterface(ni.name ?: ""))) {
                fallbackWifi = ni
            }
        }
        fallbackWifi
    }.getOrNull()

    internal fun collectLiveSnapshot(cm: ConnectivityManager?): LanNetworkSnapshot {
        var isVpn = false
        var bestLanNetwork: Network? = null
        val cmWifiIps = LinkedHashSet<String>()
        val cmWifiIfaces = LinkedHashSet<String>()
        val syntheticCandidates = mutableListOf<RawInterfaceAddress>()

        if (cm != null) {
            runCatching {
                @Suppress("DEPRECATION")
                val networks = cm.allNetworks
                for (net in networks) {
                    val caps = cm.getNetworkCapabilities(net) ?: continue
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                        isVpn = true
                        continue
                    }
                    val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    val isEth = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                    if (isWifi || isEth) {
                        if (bestLanNetwork == null || isWifi) {
                            bestLanNetwork = net
                        }
                        val lp: LinkProperties? = cm.getLinkProperties(net)
                        val iface = lp?.interfaceName?.takeIf { it.isNotBlank() } ?: if (isWifi) "wlan0" else "eth0"
                        if (!isForbiddenInterface(iface)) {
                            cmWifiIfaces.add(iface.lowercase())
                            lp?.linkAddresses?.forEach { la ->
                                val addr = la.address
                                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                                    val ip = addr.hostAddress
                                    if (!ip.isNullOrBlank() && !ip.startsWith("169.254.") && !ip.startsWith("127.")) {
                                        cmWifiIps.add(ip)
                                        syntheticCandidates.add(
                                            RawInterfaceAddress(
                                                interfaceName = iface,
                                                displayName = if (isWifi) "Wi-Fi" else "Ethernet",
                                                ip = ip
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val combined = syntheticCandidates + collectRawSystemInterfaces()
        if (!isVpn) {
            // Secondary check in case VPN tun0/ppp0 interface is up without TRANSPORT_VPN flag
            runCatching {
                val nis = NetworkInterface.getNetworkInterfaces()
                while (nis != null && nis.hasMoreElements()) {
                    val ni = nis.nextElement()
                    val n = (ni.name ?: "").lowercase()
                    if (ni.isUp && (n.startsWith("tun") || n.startsWith("ppp") || n.startsWith("wg") || n.startsWith("ipsec"))) {
                        isVpn = true
                        break
                    }
                }
            }
        }

        val ranked = filterAndRankCandidates(combined, cmWifiIps, cmWifiIfaces)
        return LanNetworkSnapshot(
            endpoints = ranked,
            primaryIp = ranked.first().ip,
            isVpnActive = isVpn,
            wifiNetwork = bestLanNetwork
        )
    }
}

/**
 * Reactive Android `ConnectivityManager` + Wi-Fi / Hotspot state monitor.
 * Immediately updates local IPv4 endpoints on any Wi-Fi switch, Hotspot toggle, or VPN transition,
 * and configures socket binding to the underlying Wi-Fi/Ethernet `Network` so LAN traffic bypasses VPN tunnels.
 */
class LiveNetworkMonitor(context: Context) : Closeable {
    private val appContext = context.applicationContext
    private val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val _snapshot = MutableStateFlow(P2PNetworkInterfaceHelper.collectLiveSnapshot(cm))
    val snapshot: StateFlow<LanNetworkSnapshot> = _snapshot.asStateFlow()

    private val callbacks = mutableListOf<ConnectivityManager.NetworkCallback>()
    private var receiverRegistered = false

    private val wifiApReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refresh()
        }
    }

    init {
        publishSnapshot(_snapshot.value)

        val mgr = cm
        if (mgr != null) {
            val defaultCb = createCallback()
            if (runCatching { mgr.registerDefaultNetworkCallback(defaultCb) }.isSuccess) {
                callbacks.add(defaultCb)
            }

            val lanReq = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val lanCb = createCallback()
            if (runCatching { mgr.registerNetworkCallback(lanReq, lanCb) }.isSuccess) {
                callbacks.add(lanCb)
            }

            val vpnReq = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            val vpnCb = createCallback()
            if (runCatching { mgr.registerNetworkCallback(vpnReq, vpnCb) }.isSuccess) {
                callbacks.add(vpnCb)
            }
        }

        runCatching {
            val filter = IntentFilter().apply {
                addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
                addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
                addAction("android.net.wifi.WIFI_AP_STATE_CHANGED")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(wifiApReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                appContext.registerReceiver(wifiApReceiver, filter)
            }
            receiverRegistered = true
        }
    }

    private fun createCallback() = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = refresh()
        override fun onLost(network: Network) = refresh()
        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = refresh()
        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = refresh()
    }

    fun refresh() {
        val next = P2PNetworkInterfaceHelper.collectLiveSnapshot(cm)
        publishSnapshot(next)
        _snapshot.value = next
    }

    private fun publishSnapshot(snap: LanNetworkSnapshot) {
        P2PNetworkInterfaceHelper.liveSnapshotRef.set(snap)
        val lanNet = snap.wifiNetwork
        if (lanNet != null) {
            P2PNetworkInterfaceHelper.defaultSocketBinder = { sock ->
                runCatching { lanNet.bindSocket(sock) }
            }
            P2PNetworkInterfaceHelper.defaultDatagramBinder = { dgram ->
                runCatching { lanNet.bindSocket(dgram) }
            }
        } else {
            P2PNetworkInterfaceHelper.defaultSocketBinder = null
            P2PNetworkInterfaceHelper.defaultDatagramBinder = null
        }
    }

    override fun close() {
        val mgr = cm
        if (mgr != null) {
            callbacks.forEach { cb -> runCatching { mgr.unregisterNetworkCallback(cb) } }
        }
        callbacks.clear()
        if (receiverRegistered) {
            runCatching { appContext.unregisterReceiver(wifiApReceiver) }
            receiverRegistered = false
        }
    }
}

/**
 * Pure binary mDNS / DNS-SD packet codec 100% wire-compatible with Skalda Windows `MdnsPeerDiscovery.cs`
 * (`_skalda-p2p._tcp.local` on multicast UDP `224.0.0.251:5353`).
 */
object MdnsPacketCodec {
    const val SERVICE_TYPE = "_skalda-p2p._tcp.local"
    const val MDNS_GROUP = "224.0.0.251"
    const val MDNS_PORT = 5353

    fun buildPtrQueryPacket(serviceName: String = SERVICE_TYPE): ByteArray {
        val out = ByteArrayOutputStream(64)
        val hdr = ByteArray(12)
        hdr[4] = 0
        hdr[5] = 1 // QDCOUNT = 1
        out.write(hdr)
        writeDnsName(out, serviceName)
        writeUInt16(out, 12) // TYPE PTR
        writeUInt16(out, 1)  // CLASS IN
        return out.toByteArray()
    }

    fun isPtrQueryForSkalda(buffer: ByteArray, length: Int): Boolean {
        if (length < 12) return false
        val flags = readUInt16(buffer, 2)
        if ((flags and 0x8000) != 0) return false // Response, not query
        val qdCount = readUInt16(buffer, 4)
        var offset = 12
        for (i in 0 until qdCount) {
            val pair = readDnsName(buffer, length, offset) ?: return false
            val qName = pair.first
            offset = pair.second
            if (offset + 4 > length) return false
            val qType = readUInt16(buffer, offset)
            offset += 4
            if ((qType == 12 || qType == 255) && qName.equals(SERVICE_TYPE, ignoreCase = true)) {
                return true
            }
        }
        return false
    }

    fun buildAnnouncementPacket(
        identity: PeerIdentity,
        deviceName: String,
        ipAddress: String,
        port: Int,
        sectionIds: List<String>,
        sectionTitles: List<String> = emptyList()
    ): ByteArray? {
        val inet = runCatching { InetAddress.getByName(ipAddress) }.getOrNull() as? Inet4Address ?: return null
        val instanceName = "${sanitizeLabel(identity.peerId)}.$SERVICE_TYPE"
        val hostTarget = "${sanitizeLabel(deviceName.ifBlank { "Android" })}.local"
        val txtEntries = buildList {
            add("pid=${identity.peerId}")
            add("name=${identity.displayName}")
            add("fp=${identity.keyFingerprint}")
            add("dom=${identity.domainAccount.orEmpty()}")
            add("dev=${deviceName.ifBlank { "Android" }}")
            add("sec=${sectionIds.take(16).joinToString(",")}")
            if (sectionTitles.isNotEmpty()) {
                add("titles=${sectionTitles.take(4).joinToString("|") { it.take(36) }}")
            }
        }

        val out = ByteArrayOutputStream(384)
        val hdr = ByteArray(12)
        hdr[2] = 0x84.toByte()
        hdr[3] = 0x00
        hdr[6] = 0x00
        hdr[7] = 0x04 // ANCOUNT = 4 (PTR, SRV, TXT, A)
        out.write(hdr)

        // 1. PTR
        writeRecordHeader(out, SERVICE_TYPE, 12, 0x0001, 120)
        val ptrData = encodeDnsName(instanceName)
        writeUInt16(out, ptrData.size)
        out.write(ptrData)

        // 2. SRV
        writeRecordHeader(out, instanceName, 33, 0x8001, 120)
        val targetBytes = encodeDnsName(hostTarget)
        writeUInt16(out, 6 + targetBytes.size)
        writeUInt16(out, 0)
        writeUInt16(out, 0)
        writeUInt16(out, port)
        out.write(targetBytes)

        // 3. TXT
        writeRecordHeader(out, instanceName, 16, 0x8001, 120)
        val txtOut = ByteArrayOutputStream()
        for (entry in txtEntries) {
            val bytes = entry.toByteArray(Charsets.UTF_8)
            val len = bytes.size.coerceAtMost(255)
            txtOut.write(len)
            txtOut.write(bytes, 0, len)
        }
        val txtBytes = txtOut.toByteArray()
        writeUInt16(out, txtBytes.size)
        out.write(txtBytes)

        // 4. A
        writeRecordHeader(out, hostTarget, 1, 0x8001, 120)
        val addrBytes = inet.address
        writeUInt16(out, addrBytes.size)
        out.write(addrBytes)

        return out.toByteArray()
    }

    fun tryParseAnnouncement(buffer: ByteArray, length: Int, remoteIp: String): DiscoveredPeer? {
        if (length < 12) return null
        val flags = readUInt16(buffer, 2)
        if ((flags and 0x8000) == 0) return null

        val qdCount = readUInt16(buffer, 4)
        val anCount = readUInt16(buffer, 6)
        var offset = 12

        for (i in 0 until qdCount) {
            offset = skipDnsName(buffer, length, offset)
            if (offset < 0 || offset + 4 > length) return null
            offset += 4
        }

        var isSkaldaService = false
        var port = 0
        var srvTargetHost = ""
        val txt = LinkedHashMap<String, String>()
        var aRecordIp: String? = null

        for (i in 0 until anCount) {
            val namePair = readDnsName(buffer, length, offset) ?: break
            val name = namePair.first
            offset = namePair.second
            if (offset + 10 > length) break
            val type = readUInt16(buffer, offset)
            val rdLen = readUInt16(buffer, offset + 8)
            offset += 10
            if (offset + rdLen > length) break

            val rdataStart = offset
            when {
                type == 12 && name.equals(SERVICE_TYPE, ignoreCase = true) -> {
                    isSkaldaService = true
                }
                type == 33 && rdLen >= 6 -> {
                    port = readUInt16(buffer, rdataStart + 4)
                    val targetPair = readDnsName(buffer, length, rdataStart + 6)
                    if (targetPair != null) {
                        srvTargetHost = targetPair.first.removeSuffix(".local").removeSuffix(".")
                    }
                }
                type == 16 -> {
                    var p = rdataStart
                    val end = rdataStart + rdLen
                    while (p < end) {
                        val slen = buffer[p].toInt() and 0xFF
                        p++
                        if (p + slen > end) break
                        val str = String(buffer, p, slen, Charsets.UTF_8)
                        p += slen
                        val eq = str.indexOf('=')
                        if (eq > 0) {
                            txt[str.substring(0, eq)] = str.substring(eq + 1)
                        }
                    }
                }
                type == 1 && rdLen == 4 -> {
                    aRecordIp = "${buffer[rdataStart].toInt() and 0xFF}." +
                        "${buffer[rdataStart + 1].toInt() and 0xFF}." +
                        "${buffer[rdataStart + 2].toInt() and 0xFF}." +
                        "${buffer[rdataStart + 3].toInt() and 0xFF}"
                }
            }
            offset = rdataStart + rdLen
        }

        if (!isSkaldaService || port <= 0) return null
        val pid = txt["pid"]?.takeIf { it.isNotBlank() } ?: return null
        val fp = txt["fp"]?.takeIf { it.isNotBlank() } ?: return null
        val displayName = txt["name"]?.takeIf { it.isNotBlank() } ?: pid
        val domain = txt["dom"]?.takeIf { it.isNotBlank() }
        val deviceName = txt["dev"]?.takeIf { it.isNotBlank() } ?: srvTargetHost
        val sections = txt["sec"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val titles = txt["titles"]?.split('|')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

        val resolvedIp = aRecordIp?.takeIf { it != "127.0.0.1" && it != "0.0.0.0" } ?: remoteIp
        return DiscoveredPeer(
            peerId = pid,
            displayName = displayName,
            domainAccount = domain,
            host = resolvedIp,
            port = port,
            keyFingerprint = fp,
            sharedSectionIds = sections,
            deviceName = deviceName,
            sharedSectionTitles = titles,
            lastSeenUtcMs = System.currentTimeMillis()
        )
    }

    private fun sanitizeLabel(s: String): String {
        val filtered = buildString(s.length) {
            for (ch in s) {
                if (ch.isLetterOrDigit() || ch == '-' || ch == '_') append(ch)
            }
        }
        return filtered.ifEmpty { "skalda" }.take(48)
    }

    private fun writeRecordHeader(out: ByteArrayOutputStream, name: String, type: Int, clazz: Int, ttl: Long) {
        writeDnsName(out, name)
        writeUInt16(out, type)
        writeUInt16(out, clazz)
        out.write(((ttl ushr 24) and 0xFF).toInt())
        out.write(((ttl ushr 16) and 0xFF).toInt())
        out.write(((ttl ushr 8) and 0xFF).toInt())
        out.write((ttl and 0xFF).toInt())
    }

    private fun writeUInt16(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    private fun readUInt16(buf: ByteArray, offset: Int): Int =
        ((buf[offset].toInt() and 0xFF) shl 8) or (buf[offset + 1].toInt() and 0xFF)

    private fun encodeDnsName(name: String): ByteArray {
        val out = ByteArrayOutputStream()
        writeDnsName(out, name)
        return out.toByteArray()
    }

    private fun writeDnsName(out: ByteArrayOutputStream, name: String) {
        for (label in name.split('.').filter { it.isNotEmpty() }) {
            val bytes = label.toByteArray(Charsets.UTF_8)
            val len = bytes.size.coerceAtMost(63)
            out.write(len)
            out.write(bytes, 0, len)
        }
        out.write(0)
    }

    private fun skipDnsName(buf: ByteArray, limit: Int, startOffset: Int): Int {
        var offset = startOffset
        while (offset < limit) {
            val len = buf[offset].toInt() and 0xFF
            if (len == 0) return offset + 1
            if ((len and 0xC0) == 0xC0) return if (offset + 2 <= limit) offset + 2 else -1
            offset += 1 + len
        }
        return -1
    }

    private fun readDnsName(buf: ByteArray, limit: Int, startOffset: Int): Pair<String, Int>? {
        val sb = StringBuilder()
        var offset = startOffset
        var jumped = false
        var origEnd = startOffset
        var steps = 0
        while (offset < limit && steps++ < 64) {
            val len = buf[offset].toInt() and 0xFF
            if (len == 0) {
                if (!jumped) origEnd = offset + 1
                return sb.toString() to origEnd
            }
            if ((len and 0xC0) == 0xC0) {
                if (offset + 1 >= limit) return null
                if (!jumped) origEnd = offset + 2
                offset = ((len and 0x3F) shl 8) or (buf[offset + 1].toInt() and 0xFF)
                jumped = true
                continue
            }
            offset++
            if (offset + len > limit) return null
            if (sb.isNotEmpty()) sb.append('.')
            sb.append(String(buf, offset, len, Charsets.UTF_8))
            offset += len
        }
        return null
    }
}

/**
 * Builds and parses `skalda-p2p://` URIs 1-to-1 compatible with Windows `v0.2.2-alpha.1`.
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
