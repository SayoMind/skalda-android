package com.skalda.core.crypto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Ed25519EngineTest {
    private fun hexToBytes(hex: String): ByteArray =
        hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    @Test
    fun rfc8032Vector1_emptyMessage() {
        val seed = hexToBytes("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60")
        val expectedPub = "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"
        val expectedSig =
            "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155" +
                "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b"

        val kp = Ed25519Engine.fromPrivateSeed(seed)
        assertEquals(expectedPub, bytesToHex(kp.publicKey))

        val sig = Ed25519Engine.sign(seed, ByteArray(0))
        assertEquals(expectedSig, bytesToHex(sig))
        assertTrue(Ed25519Engine.verify(kp.publicKey, ByteArray(0), sig))
        assertFalse(Ed25519Engine.verify(kp.publicKey, byteArrayOf(1), sig))
    }

    @Test
    fun passwordHasher_roundTripAndRejectWrong() {
        val hash = PasswordHasher.hash("Skalda-Secret-42")
        assertTrue(PasswordHasher.verify("Skalda-Secret-42", hash))
        assertFalse(PasswordHasher.verify("wrong-pin", hash))
    }
}
