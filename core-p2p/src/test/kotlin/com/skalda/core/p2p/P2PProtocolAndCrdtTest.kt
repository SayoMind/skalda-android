package com.skalda.core.p2p

import com.skalda.core.crypto.Ed25519Engine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.util.Base64

class P2PProtocolAndCrdtTest {
    @Test
    fun ed25519MutualHandshake_succeedsAndRejectsTampering() {
        val hostKp = Ed25519Engine.generateKeyPair()
        val clientKp = Ed25519Engine.generateKeyPair()
        val hostId = PeerIdentity("host1", "PC Host", null, emptyList(), hostKp.publicKeyBase64, hostKp.keyFingerprint)
        val clientId = PeerIdentity("cli1", "Android Phone", null, emptyList(), clientKp.publicKeyBase64, clientKp.keyFingerprint)

        val clientNonce = P2PHandshake.generateNonceBase64()
        val challenge = P2PHandshake.buildHostChallenge(hostId, hostKp.privateSeed, clientNonce, "tls-thumb-1")
        val proof = P2PHandshake.verifyHostChallengeAndBuildProof(clientKp.privateSeed, clientNonce, challenge)
        assertNotNull(proof)
        assertTrue(P2PHandshake.verifyClientProof(clientId, clientNonce, challenge.serverNonceBase64, "tls-thumb-1", proof!!))

        // Tampered host signature must fail
        val tampered = challenge.copy(hostProofSignatureBase64 = Base64.getEncoder().encodeToString(ByteArray(64)))
        assertNull(P2PHandshake.verifyHostChallengeAndBuildProof(clientKp.privateSeed, clientNonce, tampered))
    }

    @Test
    fun crdtConvergence_and_readOnlyEnforcement() {
        val peerA = CrdtDocumentEngine("peerA")
        val peerB = CrdtDocumentEngine("peerB")

        val op1 = peerA.createLocalOp(CrdtOpKind.BLOCK_INSERT, "sec1", "page1", "b1", "Alice", textValue = "Hello")
        val op2 = peerB.createLocalOp(CrdtOpKind.TEXT_INSERT, "sec1", "page1", "b1", "Bob", textValue = " World")

        // Apply in opposite order
        assertTrue(peerA.applyOperation(op2, ShareAccessLevel.EDIT))
        assertTrue(peerB.applyOperation(op1, ShareAccessLevel.EDIT))

        assertEquals(peerA.getBlockText("b1"), peerB.getBlockText("b1"))

        // ReadOnly peer cannot mutate
        val forbiddenOp = CrdtOperation(
            id = CrdtOpId(99, "roPeer", 1),
            kind = CrdtOpKind.TEXT_INSERT,
            sectionPageId = "sec1",
            pageId = "page1",
            blockId = "b1",
            authorId = "roPeer",
            authorName = "Viewer",
            timestampUtcMs = 0L,
            textValue = " HACK"
        )
        assertFalse(peerA.applyOperation(forbiddenOp, ShareAccessLevel.READ_ONLY))
    }

    @Test
    fun chunkVerifier_validatesSha256() {
        val data = "skalda-chunk-data".toByteArray()
        val sha = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        val b64 = Base64.getEncoder().encodeToString(data)

        assertNotNull(P2PChunkVerifier.verifyChunk(b64, sha))
        assertNull(P2PChunkVerifier.verifyChunk(b64, "0000"))
    }
}
