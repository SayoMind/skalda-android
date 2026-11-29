package com.skalda.core.crypto

import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

data class Ed25519KeyPair(
    val privateSeed: ByteArray,
    val publicKey: ByteArray
) {
    val publicKeyBase64: String
        get() = Base64.getEncoder().encodeToString(publicKey)

    val keyFingerprint: String
        get() = Ed25519Engine.computeFingerprint(publicKey)
}

/**
 * RFC 8032 Ed25519 signing, verification, and SHA-256 key fingerprint computation
 * compatible with Skalda Windows (`Skalda.Core.Identity.Ed25519`).
 */
object Ed25519Engine {
    private val secureRandom = SecureRandom()

    fun generateKeyPair(): Ed25519KeyPair {
        val priv = Ed25519PrivateKeyParameters(secureRandom)
        val pub = priv.generatePublicKey()
        return Ed25519KeyPair(priv.encoded, pub.encoded)
    }

    fun fromPrivateSeed(seed: ByteArray): Ed25519KeyPair {
        require(seed.size == 32) { "Ed25519 private seed must be 32 bytes" }
        val priv = Ed25519PrivateKeyParameters(seed, 0)
        val pub = priv.generatePublicKey()
        return Ed25519KeyPair(priv.encoded, pub.encoded)
    }

    fun sign(privateSeed: ByteArray, message: ByteArray): ByteArray {
        require(privateSeed.size == 32) { "Ed25519 private seed must be 32 bytes" }
        val priv = Ed25519PrivateKeyParameters(privateSeed, 0)
        val signer = Ed25519Signer()
        signer.init(true, priv)
        signer.update(message, 0, message.size)
        return signer.generateSignature()
    }

    fun signBase64(privateSeed: ByteArray, message: ByteArray): String =
        Base64.getEncoder().encodeToString(sign(privateSeed, message))

    fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (publicKey.size != 32 || signature.size != 64) return false
        return try {
            val pub = Ed25519PublicKeyParameters(publicKey, 0)
            val verifier = Ed25519Signer()
            verifier.init(false, pub)
            verifier.update(message, 0, message.size)
            verifier.verifySignature(signature)
        } catch (_: Exception) {
            false
        }
    }

    fun verifyBase64(publicKeyBase64: String, message: ByteArray, signatureBase64: String): Boolean {
        return try {
            val pub = Base64.getDecoder().decode(publicKeyBase64)
            val sig = Base64.getDecoder().decode(signatureBase64)
            verify(pub, message, sig)
        } catch (_: Exception) {
            false
        }
    }

    fun computeFingerprint(publicKey: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(publicKey)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun computeFingerprintFromBase64(publicKeyBase64: String): String =
        computeFingerprint(Base64.getDecoder().decode(publicKeyBase64))
}
