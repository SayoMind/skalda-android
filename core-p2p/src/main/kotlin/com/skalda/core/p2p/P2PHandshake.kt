package com.skalda.core.p2p

import com.skalda.core.crypto.Ed25519Engine
import java.security.SecureRandom
import java.util.Base64

/**
 * Mutual Ed25519 challenge-response handshake 100% wire-compatible with Skalda Windows `v0.2.2-alpha.1`
 * (`P2PTransport.cs`). Anonymous P2P is strictly prohibited.
 */
object P2PHandshake {
    private val rng = SecureRandom()

    fun generateNonceBase64(): String {
        val bytes = ByteArray(32)
        rng.nextBytes(bytes)
        return Base64.getEncoder().encodeToString(bytes)
    }

    /**
     * Windows `P2PTransportHost.ComputeKeyFingerprint`: first 16 lowercase hex chars of SHA-256(publicKey).
     */
    fun computeWireFingerprint(publicKey: ByteArray): String =
        Ed25519Engine.computeFingerprint(publicKey).take(16)

    fun computeWireFingerprintFromBase64(publicKeyBase64: String): String =
        computeWireFingerprint(Base64.getDecoder().decode(publicKeyBase64))

    fun fingerprintMatches(publicKeyBase64: String, claimedFingerprint: String): Boolean {
        val trimmed = claimedFingerprint.trim()
        if (trimmed.isEmpty()) return false
        val full = runCatching { Ed25519Engine.computeFingerprintFromBase64(publicKeyBase64) }.getOrNull() ?: return false
        val short = full.take(16)
        return trimmed.equals(short, ignoreCase = true) || trimmed.equals(full, ignoreCase = true)
    }

    fun hostTranscript(clientNonceBase64: String, serverNonceBase64: String, tlsThumbprint: String, hostPeerId: String): ByteArray =
        "$clientNonceBase64|$serverNonceBase64|$tlsThumbprint|$hostPeerId".toByteArray(Charsets.UTF_8)

    fun clientTranscript(serverNonceBase64: String, clientNonceBase64: String, tlsThumbprint: String, clientPeerId: String): ByteArray =
        "$serverNonceBase64|$clientNonceBase64|$tlsThumbprint|$clientPeerId".toByteArray(Charsets.UTF_8)

    fun buildHostChallenge(
        hostIdentity: PeerIdentity,
        hostPrivateSeed: ByteArray,
        clientNonceBase64: String,
        tlsThumbprint: String
    ): HandshakeChallengePayload {
        val serverNonce = generateNonceBase64()
        val transcript = hostTranscript(clientNonceBase64, serverNonce, tlsThumbprint, hostIdentity.peerId)
        val sig = Ed25519Engine.signBase64(hostPrivateSeed, transcript)
        return HandshakeChallengePayload(
            hostIdentity = hostIdentity,
            serverNonceBase64 = serverNonce,
            tlsThumbprint = tlsThumbprint,
            hostProofSignatureBase64 = sig
        )
    }

    fun verifyHostChallengeAndBuildProof(
        clientIdentity: PeerIdentity,
        clientPrivateSeed: ByteArray,
        clientNonceBase64: String,
        challenge: HandshakeChallengePayload,
        expectedTlsThumbprint: String? = null
    ): HandshakeProofPayload? {
        if (expectedTlsThumbprint != null) {
            if (expectedTlsThumbprint.isBlank() ||
                !challenge.tlsThumbprint.equals(expectedTlsThumbprint, ignoreCase = true)
            ) {
                return null
            }
        } else if (challenge.tlsThumbprint.isBlank()) {
            return null
        }
        if (!fingerprintMatches(challenge.hostIdentity.publicKeyBase64, challenge.hostIdentity.keyFingerprint)) {
            return null
        }
        val hostSig = challenge.hostProofSignatureBase64 ?: return null
        val hTranscript = hostTranscript(clientNonceBase64, challenge.serverNonceBase64, challenge.tlsThumbprint, challenge.hostIdentity.peerId)
        if (!Ed25519Engine.verifyBase64(challenge.hostIdentity.publicKeyBase64, hTranscript, hostSig)) {
            return null
        }

        val cTranscript = clientTranscript(challenge.serverNonceBase64, clientNonceBase64, challenge.tlsThumbprint, clientIdentity.peerId)
        return HandshakeProofPayload(Ed25519Engine.signBase64(clientPrivateSeed, cTranscript))
    }

    fun verifyClientProof(
        clientIdentity: PeerIdentity,
        clientNonceBase64: String,
        serverNonceBase64: String,
        tlsThumbprint: String,
        proof: HandshakeProofPayload
    ): Boolean {
        val transcript = clientTranscript(serverNonceBase64, clientNonceBase64, tlsThumbprint, clientIdentity.peerId)
        return Ed25519Engine.verifyBase64(clientIdentity.publicKeyBase64, transcript, proof.clientProofSignatureBase64)
    }
}
