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

    @Test
    fun windowsV040JsonParity_shareInvitePresenceUpdateAndDualChunkManifest() {
        // 1. ShareInvite exact Windows camelCase JSON wire format
        val winShareInviteJson = """
            {"type":60,"corr":"inv-corr-1","payload":"{\"inviteId\":\"inv001\",\"sectionPageId\":\"sec42\",\"sectionTitle\":\"Roadmap\",\"hostIp\":\"192.168.1.10\",\"hostPort\":47820,\"hostDisplayName\":\"Alice PC\",\"hostDeviceName\":\"THINKPAD-X1\",\"accessLevel\":1}"}
        """.trimIndent()
        val decodedInviteMsg = P2PMessage.json.decodeFromString<P2PMessage>(winShareInviteJson)
        assertEquals(P2PMessageType.SHARE_INVITE, decodedInviteMsg.type)
        assertEquals("inv-corr-1", decodedInviteMsg.correlationId)
        val invite = decodedInviteMsg.deserialize<ShareInvitePayload>()
        assertEquals("inv001", invite.inviteId)
        assertEquals("sec42", invite.sectionPageId)
        assertEquals("Roadmap", invite.sectionTitle)
        assertEquals("192.168.1.10", invite.hostIp)
        assertEquals(47820, invite.hostPort)
        assertEquals("Alice PC", invite.hostDisplayName)
        assertEquals("THINKPAD-X1", invite.hostDeviceName)
        assertEquals(ShareAccessLevel.EDIT.wireValue, invite.accessLevel)

        // Round-trip ShareInvite & ShareInviteAck back to JSON preserving camelCase keys
        val encodedInvite = P2PMessage.json.encodeToString(P2PMessage.create(P2PMessageType.SHARE_INVITE, invite))
        assertTrue(encodedInvite.contains("\\\"hostDeviceName\\\":\\\"THINKPAD-X1\\\""))
        assertTrue(encodedInvite.contains("\\\"accessLevel\\\":1"))
        val encodedAck = P2PMessage.json.encodeToString(
            P2PMessage.create(P2PMessageType.SHARE_INVITE_ACK, ShareInviteAckPayload("inv001", true), "inv-corr-1")
        )
        assertTrue(encodedAck.contains("\"type\":61"))
        assertTrue(encodedAck.contains("\\\"received\\\":true"))

        // 2. PresenceUpdate exact Windows camelCase JSON wire format (with deviceName & caretOffset)
        val winPresenceJson = """
            {"type":30,"payload":"{\"state\":{\"peerId\":\"win_u1\",\"displayName\":\"Dmitry\",\"domainAccount\":\"CORP\\\\dmitry\",\"pageId\":\"p1\",\"blockId\":\"b7\",\"caretOffset\":12,\"accessLevel\":1,\"baseColorHex\":\"#2563EB\",\"updatedAtUtc\":\"2026-12-24T04:00:00Z\",\"deviceName\":\"WORKSTATION-11\"}}"}
        """.trimIndent()
        val decodedPresMsg = P2PMessage.json.decodeFromString<P2PMessage>(winPresenceJson)
        assertEquals(P2PMessageType.PRESENCE_UPDATE, decodedPresMsg.type)
        val pres = decodedPresMsg.deserialize<PresenceUpdatePayload>().state
        assertEquals("win_u1", pres.peerId)
        assertEquals("Dmitry", pres.displayName)
        assertEquals("p1", pres.pageId)
        assertEquals("b7", pres.blockId)
        assertEquals(12, pres.caretOffset)
        assertEquals("WORKSTATION-11", pres.deviceName)

        // 3. Dual chunkHashes (Android 64 KB) + chunks (Windows 256 KB) manifest compatibility
        val androidStyleJson = """
            {"version":1,"assetHash":"${"a".repeat(64)}","chunkSize":65536,"totalSize":70000,"chunkHashes":["${"b".repeat(64)}","${"c".repeat(64)}"]}
        """.trimIndent()
        val androidManifest = P2PMessage.json.decodeFromString<com.skalda.core.storage.AssetChunkManifest>(androidStyleJson)
        val androidEntries = androidManifest.resolvedEntries()
        assertEquals(2, androidEntries.size)
        assertEquals(65536, androidEntries[0].length)
        assertEquals(4464, androidEntries[1].length)
        assertEquals(listOf("b".repeat(64), "c".repeat(64)), androidManifest.resolvedChunkHashes())

        val windowsStyleJson = """
            {"version":1,"assetHash":"${"d".repeat(64)}","chunkSize":262144,"totalSize":300000,"chunks":[{"index":0,"offset":0,"length":262144,"sha256":"${"E".repeat(64)}"},{"index":1,"offset":262144,"length":37856,"sha256":"${"F".repeat(64)}"}]}
        """.trimIndent()
        val windowsManifest = P2PMessage.json.decodeFromString<com.skalda.core.storage.AssetChunkManifest>(windowsStyleJson)
        val winEntries = windowsManifest.resolvedEntries()
        assertEquals(2, winEntries.size)
        assertEquals("e".repeat(64), winEntries[0].sha256)
        assertEquals(listOf("e".repeat(64), "f".repeat(64)), windowsManifest.resolvedChunkHashes())
    }

    @Test
    fun heartbeatDefaultTimeouts_are5sPingAnd13sPong_andFramingRejectsLongOverflow() {
        assertEquals(5_000L, P2PConnection.DEFAULT_PING_INTERVAL_MS)
        assertEquals(13_000L, P2PConnection.DEFAULT_PONG_TIMEOUT_MS)

        // Craft a frame with 64-bit length == Long.MAX_VALUE (0x7FFF_FFFF_FFFF_FFFF) -> must throw IOException, not NegativeArraySizeException
        val crafted = byteArrayOf(
            0x81.toByte(), // FIN + TEXT
            0x7F.toByte(), // unmasked + 127 (64-bit extended length)
            0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()
        )
        var threwIo = false
        try {
            RawWebSocketFraming.readMessage(java.io.ByteArrayInputStream(crafted), isClient = true)
        } catch (_: java.io.IOException) {
            threwIo = true
        }
        assertTrue("Oversized 64-bit WebSocket frame must throw IOException", threwIo)
    }

    @Test
    fun crdtLww_pageMetaConvergesRegardlessOfArrivalOrder_andStaleInsertNeverResurrectsDeletedBlock() {
        val peerA = CrdtDocumentEngine("peerA")
        val peerB = CrdtDocumentEngine("peerB")

        val opLow = CrdtOperation(
            id = CrdtOpId(lamport = 5, peerId = "peerA", seq = 1),
            kind = CrdtOpKind.PAGE_META_UPDATE,
            sectionPageId = "sec1",
            pageId = "p1",
            blockId = "p1",
            authorId = "peerA",
            authorName = "Alice",
            timestampUtcMs = 1000L,
            metaKey = "title",
            metaValue = "Title A"
        )
        val opHigh = CrdtOperation(
            id = CrdtOpId(lamport = 6, peerId = "peerB", seq = 1),
            kind = CrdtOpKind.PAGE_META_UPDATE,
            sectionPageId = "sec1",
            pageId = "p1",
            blockId = "p1",
            authorId = "peerB",
            authorName = "Bob",
            timestampUtcMs = 1001L,
            metaKey = "title",
            metaValue = "Title B"
        )

        // Apply in opposite orders on A and B -> both must converge to "Title B"
        peerA.applyOperation(opLow, isRemote = true)
        peerA.applyOperation(opHigh, isRemote = true)

        peerB.applyOperation(opHigh, isRemote = true)
        peerB.applyOperation(opLow, isRemote = true)

        assertEquals("Title B", peerA.getPageMeta("p1", "title")?.first)
        assertEquals("Title B", peerB.getPageMeta("p1", "title")?.first)

        // Stale BLOCK_INSERT arriving after newer BLOCK_DELETE must NOT resurrect block
        val delOp = CrdtOperation(
            id = CrdtOpId(lamport = 10, peerId = "peerB", seq = 2),
            kind = CrdtOpKind.BLOCK_DELETE,
            sectionPageId = "sec1",
            pageId = "p1",
            blockId = "b_del",
            authorId = "peerB",
            authorName = "Bob",
            timestampUtcMs = 2000L
        )
        val staleInsert = CrdtOperation(
            id = CrdtOpId(lamport = 4, peerId = "peerA", seq = 2),
            kind = CrdtOpKind.BLOCK_INSERT,
            sectionPageId = "sec1",
            pageId = "p1",
            blockId = "b_del",
            authorId = "peerA",
            authorName = "Alice",
            timestampUtcMs = 1500L,
            parentId = "p1",
            sortKey = "a0",
            blockType = "paragraph"
        )
        peerA.applyOperation(delOp, isRemote = true)
        peerA.applyOperation(staleInsert, isRemote = true)
        assertTrue("Deleted block must stay deleted when older BLOCK_INSERT arrives", peerA.getBlock("b_del")!!.isDeleted)
    }

    @Test
    fun supplementaryCharactersSurviveWindowsWireAndOutOfOrderDelivery() {
        val sender = CrdtDocumentEngine("a")
        val receiver = CrdtDocumentEngine("b")
        val text = "A\uD83D\uDE80Z"
        val ops = sender.createTextInsert("s", "p", "b", 0, text, "a", "Alice")
        assertEquals(0xD83D, ops[1].utf16Unit)
        assertEquals("\uFFFD", ops[2].textValue)
        ops.reversed().forEach {
            val wire = P2PMessage.json.encodeToString(it).toByteArray()
            receiver.applyOperation(P2PMessage.json.decodeFromString<CrdtOperation>(wire.decodeToString()), true)
        }
        assertEquals(text, receiver.getBlockText("b"))
    }

    @Test
    fun databaseViewsAndTombstonesConvergeAndClearOnDisconnect() {
        val sender = CrdtDocumentEngine("a")
        val receiver = CrdtDocumentEngine("b")
        val view = DatabaseViewPayload("v", null, "Board", "board", "{}", "V")
        val first = sender.createDatabaseViewUpsert("s", "d", view, "a", "Alice")
        val last = sender.createDatabaseViewUpsert("s", "d", view.copy(name = "Later"), "a", "Alice")
        val property = sender.createDatabasePropertyUpsert("s", "d", "p", "Status", "status", "{}", "a", "Alice", sortKey = "aV")
        val delete = sender.createDatabasePropertyUpsert("s", "d", "p", "Status", "status", "{}", "a", "Alice", deleted = true)
        assertEquals(11, first.kind)
        assertEquals(12, delete.kind)
        listOf(last, first, delete, property).forEach { receiver.applyOperation(it, true) }
        assertEquals("Later", receiver.getDatabaseView("d", "v")?.name)
        assertTrue(receiver.getDatabaseProperty("p")!!.isDeleted)
        assertEquals("V", safeSortKey("a0"))
        assertEquals("aV", safeSortKey(property.sortKey))
        receiver.forgetSection("s")
        assertNull(receiver.getDatabaseView("d", "v"))
        assertNull(receiver.getDatabaseProperty("p"))
    }
}
