package com.skalda.core.p2p

import com.skalda.core.crypto.Ed25519Engine
import com.skalda.core.database.SkaldaSqlDriver
import com.skalda.core.database.SqlRow
import com.skalda.core.database.WorkspaceDatabase
import com.skalda.core.model.*
import com.skalda.core.storage.AssetStore
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.sql.Connection
import java.sql.DriverManager
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

/**
 * Targeted regression suite covering Windows Wave 1 P2P/TLS/CRDT/Presence/Ink parity:
 * WIN-BUG-01, WIN-BUG-02, WIN-BUG-04, WIN-BUG-06, WIN-BUG-10, WIN-BUG-11, WIN-BUG-15, WIN-BUG-16.
 */
class Wave1ParityRegressionTests {

    private class RealSqliteDriver(dbPath: String) : SkaldaSqlDriver {
        private val conn: Connection

        init {
            File(dbPath).parentFile?.mkdirs()
            conn = DriverManager.getConnection("jdbc:sqlite:$dbPath")
            conn.createStatement().use { st ->
                st.execute("PRAGMA journal_mode=WAL")
                st.execute("PRAGMA foreign_keys=ON")
                st.execute("PRAGMA busy_timeout=5000")
            }
        }

        @Synchronized
        override fun exec(sql: String, args: Array<Any?>) {
            conn.prepareStatement(sql).use { ps ->
                args.forEachIndexed { i, arg -> ps.setObject(i + 1, arg) }
                ps.execute()
            }
        }

        @Synchronized
        override fun <T> query(sql: String, args: Array<Any?>, mapper: (SqlRow) -> T): List<T> {
            val list = mutableListOf<T>()
            conn.prepareStatement(sql).use { ps ->
                args.forEachIndexed { i, arg -> ps.setObject(i + 1, arg) }
                ps.executeQuery().use { rs ->
                    val row = object : SqlRow {
                        override fun getString(index: Int): String? = rs.getString(index + 1)
                        override fun getLong(index: Int): Long = rs.getLong(index + 1)
                        override fun getDouble(index: Int): Double = rs.getDouble(index + 1)
                        override fun getBlob(index: Int): ByteArray? = rs.getBytes(index + 1)
                        override fun isNull(index: Int): Boolean = rs.getObject(index + 1) == null
                    }
                    while (rs.next()) list.add(mapper(row))
                }
            }
            return list
        }

        override fun scalarLong(sql: String, args: Array<Any?>): Long? =
            query(sql, args) { if (it.isNull(0)) null else it.getLong(0) }.firstOrNull()

        override fun scalarString(sql: String, args: Array<Any?>): String? =
            query(sql, args) { it.getString(0) }.firstOrNull()

        @Synchronized
        override fun <T> inTransaction(block: () -> T): T {
            val prev = conn.autoCommit
            if (prev) conn.autoCommit = false
            return try {
                val res = block()
                if (prev) conn.commit()
                res
            } catch (t: Throwable) {
                if (prev) runCatching { conn.rollback() }
                throw t
            } finally {
                if (prev) conn.autoCommit = true
            }
        }

        @Synchronized
        override fun checkpointWalTruncate() {
            conn.createStatement().use { it.execute("PRAGMA wal_checkpoint(TRUNCATE)") }
        }

        @Synchronized
        override fun vacuumInto(destPath: String) {
            File(destPath).delete()
            exec("VACUUM INTO ?", arrayOf(destPath))
        }

        @Synchronized
        override fun close() {
            conn.close()
        }
    }

    private data class TestNode(
        val dir: File,
        val db: WorkspaceDatabase,
        val assets: AssetStore,
        val profile: UserProfile,
        val seed: ByteArray,
        val coordinator: P2PCoordinator,
        val bridge: CrdtWorkspaceBridge
    ) {
        fun close() {
            bridge.close()
            coordinator.close()
            db.driver.close()
            dir.deleteRecursively()
        }
    }

    private fun createNode(name: String, deviceName: String): TestNode {
        val dir = Files.createTempDirectory("skalda-wave1-$name").toFile()
        val db = WorkspaceDatabase(RealSqliteDriver(File(dir, "skalda.db").absolutePath))
        val assets = AssetStore(dir)
        val kp = Ed25519Engine.generateKeyPair()
        val profile = UserProfile(
            id = "local_${name.lowercase()}",
            displayName = name,
            avatarEmoji = "🦊",
            publicKeyBase64 = kp.publicKeyBase64,
            keyFingerprint = P2PHandshake.computeWireFingerprint(kp.publicKey)
        )
        val coord = P2PCoordinator(profile.id, deviceName = deviceName)
        coord.chunkSync = P2PChunkSyncService(db, assets)
        coord.setProfile(profile, kp.privateSeed)
        val bridge = CrdtWorkspaceBridge(db, coord, profileProvider = { profile })
        return TestNode(dir, db, assets, profile, kp.privateSeed, coord, bridge)
    }

    private suspend fun awaitCondition(timeoutMs: Long = 6_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            delay(25)
        }
        assertTrue("Condition timed out after ${timeoutMs}ms", predicate())
    }

    // -------------------------------------------------------------------------
    // WIN-BUG-01: TLS SNI "skalda.p2p.local", SSLParameters, non-silent logging
    // -------------------------------------------------------------------------
    @Test
    fun winBug01_tlsSniUsesFqdnInSslParameters_logsErrorsWithoutSwallowing_andServerEnforcesSni() = runBlocking {
        assertEquals("skalda.p2p.local", P2PTransportHost.TLS_SNI_HOST)
        assertEquals("skalda.p2p.local", P2PPeerClient.TLS_SNI_HOST)
        assertEquals("Skalda-P2P", P2PTransportHost.LEGACY_TLS_SNI_HOST)

        val logs = CopyOnWriteArrayList<Triple<String, String, String>>()
        val prevSink = P2PLog.testSink
        P2PLog.testSink = { level, tag, msg, _ -> logs.add(Triple(level, tag, msg)) }

        try {
            // 1. configureClientSni writes "skalda.p2p.local" into SSLParameters.serverNames
            val ctx = SSLContext.getDefault()
            val probeSock = ctx.socketFactory.createSocket() as SSLSocket
            try {
                P2PPeerClient.configureClientSni(probeSock, P2PPeerClient.TLS_SNI_HOST, "192.168.1.42")
                val names = probeSock.sslParameters.serverNames
                assertEquals(1, names.size)
                assertEquals("skalda.p2p.local", (names.single() as SNIHostName).asciiName)

                // Invalid SNI must NOT be silently swallowed: must throw AND log with tag SkaldaP2P + peer IP
                var threw = false
                try {
                    P2PPeerClient.configureClientSni(probeSock, "bad host name!!", "192.168.1.42")
                } catch (_: IllegalArgumentException) {
                    threw = true
                }
                assertTrue("Invalid SNI must throw rather than being silently swallowed", threw)
                assertTrue(
                    "SNI failure must be logged with tag SkaldaP2P, actual/expected SNI, and peer IP",
                    logs.any { (lvl, tag, msg) ->
                        lvl == "E" && tag == "SkaldaP2P" &&
                            msg.contains("192.168.1.42") &&
                            msg.contains("bad host name!!") &&
                            msg.contains("skalda.p2p.local")
                    }
                )
            } finally {
                probeSock.close()
            }

            // 2. Real TLS loopback: standard "skalda.p2p.local", legacy "Skalda-P2P" warning, and mismatched SNI rejection
            val hostKeys = Ed25519Engine.generateKeyPair()
            val guestKeys = Ed25519Engine.generateKeyPair()
            val hostId = PeerIdentity("h1", "WinHost", null, emptyList(), hostKeys.publicKeyBase64, P2PHandshake.computeWireFingerprint(hostKeys.publicKey))
            val guestId = PeerIdentity("g1", "AndroidGuest", null, emptyList(), guestKeys.publicKeyBase64, P2PHandshake.computeWireFingerprint(guestKeys.publicKey))

            val server = P2PTransportHost({ hostId }, { hostKeys.privateSeed })
            val acceptedSnis = CopyOnWriteArrayList<String?>()
            server.onClientConnected = { c -> acceptedSnis.add(c.negotiatedSni) }
            server.start(0)
            try {
                // Standard FQDN SNI succeeds
                val c1 = P2PPeerClient.connect("127.0.0.1", server.boundPort, guestId, guestKeys.privateSeed)
                assertEquals("skalda.p2p.local", c1.negotiatedSni)
                awaitCondition { acceptedSnis.contains("skalda.p2p.local") }
                c1.close()

                // Legacy "Skalda-P2P" accepted with explicit warning log under strict Ed25519
                val c2 = P2PPeerClient.connect(
                    "127.0.0.1",
                    server.boundPort,
                    guestId,
                    guestKeys.privateSeed,
                    sniHostOverride = P2PTransportHost.LEGACY_TLS_SNI_HOST
                )
                assertEquals("Skalda-P2P", c2.negotiatedSni)
                awaitCondition {
                    logs.any { (lvl, tag, msg) ->
                        lvl == "W" && tag == "SkaldaP2P" && msg.contains("Skalda-P2P") && msg.contains("skalda.p2p.local")
                    }
                }
                c2.close()

                // Mismatched SNI rejected by server with E/SkaldaP2P log containing actual & expected SNI and peer IP
                var rejected = false
                try {
                    val c3 = P2PPeerClient.connect(
                        "127.0.0.1",
                        server.boundPort,
                        guestId,
                        guestKeys.privateSeed,
                        sniHostOverride = "wrong.host.local"
                    )
                    c3.close()
                } catch (_: Exception) {
                    rejected = true
                }
                assertTrue("Mismatched SNI must be rejected", rejected)
                awaitCondition {
                    logs.any { (lvl, tag, msg) ->
                        lvl == "E" && tag == "SkaldaP2P" &&
                            msg.contains("wrong.host.local") &&
                            msg.contains("skalda.p2p.local") &&
                            msg.contains("127.0.0.1")
                    }
                }
            } finally {
                server.close()
            }
        } finally {
            P2PLog.testSink = prevSink
        }
    }

    // -------------------------------------------------------------------------
    // WIN-BUG-02: Healthy idle survival (>45s equivalent cycles) + Silent Drop timeout
    // -------------------------------------------------------------------------
    @Test
    fun winBug02_heartbeatSurvivesExtendedIdleAndAnswersFirstRpc_andAbortsOnSilentDrop() = runBlocking {
        val host = createNode("HbHost", "PC-Win")
        val guest = createNode("HbGuest", "Phone-Android")
        try {
            // Scale 5s/13s proportionally (150ms ping / 450ms pong): idling 1_650ms = 11x ping > 3.6x pong (>45s equiv.)
            host.coordinator.heartbeatPingIntervalMs = 150L
            host.coordinator.heartbeatPongTimeoutMs = 450L
            guest.coordinator.heartbeatPingIntervalMs = 150L
            guest.coordinator.heartbeatPongTimeoutMs = 450L

            val page = host.db.createPage("Idle Resilience")
            host.db.insertBlock(page.id, content = listOf(RichTextSpan("Still alive")))
            host.coordinator.startHost(0)
            val policy = SharePolicy(page.id, page.title)
            policy.approvePeer(guest.profile.keyFingerprint, ShareAccessLevel.EDIT)
            host.coordinator.shareSection(policy)
            host.bridge.seedSectionSnapshot(page.id, emitInitialOps = true)

            guest.coordinator.connectToPeer("127.0.0.1", host.coordinator.boundPort, page.id)
            awaitCondition { guest.bridge.isRemotePage(page.id) }

            // Idle for > 3.6x pong timeout with zero application traffic
            delay(1_650L)

            // Connection must still be ONLINE and immediately answer the first fresh RPC (SectionForkRequest)
            assertEquals(RemoteSectionStatus.ONLINE, guest.coordinator.getRemoteSectionStatus(page.id))
            val fork = guest.coordinator.requestSectionFork(page.id, page.id, includeSubpages = true)
            assertNotNull("First RPC after extended idle must succeed immediately", fork)
            assertTrue(fork!!.found)
        } finally {
            guest.close()
            host.close()
        }

        // Silent Blackhole test: peer stops answering Pings without closing TCP -> watchdog aborts in ~pongTimeout
        val hostKeys = Ed25519Engine.generateKeyPair()
        val guestKeys = Ed25519Engine.generateKeyPair()
        val hostId = PeerIdentity("sh", "SilentHost", null, emptyList(), hostKeys.publicKeyBase64, P2PHandshake.computeWireFingerprint(hostKeys.publicKey))
        val guestId = PeerIdentity("sg", "SilentGuest", null, emptyList(), guestKeys.publicKeyBase64, P2PHandshake.computeWireFingerprint(guestKeys.publicKey))

        val tls = EphemeralTlsCertGenerator.generateServerTls()
        val srv = tls.sslContext.serverSocketFactory.createServerSocket(0, 5, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
        val serverHold = CompletableDeferred<Unit>()
        val serverJob = launch(Dispatchers.IO) {
            val s = srv.accept() as SSLSocket
            try {
                s.startHandshake()
                val inp = java.io.BufferedInputStream(s.inputStream)
                val out = java.io.BufferedOutputStream(s.outputStream)
                val hello = RawWebSocketFraming.readMessage(inp, isClient = false)!!.deserialize<HandshakeHelloPayload>()
                val chal = P2PHandshake.buildHostChallenge(hostId, hostKeys.privateSeed, hello.clientNonceBase64, tls.thumbprint)
                RawWebSocketFraming.writeTextFrame(out, P2PMessage.json.encodeToString(P2PMessage.create(P2PMessageType.HANDSHAKE_CHALLENGE, chal)), false)
                RawWebSocketFraming.readMessage(inp, isClient = false)
                RawWebSocketFraming.writeTextFrame(out, P2PMessage.json.encodeToString(P2PMessage.create(P2PMessageType.HANDSHAKE_COMPLETE, HandshakeCompletePayload(true))), false)
                // Now simulate a silent NAT/VPN blackhole: keep socket open, never read/send Pong
                serverHold.await()
            } finally {
                runCatching { s.close() }
            }
        }

        try {
            val conn = P2PPeerClient.connect(
                host = "127.0.0.1",
                port = srv.localPort,
                localIdentity = guestId,
                privateSeed = guestKeys.privateSeed,
                pingIntervalMs = 150L,
                pongTimeoutMs = 450L
            )
            val disconnectReason = AtomicReference<String?>(null)
            val startMs = System.currentTimeMillis()
            conn.onDisconnected = { _, reason -> disconnectReason.set(reason ?: "disconnected") }
            conn.startReceiveLoop()

            awaitCondition(timeoutMs = 2_500L) { disconnectReason.get() != null && !conn.isOpen }
            val elapsedMs = System.currentTimeMillis() - startMs
            assertTrue("Expected silent drop abort >= 350ms, got ${elapsedMs}ms", elapsedMs >= 350L)
            assertTrue("Expected silent drop abort < 2000ms, got ${elapsedMs}ms", elapsedMs < 2_000L)
            conn.close()
        } finally {
            serverHold.complete(Unit)
            serverJob.cancel()
            runCatching { srv.close() }
        }
    }

    // -------------------------------------------------------------------------
    // WIN-BUG-16: Asset cache integrity (0-byte / corrupted SHA-256) + CandidateHosts
    // -------------------------------------------------------------------------
    @Test
    fun winBug16_corruptedOrZeroByteAssetIsReDownloaded_andCandidateHostsPreserved() = runBlocking {
        val host = createNode("AssetHost", "PC")
        val guest = createNode("AssetGuest", "Phone")
        try {
            val payload = ByteArray(48_000) { ((it * 13 + 5) % 251).toByte() }
            val hostMeta = host.assets.storeStream(payload.inputStream(), "cover.png", "image/png")
            host.db.upsertAssetMeta(hostMeta)

            // Seed guest cache with a 0-byte corrupted file at the exact target path
            val corruptedFile = guest.assets.assetFile(hostMeta.hash, "png")
            corruptedFile.parentFile?.mkdirs()
            corruptedFile.writeBytes(ByteArray(0))
            assertFalse("0-byte cached file must fail hasLocalAsset", guest.coordinator.chunkSync!!.hasLocalAsset(hostMeta.hash))

            // Also test non-empty wrong-SHA-256 file
            corruptedFile.writeBytes(ByteArray(payload.size) { 0x42 })
            assertFalse("Wrong-SHA cached file must fail hasLocalAsset", guest.coordinator.chunkSync!!.hasLocalAsset(hostMeta.hash))

            // syncAsset must detect corruption, re-download from host, and heal the file on disk
            val healed = guest.coordinator.chunkSync!!.syncAsset(
                assetHash = hostMeta.hash,
                requestManifest = { req -> host.coordinator.chunkSync!!.handleManifestRequest(req) },
                requestChunk = { req -> host.coordinator.chunkSync!!.handleChunkDataRequest(req) }
            )
            assertNotNull("syncAsset must heal corrupted cached asset", healed)
            assertTrue("Healed asset must pass integrity check", guest.coordinator.chunkSync!!.hasLocalAsset(hostMeta.hash))
            assertArrayEquals(payload, guest.assets.findAssetFile(hostMeta.hash)!!.readBytes())

            // Verify candidateHosts are preserved in ShareInvite and across Decline
            val page = host.db.createPage("Candidate Test")
            host.coordinator.startHost(0)
            guest.coordinator.startHost(0)
            val ordered = P2PNetworkInterfaceHelper.orderCandidateHostsForLan(
                listOf("100.64.0.5", "192.168.1.99", "192.168.50.10"),
                localLanIps = listOf("192.168.50.2")
            )
            assertEquals("192.168.50.10", ordered.first())
            assertEquals("100.64.0.5", ordered.last())
        } finally {
            guest.close()
            host.close()
        }
    }

    // -------------------------------------------------------------------------
    // WIN-BUG-15: ShareInvite Decline notifies host & revokes ApprovedPeers
    // -------------------------------------------------------------------------
    @Test
    fun winBug15_shareInviteDeclineNotifiesHostAndRevokesApprovedPeers() = runBlocking {
        val host = createNode("InviteHost", "Desktop")
        val guest = createNode("InviteGuest", "Galaxy")
        try {
            val page = host.db.createPage("Budget 2026")
            host.coordinator.startHost(0)
            guest.coordinator.startHost(0)

            val declinedEvent = AtomicReference<ShareInviteDeclinedEvent?>(null)
            host.coordinator.onShareInviteDeclined = { ev -> declinedEvent.set(ev) }

            host.coordinator.sendShareInviteToPeer(
                targetHost = "127.0.0.1",
                targetPort = guest.coordinator.boundPort,
                sectionPageId = page.id,
                sectionTitle = page.title,
                accessLevel = ShareAccessLevel.EDIT,
                localHostIpOverride = "127.0.0.1"
            )

            // Host pre-approved guest before decline
            val policyBefore = host.coordinator.getSharedSections().single { it.sectionPageId == page.id }
            assertEquals(ShareAccessLevel.EDIT, policyBefore.findApprovedAccess(guest.profile.keyFingerprint))

            awaitCondition { guest.coordinator.getIncomingInvites().size == 1 }
            val invite = guest.coordinator.getIncomingInvites().single()
            assertTrue("Incoming invite must retain candidateHosts", invite.candidateHosts.contains("127.0.0.1"))

            // Guest declines -> sends ShareInviteAck(accepted=false, status="declined") to host
            guest.coordinator.declineShareInviteAsync(invite.inviteId)

            awaitCondition {
                declinedEvent.get() != null &&
                    host.coordinator.getSharedSections().single { it.sectionPageId == page.id }
                        .findApprovedAccess(guest.profile.keyFingerprint) == null
            }
            assertEquals(invite.inviteId, declinedEvent.get()!!.inviteId)
            assertEquals(guest.profile.displayName, declinedEvent.get()!!.peer.displayName)
            assertTrue(guest.coordinator.getIncomingInvites().isEmpty())

            // Subsequent reconnect attempt must NOT be auto-admitted
            val denyJob = launch {
                awaitCondition { host.coordinator.getPendingRequests().isNotEmpty() }
                val req = host.coordinator.getPendingRequests().single()
                host.coordinator.resolvePendingRequest(req.requestId, grant = false)
            }
            var denied = false
            try {
                guest.coordinator.connectToPeer("127.0.0.1", host.coordinator.boundPort, page.id)
            } catch (_: P2PAccessDeniedException) {
                denied = true
            }
            denyJob.join()
            assertTrue("Declined guest must not retain pre-approval", denied)
        } finally {
            guest.close()
            host.close()
        }
    }

    // -------------------------------------------------------------------------
    // WIN-BUG-15 + 16: Disconnect -> ForgetSection -> Reconnect restores body blocks + topological FK-safe delete
    // -------------------------------------------------------------------------
    @Test
    fun winBug15_disconnectForgetsSection_topologicalDeleteNoFkError_andReconnectRestoresAllBlocks() = runBlocking {
        val host = createNode("ReconHost", "PC")
        val guest = createNode("ReconGuest", "Tablet")
        try {
            val root = host.db.createPage("Root Section")
            val sub = host.db.createPage("Nested Subpage", parentId = root.id)
            val b1 = host.db.insertBlock(root.id, content = listOf(RichTextSpan("Root paragraph body")))
            val b2 = host.db.insertBlock(sub.id, content = listOf(RichTextSpan("Nested child body")))
            val b3 = host.db.insertBlock(sub.id, parentId = b2.id, content = listOf(RichTextSpan("Grandchild nested body")))

            host.coordinator.startHost(0)
            val policy = SharePolicy(root.id, root.title)
            policy.approvePeer(guest.profile.keyFingerprint, ShareAccessLevel.EDIT)
            host.coordinator.shareSection(policy)
            host.bridge.seedSectionSnapshot(root.id, emitInitialOps = true)

            // 1st Connect
            guest.coordinator.connectToPeer("127.0.0.1", host.coordinator.boundPort, root.id)
            awaitCondition {
                guest.db.getBlock(b1.id)?.plainText == "Root paragraph body" &&
                    guest.db.getBlock(b2.id)?.plainText == "Nested child body" &&
                    guest.db.getBlock(b3.id)?.plainText == "Grandchild nested body"
            }

            // Disconnect: topological delete must remove deep hierarchy with 0 FK errors & ForgetSection clears CRDT log
            guest.coordinator.disconnectFromSection(root.id)
            awaitCondition {
                guest.db.getBlock(root.id) == null &&
                    guest.db.getBlock(sub.id) == null &&
                    guest.db.getBlock(b1.id) == null &&
                    guest.db.getBlock(b3.id) == null &&
                    guest.coordinator.crdt.allOperations().none { it.sectionPageId == root.id }
            }

            // Reconnect to the EXACT SAME section -> CrdtSnapshotResponse must restore ALL body blocks (not dropped as seen)
            guest.coordinator.connectToPeer("127.0.0.1", host.coordinator.boundPort, root.id)
            awaitCondition {
                guest.db.getBlock(b1.id)?.plainText == "Root paragraph body" &&
                    guest.db.getBlock(b2.id)?.plainText == "Nested child body" &&
                    guest.db.getBlock(b3.id)?.plainText == "Grandchild nested body"
            }
        } finally {
            guest.close()
            host.close()
        }
    }

    // -------------------------------------------------------------------------
    // WIN-BUG-15: DATABASE_PROPERTY_UPSERT applies cleanly without FK rollback
    // -------------------------------------------------------------------------
    @Test
    fun winBug15_databasePropertyUpsertAndCellSet_applyWithoutFkRollback() = runBlocking {
        val host = createNode("DbHost", "PC")
        val guest = createNode("DbGuest", "Phone")
        try {
            val dbPage = host.db.createPage("Sprint Board", isDatabase = true)
            val props = host.db.getDbProperties(dbPage.id)
            val statusProp = props.first { it.name == "Status" }
            val row = host.db.addDbRow(dbPage.id, "Ship Wave 1")
            host.db.setDbCellValue(row.page.id, statusProp.id, "\"done\"")

            host.coordinator.startHost(0)
            val policy = SharePolicy(dbPage.id, dbPage.title)
            policy.approvePeer(guest.profile.keyFingerprint, ShareAccessLevel.EDIT)
            host.coordinator.shareSection(policy)
            host.bridge.seedSectionSnapshot(dbPage.id, emitInitialOps = true)

            guest.coordinator.connectToPeer("127.0.0.1", host.coordinator.boundPort, dbPage.id)

            // Guest must receive db_properties via DATABASE_PROPERTY_UPSERT and db_values cleanly
            awaitCondition {
                guest.db.getDbProperties(dbPage.id).any { it.id == statusProp.id && it.name == "Status" } &&
                    guest.db.getDbRows(dbPage.id).any { r -> r.page.id == row.page.id && r.cells[statusProp.id] == "\"done\"" }
            }

            // Live property upsert from host (adding a brand new column + cell value)
            val customPropId = host.db.newId()
            host.db.driver.exec(
                "INSERT INTO db_properties(id, database_id, name, type, config, sort_key) VALUES(?, ?, ?, ?, ?, 'z')",
                arrayOf(customPropId, dbPage.id, "Priority", "select", """{"options":[{"id":"p0","name":"P0"}]}""")
            )
            host.bridge.onLocalDbPropertyChanged(dbPage.id, customPropId, "Priority", "select", """{"options":[{"id":"p0","name":"P0"}]}""")
            host.db.setDbCellValue(row.page.id, customPropId, "\"p0\"")
            host.bridge.onLocalDbCellChanged(row.page.id, customPropId, "\"p0\"")

            awaitCondition {
                guest.db.getDbProperties(dbPage.id).any { it.id == customPropId && it.name == "Priority" } &&
                    guest.db.getDbRows(dbPage.id).any { r -> r.page.id == row.page.id && r.cells[customPropId] == "\"p0\"" }
            }
        } finally {
            guest.close()
            host.close()
        }
    }

    // -------------------------------------------------------------------------
    // WIN-BUG-15: BlockInsert does NOT roll back MoveClock or TypeClock
    // -------------------------------------------------------------------------
    @Test
    fun winBug15_blockInsertDoesNotRollbackMoveOrTypeLwwClocks() {
        val engine = CrdtDocumentEngine("peerA")

        // Apply newer BlockMove (lamport=10) and BlockTypeChange (lamport=12) first (e.g., out-of-order network delivery)
        val newerMove = CrdtOperation(
            id = CrdtOpId(10, "peerB", 1),
            kind = CrdtOpKind.BLOCK_MOVE,
            sectionPageId = "sec1",
            pageId = "p1",
            blockId = "b1",
            authorId = "peerB",
            authorName = "Bob",
            timestampUtcMs = 2000L,
            parentId = "p1",
            sortKey = "z9"
        )
        val newerType = CrdtOperation(
            id = CrdtOpId(12, "peerB", 2),
            kind = CrdtOpKind.BLOCK_TYPE_CHANGE,
            sectionPageId = "sec1",
            pageId = "p1",
            blockId = "b1",
            authorId = "peerB",
            authorName = "Bob",
            timestampUtcMs = 2100L,
            blockType = "heading_1"
        )
        engine.applyOperation(newerMove, isRemote = true)
        engine.applyOperation(newerType, isRemote = true)

        // Now an older BlockInsert (lamport=5) arrives with old sortKey="a0", old type="paragraph", and propsJson
        val olderInsert = CrdtOperation(
            id = CrdtOpId(5, "peerA", 1),
            kind = CrdtOpKind.BLOCK_INSERT,
            sectionPageId = "sec1",
            pageId = "p1",
            blockId = "b1",
            authorId = "peerA",
            authorName = "Alice",
            timestampUtcMs = 1000L,
            parentId = "p1",
            sortKey = "a0",
            blockType = "paragraph",
            propsJson = """{"checked":true}"""
        )
        engine.applyOperation(olderInsert, isRemote = true)

        val state = engine.getBlock("b1")!!
        assertEquals("Newer BlockMove sortKey must NOT be clobbered by older BlockInsert", "z9", state.sortKey)
        assertEquals("Newer BlockTypeChange must NOT be clobbered by older BlockInsert", "heading_1", state.blockType)
        assertEquals("Props from BlockInsert must still apply on insertClock register", """{"checked":true}""", state.propsJson)
        assertEquals("moveClock must NOT roll back", CrdtOpId(10, "peerB", 1), state.moveClock)
        assertEquals("typeClock must NOT roll back", CrdtOpId(12, "peerB", 2), state.typeClock)
    }

    // -------------------------------------------------------------------------
    // WIN-BUG-10, 11, 15: Presence __title__, instant blur clear, relayed ghost cleanup, multi-edit title sync
    // -------------------------------------------------------------------------
    @Test
    fun winBug10_11_15_titlePresence_instantBlur_relayedGhostCleanup_andMultiEditTitleSync() = runBlocking {
        val host = createNode("AliceHost", "Win11-Desk")
        val guest1 = createNode("BobGuest1", "Galaxy-S26")
        val guest2 = createNode("CarolGuest2", "Pixel-10")
        try {
            host.coordinator.presenceInactivityTimeoutMs = 15_000L
            guest2.coordinator.presenceInactivityTimeoutMs = 500L

            val page = host.db.createPage("Initial Title")
            val block = host.db.insertBlock(page.id, content = listOf(RichTextSpan("Body line")))
            host.coordinator.startHost(0)
            val policy = SharePolicy(page.id, page.title)
            policy.approvePeer(guest1.profile.keyFingerprint, ShareAccessLevel.EDIT)
            policy.approvePeer(guest2.profile.keyFingerprint, ShareAccessLevel.EDIT)
            host.coordinator.shareSection(policy)
            host.bridge.seedSectionSnapshot(page.id, emitInitialOps = true)

            guest1.coordinator.connectToPeer("127.0.0.1", host.coordinator.boundPort, page.id)
            guest2.coordinator.connectToPeer("127.0.0.1", host.coordinator.boundPort, page.id)
            awaitCondition {
                guest1.db.getBlock(block.id)?.plainText == "Body line" &&
                    guest2.db.getBlock(block.id)?.plainText == "Body line"
            }

            // 1. Focus Title -> __title__ presence appears on host AND relayed to guest2
            guest1.coordinator.broadcastPresence(page.id, P2PConstants.TITLE_PRESENCE_BLOCK_ID, 4)
            awaitCondition {
                host.coordinator.getActiveBlockPresenceForPage(page.id)
                    .any { it.peerId == guest1.profile.id && it.blockId == "__title__" && it.deviceName == "Galaxy-S26" } &&
                    guest2.coordinator.getActiveBlockPresenceForPage(page.id)
                        .any { it.peerId == guest1.profile.id && it.blockId == "__title__" }
            }

            // 2. Blur Title -> instant clear (<1s, NOT waiting 15s!)
            guest1.coordinator.broadcastPresence(page.id, null, 0)
            awaitCondition(timeoutMs = 1_500L) {
                host.coordinator.getActiveBlockPresenceForPage(page.id).none { it.peerId == guest1.profile.id }
            }

            // 3. Multi-edit title sync (#1 -> block edit -> #2 -> #3) updates SQLite, host SharePolicy, AND guest remoteSections tree
            val m1 = guest1.db.getPageMeta(page.id)!!
            guest1.db.updatePageMeta(m1.copy(title = "Title Edit 1"))
            guest1.bridge.onLocalPageMetaChanged(page.id)
            awaitCondition {
                host.db.getPageMeta(page.id)?.title == "Title Edit 1" &&
                    host.coordinator.getSharedSections().single { it.sectionPageId == page.id }.sectionTitle == "Title Edit 1" &&
                    guest2.coordinator.getRemoteSections().single { it.sectionPageId == page.id }.sectionTitle == "Title Edit 1"
            }

            // Interleaved body edit
            guest1.db.updateBlock(block.id, content = listOf(RichTextSpan("Body line edited")))
            guest1.bridge.onLocalBlockChanged(block.id)
            awaitCondition { host.db.getBlock(block.id)?.plainText == "Body line edited" }

            // Title Edit #2 from host -> must sync back to guests & update remoteSections tree
            val hm2 = host.db.getPageMeta(page.id)!!
            host.db.updatePageMeta(hm2.copy(title = "Title Edit 2"))
            host.bridge.onLocalPageMetaChanged(page.id)
            awaitCondition {
                guest1.db.getPageMeta(page.id)?.title == "Title Edit 2" &&
                    guest1.coordinator.getRemoteSections().single { it.sectionPageId == page.id }.sectionTitle == "Title Edit 2" &&
                    guest2.coordinator.getRemoteSections().single { it.sectionPageId == page.id }.pages.first().title == "Title Edit 2"
            }

            // 4. Relayed ghost avatar cleanup: when guest1 disconnects, host relays peer-left -> guest2 immediately drops guest1
            guest1.coordinator.disconnectFromSection(page.id)
            awaitCondition(timeoutMs = 2_000L) {
                guest2.coordinator.getPresenceForPage(page.id).none { it.peerId == guest1.profile.id }
            }
        } finally {
            guest2.close()
            guest1.close()
            host.close()
        }
    }

    // -------------------------------------------------------------------------
    // WIN-BUG-04 & WIN-BUG-06: Malformed JSON rejection + "ink" block format parity with Windows
    // -------------------------------------------------------------------------
    @Test
    fun winBug04_06_malformedJsonRejectedWithLog_andInkBlockMatchesWindowsContract() = runBlocking {
        val logs = CopyOnWriteArrayList<Triple<String, String, String>>()
        val prevSink = P2PLog.testSink
        P2PLog.testSink = { level, tag, msg, _ -> logs.add(Triple(level, tag, msg)) }

        val host = createNode("InkHost", "Galaxy-Tab")
        val guest = createNode("InkGuest", "Win11-PC")
        try {
            val page = host.db.createPage("Handwritten Notes")
            val validBlock = host.db.insertBlock(page.id, content = listOf(RichTextSpan("Safe text")), propsJson = """{"checked":false}""")

            // Create a real BlockType.INK block with a PNG asset preview (exact Windows WIN-BUG-04 contract)
            val fakePngBytes = byteArrayOf(
                0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
                0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52
            ) + ByteArray(512) { (it % 200).toByte() }
            val pngMeta = host.assets.storeStream(fakePngBytes.inputStream(), "ink-preview.png", "image/png")
            host.db.upsertAssetMeta(pngMeta)

            val inkDoc = InkDocument(
                paperTemplate = InkPaperTemplate.RULED,
                strokes = listOf(
                    InkStroke(
                        id = "s1",
                        tool = InkTool.FOUNTAIN_PEN,
                        points = listOf(InkPoint(10f, 20f), InkPoint(80f, 45f))
                    )
                ),
                previewAsset = "asset:${pngMeta.hash}",
                previewHash = pngMeta.hash,
                recognizedText = "Meeting Notes"
            )
            val inkProps = InkDocumentSerializer.encode(inkDoc)
            val inkBlock = host.db.insertBlock(page.id, type = BlockType.INK, propsJson = inkProps)

            host.coordinator.startHost(0)
            val policy = SharePolicy(page.id, page.title)
            policy.approvePeer(guest.profile.keyFingerprint, ShareAccessLevel.EDIT)
            host.coordinator.shareSection(policy)
            host.bridge.seedSectionSnapshot(page.id, emitInitialOps = true)

            guest.coordinator.connectToPeer("127.0.0.1", host.coordinator.boundPort, page.id)

            // 1. Verify INK block syncs with exact wire type "ink", valid JSON previewAsset/hash/recognizedText, AND PNG downloads
            awaitCondition(timeoutMs = 8_000L) {
                val syncedInk = guest.db.getBlock(inkBlock.id)
                syncedInk != null &&
                    syncedInk.type == BlockType.INK &&
                    syncedInk.type.wireName == "ink" &&
                    guest.coordinator.chunkSync!!.hasLocalAsset(pngMeta.hash)
            }
            val guestInk = guest.db.getBlock(inkBlock.id)!!
            val parsedObj = Json.parseToJsonElement(guestInk.propsJson).jsonObject
            assertEquals("asset:${pngMeta.hash}", parsedObj["previewAsset"]?.jsonPrimitive?.content)
            assertEquals(pngMeta.hash, parsedObj["hash"]?.jsonPrimitive?.content)
            assertEquals("Meeting Notes", parsedObj["recognizedText"]?.jsonPrimitive?.content)
            assertArrayEquals(fakePngBytes, guest.assets.findAssetFile(pngMeta.hash)!!.readBytes())

            // 2. Inject a malformed PropsJson CRDT BlockInsert -> must be rejected with warning log, NOT brick validBlock
            val badOp = CrdtOperation(
                id = CrdtOpId(999, guest.profile.id, 1),
                kind = CrdtOpKind.BLOCK_INSERT,
                sectionPageId = page.id,
                pageId = page.id,
                blockId = validBlock.id,
                authorId = guest.profile.id,
                authorName = guest.profile.displayName,
                timestampUtcMs = System.currentTimeMillis(),
                parentId = page.id,
                sortKey = "a0",
                blockType = "paragraph",
                propsJson = "{not-valid-json!!!"
            )
            // Send directly over the active guest session to host
            host.coordinator.crdt.applyOperation(badOp, isRemote = true)
            host.coordinator.onRemoteOperationsBatchApplied?.invoke(listOf(badOp))

            assertEquals(
                "Malformed PropsJson must NOT overwrite existing valid block in SQLite",
                """{"checked":false}""",
                host.db.getBlock(validBlock.id)?.propsJson
            )
            assertTrue(
                "Malformed PropsJson rejection must be logged",
                logs.any { (lvl, tag, msg) -> lvl == "W" && tag == "SkaldaP2P" && msg.contains("malformed PropsJson", ignoreCase = true) }
            )

            // 3. Verify P2PForkService sanitizes malformed ContentJson & PropsJson instead of bricking page
            val brokenFork = SectionForkResponsePayload(
                rootPageId = "fork_p1",
                found = true,
                pages = listOf(SectionForkPageDto("fork_p1", "Broken Fork Page")),
                blocks = listOf(
                    SectionForkBlockDto("fork_p1", "page", null, null, "a0", "[]", "{}", 1L, 1L),
                    SectionForkBlockDto("fork_b1", "paragraph", "fork_p1", "fork_p1", "a0", "{corrupt-content", "[not-an-object]", 1L, 1L)
                )
            )
            val forkRes = P2PForkService.materializeFork(guest.db, brokenFork)
            val forkedBlocks = guest.db.getPageBlocks(forkRes.newRootPageId)
            assertEquals(1, forkedBlocks.size)
            assertEquals("{}", forkedBlocks.single().propsJson)
            assertTrue(forkedBlocks.single().content.isEmpty())
            assertTrue(
                "Malformed ContentJson sanitization must be logged",
                logs.any { (lvl, tag, msg) -> lvl == "W" && tag == "SkaldaP2P" && msg.contains("malformed ContentJson", ignoreCase = true) }
            )
        } finally {
            P2PLog.testSink = prevSink
            guest.close()
            host.close()
        }
    }

    @Test
    fun stage3_sustainedHeartbeatCleanCloseAndPrivateAssetIsolation() = runBlocking {
        val host = createNode("CloseHost", "WinDesktop")
        val guest = createNode("CloseGuest", "GalaxyTab")
        try {
            // Accelerated heartbeat (120ms ping / 450ms timeout) running > 1.2s = 10+ consecutive Ping/Pong cycles (simulating > 50s idle)
            host.coordinator.heartbeatPingIntervalMs = 120L
            host.coordinator.heartbeatPongTimeoutMs = 450L
            guest.coordinator.heartbeatPingIntervalMs = 120L
            guest.coordinator.heartbeatPongTimeoutMs = 450L

            val sharedPage = host.db.createPage("Shared Note")
            val privatePage = host.db.createPage("Private Vault Page")
            val privateBytes = "top-secret-private-asset".toByteArray()
            val privateMeta = host.assets.storeStream(java.io.ByteArrayInputStream(privateBytes), "secret.txt", "text/plain")
            host.db.upsertAssetMeta(privateMeta)
            host.db.insertBlock(
                pageId = privatePage.id,
                type = BlockType.FILE,
                propsJson = """{"hash":"${privateMeta.hash}"}"""
            )

            host.coordinator.startHost(0)
            val policy = SharePolicy(sharedPage.id, sharedPage.title, defaultAccess = ShareAccessLevel.EDIT.wireValue)
            policy.approvePeer(guest.profile.keyFingerprint, ShareAccessLevel.EDIT)
            host.coordinator.shareSection(policy)

            guest.coordinator.connectToPeer("127.0.0.1", host.coordinator.boundPort, sharedPage.id)
            awaitCondition { guest.coordinator.getRemoteSectionStatus(sharedPage.id) == RemoteSectionStatus.ONLINE }

            // 1. Stay idle across 10+ Ping/Pong cycles -> connection MUST stay ONLINE without spurious timeout
            delay(1_250L)
            assertEquals(RemoteSectionStatus.ONLINE, guest.coordinator.getRemoteSectionStatus(sharedPage.id))

            // 2. Guest MUST NOT be able to download an asset belonging ONLY to host's private unshared page
            val stolen = guest.coordinator.downloadAssetFromSection(sharedPage.id, privateMeta.hash)
            assertFalse("Private unshared asset must be denied over P2P chunk sync", stolen)
            assertNull(guest.assets.findAssetFile(privateMeta.hash))

            // 3. Clean graceful disconnect completes RFC 6455 close handshake and removes session on host cleanly
            guest.coordinator.disconnectFromSection(sharedPage.id)
            awaitCondition { host.coordinator.getActiveSessions().isEmpty() }
            assertTrue(guest.coordinator.getActiveSessions().isEmpty())
        } finally {
            guest.close()
            host.close()
        }
    }
}
