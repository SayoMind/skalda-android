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
        val hostId = PeerIdentity("host1", "PC Host", null, emptyList(), hostKp.publicKeyBase64, P2PHandshake.computeWireFingerprint(hostKp.publicKey))
        val clientId = PeerIdentity("cli1", "Android Phone", null, emptyList(), clientKp.publicKeyBase64, P2PHandshake.computeWireFingerprint(clientKp.publicKey))

        val clientNonce = P2PHandshake.generateNonceBase64()
        val challenge = P2PHandshake.buildHostChallenge(hostId, hostKp.privateSeed, clientNonce, "TLS-THUMB-1")
        val proof = P2PHandshake.verifyHostChallengeAndBuildProof(clientId, clientKp.privateSeed, clientNonce, challenge, "TLS-THUMB-1")
        assertNotNull(proof)
        assertTrue(P2PHandshake.verifyClientProof(clientId, clientNonce, challenge.serverNonceBase64, "TLS-THUMB-1", proof!!))

        // Tampered host signature must fail
        val tampered = challenge.copy(hostProofSignatureBase64 = Base64.getEncoder().encodeToString(ByteArray(64)))
        assertNull(P2PHandshake.verifyHostChallengeAndBuildProof(clientId, clientKp.privateSeed, clientNonce, tampered, "TLS-THUMB-1"))
    }

    @Test
    fun crdtConvergence_and_readOnlyEnforcement() {
        val peerA = CrdtDocumentEngine("peerA")
        val peerB = CrdtDocumentEngine("peerB")

        val insertBlock = peerA.createBlockInsert("sec1", "page1", "b1", "page1", "a0", "paragraph", "peerA", "Alice")
        assertTrue(peerB.applyOperation(insertBlock, ShareAccessLevel.EDIT))

        val opsA = peerA.createTextInsert("sec1", "page1", "b1", 0, "Hello", "peerA", "Alice")
        val opsB = peerB.createTextInsert("sec1", "page1", "b1", 0, "World", "peerB", "Bob")

        // Apply in opposite orders
        opsB.forEach { assertTrue(peerA.applyOperation(it, ShareAccessLevel.EDIT)) }
        opsA.forEach { assertTrue(peerB.applyOperation(it, ShareAccessLevel.EDIT)) }

        assertEquals(peerA.getBlockText("b1"), peerB.getBlockText("b1"))
        assertEquals(10, peerA.getBlockText("b1").length)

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
            textValue = "X"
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
