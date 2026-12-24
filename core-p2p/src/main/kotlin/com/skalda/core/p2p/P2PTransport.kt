package com.skalda.core.p2p

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.skalda.core.storage.AssetStore
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.ContentSigner
import java.io.*
import java.math.BigInteger
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.*
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.*

/**
 * Dual LAN discovery combining Android `NsdManager` (`_skalda-p2p._tcp.`) AND UDP multicast mDNS
 * (`224.0.0.251:5353`, `_skalda-p2p._tcp.local`, 100% wire-compatible with Windows `MdnsPeerDiscovery.cs`).
 * Scopes `WifiManager.MulticastLock` cleanly and binds multicast sockets to the active Wi-Fi interface
 * so LAN discovery works reliably across Android <-> Windows and Android <-> Android even when VPN is active.
 */
class AndroidNsdDiscovery(private val context: Context) {
    companion object {
        const val SERVICE_TYPE = "_skalda-p2p._tcp."
    }

    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var multicastLock: WifiManager.MulticastLock? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var registrationListener: NsdManager.RegistrationListener? = null

    private var multicastScope: CoroutineScope? = null
    private var multicastSocket: MulticastSocket? = null
    @Volatile private var joinedInterfaceName: String? = null
    private var nsdResolveQueue: Channel<NsdServiceInfo>? = null
    private val discoveredMap = ConcurrentHashMap<String, DiscoveredPeer>()

    @Volatile private var localIdentityProvider: (() -> PeerIdentity?)? = null
    @Volatile private var localDeviceName: String = ""
    @Volatile private var localPortProvider: (() -> Int)? = null
    @Volatile private var sharedSectionsProvider: (() -> List<SharePolicy>)? = null
    @Volatile private var onPeersUpdatedCallback: ((List<DiscoveredPeer>) -> Unit)? = null

    fun configureLocalNode(
        identityProvider: () -> PeerIdentity?,
        deviceName: String,
        portProvider: () -> Int,
        sectionsProvider: () -> List<SharePolicy>
    ) {
        localIdentityProvider = identityProvider
        localDeviceName = deviceName
        localPortProvider = portProvider
        sharedSectionsProvider = sectionsProvider
    }

    fun registerService(serviceName: String, port: Int) {
        unregisterService()
        if (port <= 0) return
        val identity = localIdentityProvider?.invoke()
        val sections = sharedSectionsProvider?.invoke().orEmpty()
        val info = NsdServiceInfo().apply {
            this.serviceName = serviceName.ifBlank { "Skalda" }
            this.serviceType = SERVICE_TYPE
            this.port = port
            runCatching {
                if (identity != null) {
                    setAttribute("pid", identity.peerId.take(48))
                    setAttribute("name", identity.displayName.take(48))
                    setAttribute("fp", identity.keyFingerprint)
                    setAttribute("dev", localDeviceName.take(40))
                    if (sections.isNotEmpty()) {
                        setAttribute("sec", sections.take(6).joinToString(",") { it.sectionPageId })
                    }
                }
            }
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {}
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        runCatching { nsdManager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
        triggerImmediateAnnounce()
    }

    fun unregisterService() {
        registrationListener?.let { runCatching { nsdManager.unregisterService(it) } }
        registrationListener = null
    }

    fun startDiscovery(
        onPeerFound: (DiscoveredPeer) -> Unit,
        onPeersChanged: ((List<DiscoveredPeer>) -> Unit)? = null,
        onError: (String) -> Unit = {}
    ) {
        stopDiscovery()
        discoveredMap.clear()
        onPeersUpdatedCallback = onPeersChanged

        runCatching {
            multicastLock = wifiManager.createMulticastLock("skalda-p2p-mdns").apply {
                setReferenceCounted(false)
                acquire()
            }
        }

        // 1. Android NSD Browser (serialized resolve queue prevents FAILURE_ALREADY_ACTIVE on Android)
        val resolveChannel = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        nsdResolveQueue = resolveChannel
        val resolveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        multicastScope = resolveScope

        resolveScope.launch {
            for (service in resolveChannel) {
                val done = CompletableDeferred<Unit>()
                val submitted = runCatching {
                    @Suppress("DEPRECATION")
                    nsdManager.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                            done.complete(Unit)
                        }

                        override fun onServiceResolved(resolved: NsdServiceInfo) {
                            try {
                                @Suppress("DEPRECATION")
                                val addr = resolved.host
                                if (addr !is Inet4Address || addr.isLoopbackAddress) return
                                val host = addr.hostAddress ?: return
                                if (host.startsWith("169.254.")) return

                                val attrs = runCatching { resolved.attributes }.getOrNull().orEmpty()
                                fun attrStr(k: String): String =
                                    attrs[k]?.let { String(it, Charsets.UTF_8) }?.trim().orEmpty()

                                val fp = attrStr("fp")
                                val localId = localIdentityProvider?.invoke()
                                if (localId != null) {
                                    if (fp.isNotEmpty() && fp.equals(localId.keyFingerprint, ignoreCase = true)) return
                                    if (host == P2PNetworkInterfaceHelper.getPrimaryLanIp() && resolved.port == (localPortProvider?.invoke() ?: 0)) return
                                }

                                val displayName = attrStr("name").ifBlank { resolved.serviceName }
                                val pid = attrStr("pid").ifBlank { resolved.serviceName }
                                val dev = attrStr("dev")
                                val secs = attrStr("sec").split(',').map { it.trim() }.filter { it.isNotEmpty() }

                                val peer = DiscoveredPeer(
                                    peerId = pid,
                                    displayName = displayName,
                                    host = host,
                                    port = resolved.port,
                                    keyFingerprint = fp,
                                    sharedSectionIds = secs,
                                    deviceName = dev,
                                    lastSeenUtcMs = System.currentTimeMillis()
                                )
                                recordDiscoveredPeer(peer, onPeerFound)
                            } finally {
                                done.complete(Unit)
                            }
                        }
                    })
                }.isSuccess
                if (submitted) {
                    withTimeoutOrNull(3_000L) { done.await() }
                }
            }
        }

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                resolveChannel.trySend(service)
            }

            override fun onServiceLost(service: NsdServiceInfo) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                // Multicast mDNS continues running even if NSD hits rate limit
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        discoveryListener = listener
        runCatching {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }

        // 2. Wire-compatible Multicast mDNS Browser & Announcer (224.0.0.251:5353 for Windows + Android)
        startMulticastMdnsLoop(resolveScope, onPeerFound, onError)
    }

    fun triggerImmediateAnnounce() {
        val scope = multicastScope ?: return
        scope.launch(Dispatchers.IO) {
            sendMulticastAnnounceAndQuery(sendQuery = true)
        }
    }

    private fun recordDiscoveredPeer(peer: DiscoveredPeer, onPeerFound: (DiscoveredPeer) -> Unit) {
        val canonicalFp = peer.keyFingerprint.trim().lowercase()
        val key = canonicalFp.ifBlank { "${peer.host}:${peer.port}" }
        val existing = discoveredMap[key]
        val merged = if (existing != null) {
            peer.copy(
                keyFingerprint = canonicalFp.ifBlank { existing.keyFingerprint },
                deviceName = peer.deviceName.ifBlank { existing.deviceName },
                sharedSectionIds = peer.sharedSectionIds.ifEmpty { existing.sharedSectionIds },
                sharedSectionTitles = peer.sharedSectionTitles.ifEmpty { existing.sharedSectionTitles }
            )
        } else {
            peer.copy(keyFingerprint = canonicalFp)
        }
        // Remove duplicate ip:port entry if we upgraded from NSD (no fingerprint) to full mDNS (with fingerprint)
        if (merged.keyFingerprint.isNotBlank()) {
            discoveredMap.remove("${merged.host}:${merged.port}")
        }
        discoveredMap[key] = merged
        onPeerFound(merged)
        publishSortedPeers()
    }

    private fun publishSortedPeers() {
        val sorted = discoveredMap.values
            .sortedWith(compareBy<DiscoveredPeer> { it.displayName.lowercase() }.thenBy { it.host })
        onPeersUpdatedCallback?.invoke(sorted)
    }

    private fun startMulticastMdnsLoop(
        scope: CoroutineScope,
        onPeerFound: (DiscoveredPeer) -> Unit,
        onError: (String) -> Unit
    ) {
        scope.launch {
            val group = runCatching { InetAddress.getByName(MdnsPacketCodec.MDNS_GROUP) }.getOrNull() ?: return@launch
            val sock = runCatching {
                MulticastSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(MdnsPacketCodec.MDNS_PORT))
                }
            }.recoverCatching {
                MulticastSocket()
            }.getOrElse { err ->
                onError(err.message ?: "mDNS socket unavailable")
                return@launch
            }

            multicastSocket = sock
            runCatching { P2PNetworkInterfaceHelper.defaultDatagramBinder?.invoke(sock) }
            runCatching {
                val lanIf = P2PNetworkInterfaceHelper.findLanNetworkInterface()
                if (lanIf != null) {
                    sock.networkInterface = lanIf
                    sock.joinGroup(InetSocketAddress(group, MdnsPacketCodec.MDNS_PORT), lanIf)
                    joinedInterfaceName = lanIf.name
                } else {
                    @Suppress("DEPRECATION")
                    sock.joinGroup(group)
                    joinedInterfaceName = null
                }
            }.onFailure {
                runCatching {
                    @Suppress("DEPRECATION")
                    sock.joinGroup(group)
                    joinedInterfaceName = null
                }
            }

            // Periodic announcer + PTR query + stale peer pruning
            launch {
                sendMulticastAnnounceAndQuery(sendQuery = true)
                while (isActive && !sock.isClosed) {
                    delay(4_000L)
                    sendMulticastAnnounceAndQuery(sendQuery = true)
                    val cutoff = System.currentTimeMillis() - 25_000L
                    var removed = false
                    for ((k, v) in discoveredMap.entries.toList()) {
                        if (v.lastSeenUtcMs < cutoff && discoveredMap.remove(k, v)) {
                            removed = true
                        }
                    }
                    if (removed) publishSortedPeers()
                }
            }

            // Multicast receive loop (parses announcements AND immediately answers PTR queries!)
            val buf = ByteArray(4096)
            while (isActive && !sock.isClosed) {
                try {
                    val pkt = DatagramPacket(buf, buf.size)
                    sock.receive(pkt)
                    val remoteIp = (pkt.address as? Inet4Address)?.hostAddress ?: continue
                    if (MdnsPacketCodec.isPtrQueryForSkalda(pkt.data, pkt.length)) {
                        sendMulticastAnnounceAndQuery(sendQuery = false)
                        continue
                    }
                    val parsed = MdnsPacketCodec.tryParseAnnouncement(pkt.data, pkt.length, remoteIp) ?: continue
                    val localId = localIdentityProvider?.invoke()
                    if (localId != null && parsed.keyFingerprint.equals(localId.keyFingerprint, ignoreCase = true)) continue
                    recordDiscoveredPeer(parsed, onPeerFound)
                } catch (_: Exception) {
                    if (!isActive || sock.isClosed) break
                }
            }
        }
    }

    private fun sendMulticastAnnounceAndQuery(sendQuery: Boolean) {
        val sock = multicastSocket ?: return
        if (sock.isClosed) return
        val group = runCatching { InetAddress.getByName(MdnsPacketCodec.MDNS_GROUP) }.getOrNull() ?: return

        // Re-bind & re-join multicast IGMP group if Wi-Fi / Hotspot interface changed dynamically
        runCatching {
            val primaryIp = P2PNetworkInterfaceHelper.getPrimaryLanIp()
            val lanIf = P2PNetworkInterfaceHelper.findLanNetworkInterface(primaryIp)
            if (lanIf != null) {
                sock.networkInterface = lanIf
                if (joinedInterfaceName != lanIf.name) {
                    runCatching { P2PNetworkInterfaceHelper.defaultDatagramBinder?.invoke(sock) }
                    runCatching { sock.joinGroup(InetSocketAddress(group, MdnsPacketCodec.MDNS_PORT), lanIf) }
                    joinedInterfaceName = lanIf.name
                }
            }
        }

        if (sendQuery) {
            runCatching {
                val q = MdnsPacketCodec.buildPtrQueryPacket()
                sock.send(DatagramPacket(q, q.size, group, MdnsPacketCodec.MDNS_PORT))
            }
        }

        val id = localIdentityProvider?.invoke() ?: return
        val port = localPortProvider?.invoke() ?: 0
        if (port <= 0) return
        val primaryIp = P2PNetworkInterfaceHelper.getPrimaryLanIp()
        if (primaryIp == "127.0.0.1") return
        val policies = sharedSectionsProvider?.invoke().orEmpty()
        val announce = MdnsPacketCodec.buildAnnouncementPacket(
            identity = id,
            deviceName = localDeviceName,
            ipAddress = primaryIp,
            port = port,
            sectionIds = policies.map { it.sectionPageId },
            sectionTitles = policies.map { it.sectionTitle }
        ) ?: return
        runCatching {
            sock.send(DatagramPacket(announce, announce.size, group, MdnsPacketCodec.MDNS_PORT))
        }
    }

    fun stopDiscovery() {
        discoveryListener?.let { listener ->
            runCatching { nsdManager.stopServiceDiscovery(listener) }
        }
        discoveryListener = null
        nsdResolveQueue?.close()
        nsdResolveQueue = null
        multicastScope?.cancel()
        multicastScope = null
        joinedInterfaceName = null
        runCatching { multicastSocket?.close() }
        multicastSocket = null
        multicastLock?.let { lock ->
            if (lock.isHeld) runCatching { lock.release() }
        }
        multicastLock = null
    }
}

/**
 * RFC 6455 raw WebSocket framing over TLS streams, 100% wire-compatible with .NET's
 * `WebSocket.CreateFromStream(sslStream, ...)` used in Skalda Windows `v0.4.0-beta.2`.
 */
internal object RawWebSocketFraming {
    const val MAX_MESSAGE_BYTES = 8 * 1024 * 1024
    private const val OPCODE_CONT = 0x0
    private const val OPCODE_TEXT = 0x1
    private const val OPCODE_BINARY = 0x2
    private const val OPCODE_CLOSE = 0x8
    private const val OPCODE_PING = 0x9
    private const val OPCODE_PONG = 0xA

    private val maskRng = SecureRandom()

    fun writeTextFrame(out: OutputStream, text: String, maskPayload: Boolean) {
        writeFrame(out, OPCODE_TEXT, text.toByteArray(Charsets.UTF_8), maskPayload)
    }

    fun writePingFrame(out: OutputStream, payload: ByteArray, maskPayload: Boolean) {
        val trimmed = if (payload.size <= 125) payload else payload.copyOf(125)
        writeFrame(out, OPCODE_PING, trimmed, maskPayload)
    }

    fun writePongFrame(out: OutputStream, payload: ByteArray, maskPayload: Boolean) {
        val trimmed = if (payload.size <= 125) payload else payload.copyOf(125)
        writeFrame(out, OPCODE_PONG, trimmed, maskPayload)
    }

    fun writeCloseFrame(out: OutputStream, code: Int, reason: String, maskPayload: Boolean) {
        val reasonBytes = reason.toByteArray(Charsets.UTF_8).let {
            if (it.size <= 123) it else it.copyOf(123)
        }
        val payload = ByteArray(2 + reasonBytes.size)
        payload[0] = ((code ushr 8) and 0xFF).toByte()
        payload[1] = (code and 0xFF).toByte()
        System.arraycopy(reasonBytes, 0, payload, 2, reasonBytes.size)
        runCatching { writeFrame(out, OPCODE_CLOSE, payload, maskPayload) }
    }

    private fun writeFrame(out: OutputStream, opcode: Int, payload: ByteArray, maskPayload: Boolean) {
        if (payload.size > MAX_MESSAGE_BYTES) {
            throw IOException("P2P WebSocket frame exceeds 8 MiB limit (${payload.size} bytes)")
        }
        val header = ByteArrayOutputStream(14)
        header.write(0x80 or (opcode and 0x0F))
        val maskBit = if (maskPayload) 0x80 else 0x00
        when {
            payload.size < 126 -> header.write(maskBit or payload.size)
            payload.size <= 0xFFFF -> {
                header.write(maskBit or 126)
                header.write((payload.size ushr 8) and 0xFF)
                header.write(payload.size and 0xFF)
            }
            else -> {
                header.write(maskBit or 127)
                val len = payload.size.toLong()
                for (shift in 56 downTo 0 step 8) {
                    header.write(((len ushr shift) and 0xFF).toInt())
                }
            }
        }
        if (maskPayload) {
            val mask = ByteArray(4)
            maskRng.nextBytes(mask)
            header.write(mask)
            val masked = ByteArray(payload.size)
            for (i in payload.indices) {
                masked[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
            }
            out.write(header.toByteArray())
            out.write(masked)
        } else {
            out.write(header.toByteArray())
            out.write(payload)
        }
        out.flush()
    }

    fun readMessage(
        input: InputStream,
        isClient: Boolean,
        onInboundFrame: () -> Unit = {},
        onPingReceived: (ByteArray) -> Unit = {},
        onCloseReceived: () -> Unit = {}
    ): P2PMessage? {
        val assembled = ByteArrayOutputStream()
        while (true) {
            val b0 = input.read()
            if (b0 < 0) return null
            val b1 = input.read()
            if (b1 < 0) return null

            val fin = (b0 and 0x80) != 0
            val opcode = b0 and 0x0F
            val masked = (b1 and 0x80) != 0
            var length = (b1 and 0x7F).toLong()
            if (length == 126L) {
                val h = readByteOrEof(input)
                val l = readByteOrEof(input)
                length = ((h shl 8) or l).toLong()
            } else if (length == 127L) {
                length = 0L
                for (i in 0 until 8) {
                    length = (length shl 8) or readByteOrEof(input).toLong()
                }
            }
            if (length < 0L || length > MAX_MESSAGE_BYTES.toLong() || assembled.size().toLong() > MAX_MESSAGE_BYTES.toLong() - length) {
                throw IOException("P2P WebSocket frame exceeds 8 MiB limit.")
            }
            val maskKey = if (masked) readExact(input, 4) else null
            val payload = readExact(input, length.toInt())
            if (maskKey != null) {
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor maskKey[i and 3].toInt()).toByte()
                }
            }
            onInboundFrame()

            when (opcode) {
                OPCODE_CLOSE -> {
                    onCloseReceived()
                    return null
                }
                OPCODE_PING -> {
                    onPingReceived(payload)
                    continue
                }
                OPCODE_PONG -> {
                    continue
                }
                OPCODE_TEXT, OPCODE_BINARY, OPCODE_CONT -> {
                    assembled.write(payload)
                    if (fin) {
                        val jsonText = assembled.toByteArray().toString(Charsets.UTF_8)
                        return P2PMessage.json.decodeFromString<P2PMessage>(jsonText)
                    }
                }
                else -> throw IOException("Unsupported WebSocket opcode: $opcode")
            }
        }
    }

    private fun readByteOrEof(input: InputStream): Int {
        val b = input.read()
        if (b < 0) throw EOFException("Unexpected EOF in WebSocket frame")
        return b
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val r = input.read(buf, offset, count - offset)
            if (r < 0) throw EOFException("Unexpected EOF reading WebSocket payload")
            offset += r
        }
        return buf
    }
}

/**
 * Generates an ephemeral ECDSA P-256 self-signed X.509 certificate using standard platform JCA
 * (`AndroidOpenSSL` / Conscrypt on Android 10–16, `SunEC` on JDK 21) with ZERO reliance on any
 * `"BC"` JCA provider name or reflection-based JCA provider classes.
 */
internal object EphemeralTlsCertGenerator {
    data class TlsMaterial(
        val sslContext: SSLContext,
        val thumbprint: String
    )

    fun computeSha1Thumbprint(cert: X509Certificate): String {
        val sha1 = MessageDigest.getInstance("SHA-1").digest(cert.encoded)
        return sha1.joinToString("") { "%02X".format(it) }
    }

    fun generateServerTls(): TlsMaterial {
        val rng = SecureRandom()
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"), rng)
        val kp = kpg.generateKeyPair()

        val now = System.currentTimeMillis()
        val notBefore = Date(now - 5 * 60_000L)
        val notAfter = Date(now + 7L * 24 * 3600_000L)
        val subject = X500Name("CN=Skalda-P2P")
        val serial = BigInteger(64, rng).abs().max(BigInteger.ONE)

        val builder = JcaX509v3CertificateBuilder(
            subject,
            serial,
            notBefore,
            notAfter,
            subject,
            kp.public
        )

        val platformSigner = object : ContentSigner {
            private val buffer = ByteArrayOutputStream()
            override fun getAlgorithmIdentifier(): AlgorithmIdentifier =
                AlgorithmIdentifier(X9ObjectIdentifiers.ecdsa_with_SHA256)

            override fun getOutputStream(): OutputStream = buffer

            override fun getSignature(): ByteArray {
                val sig = Signature.getInstance("SHA256withECDSA")
                sig.initSign(kp.private, rng)
                val tbsBytes = buffer.toByteArray()
                sig.update(tbsBytes)
                return sig.sign()
            }
        }

        val holder = builder.build(platformSigner)
        val certFactory = CertificateFactory.getInstance("X.509")
        val cert = certFactory.generateCertificate(ByteArrayInputStream(holder.encoded)) as X509Certificate

        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("skalda", kp.private, CharArray(0), arrayOf(cert))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(ks, CharArray(0))
        }
        val ctx = SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, null, rng)
        }
        return TlsMaterial(ctx, computeSha1Thumbprint(cert))
    }
}

/**
 * Authenticated, full-duplex P2P WebSocket-over-TLS connection supporting async send, correlated RPC,
 * RFC 6455 Ping every 5s, hard 13s Pong watchdog teardown, and clean Close frame echoing.
 */
class P2PConnection internal constructor(
    private val socket: SSLSocket,
    private val input: BufferedInputStream,
    private val output: BufferedOutputStream,
    val remotePeer: PeerIdentity,
    val isIncoming: Boolean,
    val pingIntervalMs: Long = DEFAULT_PING_INTERVAL_MS,
    val pongTimeoutMs: Long = DEFAULT_PONG_TIMEOUT_MS
) : Closeable {
    companion object {
        const val DEFAULT_PING_INTERVAL_MS = 5_000L
        const val DEFAULT_PONG_TIMEOUT_MS = 13_000L
    }

    val connectionId: String = UUID.randomUUID().toString().replace("-", "")
    private val sendMutex = Mutex()
    private val pendingRpc = ConcurrentHashMap<String, CompletableDeferred<P2PMessage>>()
    private val closed = AtomicBoolean(false)
    private val closeFrameSent = AtomicBoolean(false)
    private val disconnectedRaised = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var receiveJob: Job? = null
    private var watchdogJob: Job? = null
    private var pingJob: Job? = null
    @Volatile private var lastInboundNanoTime: Long = System.nanoTime()

    val isOpen: Boolean get() = !closed.get() && !socket.isClosed && socket.isConnected

    @Volatile var onMessageReceived: ((P2PConnection, P2PMessage) -> Unit)? = null
    @Volatile var onDisconnected: ((P2PConnection, String?) -> Unit)? = null

    private fun touchInboundActivity() {
        lastInboundNanoTime = System.nanoTime()
    }

    private fun raiseDisconnectedOnce(reason: String?) {
        if (!disconnectedRaised.compareAndSet(false, true)) return
        for ((_, deferred) in pendingRpc) {
            deferred.cancel()
        }
        pendingRpc.clear()
        onDisconnected?.invoke(this, reason)
    }

    /**
     * Force-aborts the underlying SSLSocket immediately without sending a WebSocket Close frame
     * (used when the 13s Pong watchdog expires or in tests simulating a silent VPN/NAT blackhole).
     */
    fun forceAbort(reason: String = "Heartbeat Pong timeout") {
        closed.set(true)
        runCatching { socket.close() }
        receiveJob?.cancel()
        watchdogJob?.cancel()
        pingJob?.cancel()
        scope.cancel()
        raiseDisconnectedOnce(reason)
    }

    internal fun startReceiveLoop() {
        if (receiveJob != null) return
        touchInboundActivity()
        receiveJob = scope.launch {
            var closeReason: String? = null
            try {
                while (isActive && isOpen) {
                    val msg = RawWebSocketFraming.readMessage(
                        input = input,
                        isClient = !isIncoming,
                        onInboundFrame = { touchInboundActivity() },
                        onPingReceived = { pingPayload ->
                            touchInboundActivity()
                            scope.launch {
                                runCatching {
                                    sendMutex.withLock {
                                        if (isOpen) {
                                            RawWebSocketFraming.writePongFrame(
                                                output,
                                                pingPayload,
                                                maskPayload = !isIncoming
                                            )
                                        }
                                    }
                                }
                            }
                        },
                        onCloseReceived = {
                            touchInboundActivity()
                            // Echo Close frame synchronously under sendMutex if we did not initiate Close,
                            // ensuring clean compatibility with Windows CloseOutputAsync / CloseAsync.
                            if (closeFrameSent.compareAndSet(false, true)) {
                                runBlocking {
                                    withTimeoutOrNull(350L) {
                                        sendMutex.withLock {
                                            if (!socket.isClosed) {
                                                RawWebSocketFraming.writeCloseFrame(
                                                    output,
                                                    1000,
                                                    "Peer closed",
                                                    maskPayload = !isIncoming
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    ) ?: break
                    touchInboundActivity()
                    val corr = msg.correlationId
                    if (!corr.isNullOrEmpty()) {
                        val deferred = pendingRpc.remove(corr)
                        if (deferred != null) {
                            deferred.complete(msg)
                            continue
                        }
                    }
                    if (msg.type == P2PMessageType.KICK_REVOKE) {
                        val kick = runCatching { msg.deserialize<KickRevokePayload>() }.getOrNull()
                        closeReason = kick?.reason ?: "Revoked"
                        onMessageReceived?.invoke(this@P2PConnection, msg)
                        break
                    }
                    onMessageReceived?.invoke(this@P2PConnection, msg)
                }
            } catch (e: CancellationException) {
                closeReason = "Cancelled"
            } catch (e: Exception) {
                closeReason = e.message
            } finally {
                closed.set(true)
                watchdogJob?.cancel()
                pingJob?.cancel()
                runCatching { socket.close() }
                raiseDisconnectedOnce(closeReason)
            }
        }

        val effPingMs = pingIntervalMs.coerceAtLeast(100L)
        val effPongMs = pongTimeoutMs.coerceAtLeast(effPingMs + 150L)
        val checkPeriodMs = (effPingMs / 2L).coerceIn(80L, 1_500L)

        // Pure watchdog coroutine: NEVER acquires sendMutex or writes to OutputStream,
        // so a stalled TCP send buffer can never block the 13s abort deadline.
        watchdogJob = scope.launch {
            try {
                while (isActive && isOpen) {
                    delay(checkPeriodMs)
                    if (!isActive || !isOpen) break
                    val idleMs = (System.nanoTime() - lastInboundNanoTime) / 1_000_000L
                    if (idleMs >= effPongMs) {
                        forceAbort("Heartbeat Pong timeout (${idleMs}ms)")
                        break
                    }
                }
            } catch (_: CancellationException) {
                // Normal shutdown
            } catch (e: Exception) {
                if (isOpen) forceAbort(e.message ?: "Heartbeat watchdog failure")
            }
        }

        // Independent Ping sender coroutine (5s interval).
        pingJob = scope.launch {
            try {
                while (isActive && isOpen) {
                    delay(effPingMs)
                    if (!isActive || !isOpen) break
                    val pingPayload = "skalda-hb-${System.nanoTime()}".toByteArray(Charsets.UTF_8)
                    val sentOk = withTimeoutOrNull(effPongMs) {
                        sendMutex.withLock {
                            if (isOpen) {
                                RawWebSocketFraming.writePingFrame(output, pingPayload, maskPayload = !isIncoming)
                            }
                        }
                        true
                    } ?: false
                    if (!sentOk && isOpen) {
                        forceAbort("Heartbeat Ping send timeout")
                        break
                    }
                }
            } catch (_: CancellationException) {
                // Normal shutdown
            } catch (e: Exception) {
                if (isOpen) forceAbort(e.message ?: "Heartbeat ping failure")
            }
        }
    }

    suspend fun send(message: P2PMessage) {
        if (!isOpen) return
        val jsonText = P2PMessage.json.encodeToString(message)
        try {
            withTimeout(pongTimeoutMs.coerceAtLeast(2_000L)) {
                sendMutex.withLock {
                    if (!isOpen) return@withLock
                    withContext(Dispatchers.IO) {
                        RawWebSocketFraming.writeTextFrame(output, jsonText, maskPayload = !isIncoming)
                    }
                }
            }
        } catch (e: Exception) {
            if (!closed.get()) {
                forceAbort("Send failed on broken connection")
            }
            throw e
        }
    }

    suspend fun request(request: P2PMessage, timeoutMs: Long = 30_000L): P2PMessage {
        val corr = request.correlationId?.takeIf { it.isNotEmpty() } ?: UUID.randomUUID().toString().replace("-", "")
        val envelope = request.copy(correlationId = corr)
        val deferred = CompletableDeferred<P2PMessage>()
        pendingRpc[corr] = deferred
        try {
            send(envelope)
            return withTimeout(timeoutMs) { deferred.await() }
        } finally {
            pendingRpc.remove(corr)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        watchdogJob?.cancel()
        pingJob?.cancel()
        receiveJob?.cancel()
        val shouldSendClose = closeFrameSent.compareAndSet(false, true)
        val sockRef = socket
        val outRef = output
        val mask = !isIncoming
        // Never run blocking socket writes on the caller/UI thread (avoids NetworkOnMainThreadException & UI stalls)
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (shouldSendClose) {
                    withTimeoutOrNull(400L) {
                        sendMutex.withLock {
                            if (!sockRef.isClosed) {
                                RawWebSocketFraming.writeCloseFrame(outRef, 1000, "Closed", maskPayload = mask)
                            }
                        }
                    }
                }
            } finally {
                runCatching { sockRef.close() }
            }
        }
        scope.cancel()
        raiseDisconnectedOnce("Closed")
    }
}

/**
 * TLS + raw RFC 6455 WebSocket + mutual Ed25519 P2P Host listener.
 * 100% wire-compatible with Windows `P2PTransportHost`.
 */
class P2PTransportHost(
    private val identityProvider: () -> PeerIdentity,
    private val privateSeedProvider: () -> ByteArray
) : Closeable {
    private val tlsMaterial = EphemeralTlsCertGenerator.generateServerTls()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: SSLServerSocket? = null
    private var acceptJob: Job? = null

    @Volatile var pingIntervalMs: Long = P2PConnection.DEFAULT_PING_INTERVAL_MS
    @Volatile var pongTimeoutMs: Long = P2PConnection.DEFAULT_PONG_TIMEOUT_MS
    @Volatile var boundPort: Int = 0
        private set

    @Volatile var onClientConnected: ((P2PConnection) -> Unit)? = null

    fun start(port: Int) {
        if (serverSocket != null) return
        val factory = tlsMaterial.sslContext.serverSocketFactory
        val srv = factory.createServerSocket(port, 50, InetAddress.getByName("0.0.0.0")) as SSLServerSocket
        srv.enabledProtocols = srv.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }.toTypedArray()
        srv.needClientAuth = false
        serverSocket = srv
        boundPort = srv.localPort
        acceptJob = scope.launch {
            while (isActive && !srv.isClosed) {
                try {
                    val client = srv.accept() as SSLSocket
                    launch { handleIncomingClient(client) }
                } catch (_: Exception) {
                    if (srv.isClosed || !isActive) break
                }
            }
        }
    }

    private fun handleIncomingClient(socket: SSLSocket) {
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = 15_000
            socket.startHandshake()
            val input = BufferedInputStream(socket.inputStream, 16 * 1024)
            val output = BufferedOutputStream(socket.outputStream, 16 * 1024)

            // 1. Expect HandshakeHello
            val helloMsg = RawWebSocketFraming.readMessage(
                input,
                isClient = false,
                onPingReceived = { p -> runCatching { RawWebSocketFraming.writePongFrame(output, p, maskPayload = false) } }
            )
            if (helloMsg?.type != P2PMessageType.HANDSHAKE_HELLO) {
                reject(socket, output, "Expected HandshakeHello")
                return
            }
            val hello = runCatching { helloMsg.deserialize<HandshakeHelloPayload>() }.getOrNull()
            if (hello == null || hello.identity.publicKeyBase64.isBlank()) {
                reject(socket, output, "Anonymous peers are prohibited")
                return
            }
            if (!P2PHandshake.fingerprintMatches(hello.identity.publicKeyBase64, hello.identity.keyFingerprint)) {
                reject(socket, output, "Public key fingerprint mismatch")
                return
            }

            // 2. Send HandshakeChallenge signed with host Ed25519 key
            val hostId = identityProvider()
            val challenge = P2PHandshake.buildHostChallenge(
                hostIdentity = hostId,
                hostPrivateSeed = privateSeedProvider(),
                clientNonceBase64 = hello.clientNonceBase64,
                tlsThumbprint = tlsMaterial.thumbprint
            )
            RawWebSocketFraming.writeTextFrame(
                output,
                P2PMessage.json.encodeToString(P2PMessage.create(P2PMessageType.HANDSHAKE_CHALLENGE, challenge)),
                maskPayload = false
            )

            // 3. Verify client's Ed25519 signature over challenge
            val proofMsg = RawWebSocketFraming.readMessage(
                input,
                isClient = false,
                onPingReceived = { p -> runCatching { RawWebSocketFraming.writePongFrame(output, p, maskPayload = false) } }
            )
            if (proofMsg?.type != P2PMessageType.HANDSHAKE_PROOF) {
                reject(socket, output, "Expected HandshakeProof")
                return
            }
            val proof = runCatching { proofMsg.deserialize<HandshakeProofPayload>() }.getOrNull()
            if (proof == null || !P2PHandshake.verifyClientProof(
                    hello.identity,
                    hello.clientNonceBase64,
                    challenge.serverNonceBase64,
                    tlsMaterial.thumbprint,
                    proof
                )
            ) {
                reject(socket, output, "Ed25519 signature verification failed")
                return
            }

            RawWebSocketFraming.writeTextFrame(
                output,
                P2PMessage.json.encodeToString(
                    P2PMessage.create(P2PMessageType.HANDSHAKE_COMPLETE, HandshakeCompletePayload(accepted = true))
                ),
                maskPayload = false
            )

            socket.soTimeout = 0
            val remoteAddr = socket.inetAddress?.hostAddress ?: ""
            val verifiedPeer = hello.identity.copy(
                keyFingerprint = P2PHandshake.computeWireFingerprintFromBase64(hello.identity.publicKeyBase64),
                host = remoteAddr,
                port = socket.port
            )
            val conn = P2PConnection(
                socket = socket,
                input = input,
                output = output,
                remotePeer = verifiedPeer,
                isIncoming = true,
                pingIntervalMs = pingIntervalMs,
                pongTimeoutMs = pongTimeoutMs
            )
            onClientConnected?.invoke(conn)
            conn.startReceiveLoop()
        } catch (_: Exception) {
            runCatching { socket.close() }
        }
    }

    private fun reject(socket: SSLSocket, output: OutputStream, reason: String) {
        runCatching {
            val msg = P2PMessage.create(P2PMessageType.HANDSHAKE_COMPLETE, HandshakeCompletePayload(false, reason))
            RawWebSocketFraming.writeTextFrame(output, P2PMessage.json.encodeToString(msg), maskPayload = false)
            RawWebSocketFraming.writeCloseFrame(output, 1008, reason, maskPayload = false)
        }
        runCatching { socket.close() }
    }

    override fun close() {
        acceptJob?.cancel()
        runCatching { serverSocket?.close() }
        serverSocket = null
        boundPort = 0
        scope.cancel()
    }
}

/**
 * TLS + raw RFC 6455 WebSocket + mutual Ed25519 client connector.
 * Binds outgoing TCP sockets to the active Wi-Fi/Ethernet `Network` when a VPN is active on Android.
 */
object P2PPeerClient {
    const val TLS_SNI_HOST = "Skalda-P2P"

    suspend fun connect(
        host: String,
        port: Int,
        localIdentity: PeerIdentity,
        privateSeed: ByteArray,
        connectTimeoutMs: Int = 8_000,
        pingIntervalMs: Long = P2PConnection.DEFAULT_PING_INTERVAL_MS,
        pongTimeoutMs: Long = P2PConnection.DEFAULT_PONG_TIMEOUT_MS,
        socketBinder: ((Socket) -> Unit)? = P2PNetworkInterfaceHelper.defaultSocketBinder
    ): P2PConnection = withContext(Dispatchers.IO) {
        require(localIdentity.publicKeyBase64.isNotBlank()) {
            "Cannot connect anonymously: local Ed25519 identity is required."
        }
        val wireLocalId = localIdentity.copy(
            keyFingerprint = P2PHandshake.computeWireFingerprintFromBase64(localIdentity.publicKeyBase64)
        )

        var serverThumbprint: String? = null
        val trustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val cert = chain?.firstOrNull() ?: throw SecurityException("Missing peer TLS certificate")
                serverThumbprint = EphemeralTlsCertGenerator.computeSha1Thumbprint(cert)
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val sslCtx = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
        }

        var rawSocket = Socket()
        var boundViaLan = false
        if (host != "127.0.0.1" && host != "localhost" && socketBinder != null) {
            boundViaLan = runCatching { socketBinder.invoke(rawSocket) }.isSuccess
        }

        var sslSocket: SSLSocket? = null
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                runCatching { sslSocket?.close() }
                runCatching { rawSocket.close() }
            }
        }
        try {
            rawSocket.tcpNoDelay = true
            try {
                rawSocket.connect(InetSocketAddress(host, port), connectTimeoutMs)
            } catch (e: IOException) {
                // If peer is reachable only over an overlay VPN (e.g. Tailscale/WireGuard), retry unbound
                if (boundViaLan && (e is NoRouteToHostException || e is ConnectException || e is SocketTimeoutException)) {
                    runCatching { rawSocket.close() }
                    rawSocket = Socket().apply { tcpNoDelay = true }
                    rawSocket.connect(InetSocketAddress(host, port), connectTimeoutMs)
                } else {
                    throw e
                }
            }
            // Always pass DNS-valid CN "Skalda-P2P" for TLS SNI (RFC 6066 §3 forbids raw IPv4 literals in SNI,
            // guaranteeing 100% TLS 1.2/1.3 interoperability between Android Conscrypt/BoringSSL and Windows SChannel).
            val socket = sslCtx.socketFactory.createSocket(rawSocket, TLS_SNI_HOST, port, true) as SSLSocket
            sslSocket = socket
            socket.tcpNoDelay = true
            socket.soTimeout = 15_000
            socket.enabledProtocols = socket.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }.toTypedArray()
            runCatching {
                val params = socket.sslParameters
                params.serverNames = listOf(SNIHostName(TLS_SNI_HOST))
                socket.sslParameters = params
            }
            socket.startHandshake()

            val expectedThumb = serverThumbprint?.takeIf { it.isNotBlank() }
                ?: throw SecurityException("Missing server TLS certificate thumbprint.")

            val input = BufferedInputStream(socket.inputStream, 16 * 1024)
            val output = BufferedOutputStream(socket.outputStream, 16 * 1024)

            val clientNonce = P2PHandshake.generateNonceBase64()
            RawWebSocketFraming.writeTextFrame(
                output,
                P2PMessage.json.encodeToString(
                    P2PMessage.create(P2PMessageType.HANDSHAKE_HELLO, HandshakeHelloPayload(wireLocalId, clientNonce))
                ),
                maskPayload = true
            )

            val chalMsg = RawWebSocketFraming.readMessage(
                input,
                isClient = true,
                onPingReceived = { p -> runCatching { RawWebSocketFraming.writePongFrame(output, p, maskPayload = true) } }
            )
            if (chalMsg?.type != P2PMessageType.HANDSHAKE_CHALLENGE) {
                throw SecurityException("Host did not send HandshakeChallenge.")
            }
            val chal = chalMsg.deserialize<HandshakeChallengePayload>()
            val proof = P2PHandshake.verifyHostChallengeAndBuildProof(
                clientIdentity = wireLocalId,
                clientPrivateSeed = privateSeed,
                clientNonceBase64 = clientNonce,
                challenge = chal,
                expectedTlsThumbprint = expectedThumb
            ) ?: throw SecurityException("Host TLS binding or Ed25519 verification failed.")

            RawWebSocketFraming.writeTextFrame(
                output,
                P2PMessage.json.encodeToString(P2PMessage.create(P2PMessageType.HANDSHAKE_PROOF, proof)),
                maskPayload = true
            )

            val doneMsg = RawWebSocketFraming.readMessage(
                input,
                isClient = true,
                onPingReceived = { p -> runCatching { RawWebSocketFraming.writePongFrame(output, p, maskPayload = true) } }
            )
            val done = doneMsg?.deserialize<HandshakeCompletePayload>()
            if (done == null || !done.accepted) {
                throw SecurityException(done?.reason ?: "Handshake rejected by host.")
            }

            socket.soTimeout = 0
            val verifiedHost = chal.hostIdentity.copy(
                keyFingerprint = P2PHandshake.computeWireFingerprintFromBase64(chal.hostIdentity.publicKeyBase64),
                host = host,
                port = port
            )
            P2PConnection(
                socket = socket,
                input = input,
                output = output,
                remotePeer = verifiedHost,
                isIncoming = false,
                pingIntervalMs = pingIntervalMs,
                pongTimeoutMs = pongTimeoutMs
            )
        } catch (e: Exception) {
            runCatching { sslSocket?.close() }
            runCatching { rawSocket.close() }
            throw e
        } finally {
            cancelHandle?.dispose()
        }
    }
}

object P2PChunkVerifier {
    fun verifyChunk(dataBase64: String, expectedSha256: String): ByteArray? {
        val bytes = runCatching { Base64.getDecoder().decode(dataBase64) }.getOrNull() ?: return null
        val actual = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        return if (actual.equals(expectedSha256, ignoreCase = true)) bytes else null
    }

    fun verifyFullAsset(assetStore: AssetStore, expectedAssetHash: String, chunks: List<ByteArray>, originalName: String, mime: String): Boolean {
        val out = ByteArrayOutputStream()
        chunks.forEach { out.write(it) }
        val allBytes = out.toByteArray()
        val actual = MessageDigest.getInstance("SHA-256").digest(allBytes).joinToString("") { "%02x".format(it) }
        if (!actual.equals(expectedAssetHash, ignoreCase = true)) return false
        assetStore.storeStream(allBytes.inputStream(), originalName, mime)
        return true
    }
}
