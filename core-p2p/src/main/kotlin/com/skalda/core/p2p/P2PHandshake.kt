package com.skalda.core.p2p

import com.skalda.core.crypto.Ed25519Engine
import java.security.SecureRandom
import java.util.Base64

/**
 * Mutual Ed25519 challenge-response handshake (no anonymous P2P allowed).
 */
object P2PHandshake {
    private val rng = SecureRandom()

    fun generateNonceBase64(): String {
        val bytes = ByteArray(32)
        rng.nextBytes(bytes)
        return Base64.getEncoder().encodeToString(bytes)
    }

    fun buildHostChallenge(
        hostIdentity: PeerIdentity,
        hostPrivateSeed: ByteArray,
        clientNonceBase64: String,
        tlsThumbprint: String
    ): HandshakeChallengePayload {
        val serverNonce = generateNonceBase64()
        val transcript = "skalda-p2p-host|$clientNonceBase64|$serverNonce|$tlsThumbprint".toByteArray(Charsets.UTF_8)
        val sig = Ed25519Engine.signBase64(hostPrivateSeed, transcript)
        return HandshakeChallengePayload(
            hostIdentity = hostIdentity,
            serverNonceBase64 = serverNonce,
            tlsThumbprint = tlsThumbprint,
            hostProofSignatureBase64 = sig
        )
    }

    fun verifyHostChallengeAndBuildProof(
        clientPrivateSeed: ByteArray,
        clientNonceBase64: String,
        challenge: HandshakeChallengePayload
    ): HandshakeProofPayload? {
        val hostSig = challenge.hostProofSignatureBase64 ?: return null
        val transcript = "skalda-p2p-host|$clientNonceBase64|${challenge.serverNonceBase64}|${challenge.tlsThumbprint}".toByteArray(Charsets.UTF_8)
        val ok = Ed25519Engine.verifyBase64(challenge.hostIdentity.publicKeyBase64, transcript, hostSig)
        if (!ok) return null

        val clientTranscript = "skalda-p2p-client|$clientNonceBase64|${challenge.serverNonceBase64}|${challenge.tlsThumbprint}".toByteArray(Charsets.UTF_8)
        return HandshakeProofPayload(Ed25519Engine.signBase64(clientPrivateSeed, clientTranscript))
    }

    fun verifyClientProof(
        clientIdentity: PeerIdentity,
        clientNonceBase64: String,
        serverNonceBase64: String,
        tlsThumbprint: String,
        proof: HandshakeProofPayload
    ): Boolean {
        val transcript = "skalda-p2p-client|$clientNonceBase64|$serverNonceBase64|$tlsThumbprint".toByteArray(Charsets.UTF_8)
        return Ed25519Engine.verifyBase64(clientIdentity.publicKeyBase64, transcript, proof.clientProofSignatureBase64)
    }
}
