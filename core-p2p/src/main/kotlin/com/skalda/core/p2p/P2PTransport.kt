package com.skalda.core.p2p

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.skalda.core.storage.AssetStore
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.*
import java.math.BigInteger
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.*
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.*

/**
 * Android NSD / mDNS peer discovery for `_skalda-p2p._tcp.` with scoped `WifiManager.MulticastLock`.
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

    fun registerService(serviceName: String, port: Int) {
        unregisterService()
        val info = NsdServiceInfo().apply {
            this.serviceName = serviceName
            this.serviceType = SERVICE_TYPE
            this.port = port
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {}
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        runCatching { nsdManager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    fun unregisterService() {
        registrationListener?.let { runCatching { nsdManager.unregisterService(it) } }
        registrationListener = null
    }

    fun startDiscovery(onPeerFound: (DiscoveredPeer) -> Unit, onError: (String) -> Unit = {}) {
        stopDiscovery()
        runCatching {
            multicastLock = wifiManager.createMulticastLock("skalda-p2p-mdns").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                nsdManager.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        @Suppress("DEPRECATION")
                        val host = resolved.host?.hostAddress ?: return
                        val peer = DiscoveredPeer(
                            peerId = resolved.serviceName,
                            displayName = resolved.serviceName,
                            host = host,
                            port = resolved.port,
                            keyFingerprint = ""
                        )
                        onPeerFound(peer)
                    }
                })
            }
            override fun onServiceLost(service: NsdServiceInfo) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                onError("mDNS discovery failed ($errorCode)")
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        discoveryListener = listener
        runCatching {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            onError(it.message ?: "NSD unavailable")
        }
    }

    fun stopDiscovery() {
        discoveryListener?.let { listener ->
            runCatching { nsdManager.stopServiceDiscovery(listener) }
        }
        discoveryListener = null
        multicastLock?.let { lock ->
            if (lock.isHeld) runCatching { lock.release() }
        }
        multicastLock = null
    }
}

/**
 * RFC 6455 raw WebSocket framing over TLS streams, 100% wire-compatible with .NET's
 * `WebSocket.CreateFromStream(sslStream, ...)` used in Skalda Windows `v0.2.2-alpha.1`.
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

    fun writeCloseFrame(out: OutputStream, code: Int, reason: String, maskPayload: Boolean) {
        val reasonBytes = reason.toByteArray(Charsets.UTF_8)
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

    fun readMessage(input: InputStream, outForPong: OutputStream, isClient: Boolean): P2PMessage? {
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
            if (length < 0 || assembled.size() + length > MAX_MESSAGE_BYTES) {
                throw IOException("P2P WebSocket frame exceeds 8 MiB limit.")
            }
            val maskKey = if (masked) readExact(input, 4) else null
            val payload = readExact(input, length.toInt())
            if (maskKey != null) {
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor maskKey[i and 3].toInt()).toByte()
                }
            }

            when (opcode) {
                OPCODE_CLOSE -> return null
                OPCODE_PING -> {
                    runCatching { writeFrame(outForPong, OPCODE_PONG, payload, maskPayload = isClient) }
                    continue
                }
                OPCODE_PONG -> continue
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
 * Generates an ephemeral ECDSA P-256 self-signed X.509 certificate and computes its SHA-1 uppercase
 * thumbprint matching .NET `X509Certificate2.Thumbprint`.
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
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"), SecureRandom())
        val kp = kpg.generateKeyPair()

        val now = System.currentTimeMillis()
        val notBefore = Date(now - 5 * 60_000L)
        val notAfter = Date(now + 7L * 24 * 3600_000L)
        val subject = X500Name("CN=Skalda-P2P")
        val serial = BigInteger(64, SecureRandom()).abs().max(BigInteger.ONE)

        val builder = JcaX509v3CertificateBuilder(
            subject,
            serial,
            notBefore,
            notAfter,
            subject,
            kp.public
        )
        val signer = JcaContentSignerBuilder("SHA256withECDSA")
            .setProvider(BouncyCastleProvider())
            .build(kp.private)
        val holder = builder.build(signer)
        val cert = JcaX509CertificateConverter()
            .setProvider(BouncyCastleProvider())
            .getCertificate(holder)

        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("skalda", kp.private, CharArray(0), arrayOf(cert))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(ks, CharArray(0))
        }
        val ctx = SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, null, SecureRandom())
        }
        return TlsMaterial(ctx, computeSha1Thumbprint(cert))
    }
}

/**
 * Authenticated, full-duplex P2P WebSocket-over-TLS connection supporting async send & correlated RPC.
 */
class P2PConnection internal constructor(
    private val socket: SSLSocket,
    private val input: BufferedInputStream,
    private val output: BufferedOutputStream,
    val remotePeer: PeerIdentity,
    val isIncoming: Boolean
) : Closeable {
    val connectionId: String = UUID.randomUUID().toString().replace("-", "")
    private val sendMutex = Mutex()
    private val pendingRpc = ConcurrentHashMap<String, CompletableDeferred<P2PMessage>>()
    private val closed = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var receiveJob: Job? = null

    val isOpen: Boolean get() = !closed.get() && !socket.isClosed && socket.isConnected

    @Volatile var onMessageReceived: ((P2PConnection, P2PMessage) -> Unit)? = null
    @Volatile var onDisconnected: ((P2PConnection, String?) -> Unit)? = null

    internal fun startReceiveLoop() {
        receiveJob = scope.launch {
            var closeReason: String? = null
            try {
                while (isActive && isOpen) {
                    val msg = RawWebSocketFraming.readMessage(input, output, isClient = !isIncoming) ?: break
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
                for ((_, deferred) in pendingRpc) {
                    deferred.cancel()
                }
                pendingRpc.clear()
                runCatching { socket.close() }
                onDisconnected?.invoke(this@P2PConnection, closeReason)
            }
        }
    }

    suspend fun send(message: P2PMessage) {
        if (!isOpen) return
        val jsonText = P2PMessage.json.encodeToString(message)
        sendMutex.withLock {
            if (!isOpen) return
            withContext(Dispatchers.IO) {
                RawWebSocketFraming.writeTextFrame(output, jsonText, maskPayload = !isIncoming)
            }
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
        runCatching { RawWebSocketFraming.writeCloseFrame(output, 1000, "Closed", maskPayload = !isIncoming) }
        runCatching { socket.close() }
        receiveJob?.cancel()
        scope.cancel()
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
            val helloMsg = RawWebSocketFraming.readMessage(input, output, isClient = false)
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
            val proofMsg = RawWebSocketFraming.readMessage(input, output, isClient = false)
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
            val conn = P2PConnection(socket, input, output, verifiedPeer, isIncoming = true)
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
 * 100% wire-compatible with Windows `P2PPeerClient`.
 */
object P2PPeerClient {
    suspend fun connect(
        host: String,
        port: Int,
        localIdentity: PeerIdentity,
        privateSeed: ByteArray,
        connectTimeoutMs: Int = 10_000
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
        val socket = sslCtx.socketFactory.createSocket() as SSLSocket
        try {
            socket.connect(InetSocketAddress(host, port), connectTimeoutMs)
            socket.tcpNoDelay = true
            socket.soTimeout = 15_000
            socket.enabledProtocols = socket.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }.toTypedArray()
            socket.startHandshake()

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

            val chalMsg = RawWebSocketFraming.readMessage(input, output, isClient = true)
            if (chalMsg?.type != P2PMessageType.HANDSHAKE_CHALLENGE) {
                throw SecurityException("Host did not send HandshakeChallenge.")
            }
            val chal = chalMsg.deserialize<HandshakeChallengePayload>()
            val proof = P2PHandshake.verifyHostChallengeAndBuildProof(
                clientIdentity = wireLocalId,
                clientPrivateSeed = privateSeed,
                clientNonceBase64 = clientNonce,
                challenge = chal,
                expectedTlsThumbprint = serverThumbprint
            ) ?: throw SecurityException("Host TLS binding or Ed25519 verification failed.")

            RawWebSocketFraming.writeTextFrame(
                output,
                P2PMessage.json.encodeToString(P2PMessage.create(P2PMessageType.HANDSHAKE_PROOF, proof)),
                maskPayload = true
            )

            val doneMsg = RawWebSocketFraming.readMessage(input, output, isClient = true)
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
            P2PConnection(socket, input, output, verifiedHost, isIncoming = false)
        } catch (e: Exception) {
            runCatching { socket.close() }
            throw e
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
