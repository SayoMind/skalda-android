package com.skalda.core.p2p

import com.skalda.core.crypto.Ed25519Engine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class NoBcProviderAndTlsServerTest {

    private fun findRepoRoot(): File {
        var dir = File(".").canonicalFile
        while (dir.parentFile != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile!!
        }
        return dir
    }

    @Test
    fun codebase_containsZeroStringBcProviderOrBouncyCastleJcaProviderCalls() {
        val root = findRepoRoot()
        val ktFiles = root.walkTopDown()
            .filter { f ->
                f.isFile &&
                    f.extension == "kt" &&
                    f.path.replace('\\', '/').contains("/src/main/") &&
                    !f.path.replace('\\', '/').contains("/build/")
            }
            .toList()

        assertTrue("Expected production Kotlin files to scan", ktFiles.size >= 15)

        val forbiddenPatterns = listOf(
            Regex("""setProvider\s*\(\s*"BC"\s*\)"""),
            Regex("""getInstance\s*\([^)]*,\s*"BC"\s*\)"""),
            Regex("""BouncyCastleProvider""")
        )

        for (file in ktFiles) {
            val text = file.readText()
            for (pat in forbiddenPatterns) {
                assertFalse(
                    "Forbidden BC JCA provider usage '${pat.pattern}' found in ${file.relativeTo(root).path}",
                    pat.containsMatchIn(text)
                )
            }
        }
    }

    @Test
    fun ephemeralTlsAndEd25519Server_startsAndCompletesMutualHandshakeWithoutBcProvider() = runBlocking {
        val hostKeys = Ed25519Engine.generateKeyPair()
        val guestKeys = Ed25519Engine.generateKeyPair()

        val hostIdentity = PeerIdentity(
            peerId = "host_node",
            displayName = "Galaxy Host",
            publicKeyBase64 = hostKeys.publicKeyBase64,
            keyFingerprint = P2PHandshake.computeWireFingerprint(hostKeys.publicKey)
        )
        val guestIdentity = PeerIdentity(
            peerId = "guest_node",
            displayName = "Windows Guest",
            publicKeyBase64 = guestKeys.publicKeyBase64,
            keyFingerprint = P2PHandshake.computeWireFingerprint(guestKeys.publicKey)
        )

        val tls = EphemeralTlsCertGenerator.generateServerTls()
        assertEquals(40, tls.thumbprint.length)

        val incomingAuthenticated = CompletableDeferred<PeerIdentity>()
        val host = P2PTransportHost(
            identityProvider = { hostIdentity },
            privateSeedProvider = { hostKeys.privateSeed }
        )
        host.onClientConnected = { conn ->
            incomingAuthenticated.complete(conn.remotePeer)
        }

        try {
            host.start(0)
            assertTrue("Expected bound TCP port > 0", host.boundPort > 0)

            val clientConn = P2PPeerClient.connect(
                host = "127.0.0.1",
                port = host.boundPort,
                localIdentity = guestIdentity,
                privateSeed = guestKeys.privateSeed
            )
            try {
                assertEquals("Galaxy Host", clientConn.remotePeer.displayName)
                assertEquals(hostIdentity.keyFingerprint, clientConn.remotePeer.keyFingerprint)

                val verifiedGuest = withTimeout(5_000L) { incomingAuthenticated.await() }
                assertEquals("Windows Guest", verifiedGuest.displayName)
                assertEquals(guestIdentity.keyFingerprint, verifiedGuest.keyFingerprint)
            } finally {
                clientConn.close()
            }
        } finally {
            host.close()
        }
    }

    @Test
    fun networkEndpointFilter_rejectsVpnCellularLinkLocalAndDropsStaleWifiIp() {
        val raw = listOf(
            RawInterfaceAddress("tun0", "VPN Tunnel", "10.8.0.2"),
            RawInterfaceAddress("ppp0", "PPP VPN", "172.16.0.5"),
            RawInterfaceAddress("rmnet_data0", "Cellular", "100.64.12.9"),
            RawInterfaceAddress("wlan0", "Wi-Fi", "169.254.12.34"),
            RawInterfaceAddress("lo", "Loopback", "127.0.0.1", isLoopback = true),
            // Stale address left over on wlan0 from old router:
            RawInterfaceAddress("wlan0", "Wi-Fi", "192.168.0.194"),
            // Fresh ConnectivityManager LinkProperties address on current router:
            RawInterfaceAddress("wlan0", "Wi-Fi", "192.168.31.86")
        )

        val filtered = P2PNetworkInterfaceHelper.filterAndRankCandidates(
            candidates = raw,
            activeCmWifiIps = setOf("192.168.31.86"),
            activeCmWifiInterfaces = setOf("wlan0")
        )

        assertEquals(1, filtered.size)
        assertEquals("192.168.31.86", filtered.single().ip)
        assertEquals("Wi-Fi", filtered.single().kind)
    }

    @Test
    fun mdnsPacketCodec_roundTripsWindowsCompatibleAnnouncementAndPtrQuery() {
        val query = MdnsPacketCodec.buildPtrQueryPacket()
        assertTrue(MdnsPacketCodec.isPtrQueryForSkalda(query, query.size))

        val kp = Ed25519Engine.generateKeyPair()
        val id = PeerIdentity(
            peerId = "peer_dmitry",
            displayName = "Дмитрий",
            publicKeyBase64 = kp.publicKeyBase64,
            keyFingerprint = P2PHandshake.computeWireFingerprint(kp.publicKey)
        )
        val pkt = MdnsPacketCodec.buildAnnouncementPacket(
            identity = id,
            deviceName = "Windows-PC",
            ipAddress = "192.168.31.86",
            port = 47820,
            sectionIds = listOf("page_123"),
            sectionTitles = listOf("План спринта")
        )
        assertNotNull(pkt)

        val parsed = MdnsPacketCodec.tryParseAnnouncement(pkt!!, pkt.size, "192.168.31.86")
        assertNotNull(parsed)
        assertEquals("Дмитрий", parsed!!.displayName)
        assertEquals("Windows-PC", parsed.deviceName)
        assertEquals("192.168.31.86", parsed.host)
        assertEquals(47820, parsed.port)
        assertEquals(id.keyFingerprint, parsed.keyFingerprint)
        assertEquals(listOf("page_123"), parsed.sharedSectionIds)
        assertEquals(listOf("План спринта"), parsed.sharedSectionTitles)
    }
}
