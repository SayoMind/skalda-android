package com.skalda.core.p2p

import com.skalda.core.model.UserProfile
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.io.Closeable
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Central P2P session coordinator 100% compatible with Windows `P2PCoordinator.cs` (`v0.4.0-beta.2`):
 * - Enforces non-anonymous Ed25519 identity and case-insensitive 16/64-char fingerprint matching
 * - Bilateral Windows <-> Android `ShareInvite` / `ShareInviteAck` (port 47820 fallback 0)
 * - Outgoing session registration barrier (`pendingOutgoingSessions`) so initial CRDT snapshots
 *   arriving immediately after `AccessDecision` are never dropped
 * - WebSocket RFC 6455 Ping (5s) / Pong (13s) heartbeat, exponential auto-reconnect (`2s -> 4s -> 8s -> OFFLINE`),
 *   immediate mDNS wakeup by verified Ed25519 fingerprint (including IP roaming), and `ConnectivityManager` transition wakeup
 * - Full post-reconnect resync (`CrdtSnapshotRequest` / `CrdtSnapshotResponse` + local delta push)
 * - Bidirectional SHA-256 asset downloading (Guest <- Host and Host <- Guest) with deduplicated in-flight transfers
 * - Live Presence with `deviceName`, host-to-guest relay, immediate header avatar seeding, and 15s inactivity cleanup
 */
class P2PCoordinator(
    val localPeerId: String,
    val deviceName: String = "Android"
) : Closeable {
    companion object {
        private val presencePalette = listOf(
            "#C78D37", // Ochre
            "#DE7C80", // Cranberry
            "#57A96B", // Moss
            "#559EDF", // Slate
            "#BA84CF", // Plum
            "#DB815D"  // Terracotta
        )
        private val assetPrefixRegex = Regex("""asset:([0-9a-fA-F]{64})""")
        private val assetHashPropRegex = Regex(""""hash"\s*:\s*"([0-9a-fA-F]{64})"""")

        fun colorForPeer(peerId: String): String =
            presencePalette[abs(peerId.hashCode() % presencePalette.size)]
    }

    private data class ActiveSessionEntry(
        val info: ActivePeerSession,
        val connection: P2PConnection,
        @Volatile var accessLevel: ShareAccessLevel,
        @Volatile var sectionPageId: String
    ) {
        private var lastSend: Job? = null

        // Reserve the send order on the producer thread, before dispatching socket work.
        @Synchronized
        fun enqueue(scope: CoroutineScope, message: P2PMessage): Job {
            val previous = lastSend
            return scope.launch {
                previous?.join()
                if (connection.isOpen) runCatching { connection.send(message) }
            }.also { lastSend = it }
        }
    }

    private data class PendingRequestEntry(
        val request: PendingAccessRequest,
        val connection: P2PConnection,
        val correlationId: String
    )

    private class ReconnectTarget(
        val sectionPageId: String,
        @Volatile var hostKeyFingerprint: String,
        @Volatile var hostIp: String,
        @Volatile var hostPort: Int,
        val candidateHosts: MutableList<String> = mutableListOf()
    ) {
        private val wakeGate = Any()
        private var wakeDeferred = CompletableDeferred<Unit>()
        private var wakePending = false
        @Volatile var loopJob: Job? = null
        @Volatile var exhaustedToOffline: Boolean = false

        suspend fun waitForWake() {
            val d = synchronized(wakeGate) {
                if (wakePending) {
                    wakePending = false
                    return
                }
                wakeDeferred
            }
            d.await()
        }

        fun signalWake() {
            val prev = synchronized(wakeGate) {
                wakePending = true
                val p = wakeDeferred
                wakeDeferred = CompletableDeferred()
                p
            }
            prev.complete(Unit)
        }
    }

    private val sharedSections = ConcurrentHashMap<String, SharePolicy>()
    private val remoteSections = ConcurrentHashMap<String, SectionTreeSyncPayload>()
    private val remoteSectionStatuses = ConcurrentHashMap<String, RemoteSectionStatus>()
    private val reconnectTargets = ConcurrentHashMap<String, ReconnectTarget>()
    private val sessions = ConcurrentHashMap<String, ActiveSessionEntry>()
    private val pendingOutgoingSessions = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val connectionQueues = ConcurrentHashMap<String, Channel<P2PMessage>>()
    private val pendingRequests = ConcurrentHashMap<String, PendingRequestEntry>()
    private val incomingInvites = ConcurrentHashMap<String, IncomingShareInvite>()
    private val sentInvites = ConcurrentHashMap<String, Pair<String, String>>()
    private val presenceByPeer = ConcurrentHashMap<Pair<String, String>, PeerPresenceState>()
    private val presenceUpdatedAtMsByPeer = ConcurrentHashMap<Pair<String, String>, Long>()
    private val lastLocalPresenceByPage = ConcurrentHashMap<String, Pair<String?, Int>>()
    private val knownDeviceNamesByFingerprint = ConcurrentHashMap<String, String>()
    private val inFlightAssetDownloads = ConcurrentHashMap<String, Deferred<Boolean>>()
    private val intentionalDisconnectConnectionIds = ConcurrentHashMap.newKeySet<String>()

    @Volatile private var lastSharedSectionId: String? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val disposed = AtomicBoolean(false)
    private val presenceSweepJob: Job

    private val hostLock = Any()
    @Volatile private var host: P2PTransportHost? = null
    @Volatile private var activeProfile: UserProfile? = null
    @Volatile private var privateSeed: ByteArray? = null
    @Volatile private var authorGroups: List<String> = emptyList()

    @Volatile var heartbeatPingIntervalMs: Long = P2PConnection.DEFAULT_PING_INTERVAL_MS
    @Volatile var heartbeatPongTimeoutMs: Long = P2PConnection.DEFAULT_PONG_TIMEOUT_MS
    @Volatile var connectTimeoutMs: Int = 8_000
    @Volatile var reconnectBackoffDelaysMs: List<Long> = listOf(2_000L, 4_000L, 8_000L)
    @Volatile var presenceInactivityTimeoutMs: Long = 15_000L

    val crdt: CrdtDocumentEngine = CrdtDocumentEngine(localPeerId)

    @Volatile var chunkSync: P2PChunkSyncService? = null
    @Volatile var sectionSeedProvider: ((String) -> Unit)? = null
    @Volatile var localSectionTreeProvider: ((String) -> List<RemotePageNode>)? = null
    @Volatile var localSectionForkProvider: ((String, Boolean) -> SectionForkResponsePayload)? = null
    @Volatile var localSectionAssetHashesProvider: ((String) -> Set<String>)? = null
    @Volatile var discoveryRefreshCallback: (() -> Unit)? = null
    private val authorizedAssetCache = ConcurrentHashMap<String, Pair<Set<String>, Long>>()

    val isRunning: Boolean get() = host != null
    val boundPort: Int get() = host?.boundPort ?: 0
    val isAuthenticatedProfile: Boolean
        get() = activeProfile != null && !activeProfile!!.publicKeyBase64.isBlank() && privateSeed != null

    @Volatile var onStateChanged: (() -> Unit)? = null
    @Volatile var onAccessRequested: ((PendingAccessRequest) -> Unit)? = null
    @Volatile var onShareInviteReceived: ((IncomingShareInvite) -> Unit)? = null
    @Volatile var onShareInviteDeclined: ((ShareInviteDeclinedEvent) -> Unit)? = null
    @Volatile var onPresenceChanged: ((List<PeerPresenceState>) -> Unit)? = null
    @Volatile var onRemoteOperationApplied: ((CrdtOperation) -> Unit)? = null
    @Volatile var onRemoteOperationsBatchApplied: ((List<CrdtOperation>) -> Unit)? = null
    @Volatile var onSectionTreeReceived: ((SectionTreeSyncPayload) -> Unit)? = null
    @Volatile var onSectionDisconnected: ((String) -> Unit)? = null
    @Volatile var onKickedFromHost: ((String, String) -> Unit)? = null
    @Volatile var onProtocolError: ((String, String) -> Unit)? = null
    @Volatile var onAssetDownloaded: ((String, String) -> Unit)? = null

    init {
        crdt.onLocalOperationsGenerated = { ops -> onLocalCrdtGenerated(ops) }
        presenceSweepJob = scope.launch { presenceExpiryLoop() }
    }

    fun setProfile(profile: UserProfile?, seed: ByteArray?, groups: List<String> = emptyList()) {
        activeProfile = profile
        privateSeed = seed
        authorGroups = groups
        if (!isAuthenticatedProfile && host != null) {
            stopHost()
        }
        onStateChanged?.invoke()
    }

    fun getLocalIdentity(): PeerIdentity? {
        val p = activeProfile ?: return null
        if (p.publicKeyBase64.isBlank() || privateSeed == null) return null
        val wireFp = P2PHandshake.computeWireFingerprintFromBase64(p.publicKeyBase64)
        return PeerIdentity(
            peerId = p.id,
            displayName = p.displayName,
            domainAccount = p.domainAccount,
            groups = authorGroups,
            publicKeyBase64 = p.publicKeyBase64,
            keyFingerprint = wireFp,
            host = P2PNetworkInterfaceHelper.getPrimaryLanIp(),
            port = boundPort
        )
    }

    fun startHost(port: Int = 0) {
        if (!isAuthenticatedProfile) {
            throw IllegalStateException("Anonymous P2P is prohibited. Create or select a local profile first.")
        }
        synchronized(hostLock) {
            if (host != null) return
            val h = P2PTransportHost(
                identityProvider = { getLocalIdentity() ?: error("No active identity") },
                privateSeedProvider = { privateSeed ?: error("No private seed") }
            ).apply {
                pingIntervalMs = heartbeatPingIntervalMs
                pongTimeoutMs = heartbeatPongTimeoutMs
            }
            h.onClientConnected = { conn -> onIncomingClientConnected(conn) }
            h.start(port)
            host = h
        }
        onStateChanged?.invoke()
    }

    fun stopHost() {
        for ((_, target) in reconnectTargets) {
            target.loopJob?.cancel()
        }
        reconnectTargets.clear()

        host?.close()
        host = null
        val allSessions = sessions.values.toList()
        sessions.clear()
        allSessions.forEach { entry ->
            markIntentionalDisconnect(entry.connection.connectionId)
            entry.connection.close()
        }
        pendingRequests.values.forEach { it.connection.close() }
        pendingRequests.clear()
        incomingInvites.clear()
        sentInvites.clear()
        presenceByPeer.clear()
        presenceUpdatedAtMsByPeer.clear()
        lastLocalPresenceByPage.clear()
        onPresenceChanged?.invoke(emptyList())
        onStateChanged?.invoke()
    }

    fun shareSection(policy: SharePolicy) {
        if (!isAuthenticatedProfile) throw IllegalStateException("Anonymous P2P is prohibited.")
        sharedSections[policy.sectionPageId] = policy
        lastSharedSectionId = policy.sectionPageId
        runCatching { sectionSeedProvider?.invoke(policy.sectionPageId) }
        discoveryRefreshCallback?.invoke()
        onStateChanged?.invoke()
    }

    suspend fun unshareSection(sectionPageId: String) {
        sharedSections.remove(sectionPageId)
        if (lastSharedSectionId == sectionPageId) {
            lastSharedSectionId = sharedSections.keys.firstOrNull()
        }
        for ((sid, entry) in sessions.entries.toList()) {
            if (entry.info.isIncoming && entry.sectionPageId == sectionPageId) {
                kickPeer(sid, "Section unshared")
            }
        }
        discoveryRefreshCallback?.invoke()
        onStateChanged?.invoke()
    }

    fun getSharedSections(): List<SharePolicy> = sharedSections.values.toList()
    fun isSectionShared(sectionPageId: String): Boolean =
        sectionPageId.isNotBlank() && sharedSections.containsKey(sectionPageId)
    internal fun hasActiveRemoteSectionOrSession(sectionPageId: String): Boolean =
        sectionPageId.isNotBlank() && (
            remoteSections.containsKey(sectionPageId) ||
                sessions.values.any { !it.info.isIncoming && it.sectionPageId == sectionPageId && it.connection.isOpen }
            )
    fun getActiveSessions(): List<ActivePeerSession> =
        sessions.values.map { it.info.copy(accessLevel = it.accessLevel) }
    fun getPendingRequests(): List<PendingAccessRequest> = pendingRequests.values.map { it.request }
    fun getIncomingInvites(): List<IncomingShareInvite> =
        incomingInvites.values.sortedByDescending { it.receivedAtUtcMs }
    fun getRemoteSections(): List<SectionTreeSyncPayload> = remoteSections.values.toList()
    fun getRemoteSectionStatus(sectionPageId: String): RemoteSectionStatus =
        remoteSectionStatuses[sectionPageId] ?: RemoteSectionStatus.OFFLINE

    fun getPresenceForPage(pageId: String): List<PeerPresenceState> =
        presenceByPeer.values.filter { it.pageId == pageId }.sortedBy { it.displayName.lowercase() }

    fun getActiveBlockPresenceForPage(pageId: String): List<PeerPresenceState> =
        presenceByPeer.values
            .filter { it.pageId == pageId && !it.blockId.isNullOrBlank() }
            .sortedBy { it.displayName.lowercase() }

    fun getAllPresence(): List<PeerPresenceState> =
        presenceByPeer.values.sortedBy { it.displayName.lowercase() }

    fun resolveDeviceNameForPeer(peer: PeerIdentity): String {
        val fpKey = peer.keyFingerprint.trim().lowercase().take(16)
        if (fpKey.isNotEmpty()) {
            knownDeviceNamesByFingerprint[fpKey]?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return ""
    }

    private fun cacheDeviceName(fingerprint: String?, deviceName: String?) {
        val fpKey = fingerprint?.trim()?.lowercase()?.take(16).orEmpty()
        val dev = deviceName?.trim().orEmpty()
        if (fpKey.isNotEmpty() && dev.isNotEmpty()) {
            knownDeviceNamesByFingerprint[fpKey] = dev
        }
    }

    /**
     * Processes a newly discovered mDNS/NSD peer: caches its device name by Ed25519 fingerprint
     * and immediately wakes any pending or offline auto-reconnect loop matching that fingerprint
     * (updating `hostIp` and `hostPort` if the peer roamed across Wi-Fi / VPN).
     */
    fun notifyPeerAnnounced(peer: DiscoveredPeer) {
        cacheDeviceName(peer.keyFingerprint, peer.deviceName)
        val fp = peer.keyFingerprint.trim()
        if (fp.isEmpty()) return

        for ((_, target) in reconnectTargets) {
            if (!target.hostKeyFingerprint.equals(fp, ignoreCase = true) &&
                !target.hostKeyFingerprint.take(16).equals(fp.take(16), ignoreCase = true)
            ) {
                continue
            }

            if (peer.host.isNotBlank() && peer.host != "0.0.0.0") {
                target.hostIp = peer.host
                synchronized(target.candidateHosts) {
                    mergeCandidateHosts(target.candidateHosts, peer.host, peer.candidateHosts)
                }
            } else if (peer.candidateHosts.isNotEmpty()) {
                synchronized(target.candidateHosts) {
                    mergeCandidateHosts(target.candidateHosts, null, peer.candidateHosts)
                }
            }
            if (peer.port > 0) {
                target.hostPort = peer.port
            }

            val currentStatus = getRemoteSectionStatus(target.sectionPageId)
            val hasLiveOutgoing = sessions.values.any {
                !it.info.isIncoming && it.sectionPageId == target.sectionPageId && it.connection.isOpen
            }
            if (currentStatus == RemoteSectionStatus.ONLINE && hasLiveOutgoing) {
                continue
            }

            val job = target.loopJob
            if (target.exhaustedToOffline || job == null || !job.isActive) {
                target.exhaustedToOffline = false
                startReconnectLoop(target, immediateFirstAttempt = true)
            } else {
                target.signalWake()
            }
        }
    }

    /**
     * Called when `ConnectivityManager` reports a VPN toggle or Wi-Fi/Hotspot network transition:
     * immediately drops half-open outgoing sockets into `RECONNECTING` and kicks off auto-reconnect + mDNS query.
     */
    fun onNetworkTransition() {
        discoveryRefreshCallback?.invoke()
        for ((sectionId, target) in reconnectTargets) {
            if (!remoteSections.containsKey(sectionId)) continue
            val activeOutgoing = sessions.values.filter {
                !it.info.isIncoming && it.sectionPageId == sectionId
            }
            if (activeOutgoing.isNotEmpty()) {
                // Force-abort stale sockets bound to the previous route so OnConnectionDisconnected starts RECONNECTING immediately
                activeOutgoing.forEach { it.connection.forceAbort("Network transition") }
            } else {
                val job = target.loopJob
                if (target.exhaustedToOffline || job == null || !job.isActive) {
                    target.exhaustedToOffline = false
                    startReconnectLoop(target, immediateFirstAttempt = true)
                } else {
                    target.signalWake()
                }
            }
        }
    }

    /**
     * Test & diagnostic helper: aborts active sockets on `sectionPageId` without sending a WebSocket Close frame
     * (simulating a silent VPN / NAT blackhole timeout).
     */
    fun simulateSilentConnectionDrop(sectionPageId: String) {
        for ((_, entry) in sessions.entries.toList()) {
            if (entry.sectionPageId == sectionPageId) {
                entry.connection.forceAbort("Simulated silent VPN drop")
            }
        }
    }

    suspend fun connectToPeer(hostAddr: String, port: Int, sectionPageId: String): ActivePeerSession =
        connectToPeerCore(listOf(hostAddr), port, sectionPageId, isReconnect = false)

    suspend fun connectToPeer(candidateHosts: List<String>, port: Int, sectionPageId: String): ActivePeerSession =
        connectToPeerCore(candidateHosts, port, sectionPageId, isReconnect = false)

    private suspend fun connectToPeerCore(
        candidateHosts: List<String>,
        port: Int,
        sectionPageId: String,
        isReconnect: Boolean
    ): ActivePeerSession {
        val localId = getLocalIdentity()
            ?: throw IllegalStateException("Anonymous P2P is prohibited. Sign in first.")
        val seed = privateSeed
            ?: throw IllegalStateException("Ed25519 private seed missing.")

        val conn = P2PPeerClient.connectToAnyHost(
            candidateHosts = candidateHosts,
            port = port,
            localIdentity = localId,
            privateSeed = seed,
            connectTimeoutMs = connectTimeoutMs,
            pingIntervalMs = heartbeatPingIntervalMs,
            pongTimeoutMs = heartbeatPongTimeoutMs
        )
        val hostAddr = conn.remotePeer.host
        val sessionReady = CompletableDeferred<Unit>()
        pendingOutgoingSessions[conn.connectionId] = sessionReady
        conn.onMessageReceived = { c, m -> onMessageReceived(c, m) }
        conn.onDisconnected = { c, r -> onConnectionDisconnected(c, r) }
        conn.startReceiveLoop()

        try {
            val respMsg = conn.request(
                P2PMessage.create(P2PMessageType.ACCESS_REQUEST, AccessRequestPayload(sectionPageId)),
                timeoutMs = 30_000L
            )
            val decision = respMsg.deserialize<AccessDecisionPayload>()
            if (!decision.granted) {
                markIntentionalDisconnect(conn.connectionId)
                conn.close()
                throw P2PAccessDeniedException(decision.reason ?: "Access denied by host.")
            }

            val resolvedSectionId = decision.sectionPageId.ifBlank { sectionPageId }
            val access = ShareAccessLevel.fromWire(decision.accessLevel)

            // Replace any stale outgoing session for this section before registering the new one
            for ((oldSid, oldEntry) in sessions.entries.toList()) {
                if (!oldEntry.info.isIncoming && oldEntry.sectionPageId == resolvedSectionId && oldSid != conn.connectionId) {
                    sessions.remove(oldSid)
                    markIntentionalDisconnect(oldSid)
                    scope.launch { runCatching { oldEntry.connection.close() } }
                }
            }

            val session = ActivePeerSession(
                sessionId = conn.connectionId,
                peer = conn.remotePeer,
                sectionPageId = resolvedSectionId,
                accessLevel = access,
                isIncoming = false
            )
            sessions[conn.connectionId] = ActiveSessionEntry(session, conn, access, resolvedSectionId)
            remoteSectionStatuses[resolvedSectionId] = RemoteSectionStatus.ONLINE

            val existingTarget = reconnectTargets[resolvedSectionId]
            if (existingTarget != null) {
                existingTarget.hostIp = hostAddr
                synchronized(existingTarget.candidateHosts) {
                    mergeCandidateHosts(existingTarget.candidateHosts, hostAddr, candidateHosts)
                }
                existingTarget.hostPort = port
                existingTarget.hostKeyFingerprint = conn.remotePeer.keyFingerprint
                existingTarget.exhaustedToOffline = false
                if (!isReconnect) {
                    existingTarget.loopJob?.cancel()
                }
            } else {
                val merged = mutableListOf<String>()
                mergeCandidateHosts(merged, hostAddr, candidateHosts)
                reconnectTargets[resolvedSectionId] = ReconnectTarget(
                    sectionPageId = resolvedSectionId,
                    hostKeyFingerprint = conn.remotePeer.keyFingerprint,
                    hostIp = hostAddr,
                    hostPort = port,
                    candidateHosts = merged
                )
            }

            seedConnectedPeerPresence(conn.remotePeer, resolvedSectionId, ShareAccessLevel.EDIT)

            sessionReady.complete(Unit)
            pendingOutgoingSessions.remove(conn.connectionId)

            // Request latest CRDT snapshot & referenced asset hashes + push any local delta ops made during reconnect
            scope.launch {
                runCatching {
                    conn.send(
                        P2PMessage.create(
                            P2PMessageType.CRDT_SNAPSHOT_REQUEST,
                            CrdtSnapshotRequestPayload(resolvedSectionId)
                        )
                    )
                    if (access == ShareAccessLevel.EDIT) {
                        val localOps = crdt.allOperations().filter {
                            it.sectionPageId == resolvedSectionId && it.authorId == localId.peerId
                        }
                        if (localOps.isNotEmpty()) {
                            conn.send(
                                P2PMessage.create(
                                    P2PMessageType.CRDT_OPERATIONS,
                                    CrdtOperationsPayload(resolvedSectionId, localOps)
                                )
                            )
                        }
                    }
                    if (!lastLocalPresenceByPage.containsKey(resolvedSectionId)) {
                        broadcastPresence(resolvedSectionId, null, 0)
                    }
                }
            }

            onStateChanged?.invoke()
            return session
        } catch (e: Throwable) {
            markIntentionalDisconnect(conn.connectionId)
            runCatching { conn.close() }
            throw e
        } finally {
            sessionReady.complete(Unit)
            pendingOutgoingSessions.remove(conn.connectionId)
        }
    }

    /**
     * One-tap human P2P share: ensures local host is running on 47820 (fallback 0), verifies the target peer
     * over Ed25519+TLS, pre-approves its verified fingerprint case-insensitively on `sectionPageId`,
     * and pushes `SHARE_INVITE` waiting for `SHARE_INVITE_ACK`.
     */
    suspend fun sendShareInviteToPeer(
        targetHost: String,
        targetPort: Int,
        sectionPageId: String,
        sectionTitle: String,
        accessLevel: ShareAccessLevel,
        localHostIpOverride: String? = null,
        includeSubpages: Boolean = true,
        expectedPeerFingerprint: String? = null,
        targetCandidateHosts: List<String> = emptyList()
    ): PeerIdentity {
        if (!isAuthenticatedProfile) {
            throw IllegalStateException("Anonymous P2P is prohibited. Sign in first.")
        }
        val seed = privateSeed
            ?: throw IllegalStateException("Ed25519 private seed missing.")
        val preId = getLocalIdentity()
            ?: throw IllegalStateException("Anonymous P2P is prohibited. Sign in first.")
        if (!expectedPeerFingerprint.isNullOrBlank() &&
            expectedPeerFingerprint.trim().take(16).equals(preId.keyFingerprint.take(16), ignoreCase = true)
        ) {
            throw IllegalStateException("Cannot invite your own Skalda device.")
        }
        if (host == null) {
            runCatching { startHost(47820) }.recoverCatching { startHost(0) }.getOrThrow()
        }

        val currentPolicy = sharedSections[sectionPageId]
        val policy = (currentPolicy ?: SharePolicy(
            sectionPageId = sectionPageId,
            sectionTitle = sectionTitle,
            defaultAccess = accessLevel.wireValue,
            includeSubpages = includeSubpages
        )).copy(
            sectionTitle = sectionTitle,
            defaultAccess = accessLevel.wireValue,
            includeSubpages = includeSubpages
        )
        shareSection(policy)

        // Refresh localId after host binding so BoundPort is accurate
        val localId = getLocalIdentity()
            ?: throw IllegalStateException("Anonymous P2P is prohibited. Sign in first.")

        val targets = mutableListOf<String>()
        mergeCandidateHosts(targets, targetHost, targetCandidateHosts)

        val conn = P2PPeerClient.connectToAnyHost(
            candidateHosts = targets,
            port = targetPort,
            localIdentity = localId,
            privateSeed = seed,
            connectTimeoutMs = connectTimeoutMs,
            pingIntervalMs = heartbeatPingIntervalMs,
            pongTimeoutMs = heartbeatPongTimeoutMs,
            expectedPeerFingerprint = expectedPeerFingerprint
        )
        markIntentionalDisconnect(conn.connectionId)
        conn.startReceiveLoop()
        try {
            // Cryptographically verified remote fingerprint -> pre-approve case-insensitively for 1-tap Accept
            policy.approvePeer(conn.remotePeer.keyFingerprint, accessLevel)

            val connectedTargetHost = conn.remotePeer.host
            var advertiseIp = localHostIpOverride?.takeIf { it.isNotBlank() && it != "127.0.0.1" }
                ?: P2PNetworkInterfaceHelper.pickBestLocalIpForTarget(connectedTargetHost)
            val localCandidates: List<String> = if (
                connectedTargetHost == "127.0.0.1" || connectedTargetHost.equals("localhost", ignoreCase = true) ||
                targetHost == "127.0.0.1" || targetHost.equals("localhost", ignoreCase = true)
            ) {
                advertiseIp = "127.0.0.1"
                listOf("127.0.0.1")
            } else {
                (listOf(advertiseIp) + P2PNetworkInterfaceHelper.getAllActiveLanIps())
                    .filter { it.isNotBlank() && it != "0.0.0.0" }
                    .distinct()
            }

            val inviteId = UUID.randomUUID().toString().replace("-", "")
            val payload = ShareInvitePayload(
                inviteId = inviteId,
                sectionPageId = sectionPageId,
                sectionTitle = sectionTitle,
                hostIp = advertiseIp,
                hostPort = boundPort,
                hostDisplayName = localId.displayName,
                hostDeviceName = deviceName,
                accessLevel = accessLevel.wireValue,
                candidateHosts = localCandidates
            )
            sentInvites[inviteId] = sectionPageId to conn.remotePeer.keyFingerprint

            val ackMsg = conn.request(
                P2PMessage.create(P2PMessageType.SHARE_INVITE, payload),
                timeoutMs = 6_000L
            )
            if (ackMsg.type == P2PMessageType.ERROR) {
                sentInvites.remove(inviteId)
                policy.revokePeer(conn.remotePeer.keyFingerprint)
                val err = runCatching { ackMsg.deserialize<P2PErrorPayload>() }.getOrNull()
                throw IllegalStateException(err?.message ?: "Target device rejected the invitation.")
            }
            return conn.remotePeer
        } finally {
            runCatching { conn.closeGracefully("ShareInvite done") }
        }
    }

    suspend fun acceptShareInvite(inviteId: String): ActivePeerSession {
        val invite = incomingInvites[inviteId]
            ?: throw IllegalArgumentException("Invitation expired or not found.")
        val candidates = mutableListOf<String>()
        mergeCandidateHosts(candidates, invite.hostIp, invite.candidateHosts)
        mergeCandidateHosts(candidates, invite.fromPeer.host, null)
        val session = connectToPeer(candidates, invite.hostPort, invite.sectionPageId)
        incomingInvites.remove(inviteId)
        onStateChanged?.invoke()
        return session
    }

    fun declineShareInvite(inviteId: String) {
        scope.launch { declineShareInviteAsync(inviteId) }
    }

    /**
     * Removes the incoming invitation locally and sends an explicit declined `ShareInviteAck`
     * back to the host (matching Windows `P2PCoordinator.DeclineShareInviteAsync`) so the host
     * immediately updates its UI status and revokes `ApprovedPeers`.
     */
    suspend fun declineShareInviteAsync(inviteId: String) {
        val invite = incomingInvites.remove(inviteId) ?: return
        onStateChanged?.invoke()

        val localId = getLocalIdentity() ?: return
        val seed = privateSeed ?: return
        val candidates = mutableListOf<String>()
        mergeCandidateHosts(candidates, invite.hostIp, invite.candidateHosts)
        mergeCandidateHosts(candidates, invite.fromPeer.host, null)
        if (candidates.isEmpty() || invite.hostPort <= 0) return

        runCatching {
            withTimeout(5_000L) {
                val conn = P2PPeerClient.connectToAnyHost(
                    candidateHosts = candidates,
                    port = invite.hostPort,
                    localIdentity = localId,
                    privateSeed = seed,
                    connectTimeoutMs = 4_000,
                    pingIntervalMs = heartbeatPingIntervalMs,
                    pongTimeoutMs = heartbeatPongTimeoutMs,
                    expectedPeerFingerprint = invite.fromPeer.keyFingerprint
                )
                markIntentionalDisconnect(conn.connectionId)
                conn.startReceiveLoop()
                try {
                    val declineMsg = P2PMessage.create(
                        P2PMessageType.SHARE_INVITE_ACK,
                        ShareInviteAckPayload(
                            inviteId = invite.inviteId,
                            received = true,
                            accepted = false,
                            status = "declined",
                            sectionPageId = invite.sectionPageId
                        )
                    )
                    runCatching {
                        conn.request(declineMsg, timeoutMs = 3_000L)
                    }
                } finally {
                    runCatching { conn.closeGracefully("Decline acked") }
                }
            }
        }
    }

    suspend fun resolvePendingRequest(
        requestId: String,
        grant: Boolean,
        accessLevel: ShareAccessLevel = ShareAccessLevel.READ_ONLY
    ) {
        val pending = pendingRequests.remove(requestId) ?: return
        if (!grant) {
            markIntentionalDisconnect(pending.connection.connectionId)
            pending.connection.send(
                P2PMessage.create(
                    P2PMessageType.ACCESS_DECISION,
                    AccessDecisionPayload(
                        pending.request.sectionPageId,
                        granted = false,
                        accessLevel = ShareAccessLevel.READ_ONLY.wireValue,
                        reason = "Declined by owner"
                    ),
                    pending.correlationId
                )
            )
            pending.connection.closeGracefully("Declined")
            onStateChanged?.invoke()
            return
        }
        sharedSections[pending.request.sectionPageId]?.approvePeer(
            pending.request.peer.keyFingerprint,
            accessLevel
        )
        admitIncomingPeer(pending.connection, pending.request.sectionPageId, accessLevel, pending.correlationId)
    }

    suspend fun updatePeerAccess(sessionId: String, newAccess: ShareAccessLevel) {
        val entry = sessions[sessionId] ?: return
        entry.accessLevel = newAccess
        sharedSections[entry.sectionPageId]?.approvePeer(
            entry.info.peer.keyFingerprint,
            newAccess
        )
        entry.connection.send(
            P2PMessage.create(
                P2PMessageType.ACCESS_DECISION,
                AccessDecisionPayload(entry.sectionPageId, granted = true, accessLevel = newAccess.wireValue)
            )
        )
        onStateChanged?.invoke()
    }

    suspend fun kickPeer(sessionId: String, reason: String = "Access revoked by owner") {
        val entry = sessions.remove(sessionId) ?: return
        markIntentionalDisconnect(entry.connection.connectionId)
        sharedSections[entry.sectionPageId]?.revokePeer(entry.info.peer.keyFingerprint)
        removePeerPresenceIfNoLiveSession(entry.info.peer.peerId, entry.sectionPageId)
        broadcastPeerLeftRelay(entry.info.peer, entry.sectionPageId, excludeConnectionId = sessionId)
        runCatching {
            entry.connection.send(P2PMessage.create(P2PMessageType.KICK_REVOKE, KickRevokePayload(reason)))
        }
        entry.connection.closeGracefully(reason)
        onStateChanged?.invoke()
    }

    suspend fun broadcastPresence(pageId: String, blockId: String?, caretOffset: Int = 0) {
        val localId = getLocalIdentity() ?: return
        if (pageId.isBlank()) return
        // Strictly scope presence broadcasts to pages belonging to a shared or remote section
        val targetSectionId = isSectionSharedOrRemote(pageId) ?: return
        lastLocalPresenceByPage[pageId] = blockId to caretOffset
        val state = PeerPresenceState(
            peerId = localId.peerId,
            displayName = localId.displayName,
            domainAccount = localId.domainAccount,
            pageId = pageId,
            blockId = blockId,
            caretOffset = caretOffset,
            accessLevel = ShareAccessLevel.EDIT.wireValue,
            baseColorHex = colorForPeer(localId.peerId),
            updatedAtUtc = Instant.now().toString(),
            deviceName = deviceName
        )
        val msg = P2PMessage.create(P2PMessageType.PRESENCE_UPDATE, PresenceUpdatePayload(state))
        for ((_, entry) in sessions) {
            if (entry.sectionPageId == targetSectionId && entry.connection.isOpen) {
                entry.enqueue(scope, msg).join()
            }
        }
    }

    private fun seedConnectedPeerPresence(peer: PeerIdentity, sectionPageId: String, access: ShareAccessLevel) {
        if (peer.peerId.isBlank() || sectionPageId.isBlank()) return
        val devName = resolveDeviceNameForPeer(peer)
        val nowIso = Instant.now().toString()
        val nowMs = System.currentTimeMillis()
        val key = peer.peerId to sectionPageId
        presenceByPeer.compute(key) { _, existing ->
            if (existing == null) {
                PeerPresenceState(
                    peerId = peer.peerId,
                    displayName = peer.displayName,
                    domainAccount = peer.domainAccount,
                    pageId = sectionPageId,
                    blockId = null,
                    caretOffset = 0,
                    accessLevel = access.wireValue,
                    baseColorHex = colorForPeer(peer.peerId),
                    updatedAtUtc = nowIso,
                    deviceName = devName
                )
            } else {
                existing.copy(
                    displayName = peer.displayName,
                    accessLevel = access.wireValue,
                    deviceName = existing.deviceName.ifBlank { devName },
                    updatedAtUtc = nowIso
                )
            }
        }
        presenceUpdatedAtMsByPeer[key] = nowMs
        onPresenceChanged?.invoke(getAllPresence())
    }

    private suspend fun presenceExpiryLoop() {
        try {
            while (currentCoroutineContext().isActive && !disposed.get()) {
                val pollMs = (presenceInactivityTimeoutMs / 4L).coerceIn(80L, 400L)
                delay(pollMs)
                val cutoff = System.currentTimeMillis() - 300_000L
                val expired = incomingInvites.entries.removeIf { it.value.receivedAtUtcMs < cutoff }
                var removedRequest = false
                for ((id, pending) in pendingRequests) {
                    if (pending.request.requestedAtUtcMs < cutoff && pendingRequests.remove(id, pending)) {
                        pending.connection.close()
                        removedRequest = true
                    }
                }
                if (expired || removedRequest) onStateChanged?.invoke()
                if (presenceByPeer.isEmpty()) continue

                val nowMs = System.currentTimeMillis()
                val timeoutMs = presenceInactivityTimeoutMs
                var changed = false

                for ((key, state) in presenceByPeer.entries.toList()) {
                    val updatedMs = presenceUpdatedAtMsByPeer[key]
                        ?: runCatching { Instant.parse(state.updatedAtUtc).toEpochMilli() }.getOrDefault(nowMs)
                    if (nowMs - updatedMs < timeoutMs) continue

                    val (peerId, sectionPageId) = key
                    // Only directly connected peers keep a persistent header avatar when idle;
                    // host-relayed 3rd-party guests expire after TTL so departed guests never leave ghost avatars.
                    val isDirectlyConnected = sessions.values.any {
                        it.connection.isOpen &&
                            it.sectionPageId == sectionPageId &&
                            it.info.peer.peerId == peerId
                    }
                    if (!isDirectlyConnected) {
                        if (presenceByPeer.remove(key) != null) {
                            presenceUpdatedAtMsByPeer.remove(key)
                            changed = true
                        }
                    } else if (!state.blockId.isNullOrBlank()) {
                        // Clear active block highlight/badge after 15s inactivity while keeping header avatar alive
                        presenceByPeer[key] = state.copy(
                            blockId = null,
                            caretOffset = 0,
                            updatedAtUtc = Instant.now().toString()
                        )
                        presenceUpdatedAtMsByPeer[key] = nowMs
                        changed = true
                    }
                }

                if (changed) {
                    onPresenceChanged?.invoke(getAllPresence())
                }
            }
        } catch (_: CancellationException) {
            // Normal shutdown
        }
    }

    fun isSectionSharedOrRemote(pageId: String): String? {
        if (sharedSections.containsKey(pageId)) return pageId
        for ((secId, tree) in remoteSections) {
            if (secId == pageId || tree.pages.any { it.pageId == pageId }) return secId
        }
        for ((_, entry) in sessions) {
            if (entry.sectionPageId == pageId && entry.connection.isOpen) return entry.sectionPageId
        }
        for ((secId, _) in sharedSections) {
            if (localSectionTreeProvider?.invoke(secId)?.any { it.pageId == pageId } == true) return secId
        }
        return null
    }

    fun getRemoteSectionForPage(pageId: String): SectionTreeSyncPayload? {
        for ((secId, tree) in remoteSections) {
            if (secId == pageId || tree.pages.any { it.pageId == pageId }) return tree
        }
        return null
    }

    fun syncTextDelta(sectionPageId: String, pageId: String, blockId: String, oldText: String, newText: String) {
        val profile = activeProfile ?: return
        if (!isAuthenticatedProfile || oldText == newText) return

        var prefix = 0
        val minLen = minOf(oldText.length, newText.length)
        while (prefix < minLen && oldText[prefix] == newText[prefix]) prefix++

        var oldEnd = oldText.length
        var newEnd = newText.length
        while (oldEnd > prefix && newEnd > prefix && oldText[oldEnd - 1] == newText[newEnd - 1]) {
            oldEnd--
            newEnd--
        }

        val delCount = oldEnd - prefix
        if (delCount > 0) {
            crdt.createTextDelete(
                sectionPageId, pageId, blockId, prefix, delCount,
                profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
            )
        }
        val insText = newText.substring(prefix, newEnd)
        if (insText.isNotEmpty()) {
            crdt.createTextInsert(
                sectionPageId, pageId, blockId, prefix, insText,
                profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
            )
        }
    }

    suspend fun requestSectionFork(sectionPageId: String, pageId: String, includeSubpages: Boolean): SectionForkResponsePayload? {
        val entry = sessions.values.firstOrNull { !it.info.isIncoming && it.sectionPageId == sectionPageId && it.connection.isOpen }
            ?: return null
        val resp = entry.connection.request(
            P2PMessage.create(P2PMessageType.SECTION_FORK_REQUEST, SectionForkRequestPayload(pageId, includeSubpages)),
            timeoutMs = 30_000L
        )
        return resp.deserialize<SectionForkResponsePayload>()
    }

    /**
     * Downloads a content-addressed SHA-256 asset (cover photo, icon, image block, file attachment) from any active
     * peer session on `sectionPageId` — works in BOTH directions (`Guest <- Host` AND `Host <- Guest`),
     * deduplicating concurrent requests and firing `onAssetDownloaded` once verified and stored locally.
     */
    suspend fun downloadAssetFromSection(
        sectionPageId: String,
        assetHash: String,
        onProgress: (AssetTransferProgress) -> Unit = {}
    ): Boolean {
        val cs = chunkSync ?: return false
        if (!P2PChunkSyncService.isValidSha256Hex(assetHash)) return false
        val normalizedHash = assetHash.lowercase()
        if (cs.verifyLocalAsset(normalizedHash)) return true

        val inflightKey = "$sectionPageId:$normalizedHash"
        val deferred = inFlightAssetDownloads.computeIfAbsent(inflightKey) {
            scope.async {
                downloadAssetCore(sectionPageId, normalizedHash, inflightKey, onProgress)
            }
        }
        return deferred.await()
    }

    internal fun triggerBackgroundAssetDownload(sectionPageId: String, assetHash: String) {
        if (sectionPageId.isBlank() || !P2PChunkSyncService.isValidSha256Hex(assetHash)) return
        scope.launch {
            runCatching { downloadAssetFromSection(sectionPageId, assetHash.lowercase()) }
        }
    }

    private suspend fun downloadAssetCore(
        sectionPageId: String,
        normalizedHash: String,
        inflightKey: String,
        onProgress: (AssetTransferProgress) -> Unit
    ): Boolean {
        try {
            val cs = chunkSync ?: return false
            val candidateSessions = sessions.values
                .filter { it.sectionPageId == sectionPageId && it.connection.isOpen }
                .sortedBy { if (it.info.isIncoming) 1 else 0 } // prefer host session first, then connected guests

            for (entry in candidateSessions) {
                try {
                    val meta = cs.syncAsset(
                        assetHash = normalizedHash,
                        requestManifest = { req ->
                            val resp = entry.connection.request(
                                P2PMessage.create(P2PMessageType.CHUNK_MANIFEST_REQUEST, req),
                                timeoutMs = 15_000L
                            )
                            resp.deserialize<ChunkManifestResponsePayload>()
                        },
                        requestChunk = { req ->
                            val resp = entry.connection.request(
                                P2PMessage.create(P2PMessageType.CHUNK_DATA_REQUEST, req),
                                timeoutMs = 15_000L
                            )
                            resp.deserialize<ChunkDataResponsePayload>()
                        },
                        onProgress = onProgress
                    )
                    if (meta != null) {
                        onAssetDownloaded?.invoke(sectionPageId, normalizedHash)
                        return true
                    }
                } catch (_: Exception) {
                    // Try next open peer session if this peer did not have the asset or dropped mid-transfer
                }
            }
            return false
        } finally {
            inFlightAssetDownloads.remove(inflightKey)
        }
    }

    fun disconnectFromSection(sectionPageId: String) {
        reconnectTargets.remove(sectionPageId)?.loopJob?.cancel()
        remoteSections.remove(sectionPageId)
        remoteSectionStatuses[sectionPageId] = RemoteSectionStatus.OFFLINE
        val disconnectedPeers = LinkedHashSet<String>()
        for ((sid, entry) in sessions.entries.toList()) {
            if (!entry.info.isIncoming && entry.sectionPageId == sectionPageId) {
                sessions.remove(sid)
                markIntentionalDisconnect(sid)
                disconnectedPeers.add(entry.info.peer.peerId)
                entry.connection.close()
            }
        }
        for (peerId in disconnectedPeers) {
            removePeerPresenceIfNoLiveSession(peerId, sectionPageId)
        }
        removeAllSectionPresenceIfNoLiveSession(sectionPageId)
        if (!sharedSections.containsKey(sectionPageId)) {
            crdt.forgetSection(sectionPageId)
        }
        onPresenceChanged?.invoke(getAllPresence())
        onSectionDisconnected?.invoke(sectionPageId)
        onStateChanged?.invoke()
    }

    private fun onIncomingClientConnected(conn: P2PConnection) {
        conn.onMessageReceived = { c, m -> onMessageReceived(c, m) }
        conn.onDisconnected = { c, r -> onConnectionDisconnected(c, r) }
    }

    private fun onMessageReceived(conn: P2PConnection, msg: P2PMessage) {
        // Handle KICK_REVOKE synchronously BEFORE P2PConnection's receive loop breaks into onConnectionDisconnected,
        // so kicked peers immediately purge remote pages and never spin up an auto-reconnect loop.
        if (msg.type == P2PMessageType.KICK_REVOKE) {
            handleKickRevoke(conn, msg)
            return
        }
        val queue = connectionQueues.computeIfAbsent(conn.connectionId) {
            Channel<P2PMessage>(Channel.UNLIMITED).also { ch ->
                scope.launch {
                    for (queued in ch) {
                        processMessage(conn, queued)
                    }
                }
            }
        }
        queue.trySend(msg)
    }

    private fun handleKickRevoke(conn: P2PConnection, msg: P2PMessage) {
        val kick = runCatching { msg.deserialize<KickRevokePayload>() }.getOrNull()
        val reason = kick?.reason ?: "Revoked"
        markIntentionalDisconnect(conn.connectionId)
        val kicked = sessions.remove(conn.connectionId)
        var kickedSection: String? = null
        if (kicked != null && !kicked.info.isIncoming) {
            kickedSection = kicked.sectionPageId
            reconnectTargets.remove(kickedSection)?.loopJob?.cancel()
            remoteSections.remove(kickedSection)
            remoteSectionStatuses[kickedSection] = RemoteSectionStatus.OFFLINE
            if (!sharedSections.containsKey(kickedSection)) {
                crdt.forgetSection(kickedSection)
            }
        }
        if (!kickedSection.isNullOrBlank()) {
            removePeerPresenceIfNoLiveSession(conn.remotePeer.peerId, kickedSection)
            removeAllSectionPresenceIfNoLiveSession(kickedSection)
            onSectionDisconnected?.invoke(kickedSection)
        } else if (kicked != null) {
            removePeerPresenceIfNoLiveSession(conn.remotePeer.peerId, kicked.sectionPageId)
        }
        onKickedFromHost?.invoke(conn.connectionId, reason)
        onStateChanged?.invoke()
    }

    private fun removePeerPresenceIfNoLiveSession(peerId: String, sectionPageId: String) {
        if (peerId.isBlank() || sectionPageId.isBlank()) return
        val stillConnected = sessions.values.any {
            it.info.peer.peerId == peerId &&
                it.sectionPageId == sectionPageId &&
                it.connection.isOpen
        }
        val key = peerId to sectionPageId
        if (!stillConnected && presenceByPeer.remove(key) != null) {
            presenceUpdatedAtMsByPeer.remove(key)
            onPresenceChanged?.invoke(getAllPresence())
        }
    }

    private fun removeAllSectionPresenceIfNoLiveSession(sectionPageId: String) {
        if (sectionPageId.isBlank()) return
        var removed = false
        for ((key, _) in presenceByPeer.entries.toList()) {
            if (key.second != sectionPageId) continue
            val stillConnected = sessions.values.any {
                it.sectionPageId == sectionPageId &&
                    it.connection.isOpen &&
                    (it.info.peer.peerId == key.first || !it.info.isIncoming)
            }
            if (!stillConnected && presenceByPeer.remove(key) != null) {
                presenceUpdatedAtMsByPeer.remove(key)
                removed = true
            }
        }
        if (removed) {
            onPresenceChanged?.invoke(getAllPresence())
        }
    }

    private fun broadcastPeerLeftRelay(departedPeer: PeerIdentity, sectionPageId: String, excludeConnectionId: String) {
        if (departedPeer.peerId.isBlank() || sectionPageId.isBlank()) return
        val hasOtherSession = sessions.values.any {
            it.connection.isOpen &&
                it.connection.connectionId != excludeConnectionId &&
                it.sectionPageId == sectionPageId &&
                it.info.peer.peerId == departedPeer.peerId
        }
        if (hasOtherSession) return

        val leaveState = PeerPresenceState(
            peerId = departedPeer.peerId,
            displayName = departedPeer.displayName,
            domainAccount = departedPeer.domainAccount,
            pageId = sectionPageId,
            blockId = null,
            caretOffset = -1,
            accessLevel = ShareAccessLevel.READ_ONLY.wireValue,
            baseColorHex = colorForPeer(departedPeer.peerId),
            updatedAtUtc = Instant.now().toString(),
            deviceName = resolveDeviceNameForPeer(departedPeer)
        )
        val msg = P2PMessage.create(P2PMessageType.PRESENCE_UPDATE, PresenceUpdatePayload(leaveState))
        scope.launch {
            for ((otherId, other) in sessions) {
                if (otherId != excludeConnectionId && other.sectionPageId == sectionPageId && other.connection.isOpen) {
                    runCatching { other.connection.send(msg) }
                }
            }
        }
    }

    /**
     * Synchronizes live page/section title edits into both the host's `SharePolicy.sectionTitle`
     * (and mDNS announcement) and the guest's `remoteSections` sidebar tree so titles never stay frozen.
     * Matches Windows `P2PCoordinator.UpdateSectionOrPageTitle`.
     */
    fun updateSectionOrPageTitle(pageId: String, newTitle: String?) {
        if (pageId.isBlank()) return
        val title = newTitle ?: ""
        var changed = false

        sharedSections[pageId]?.let { policy ->
            if (policy.sectionTitle != title) {
                sharedSections[pageId] = policy.copy(sectionTitle = title)
                changed = true
                discoveryRefreshCallback?.invoke()
            }
        }

        for ((secId, tree) in remoteSections.entries.toList()) {
            var treeChanged = false
            var updatedSectionTitle = tree.sectionTitle
            if (secId == pageId && tree.sectionTitle != title) {
                updatedSectionTitle = title
                treeChanged = true
            }
            var updatedPages: MutableList<RemotePageNode>? = null
            for (i in tree.pages.indices) {
                if (tree.pages[i].pageId == pageId && tree.pages[i].title != title) {
                    if (updatedPages == null) updatedPages = tree.pages.toMutableList()
                    updatedPages[i] = tree.pages[i].copy(title = title)
                    treeChanged = true
                }
            }
            if (treeChanged) {
                remoteSections[secId] = tree.copy(
                    sectionTitle = updatedSectionTitle,
                    pages = updatedPages ?: tree.pages
                )
                changed = true
            }
        }

        if (changed) {
            onStateChanged?.invoke()
        }
    }

    private suspend fun processMessage(conn: P2PConnection, msg: P2PMessage) {
        try {
            when (msg.type) {
                P2PMessageType.ACCESS_REQUEST -> {
                    val req = msg.deserialize<AccessRequestPayload>()
                    handleAccessRequest(conn, req, msg.correlationId)
                }
                P2PMessageType.ACCESS_DECISION -> {
                    val dec = msg.deserialize<AccessDecisionPayload>()
                    sessions[conn.connectionId]?.let { entry ->
                        if (entry.info.isIncoming || entry.sectionPageId != dec.sectionPageId || !dec.granted) return
                        entry.accessLevel = ShareAccessLevel.fromWire(dec.accessLevel)
                        remoteSections[dec.sectionPageId]?.let { cur ->
                            remoteSections[dec.sectionPageId] = cur.copy(accessLevel = dec.accessLevel)
                        }
                        onStateChanged?.invoke()
                    }
                }
                P2PMessageType.CRDT_OPERATIONS -> {
                    pendingOutgoingSessions[conn.connectionId]?.await()
                    val session = sessions[conn.connectionId] ?: return
                    if (session.info.isIncoming && session.accessLevel == ShareAccessLevel.READ_ONLY) {
                        conn.send(
                            P2PMessage.create(
                                P2PMessageType.ERROR,
                                P2PErrorPayload("READ_ONLY", "Read-only peers cannot mutate shared sections.")
                            )
                        )
                        return
                    }
                    val payload = msg.deserialize<CrdtOperationsPayload>()
                    // Enforce section-scope isolation and JSON validation on incoming ops
                    val scopedOps = filterAndValidateIncomingOps(session, payload.operations)
                    if (scopedOps.isEmpty()) return
                    applyIncomingCrdtBatch(scopedOps)
                    if (session.info.isIncoming) {
                        val scopedMsg = P2PMessage.create(
                            P2PMessageType.CRDT_OPERATIONS,
                            CrdtOperationsPayload(session.sectionPageId, scopedOps)
                        )
                        for ((otherId, other) in sessions) {
                            if (otherId != conn.connectionId && other.sectionPageId == session.sectionPageId && other.connection.isOpen) {
                                other.enqueue(scope, scopedMsg)
                            }
                        }
                    }
                }
                P2PMessageType.CRDT_SNAPSHOT_REQUEST -> {
                    val session = sessions[conn.connectionId] ?: return
                    // Strictly bind snapshot reads to the authenticated session's sectionPageId
                    val targetSec = session.sectionPageId
                    runCatching { sectionSeedProvider?.invoke(targetSec) }
                    val ops = crdt.allOperations().filter { it.sectionPageId == targetSec }
                    val hashes = collectReferencedAssetHashes(ops, targetSec)
                    conn.send(
                        P2PMessage.create(
                            P2PMessageType.CRDT_SNAPSHOT_RESPONSE,
                            CrdtSnapshotResponsePayload(targetSec, ops, hashes),
                            msg.correlationId
                        )
                    )
                }
                P2PMessageType.CRDT_SNAPSHOT_RESPONSE -> {
                    pendingOutgoingSessions[conn.connectionId]?.await()
                    val session = sessions[conn.connectionId] ?: return
                    val snap = msg.deserialize<CrdtSnapshotResponsePayload>()
                    if (session.info.isIncoming || snap.sectionPageId != session.sectionPageId) return
                    val scopedOps = filterAndValidateIncomingOps(session, snap.operations)
                    applyIncomingCrdtBatch(scopedOps)
                    for (hash in snap.referencedAssetHashes) {
                        triggerBackgroundAssetDownload(session.sectionPageId, hash)
                    }
                }
                P2PMessageType.PRESENCE_UPDATE -> {
                    pendingOutgoingSessions[conn.connectionId]?.await()
                    val session = sessions[conn.connectionId] ?: return
                    val p = msg.deserialize<PresenceUpdatePayload>()
                    val nowIso = Instant.now().toString()
                    val nowMs = System.currentTimeMillis()
                    val verified: PeerPresenceState

                    if (session.info.isIncoming) {
                        if (p.state.pageId.isNotBlank() && p.state.pageId !in getAllowedHostPages(session.sectionPageId)) return
                        // Host receiving directly from a guest: enforce authenticated guest identity and access level
                        cacheDeviceName(conn.remotePeer.keyFingerprint, p.state.deviceName)
                        val devName = p.state.deviceName.takeIf { it.isNotBlank() }
                            ?: resolveDeviceNameForPeer(conn.remotePeer)
                        verified = p.state.copy(
                            peerId = conn.remotePeer.peerId,
                            displayName = conn.remotePeer.displayName,
                            domainAccount = conn.remotePeer.domainAccount,
                            accessLevel = session.accessLevel.wireValue,
                            baseColorHex = colorForPeer(conn.remotePeer.peerId),
                            updatedAtUtc = nowIso,
                            deviceName = devName
                        )
                        val key = conn.remotePeer.peerId to session.sectionPageId
                        presenceByPeer[key] = verified
                        presenceUpdatedAtMsByPeer[key] = nowMs
                    } else {
                        // Guest receiving from host: may be host's own presence OR host-relayed presence of another guest
                        val localId = getLocalIdentity()
                        if (localId != null && p.state.peerId == localId.peerId) return

                        val isFromHostItself = p.state.peerId == conn.remotePeer.peerId
                        if (isFromHostItself) {
                            cacheDeviceName(conn.remotePeer.keyFingerprint, p.state.deviceName)
                            val devName = p.state.deviceName.takeIf { it.isNotBlank() }
                                ?: resolveDeviceNameForPeer(conn.remotePeer)
                            verified = p.state.copy(
                                peerId = conn.remotePeer.peerId,
                                displayName = conn.remotePeer.displayName,
                                domainAccount = conn.remotePeer.domainAccount,
                                accessLevel = ShareAccessLevel.EDIT.wireValue,
                                baseColorHex = colorForPeer(conn.remotePeer.peerId),
                                updatedAtUtc = nowIso,
                                deviceName = devName
                            )
                        } else {
                            if (p.state.peerId.isBlank()) return
                            // Explicit peer-left relay signal (caretOffset < 0): immediately drop departed guest's avatar
                            if (p.state.caretOffset < 0) {
                                val key = p.state.peerId to session.sectionPageId
                                if (presenceByPeer.remove(key) != null) {
                                    presenceUpdatedAtMsByPeer.remove(key)
                                    onPresenceChanged?.invoke(getAllPresence())
                                }
                                return
                            }
                            verified = p.state.copy(
                                baseColorHex = colorForPeer(p.state.peerId),
                                updatedAtUtc = nowIso
                            )
                        }
                        val key = verified.peerId to session.sectionPageId
                        presenceByPeer[key] = verified
                        presenceUpdatedAtMsByPeer[key] = nowMs
                    }

                    onPresenceChanged?.invoke(getAllPresence())

                    // Relay presence to other guests on the same section when acting as host
                    if (session.info.isIncoming) {
                        val relayMsg = P2PMessage.create(P2PMessageType.PRESENCE_UPDATE, PresenceUpdatePayload(verified))
                        for ((otherId, other) in sessions) {
                            if (otherId != conn.connectionId && other.sectionPageId == session.sectionPageId && other.connection.isOpen) {
                                other.enqueue(scope, relayMsg)
                            }
                        }
                    }
                }
                P2PMessageType.SECTION_TREE_SYNC -> {
                    pendingOutgoingSessions[conn.connectionId]?.await()
                    val session = sessions[conn.connectionId] ?: return
                    val payload = msg.deserialize<SectionTreeSyncPayload>()
                    if (session.info.isIncoming || payload.sectionPageId != session.sectionPageId) return
                    val tree = payload.copy(accessLevel = session.accessLevel.wireValue)
                    cacheDeviceName(conn.remotePeer.keyFingerprint, tree.hostMachineName)
                    remoteSections[tree.sectionPageId] = tree
                    remoteSectionStatuses[tree.sectionPageId] = RemoteSectionStatus.ONLINE
                    seedConnectedPeerPresence(conn.remotePeer, tree.sectionPageId, ShareAccessLevel.EDIT)
                    onSectionTreeReceived?.invoke(tree)
                    onStateChanged?.invoke()
                }
                P2PMessageType.SECTION_FORK_REQUEST -> {
                    val provider = localSectionForkProvider ?: return
                    val session = sessions[conn.connectionId] ?: return
                    val req = msg.deserialize<SectionForkRequestPayload>()
                    val allowedIds = localSectionTreeProvider?.invoke(session.sectionPageId)?.map { it.pageId }?.toSet()
                        ?: setOf(session.sectionPageId)
                    val resp = if (allowedIds.contains(req.pageId)) {
                        val policyIncludeSub = sharedSections[session.sectionPageId]?.includeSubpages ?: true
                        provider(req.pageId, req.includeSubpages && policyIncludeSub)
                    } else {
                        SectionForkResponsePayload(req.pageId, found = false, error = "Access denied: page outside shared section")
                    }
                    conn.send(P2PMessage.create(P2PMessageType.SECTION_FORK_RESPONSE, resp, msg.correlationId))
                }
                P2PMessageType.CHUNK_MANIFEST_REQUEST -> {
                    val session = sessions[conn.connectionId] ?: return
                    val cs = chunkSync ?: return
                    val req = msg.deserialize<ChunkManifestRequestPayload>()
                    val resp = if (isAssetAuthorizedForSession(session.sectionPageId, req.assetHash)) {
                        cs.handleManifestRequest(req)
                    } else {
                        P2PLog.w("Denied unauthorized chunk manifest request hash=${req.assetHash.take(12)} for section=${session.sectionPageId}")
                        ChunkManifestResponsePayload(req.assetHash, found = false)
                    }
                    conn.send(P2PMessage.create(P2PMessageType.CHUNK_MANIFEST_RESPONSE, resp, msg.correlationId))
                }
                P2PMessageType.CHUNK_DATA_REQUEST -> {
                    val session = sessions[conn.connectionId] ?: return
                    val cs = chunkSync ?: return
                    val req = msg.deserialize<ChunkDataRequestPayload>()
                    val resp = if (isAssetAuthorizedForSession(session.sectionPageId, req.assetHash)) {
                        cs.handleChunkDataRequest(req)
                    } else {
                        P2PLog.w("Denied unauthorized chunk data request hash=${req.assetHash.take(12)} idx=${req.chunkIndex} for section=${session.sectionPageId}")
                        ChunkDataResponsePayload(req.assetHash, req.chunkIndex, found = false)
                    }
                    conn.send(P2PMessage.create(P2PMessageType.CHUNK_DATA_RESPONSE, resp, msg.correlationId))
                }
                P2PMessageType.KICK_REVOKE -> {
                    handleKickRevoke(conn, msg)
                }
                P2PMessageType.SHARE_INVITE -> {
                    val payload = msg.deserialize<ShareInvitePayload>()
                    val localId = getLocalIdentity()
                    if (localId != null &&
                        conn.remotePeer.keyFingerprint.take(16).equals(localId.keyFingerprint.take(16), ignoreCase = true)
                    ) {
                        conn.send(
                            P2PMessage.create(
                                P2PMessageType.ERROR,
                                P2PErrorPayload("SELF_INVITE", "Self-invitation is not allowed."),
                                msg.correlationId
                            )
                        )
                        return
                    }
                    val remoteHost = conn.remotePeer.host
                    val effectiveHostIp = if (
                        remoteHost.isNotBlank() &&
                        remoteHost != "0.0.0.0" &&
                        (payload.hostIp.isBlank() ||
                            payload.hostIp == "0.0.0.0" ||
                            (payload.hostIp == "127.0.0.1" && remoteHost != "127.0.0.1"))
                    ) {
                        remoteHost
                    } else {
                        payload.hostIp.ifBlank { remoteHost }
                    }
                    cacheDeviceName(conn.remotePeer.keyFingerprint, payload.hostDeviceName)
                    val inviteCandidates = P2PNetworkInterfaceHelper.orderCandidateHostsForLan(
                        listOf(effectiveHostIp, remoteHost, payload.hostIp) + payload.candidateHosts.orEmpty()
                    )
                    val bestInviteIp = inviteCandidates.firstOrNull() ?: effectiveHostIp
                    val invite = IncomingShareInvite(
                        inviteId = payload.inviteId,
                        fromPeer = conn.remotePeer,
                        sectionPageId = payload.sectionPageId,
                        sectionTitle = payload.sectionTitle,
                        hostIp = bestInviteIp,
                        hostPort = payload.hostPort,
                        hostDeviceName = payload.hostDeviceName,
                        accessLevel = ShareAccessLevel.fromWire(payload.accessLevel),
                        candidateHosts = inviteCandidates
                    )
                    if (incomingInvites.size >= 64 && !incomingInvites.containsKey(invite.inviteId)) {
                        conn.close()
                        return
                    }
                    incomingInvites[invite.inviteId] = invite
                    conn.send(
                        P2PMessage.create(
                            P2PMessageType.SHARE_INVITE_ACK,
                            ShareInviteAckPayload(payload.inviteId, received = true),
                            msg.correlationId
                        )
                    )
                    onShareInviteReceived?.invoke(invite)
                    onStateChanged?.invoke()
                }
                P2PMessageType.SHARE_INVITE_ACK -> {
                    val ack = msg.deserialize<ShareInviteAckPayload>()
                    val isDeclined = ack.accepted == false ||
                        ack.status.equals("declined", ignoreCase = true)
                    if (!isDeclined) return

                    val peerFp = conn.remotePeer.keyFingerprint
                    var resolvedSectionId = ack.sectionPageId?.takeIf { it.isNotBlank() }
                    val sent = sentInvites.remove(ack.inviteId)
                    if (sent != null) {
                        if (!sent.second.take(16).equals(peerFp.take(16), ignoreCase = true)) {
                            return
                        }
                        if (resolvedSectionId.isNullOrBlank()) {
                            resolvedSectionId = sent.first
                        }
                    }

                    if (!resolvedSectionId.isNullOrBlank()) {
                        sharedSections[resolvedSectionId]?.revokePeer(peerFp)
                    } else if (peerFp.isNotBlank()) {
                        for (pol in sharedSections.values) {
                            pol.revokePeer(peerFp)
                        }
                    }

                    if (!msg.correlationId.isNullOrEmpty()) {
                        conn.send(
                            P2PMessage.create(
                                P2PMessageType.SHARE_INVITE_ACK,
                                ShareInviteAckPayload(ack.inviteId, received = true),
                                msg.correlationId
                            )
                        )
                    }

                    onShareInviteDeclined?.invoke(
                        ShareInviteDeclinedEvent(ack.inviteId, resolvedSectionId.orEmpty(), conn.remotePeer)
                    )
                    onStateChanged?.invoke()
                }
                P2PMessageType.ERROR -> {
                    val err = msg.deserialize<P2PErrorPayload>()
                    onProtocolError?.invoke(err.code, err.message)
                }
            }
        } catch (_: Exception) {
            // Keep receive loop resilient
        }
    }

    private fun getAllowedHostPages(sectionPageId: String): MutableSet<String> {
        val includeSub = sharedSections[sectionPageId]?.includeSubpages ?: true
        val allowed = hashSetOf(sectionPageId)
        if (includeSub) {
            localSectionTreeProvider?.let { provider ->
                runCatching { provider(sectionPageId).forEach { allowed.add(it.pageId) } }
            }
        }
        return allowed
    }

    private fun isAssetAuthorizedForSession(sectionPageId: String, assetHash: String): Boolean {
        if (!P2PChunkSyncService.isValidSha256Hex(assetHash)) return false
        val normalized = assetHash.lowercase()
        val now = System.currentTimeMillis()
        val cached = authorizedAssetCache[sectionPageId]
        if (cached != null && now - cached.second <= 5_000L && cached.first.contains(normalized)) {
            return true
        }
        val refreshed = HashSet<String>()
        localSectionAssetHashesProvider?.let { provider ->
            runCatching { refreshed.addAll(provider(sectionPageId).map { it.lowercase() }) }
        } ?: localSectionForkProvider?.let { forkProvider ->
            runCatching {
                val includeSub = sharedSections[sectionPageId]?.includeSubpages ?: true
                val fork = forkProvider(sectionPageId, includeSub)
                if (fork.found) {
                    fork.assetHashes.forEach { refreshed.add(it.lowercase()) }
                }
            }
        }
        val ops = crdt.allOperations().filter { it.sectionPageId == sectionPageId }
        refreshed.addAll(collectReferencedAssetHashes(ops, sectionPageId))
        authorizedAssetCache[sectionPageId] = refreshed to now
        return refreshed.contains(normalized)
    }

    private fun filterAndValidateIncomingOps(
        session: ActiveSessionEntry,
        incoming: List<CrdtOperation>
    ): List<CrdtOperation> {
        val result = ArrayList<CrdtOperation>(incoming.size)
        val sectionId = session.sectionPageId
        val isIncoming = session.info.isIncoming
        val includeSub = !isIncoming || (sharedSections[sectionId]?.includeSubpages ?: true)
        val allowedPages = if (isIncoming) getAllowedHostPages(sectionId) else null
        val peer = session.connection.remotePeer

        for (raw in incoming) {
            if (raw.sectionPageId != sectionId) continue
            if (raw.kind == CrdtOpKind.BLOCK_INSERT && !raw.propsJson.isNullOrBlank() &&
                !CrdtWorkspaceBridge.isValidPropsJson(raw.propsJson)
            ) {
                P2PLog.w("Rejected incoming CRDT BlockInsert with malformed PropsJson for block=${raw.blockId} from=${peer.displayName}")
                continue
            }
            if (raw.kind == CrdtOpKind.DATABASE_PROPERTY_UPSERT && !raw.propertyConfigJson.isNullOrBlank() &&
                !CrdtWorkspaceBridge.isValidPropsJson(raw.propertyConfigJson)
            ) {
                P2PLog.w("Rejected incoming CRDT DatabasePropertyUpsert with malformed configJson for prop=${raw.propertyId} from=${peer.displayName}")
                continue
            }
            if (isIncoming) {
                if (!includeSub) {
                    if (raw.pageId != sectionId) continue
                    if ((raw.kind == CrdtOpKind.BLOCK_INSERT || raw.kind == CrdtOpKind.BLOCK_TYPE_CHANGE) &&
                        (raw.blockType == "page" || raw.blockType == "database")
                    ) {
                        continue
                    }
                } else if (allowedPages != null) {
                    if (raw.kind == CrdtOpKind.BLOCK_INSERT &&
                        (raw.blockType == "page" || raw.blockType == "database") &&
                        allowedPages.contains(raw.pageId) &&
                        (raw.parentId == null || allowedPages.contains(raw.parentId))
                    ) {
                        allowedPages.add(raw.blockId)
                    }
                    if (!allowedPages.contains(raw.pageId)) continue
                }
                // Enforce authenticated remote peer identity on guest operations (prevents author spoofing)
                result.add(
                    raw.copy(
                        authorId = peer.peerId,
                        authorName = peer.displayName,
                        authorDomainAccount = peer.domainAccount,
                        authorPublicKey = peer.publicKeyBase64
                    )
                )
            } else {
                result.add(raw)
            }
        }
        return result
    }

    private fun applyIncomingCrdtBatch(operations: List<CrdtOperation>) {
        if (operations.isEmpty()) return
        val appliedBatch = mutableListOf<CrdtOperation>()
        for (op in operations) {
            if (crdt.applyOperation(op, isRemote = true)) {
                appliedBatch.add(op)
                onRemoteOperationApplied?.invoke(op)
            }
        }
        if (appliedBatch.isNotEmpty()) {
            onRemoteOperationsBatchApplied?.invoke(appliedBatch)
        }
    }

    private fun collectReferencedAssetHashes(ops: List<CrdtOperation>, sectionPageId: String): List<String> {
        val hashes = LinkedHashSet<String>()
        fun scan(s: String?) {
            if (s.isNullOrEmpty()) return
            assetPrefixRegex.findAll(s).forEach { hashes.add(it.groupValues[1].lowercase()) }
            assetHashPropRegex.findAll(s).forEach { hashes.add(it.groupValues[1].lowercase()) }
        }
        for (op in ops) {
            scan(op.metaValue)
            scan(op.propsJson)
        }
        localSectionTreeProvider?.let { provider ->
            runCatching {
                provider(sectionPageId).forEach { n ->
                    scan(n.cover)
                    scan(n.icon)
                }
            }
        }
        return hashes.toList()
    }

    private suspend fun handleAccessRequest(conn: P2PConnection, req: AccessRequestPayload, correlationId: String?) {
        val resolvedSectionId = if (req.sectionPageId.isBlank()) {
            lastSharedSectionId?.takeIf { sharedSections.containsKey(it) }
                ?: sharedSections.keys.firstOrNull().orEmpty()
        } else {
            req.sectionPageId
        }
        val policy = if (resolvedSectionId.isNotBlank()) sharedSections[resolvedSectionId] else null
        if (policy == null) {
            conn.send(
                P2PMessage.create(
                    P2PMessageType.ACCESS_DECISION,
                    AccessDecisionPayload(resolvedSectionId, false, ShareAccessLevel.READ_ONLY.wireValue, "Section is not shared"),
                    correlationId
                )
            )
            return
        }

        val explicitAccess = policy.findApprovedAccess(conn.remotePeer.keyFingerprint)
        if (explicitAccess != null) {
            admitIncomingPeer(conn, resolvedSectionId, explicitAccess, correlationId)
            return
        }

        if (policy.admissionMode == ShareAdmissionMode.AD_DOMAIN_OR_GROUP.wireValue && matchesAdPolicy(conn.remotePeer, policy)) {
            admitIncomingPeer(conn, resolvedSectionId, ShareAccessLevel.fromWire(policy.defaultAccess), correlationId)
            return
        }

        val pending = PendingAccessRequest(
            requestId = UUID.randomUUID().toString().replace("-", ""),
            peer = conn.remotePeer,
            sectionPageId = resolvedSectionId,
            sectionTitle = policy.sectionTitle
        )
        if (pendingRequests.size >= 64) {
            conn.close()
            return
        }
        pendingRequests[pending.requestId] = PendingRequestEntry(pending, conn, correlationId ?: "")
        onAccessRequested?.invoke(pending)
        onStateChanged?.invoke()
    }

    private fun matchesAdPolicy(peer: PeerIdentity, policy: SharePolicy): Boolean {
        val acct = peer.domainAccount?.takeIf { it.isNotBlank() } ?: return false
        val allowedDomain = policy.allowedDomain?.trim()
        if (!allowedDomain.isNullOrEmpty()) {
            val slash = acct.indexOf('\\')
            val peerDomain = if (slash > 0) acct.substring(0, slash) else ""
            if (!peerDomain.equals(allowedDomain, ignoreCase = true)) return false
        }
        val allowedGroup = policy.allowedGroup?.trim()
        if (!allowedGroup.isNullOrEmpty()) {
            if (peer.groups.none { it.equals(allowedGroup, ignoreCase = true) }) return false
        }
        return !allowedDomain.isNullOrEmpty() || !allowedGroup.isNullOrEmpty()
    }

    private suspend fun admitIncomingPeer(
        conn: P2PConnection,
        sectionPageId: String,
        access: ShareAccessLevel,
        correlationId: String?
    ) {
        // Drop any stale previous incoming session from the same peer on the same section (e.g. PC/phone reconnecting after VPN toggle)
        for ((oldSid, oldEntry) in sessions.entries.toList()) {
            if (oldEntry.info.isIncoming &&
                oldEntry.sectionPageId == sectionPageId &&
                oldEntry.info.peer.keyFingerprint.take(16).equals(conn.remotePeer.keyFingerprint.take(16), ignoreCase = true) &&
                oldSid != conn.connectionId
            ) {
                sessions.remove(oldSid)
                markIntentionalDisconnect(oldSid)
                scope.launch { runCatching { oldEntry.connection.close() } }
            }
        }

        runCatching { sectionSeedProvider?.invoke(sectionPageId) }

        val session = ActivePeerSession(
            sessionId = conn.connectionId,
            peer = conn.remotePeer,
            sectionPageId = sectionPageId,
            accessLevel = access,
            isIncoming = true
        )
        sessions[conn.connectionId] = ActiveSessionEntry(session, conn, access, sectionPageId)

        conn.send(
            P2PMessage.create(
                P2PMessageType.ACCESS_DECISION,
                AccessDecisionPayload(sectionPageId, granted = true, accessLevel = access.wireValue),
                correlationId
            )
        )

        val policy = sharedSections[sectionPageId]
        val treeProvider = localSectionTreeProvider
        val profile = activeProfile
        if (treeProvider != null && policy != null && profile != null) {
            val nodes = treeProvider(sectionPageId)
            conn.send(
                P2PMessage.create(
                    P2PMessageType.SECTION_TREE_SYNC,
                    SectionTreeSyncPayload(
                        sectionPageId = sectionPageId,
                        sectionTitle = policy.sectionTitle,
                        hostPeerId = profile.id,
                        hostDisplayName = profile.displayName,
                        hostMachineName = deviceName,
                        accessLevel = access.wireValue,
                        pages = nodes
                    )
                )
            )
        }

        val ops = crdt.allOperations().filter { it.sectionPageId == sectionPageId }
        if (ops.isNotEmpty()) {
            conn.send(
                P2PMessage.create(
                    P2PMessageType.CRDT_OPERATIONS,
                    CrdtOperationsPayload(sectionPageId, ops)
                )
            )
        }

        seedConnectedPeerPresence(conn.remotePeer, sectionPageId, access)
        onStateChanged?.invoke()
    }

    private fun onLocalCrdtGenerated(ops: List<CrdtOperation>) {
        if (ops.isEmpty() || sessions.isEmpty()) return
        val sectionId = ops.first().sectionPageId
        val msg = P2PMessage.create(P2PMessageType.CRDT_OPERATIONS, CrdtOperationsPayload(sectionId, ops))
        for ((_, entry) in sessions) {
            if (entry.sectionPageId == sectionId && entry.connection.isOpen) {
                entry.enqueue(scope, msg)
            }
        }
    }

    private fun markIntentionalDisconnect(connectionId: String) {
        intentionalDisconnectConnectionIds.add(connectionId)
    }

    private fun consumeIntentionalDisconnect(connectionId: String): Boolean =
        intentionalDisconnectConnectionIds.remove(connectionId)

    private fun onConnectionDisconnected(conn: P2PConnection, reason: String?) {
        val wasIntentional = consumeIntentionalDisconnect(conn.connectionId)
        connectionQueues.remove(conn.connectionId)?.close()
        val removed = sessions.remove(conn.connectionId)
        // Prune any pending access requests attached to the disconnected socket
        for ((reqId, pending) in pendingRequests.entries.toList()) {
            if (pending.connection.connectionId == conn.connectionId) {
                pendingRequests.remove(reqId)
            }
        }
        // Only remove live presence for the disconnected session's (peerId, sectionPageId) pair
        if (removed != null) {
            removePeerPresenceIfNoLiveSession(conn.remotePeer.peerId, removed.sectionPageId)
            if (removed.info.isIncoming) {
                broadcastPeerLeftRelay(conn.remotePeer, removed.sectionPageId, excludeConnectionId = conn.connectionId)
            } else {
                removeAllSectionPresenceIfNoLiveSession(removed.sectionPageId)
            }
        }

        scope.launch { runCatching { conn.close() } }

        if (!wasIntentional &&
            !disposed.get() &&
            removed != null &&
            !removed.info.isIncoming &&
            remoteSections.containsKey(removed.sectionPageId)
        ) {
            val target = reconnectTargets[removed.sectionPageId]
            if (target != null) {
                startReconnectLoop(target, immediateFirstAttempt = false)
            } else {
                remoteSectionStatuses[removed.sectionPageId] = RemoteSectionStatus.OFFLINE
            }
        }
        onStateChanged?.invoke()
    }

    private fun startReconnectLoop(target: ReconnectTarget, immediateFirstAttempt: Boolean) {
        target.loopJob?.cancel()
        target.exhaustedToOffline = false
        remoteSectionStatuses[target.sectionPageId] = RemoteSectionStatus.RECONNECTING
        onStateChanged?.invoke()

        target.loopJob = scope.launch {
            runReconnectLoop(target, immediateFirstAttempt)
        }
    }

    private suspend fun runReconnectLoop(target: ReconnectTarget, immediateFirstAttempt: Boolean) {
        try {
            discoveryRefreshCallback?.invoke()

            val delays = reconnectBackoffDelaysMs.ifEmpty { listOf(2_000L, 4_000L, 8_000L) }

            if (immediateFirstAttempt) {
                if (tryReconnectOnce(target)) return
            }

            for (delayMs in delays) {
                if (!currentCoroutineContext().isActive || !remoteSections.containsKey(target.sectionPageId)) {
                    return
                }
                remoteSectionStatuses[target.sectionPageId] = RemoteSectionStatus.RECONNECTING
                onStateChanged?.invoke()

                // Wait for backoff delay OR immediate wakeup when mDNS sees the same Ed25519 fingerprint
                withTimeoutOrNull(delayMs) {
                    target.waitForWake()
                }
                if (!currentCoroutineContext().isActive || !remoteSections.containsKey(target.sectionPageId)) {
                    return
                }
                if (tryReconnectOnce(target)) return
            }

            // Exponential backoff exhausted -> mark OFFLINE (a future mDNS announce for the same fingerprint will revive it)
            if (currentCoroutineContext().isActive && remoteSections.containsKey(target.sectionPageId)) {
                target.exhaustedToOffline = true
                remoteSectionStatuses[target.sectionPageId] = RemoteSectionStatus.OFFLINE
                onStateChanged?.invoke()
            }
        } catch (_: CancellationException) {
            // Cancelled due to manual disconnect, kick, or coordinator shutdown
        } catch (_: Exception) {
            if (remoteSections.containsKey(target.sectionPageId)) {
                target.exhaustedToOffline = true
                remoteSectionStatuses[target.sectionPageId] = RemoteSectionStatus.OFFLINE
                onStateChanged?.invoke()
            }
        }
    }

    private suspend fun tryReconnectOnce(target: ReconnectTarget): Boolean {
        if (!currentCoroutineContext().isActive || !remoteSections.containsKey(target.sectionPageId)) {
            return false
        }
        val candidates = mutableListOf<String>()
        synchronized(target.candidateHosts) {
            mergeCandidateHosts(candidates, target.hostIp, target.candidateHosts)
        }
        if (candidates.isEmpty()) return false
        return try {
            connectToPeerCore(candidates, target.hostPort, target.sectionPageId, isReconnect = true)
            true
        } catch (_: P2PAccessDeniedException) {
            // Host explicitly unshared the section or revoked our fingerprint -> stop reconnecting and mark OFFLINE
            target.exhaustedToOffline = true
            remoteSectionStatuses[target.sectionPageId] = RemoteSectionStatus.OFFLINE
            onStateChanged?.invoke()
            target.loopJob?.cancel()
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun mergeCandidateHosts(dest: MutableList<String>, primary: String?, extra: List<String>?) {
        fun add(ip: String?) {
            val trimmed = ip?.trim().orEmpty()
            if (trimmed.isEmpty() || trimmed == "0.0.0.0") return
            if (dest.none { it.equals(trimmed, ignoreCase = true) }) {
                dest.add(trimmed)
            }
        }
        add(primary)
        extra?.forEach { add(it) }
    }

    override fun close() {
        if (!disposed.compareAndSet(false, true)) return
        crdt.onLocalOperationsGenerated = null
        presenceSweepJob.cancel()
        stopHost()
        scope.cancel()
    }
}
