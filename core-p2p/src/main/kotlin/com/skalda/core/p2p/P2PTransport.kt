package com.skalda.core.p2p

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.skalda.core.storage.AssetStore
import okhttp3.*
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit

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

    fun startDiscovery(onPeerFound: (DiscoveredPeer) -> Unit, onError: (String) -> Unit = {}) {
        stopDiscovery()
        multicastLock = wifiManager.createMulticastLock("skalda-p2p-mdns").apply {
            setReferenceCounted(false)
            acquire()
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                nsdManager.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                    override fun onServiceResolved(resolved: NsdServiceInfo) {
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
 * WebSocket P2P transport client + SHA-256 chunk verifier.
 */
class P2PWebSocketClient(
    private val localIdentity: PeerIdentity,
    private val privateSeed: ByteArray
) {
    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private var webSocket: WebSocket? = null

    fun connect(
        host: String,
        port: Int,
        useTls: Boolean = true,
        onMessage: (P2PMessage) -> Unit,
        onStateChanged: (String) -> Unit
    ) {
        val scheme = if (useTls) "wss" else "ws"
        val req = Request.Builder().url("$scheme://$host:$port/skalda-p2p").build()
        val clientNonce = P2PHandshake.generateNonceBase64()

        webSocket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                onStateChanged("Handshaking…")
                val hello = P2PMessage.create(
                    P2PMessageType.HANDSHAKE_HELLO,
                    HandshakeHelloPayload(localIdentity, clientNonce)
                )
                ws.send(P2PMessage.json.encodeToString(hello))
            }

            override fun onMessage(ws: WebSocket, text: String) {
                val msg = runCatching { P2PMessage.json.decodeFromString<P2PMessage>(text) }.getOrNull() ?: return
                if (msg.type == P2PMessageType.HANDSHAKE_CHALLENGE) {
                    val challenge = msg.deserialize<HandshakeChallengePayload>()
                    val proof = P2PHandshake.verifyHostChallengeAndBuildProof(privateSeed, clientNonce, challenge)
                    if (proof == null) {
                        onStateChanged("Handshake rejected: invalid host Ed25519 signature")
                        ws.close(4001, "Invalid signature")
                        return
                    }
                    ws.send(P2PMessage.json.encodeToString(P2PMessage.create(P2PMessageType.HANDSHAKE_PROOF, proof)))
                    onStateChanged("Connected to ${challenge.hostIdentity.displayName}")
                } else {
                    onMessage(msg)
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                onStateChanged("Disconnected: ${t.message}")
            }
        })
    }

    fun send(message: P2PMessage) {
        webSocket?.send(P2PMessage.json.encodeToString(message))
    }

    fun disconnect() {
        webSocket?.close(1000, "User disconnected")
        webSocket = null
    }
}

object P2PChunkVerifier {
    fun verifyChunk(dataBase64: String, expectedSha256: String): ByteArray? {
        val bytes = Base64.getDecoder().decode(dataBase64)
        val actual = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        return if (actual.equals(expectedSha256, ignoreCase = true)) bytes else null
    }

    fun verifyFullAsset(assetStore: AssetStore, expectedAssetHash: String, chunks: List<ByteArray>, originalName: String, mime: String): Boolean {
        val allBytes = chunks.fold(ByteArray(0)) { acc, b -> acc + b }
        val actual = MessageDigest.getInstance("SHA-256").digest(allBytes).joinToString("") { "%02x".format(it) }
        if (!actual.equals(expectedAssetHash, ignoreCase = true)) return false
        assetStore.storeStream(allBytes.inputStream(), originalName, mime)
        return true
    }
}
