package com.skalda.core.p2p

import com.skalda.core.crypto.Ed25519Engine
import com.skalda.core.database.SkaldaSqlDriver
import com.skalda.core.database.SqlRow
import com.skalda.core.database.WorkspaceDatabase
import com.skalda.core.model.*
import com.skalda.core.storage.AssetStore
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.sql.Connection
import java.sql.DriverManager
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

/**
 * Real two-node P2P E2E tests over genuine loopback TCP/TLS/WebSocket sockets and real SQLite
 * databases (zero transport mocks, zero database mocks).
 */
class P2PRealNetworkE2ETests {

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
        val dir = Files.createTempDirectory("skalda-p2p-e2e-$name").toFile()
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

    private suspend fun awaitCondition(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            delay(25)
        }
        assertTrue("Condition timed out after ${timeoutMs}ms", predicate())
    }

    @Test
    fun localProfileImmediatelyUnlocksP2P_andShareTitleUsesRealPageTitle() {
        val dir = Files.createTempDirectory("skalda-profile-p2p").toFile()
        val db = WorkspaceDatabase(RealSqliteDriver(File(dir, "skalda.db").absolutePath))
        val coord = P2PCoordinator("pending_peer", "Galaxy S25")
        try {
            assertFalse("Unauthenticated coordinator must not be unlocked", coord.isAuthenticatedProfile)
            assertThrows(IllegalStateException::class.java) { coord.startHost(0) }

            val kp = Ed25519Engine.generateKeyPair()
            val profile = UserProfile(
                id = "local_alice",
                displayName = "Alice",
                publicKeyBase64 = kp.publicKeyBase64,
                keyFingerprint = P2PHandshake.computeWireFingerprint(kp.publicKey)
            )
            coord.setProfile(profile, kp.privateSeed)
            assertTrue("Local profile must immediately unlock P2P without restart", coord.isAuthenticatedProfile)

            val page = db.createPage("Quarterly Roadmap 2026", icon = "🗺️")
            coord.startHost(0)
            assertTrue(coord.isRunning && coord.boundPort > 0)

            val realTitle = db.getPageMeta(page.id)?.title ?: ""
            assertEquals("Quarterly Roadmap 2026", realTitle)
            coord.shareSection(SharePolicy(sectionPageId = page.id, sectionTitle = realTitle))
            assertEquals("Quarterly Roadmap 2026", coord.getSharedSections().single().sectionTitle)
        } finally {
            coord.close()
            db.driver.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun qrUri_isOneToOneCompatibleWithWindowsV022() {
        val uri = P2PQrPayload.buildUri(
            host = "192.168.137.1",
            port = 47820,
            keyFingerprint = "0123456789abcdef",
            sectionPageId = "sec_abc123",
            sectionTitle = "Team Architecture & Notes"
        )
        assertTrue(uri.startsWith("skalda-p2p://connect?host=192.168.137.1&port=47820"))
        assertTrue(uri.contains("&fp=0123456789abcdef"))
        assertTrue(uri.contains("&section=sec_abc123"))

        val parsed = P2PQrPayload.tryParseUri(uri)
        assertNotNull(parsed)
        assertEquals("192.168.137.1", parsed!!.host)
        assertEquals(47820, parsed.port)
        assertEquals("0123456789abcdef", parsed.fingerprint)
        assertEquals("sec_abc123", parsed.sectionPageId)
        assertEquals("Team Architecture & Notes", parsed.sectionTitle)

        // Parse exact Windows-generated URI format
        val winUri = "skalda-p2p://connect?host=10.0.0.42&port=51234&fp=deadbeefcafebabe&section=page42&name=Sprint%20Plan"
        val parsedWin = P2PQrPayload.tryParseUri(winUri)
        assertNotNull(parsedWin)
        assertEquals("10.0.0.42", parsedWin!!.host)
        assertEquals(51234, parsedWin.port)
        assertEquals("deadbeefcafebabe", parsedWin.fingerprint)
        assertEquals("page42", parsedWin.sectionPageId)
        assertEquals("Sprint Plan", parsedWin.sectionTitle)
    }

    @Test
    fun realTlsWebSocket_approvalSessionBarrier_initialSnapshotAndRemoteMetadata() = runBlocking {
        val host = createNode("HostAlice", "Workstation-Win11")
        val guest = createNode("GuestBob", "Galaxy-S26")
        try {
            val page = host.db.createPage("Shared Project", icon = "🚀")
            val block = host.db.insertBlock(page.id, content = listOf(RichTextSpan("Initial snapshot content")))

            host.coordinator.startHost(0)
            host.coordinator.shareSection(SharePolicy(page.id, page.title, defaultAccess = ShareAccessLevel.EDIT.wireValue))
            host.bridge.seedSectionSnapshot(page.id, emitInitialOps = true)

            val approveJob = launch {
                awaitCondition { host.coordinator.getPendingRequests().isNotEmpty() }
                val req = host.coordinator.getPendingRequests().single()
                host.coordinator.resolvePendingRequest(req.requestId, grant = true, accessLevel = ShareAccessLevel.EDIT)
            }

            val session = guest.coordinator.connectToPeer("127.0.0.1", host.coordinator.boundPort, page.id)
            approveJob.join()
            assertEquals(ShareAccessLevel.EDIT, session.accessLevel)

            // Verify session barrier prevented initial CRDT snapshot loss
            awaitCondition {
                guest.db.getBlock(block.id)?.plainText == "Initial snapshot content" &&
                    guest.bridge.isRemotePage(page.id)
            }

            val remoteMeta = guest.bridge.getRemoteMetadataForPage(page.id)
            assertNotNull(remoteMeta)
            assertEquals("HostAlice", remoteMeta!!.hostDisplayName)
            assertEquals("Workstation-Win11", remoteMeta.hostMachineName)
            assertEquals(ShareAccessLevel.EDIT, remoteMeta.accessLevel)
            assertEquals(RemoteSectionStatus.ONLINE, remoteMeta.status)
        } finally {
            guest.close()
            host.close()
        }
    }

    @Test
    fun concurrentEdits_setPageMeta_crdtConvergence_revisionsAndLivePresence() = runBlocking {
        val host = createNode("Alice", "Desktop-PC")
        val guest = createNode("Bob", "Tab-S10")
        try {
            val page = host.db.createPage("Original Title", icon = "📄")
            val block = host.db.insertBlock(page.id, content = listOf(RichTextSpan("Base")))

            host.coordinator.startHost(0)
            val policy = SharePolicy(page.id, page.title)
            policy.approvedPeers[guest.profile.keyFingerprint] = ShareAccessLevel.EDIT.wireValue
            host.coordinator.shareSection(policy)
            host.bridge.seedSectionSnapshot(page.id, emitInitialOps = true)

            guest.coordinator.connectToPeer("127.0.0.1", host.coordinator.boundPort, page.id)
            awaitCondition { guest.db.getBlock(block.id)?.plainText == "Base" }

            // Concurrent edits from both nodes on the same block + SetPageMeta from guest
            val hostEdit = launch(Dispatchers.IO) {
                val cur = host.db.getBlock(block.id)?.plainText ?: "Base"
                host.db.updateBlock(block.id, content = listOf(RichTextSpan("$cur + Alice")))
                host.bridge.onLocalBlockChanged(block.id)
            }
            val guestEdit = launch(Dispatchers.IO) {
                val cur = guest.db.getBlock(block.id)?.plainText ?: "Base"
                guest.db.updateBlock(block.id, content = listOf(RichTextSpan("$cur + Bob")))
                guest.bridge.onLocalBlockChanged(block.id)
                val curMeta = guest.db.getPageMeta(page.id)!!
                guest.db.updatePageMeta(curMeta.copy(title = "Synced Title", icon = "⚡", cover = "gradient:3"))
                guest.bridge.onLocalPageMetaChanged(page.id)
            }
            hostEdit.join()
            guestEdit.join()

            // Verify CRDT convergence without char loss or echo loops
            awaitCondition {
                val hText = host.db.getBlock(block.id)?.plainText ?: ""
                val gText = guest.db.getBlock(block.id)?.plainText ?: ""
                hText == gText && hText.contains("Alice") && hText.contains("Bob") &&
                    host.db.getPageMeta(page.id)?.title == "Synced Title" &&
                    host.db.getPageMeta(page.id)?.icon == "⚡" &&
                    host.db.getPageMeta(page.id)?.cover == "gradient:3"
            }

            // Verify RevisionEntry recorded with real remote author
            val hostRevisions = host.db.getRevisions(page.id)
            assertTrue(
                "Host revisions must include Bob's real author attribution",
                hostRevisions.any { it.authorName == "Bob" && it.authorId == guest.profile.id }
            )

            // Verify live Presence broadcast & cleanup on disconnect
            guest.coordinator.broadcastPresence(page.id, block.id, caretOffset = 5)
            awaitCondition { host.coordinator.getPresenceForPage(page.id).any { it.displayName == "Bob" && it.blockId == block.id } }

            guest.coordinator.disconnectFromSection(page.id)
            awaitCondition { host.coordinator.getPresenceForPage(page.id).isEmpty() }
        } finally {
            guest.close()
            host.close()
        }
    }

    @Test
    fun readOnlyRejectsMutation_andForkSavesAutonomousBranchWithDbAndSha256Asset() = runBlocking {
        val host = createNode("Owner", "Win-Host")
        val guest = createNode("Reader", "Android-Guest")
        try {
            val rootPage = host.db.createPage("Knowledge Base", icon = "📚")
            val subPage = host.db.createPage("Architecture Spec", parentId = rootPage.id, icon = "📐")
            val dbPage = host.db.createPage("Tasks DB", parentId = rootPage.id, isDatabase = true)
            val dbRow = host.db.addDbRow(dbPage.id, "Implement P2P Fork")

            // Store a real >64KB binary attachment (multi-chunk) on host and link it on subPage
            val attachmentBytes = ByteArray(140_000) { (it * 31 % 251).toByte() }
            val assetMeta = host.assets.storeStream(attachmentBytes.inputStream(), "diagram.png", "image/png")
            host.db.upsertAssetMeta(assetMeta)
            val expectedSha = MessageDigest.getInstance("SHA-256").digest(attachmentBytes).joinToString("") { "%02x".format(it) }
            assertEquals(expectedSha, assetMeta.hash)

            host.db.insertBlock(
                pageId = rootPage.id,
                content = listOf(RichTextSpan("See spec", RichTextMarks(link = "skalda://page/${subPage.id}")))
            )
            host.db.insertBlock(
                pageId = subPage.id,
                type = BlockType.IMAGE,
                content = listOf(RichTextSpan("asset:${assetMeta.hash}")),
                propsJson = """{"hash":"${assetMeta.hash}"}"""
            )

            host.coordinator.startHost(0)
            val policy = SharePolicy(rootPage.id, rootPage.title, defaultAccess = ShareAccessLevel.READ_ONLY.wireValue)
            policy.approvedPeers[guest.profile.keyFingerprint] = ShareAccessLevel.READ_ONLY.wireValue
            host.coordinator.shareSection(policy)
            host.bridge.seedSectionSnapshot(rootPage.id, emitInitialOps = true)

            val protocolErrors = CopyOnWriteArrayList<Pair<String, String>>()
            guest.coordinator.onProtocolError = { code, msg -> protocolErrors.add(code to msg) }

            val session = guest.coordinator.connectToPeer("127.0.0.1", host.coordinator.boundPort, rootPage.id)
            assertEquals(ShareAccessLevel.READ_ONLY, session.accessLevel)
            awaitCondition { guest.bridge.isRemotePage(rootPage.id) }

            // Attempt unauthorized mutation from ReadOnly peer — host must reject at protocol level
            guest.coordinator.crdt.createPageMetaUpdate(
                rootPage.id, rootPage.id, "title", "HACKED",
                guest.profile.id, guest.profile.displayName
            )
            awaitCondition { protocolErrors.any { it.first == "READ_ONLY" } }
            assertEquals("Knowledge Base", host.db.getPageMeta(rootPage.id)?.title)

            // Save local fork of entire branch (with subpages, DB, and SHA-256 multi-chunk asset)
            val forkResult = P2PForkService.saveLocalFork(
                destDb = guest.db,
                coordinator = guest.coordinator,
                sectionPageId = rootPage.id,
                rootPageId = rootPage.id,
                includeSubpages = true
            )
            assertTrue("Expected at least 3 pages + DB row in fork", forkResult.pageCount >= 4)
            assertEquals(1, forkResult.assetCount)

            // Stop host completely — local fork must remain 100% autonomous!
            host.coordinator.stopHost()
            guest.coordinator.disconnectFromSection(rootPage.id)

            val forkedRoot = guest.db.getPageMeta(forkResult.newRootPageId)
            assertNotNull(forkedRoot)
            assertEquals("Knowledge Base", forkedRoot!!.title)
            assertFalse(guest.bridge.isRemotePage(forkedRoot.id))

            // Verify internal skalda://page/<id> link was remapped to the new local subpage ID
            val forkedChildren = guest.db.getChildren(forkedRoot.id)
            val forkedSubPage = forkedChildren.firstOrNull { it.type == BlockType.PAGE }
            assertNotNull(forkedSubPage)
            assertNotEquals(subPage.id, forkedSubPage!!.id)

            val linkBlock = guest.db.getPageBlocks(forkedRoot.id).firstOrNull { it.content.any { s -> s.marks?.link != null } }
            assertNotNull(linkBlock)
            assertEquals("skalda://page/${forkedSubPage.id}", linkBlock!!.content.first().marks?.link)

            // Verify forked database & row exist locally
            val forkedDb = forkedChildren.firstOrNull { it.type == BlockType.DATABASE }
            assertNotNull(forkedDb)
            assertTrue(guest.db.getDbRows(forkedDb!!.id).any { it.page.title == "Implement P2P Fork" })

            // Verify downloaded asset exists on disk and SHA-256 matches byte-for-byte
            val localAssetFile = guest.assets.findAssetFile(assetMeta.hash)
            assertNotNull(localAssetFile)
            val actualGuestSha = MessageDigest.getInstance("SHA-256").digest(localAssetFile!!.readBytes())
                .joinToString("") { "%02x".format(it) }
            assertEquals(expectedSha, actualGuestSha)
        } finally {
            guest.close()
            host.close()
        }
    }

    @Test
    fun kickRevoke_dropsSocketImmediatelyAndBlocksReconnectWithoutNewApproval() = runBlocking {
        val host = createNode("Host", "PC")
        val guest = createNode("Guest", "Phone")
        try {
            val page = host.db.createPage("Confidential")
            host.coordinator.startHost(0)
            val policy = SharePolicy(page.id, page.title)
            policy.approvedPeers[guest.profile.keyFingerprint] = ShareAccessLevel.EDIT.wireValue
            host.coordinator.shareSection(policy)

            val kickedReason = AtomicReference<String?>(null)
            guest.coordinator.onKickedFromHost = { _, reason -> kickedReason.set(reason) }

            guest.coordinator.connectToPeer("127.0.0.1", host.coordinator.boundPort, page.id)
            awaitCondition { host.coordinator.getActiveSessions().size == 1 }

            val hostSessionId = host.coordinator.getActiveSessions().single().sessionId
            host.coordinator.kickPeer(hostSessionId, "Revoked by admin")

            awaitCondition {
                kickedReason.get() == "Revoked by admin" &&
                    host.coordinator.getActiveSessions().isEmpty() &&
                    guest.coordinator.getActiveSessions().isEmpty()
            }

            // Reconnect must NOT auto-approve (must land in pending requests and fail if declined)
            val declineJob = launch {
                awaitCondition { host.coordinator.getPendingRequests().isNotEmpty() }
                val req = host.coordinator.getPendingRequests().single()
                host.coordinator.resolvePendingRequest(req.requestId, grant = false)
            }
            var denied = false
            try {
                guest.coordinator.connectToPeer("127.0.0.1", host.coordinator.boundPort, page.id)
            } catch (_: SecurityException) {
                denied = true
            }
            declineJob.join()
            assertTrue("Kicked peer must be blocked from reconnecting without new approval", denied)
        } finally {
            guest.close()
            host.close()
        }
    }

    @Test
    fun oneTapShareInvite_preApprovesTargetAndOpensCollaborativeSessionImmediately() = runBlocking {
        val sender = createNode("Дмитрий", "Galaxy-S26")
        val receiver = createNode("Алексей", "Pixel-10")
        try {
            val page = sender.db.createPage("План релиза", icon = "🚀")
            val block = sender.db.insertBlock(page.id, content = listOf(RichTextSpan("Совместный текст")))

            sender.coordinator.startHost(0)
            receiver.coordinator.startHost(0)
            sender.bridge.seedSectionSnapshot(page.id, emitInitialOps = true)

            sender.coordinator.sendShareInviteToPeer(
                targetHost = "127.0.0.1",
                targetPort = receiver.coordinator.boundPort,
                sectionPageId = page.id,
                sectionTitle = page.title,
                accessLevel = ShareAccessLevel.EDIT,
                localHostIpOverride = "127.0.0.1"
            )

            awaitCondition { receiver.coordinator.getIncomingInvites().size == 1 }
            val invite = receiver.coordinator.getIncomingInvites().single()
            assertEquals("Дмитрий", invite.fromPeer.displayName)
            assertEquals("План релиза", invite.sectionTitle)
            assertEquals(ShareAccessLevel.EDIT, invite.accessLevel)

            // Receiver taps "Accept" -> joins immediately without blocking on a second host prompt
            val session = receiver.coordinator.acceptShareInvite(invite.inviteId)
            assertEquals(page.id, session.sectionPageId)
            assertEquals(ShareAccessLevel.EDIT, session.accessLevel)

            awaitCondition {
                receiver.db.getBlock(block.id)?.plainText == "Совместный текст" &&
                    receiver.db.getPageMeta(page.id)?.title == "План релиза"
            }
        } finally {
            receiver.close()
            sender.close()
        }
    }

    @Test
    fun connectByIpWithoutSectionPageId_automaticallyResolvesActiveSharedSection() = runBlocking {
        val host = createNode("HostPC", "Workstation")
        val guest = createNode("MobileGuest", "Galaxy")
        try {
            val page = host.db.createPage("Enterprise Notes", icon = "🏢")
            val block = host.db.insertBlock(page.id, content = listOf(RichTextSpan("VLAN test")))

            host.coordinator.startHost(0)
            val policy = SharePolicy(page.id, page.title, defaultAccess = ShareAccessLevel.READ_ONLY.wireValue)
            policy.approvedPeers[guest.profile.keyFingerprint] = ShareAccessLevel.READ_ONLY.wireValue
            host.coordinator.shareSection(policy)
            host.bridge.seedSectionSnapshot(page.id, emitInitialOps = true)

            // Connect with blank sectionPageId (matching the simplified IP accordion)
            val session = guest.coordinator.connectToPeer("127.0.0.1", host.coordinator.boundPort, "")
            assertEquals(page.id, session.sectionPageId)
            assertEquals(ShareAccessLevel.READ_ONLY, session.accessLevel)

            awaitCondition { guest.db.getBlock(block.id)?.plainText == "VLAN test" }
        } finally {
            guest.close()
            host.close()
        }
    }

    @Test
    fun bilateralAssetChunkManifest_64kbAnd256kbWindowsJson_andReactiveBidirectionalCoverDownload() = runBlocking {
        // 1. Verify exact Windows 256 KB `chunks`-only JSON deserializes cleanly on Android
        val winManifestJson = """
            {
              "version": 1,
              "assetHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
              "totalSize": 300000,
              "chunkSize": 262144,
              "chunks": [
                { "index": 0, "offset": 0, "length": 262144, "sha256": "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB" },
                { "index": 1, "offset": 262144, "length": 37856, "sha256": "cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc" }
              ],
              "indexedAtMs": 1700000000000
            }
        """.trimIndent()
        val decodedWin = P2PMessage.json.decodeFromString<com.skalda.core.storage.AssetChunkManifest>(winManifestJson)
        val entries = decodedWin.resolvedEntries()
        assertEquals(2, entries.size)
        assertEquals(262144, entries[0].length)
        assertEquals(37856, entries[1].length)
        assertEquals("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", entries[0].sha256)

        // 2. Verify live reactive photo cover auto-download in BOTH directions: Guest <- Host AND Host <- Guest
        val host = createNode("WinPC", "Desktop-Win11")
        val guest = createNode("GalaxyUser", "Galaxy-S26")
        try {
            val hostCoverBytes = ByteArray(150_000) { ((it * 17 + 3) % 251).toByte() }
            val hostCoverMeta = host.assets.storeStream(hostCoverBytes.inputStream(), "host-cover.jpg", "image/jpeg")
            host.db.upsertAssetMeta(hostCoverMeta)

            val page = host.db.createPage("Design System 9.5", icon = "🎨")
            host.db.updatePageMeta(page.copy(cover = "asset:${hostCoverMeta.hash}"))

            host.coordinator.startHost(0)
            val policy = SharePolicy(page.id, page.title)
            // Approve using UPPERCASE 64-char full fingerprint to prove case-insensitive 16/64-char matching
            val guestFullUpperFp = Ed25519Engine.computeFingerprintFromBase64(guest.profile.publicKeyBase64).uppercase()
            policy.approvedPeers[guestFullUpperFp] = ShareAccessLevel.EDIT.wireValue
            host.coordinator.shareSection(policy)
            host.bridge.seedSectionSnapshot(page.id, emitInitialOps = true)

            guest.coordinator.connectToPeer("127.0.0.1", host.coordinator.boundPort, page.id)

            // Guest must automatically download host's photo cover without manual fork/reload!
            awaitCondition(timeoutMs = 8_000L) {
                guest.db.getPageMeta(page.id)?.cover == "asset:${hostCoverMeta.hash}" &&
                    guest.assets.findAssetFile(hostCoverMeta.hash)?.exists() == true
            }
            assertArrayEquals(hostCoverBytes, guest.assets.findAssetFile(hostCoverMeta.hash)!!.readBytes())

            // Now Guest sets a NEW photo cover on Android -> Host must automatically pull chunks from Guest!
            val guestCoverBytes = ByteArray(135_000) { ((it * 29 + 7) % 251).toByte() }
            val guestCoverMeta = guest.assets.storeStream(guestCoverBytes.inputStream(), "android-cover.jpg", "image/jpeg")
            guest.db.upsertAssetMeta(guestCoverMeta)
            val guestCurMeta = guest.db.getPageMeta(page.id)!!
            guest.db.updatePageMeta(guestCurMeta.copy(cover = "asset:${guestCoverMeta.hash}"))
            guest.bridge.onLocalPageMetaChanged(page.id)

            awaitCondition(timeoutMs = 8_000L) {
                host.db.getPageMeta(page.id)?.cover == "asset:${guestCoverMeta.hash}" &&
                    host.assets.findAssetFile(guestCoverMeta.hash)?.exists() == true
            }
            assertArrayEquals(guestCoverBytes, host.assets.findAssetFile(guestCoverMeta.hash)!!.readBytes())
        } finally {
            guest.close()
            host.close()
        }
    }

    @Test
    fun heartbeatWatchdog_autoReconnect_mdnsFingerprintWakeup_andPresence15sExpiry() = runBlocking {
        val host = createNode("PC-Host", "ThinkPad-X1")
        val guest = createNode("Phone-Guest", "Galaxy-S26")
        try {
            // Configure fast timers so real-socket heartbeat + backoff + mDNS wakeup + presence expiry test runs in <3s
            host.coordinator.heartbeatPingIntervalMs = 180L
            host.coordinator.heartbeatPongTimeoutMs = 550L
            guest.coordinator.heartbeatPingIntervalMs = 180L
            guest.coordinator.heartbeatPongTimeoutMs = 550L
            guest.coordinator.reconnectBackoffDelaysMs = listOf(1_500L, 3_000L)
            host.coordinator.presenceInactivityTimeoutMs = 450L

            val page = host.db.createPage("Resilient Doc", icon = "⚡")
            val block = host.db.insertBlock(page.id, content = listOf(RichTextSpan("Before drop")))

            host.coordinator.startHost(0)
            val firstPort = host.coordinator.boundPort
            val policy = SharePolicy(page.id, page.title)
            policy.approvePeer(guest.profile.keyFingerprint.uppercase(), ShareAccessLevel.EDIT)
            host.coordinator.shareSection(policy)
            host.bridge.seedSectionSnapshot(page.id, emitInitialOps = true)

            guest.coordinator.connectToPeer("127.0.0.1", firstPort, page.id)
            awaitCondition { guest.db.getBlock(block.id)?.plainText == "Before drop" }

            // 1. Live Presence includes deviceName in Windows wire format and auto-clears active block after inactivity
            guest.coordinator.broadcastPresence(page.id, block.id, caretOffset = 4)
            awaitCondition {
                val p = host.coordinator.getActiveBlockPresenceForPage(page.id).firstOrNull()
                p != null && p.displayName == "Phone-Guest" && p.deviceName == "Galaxy-S26" && p.caretOffset == 4
            }
            // Wait for 450ms inactivity sweep -> blockId cleared while connected peer avatar remains in page presence
            awaitCondition(timeoutMs = 3_000L) {
                host.coordinator.getActiveBlockPresenceForPage(page.id).isEmpty() &&
                    host.coordinator.getPresenceForPage(page.id).any { it.displayName == "Phone-Guest" }
            }

            // 2. Simulate host disappearing & moving to a new port (like VPN/Wi-Fi transition)
            host.coordinator.stopHost()
            guest.coordinator.simulateSilentConnectionDrop(page.id)

            awaitCondition {
                guest.coordinator.getRemoteSectionStatus(page.id) == RemoteSectionStatus.RECONNECTING
            }

            // Edit locally on guest while reconnecting
            guest.db.updateBlock(block.id, content = listOf(RichTextSpan("Before drop + offline mobile edit")))
            guest.bridge.onLocalBlockChanged(block.id)

            // Bring host back on a NEW port and re-share with same verified Ed25519 identity
            host.coordinator.startHost(0)
            val newPort = host.coordinator.boundPort
            val revivedPolicy = SharePolicy(page.id, page.title)
            revivedPolicy.approvePeer(guest.profile.keyFingerprint, ShareAccessLevel.EDIT)
            host.coordinator.shareSection(revivedPolicy)
            host.db.insertBlock(page.id, content = listOf(RichTextSpan("Host block added during outage")))
            host.bridge.seedSectionSnapshot(page.id, emitInitialOps = true)

            // Simulate mDNS announcement with the same Ed25519 fingerprint on the new port -> immediate wakeup!
            guest.coordinator.notifyPeerAnnounced(
                DiscoveredPeer(
                    peerId = host.profile.id,
                    displayName = host.profile.displayName,
                    host = "127.0.0.1",
                    port = newPort,
                    keyFingerprint = host.profile.keyFingerprint.uppercase(),
                    sharedSectionIds = listOf(page.id),
                    deviceName = "ThinkPad-X1"
                )
            )

            // Guest must immediately reconnect to newPort, return to ONLINE, pull host's new block via CrdtSnapshotRequest,
            // and push its offline mobile delta to host!
            awaitCondition(timeoutMs = 6_000L) {
                guest.coordinator.getRemoteSectionStatus(page.id) == RemoteSectionStatus.ONLINE &&
                    host.db.getBlock(block.id)?.plainText == "Before drop + offline mobile edit" &&
                    guest.db.getPageBlocks(page.id).any { it.plainText == "Host block added during outage" }
            }
        } finally {
            guest.close()
            host.close()
        }
    }

    @Test
    fun kickRevoke_synchronouslyPurgesRemotePagesAndNeverEntersReconnectLoop() = runBlocking {
        val host = createNode("HostKick", "Desktop")
        val guest = createNode("GuestKick", "Phone")
        try {
            guest.coordinator.reconnectBackoffDelaysMs = listOf(150L, 300L)
            val page = host.db.createPage("Secret Plan")
            val block = host.db.insertBlock(page.id, content = listOf(RichTextSpan("Top secret")))

            host.coordinator.startHost(0)
            val policy = SharePolicy(page.id, page.title)
            policy.approvePeer(guest.profile.keyFingerprint, ShareAccessLevel.EDIT)
            host.coordinator.shareSection(policy)
            host.bridge.seedSectionSnapshot(page.id, emitInitialOps = true)

            guest.coordinator.connectToPeer("127.0.0.1", host.coordinator.boundPort, page.id)
            awaitCondition { guest.db.getBlock(block.id)?.plainText == "Top secret" && guest.bridge.isRemotePage(page.id) }

            val sid = host.coordinator.getActiveSessions().single().sessionId
            host.coordinator.kickPeer(sid, "Revoked")

            // Must synchronously clean up remoteSections & purge SQLite without entering RECONNECTING
            awaitCondition(timeoutMs = 3_000L) {
                guest.coordinator.getRemoteSections().isEmpty() &&
                    guest.coordinator.getRemoteSectionStatus(page.id) == RemoteSectionStatus.OFFLINE &&
                    guest.db.getBlock(block.id) == null
            }

            // Wait past reconnect backoff delays -> must stay OFFLINE and never reconnect or trigger pending requests on host
            delay(500L)
            assertEquals(RemoteSectionStatus.OFFLINE, guest.coordinator.getRemoteSectionStatus(page.id))
            assertTrue(guest.coordinator.getRemoteSections().isEmpty())
            assertTrue(host.coordinator.getPendingRequests().isEmpty())
        } finally {
            guest.close()
            host.close()
        }
    }

    @Test
    fun p2pSecurityIsolation_blocksUnauthenticatedChunkReadsAndCrossSectionForkOrSnapshot() = runBlocking {
        val host = createNode("SecHost", "Desktop")
        val guest = createNode("SecGuest", "Phone")
        try {
            val publicPage = host.db.createPage("Public Section")
            val privatePage = host.db.createPage("Private Vault Page")
            val privateBlock = host.db.insertBlock(privatePage.id, content = listOf(RichTextSpan("Private Secret")))
            val secretBytes = "private-binary-asset".toByteArray()
            val secretAsset = host.assets.storeStream(secretBytes.inputStream(), "secret.txt", "text/plain")
            host.db.upsertAssetMeta(secretAsset)

            host.coordinator.startHost(0)
            val policy = SharePolicy(publicPage.id, publicPage.title)
            policy.approvePeer(guest.profile.keyFingerprint, ShareAccessLevel.EDIT)
            host.coordinator.shareSection(policy)
            host.bridge.seedSectionSnapshot(publicPage.id, emitInitialOps = true)

            // 1. Unauthenticated raw peer completes Ed25519 handshake WITHOUT AccessRequest -> chunk manifest must be ignored (timeout)
            val unauthConn = P2PPeerClient.connect(
                host = "127.0.0.1",
                port = host.coordinator.boundPort,
                localIdentity = guest.coordinator.getLocalIdentity()!!,
                privateSeed = guest.seed
            )
            unauthConn.startReceiveLoop()
            val unauthResp = runCatching {
                unauthConn.request(
                    P2PMessage.create(P2PMessageType.CHUNK_MANIFEST_REQUEST, ChunkManifestRequestPayload(secretAsset.hash)),
                    timeoutMs = 500L
                )
            }.getOrNull()
            unauthConn.close()
            assertNull("Unauthenticated peer must NOT receive chunk manifest", unauthResp)

            // 2. Admitted guest on publicPage tries to fork privatePage -> must be denied
            guest.coordinator.connectToPeer("127.0.0.1", host.coordinator.boundPort, publicPage.id)
            awaitCondition { guest.bridge.isRemotePage(publicPage.id) }

            val forkAttempt = guest.coordinator.requestSectionFork(publicPage.id, privatePage.id, includeSubpages = true)
            assertNotNull(forkAttempt)
            assertFalse("Cross-section fork of privatePage must be denied", forkAttempt!!.found)

            // 3. Admitted guest tries to inject CRDT op targeting privatePage's section -> must be ignored by host
            guest.coordinator.crdt.createPageMetaUpdate(
                privatePage.id, privatePage.id, "title", "PWNED",
                guest.profile.id, guest.profile.displayName
            )
            delay(300L)
            assertEquals("Private Vault Page", host.db.getPageMeta(privatePage.id)?.title)
            assertEquals("Private Secret", host.db.getBlock(privateBlock.id)?.plainText)
        } finally {
            guest.close()
            host.close()
        }
    }

    @Test
    fun sharePolicySinglePageScope_excludesSubpages_andChunkSyncPreservesExtensionWithoutDot() = runBlocking {
        val host = createNode("ScopeHost", "PC")
        val guest = createNode("ScopeGuest", "Phone")
        try {
            val parent = host.db.createPage("Parent Only")
            val child = host.db.createPage("Hidden Child", parentId = parent.id)
            val treeSingle = P2PForkService.buildSectionTree(host.db, parent.id, includeSubpages = false)
            assertEquals(listOf(parent.id), treeSingle.map { it.pageId })

            // Verify chunk sync preserves `ext` when `originalName` lacks a file extension (BUG-25)
            val imgBytes = ByteArray(1024) { (it % 127).toByte() }
            val expectedHash = MessageDigest.getInstance("SHA-256").digest(imgBytes).joinToString("") { "%02x".format(it) }
            val storedOnHost = host.assets.storeStream(imgBytes.inputStream(), "cover.jpg", "image/jpeg")
            host.db.upsertAssetMeta(storedOnHost)

            val guestCs = guest.coordinator.chunkSync!!
            val synced = guestCs.syncAsset(
                assetHash = expectedHash,
                requestManifest = { req ->
                    host.coordinator.chunkSync!!.handleManifestRequest(req).copy(originalName = "cover", ext = "jpg")
                },
                requestChunk = { req -> host.coordinator.chunkSync!!.handleChunkDataRequest(req) }
            )
            assertNotNull(synced)
            assertEquals("jpg", synced!!.ext)
            assertTrue(guest.assets.findAssetFile(expectedHash)?.name?.endsWith(".jpg") == true)
            assertNotNull(host.db.getBlock(child.id))
        } finally {
            guest.close()
            host.close()
        }
    }
}
