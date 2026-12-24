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
            "#2563EB", "#059669", "#D97706", "#DC2626",
            "#7C3AED", "#0891B2", "#DB2777", "#4F46E5"
        )
        private val assetPrefixRegex = Regex("""asset:([0-9a-fA-F]{64})""")
        private val assetHashPropRegex = Regex(""""hash"\s*:\s*"([0-9a-fA-F]{64})"""")

        fun colorForPeer(peerId: String): String =
            presencePalette[abs(peerId.hashCode()) % presencePalette.size]
    }

    private data class ActiveSessionEntry(
        val info: ActivePeerSession,
        val connection: P2PConnection,
        @Volatile var accessLevel: ShareAccessLevel,
        @Volatile var sectionPageId: String
    )

    private data class PendingRequestEntry(
        val request: PendingAccessRequest,
        val connection: P2PConnection,
        val correlationId: String
    )

    private class ReconnectTarget(
        val sectionPageId: String,
        @Volatile var hostKeyFingerprint: String,
        @Volatile var hostIp: String,
        @Volatile var hostPort: Int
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
    private val presenceByPeer = ConcurrentHashMap<String, PeerPresenceState>()
    private val presenceUpdatedAtMsByPeer = ConcurrentHashMap<String, Long>()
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
    @Volatile var discoveryRefreshCallback: (() -> Unit)? = null

    val isRunning: Boolean get() = host != null
    val boundPort: Int get() = host?.boundPort ?: 0
    val isAuthenticatedProfile: Boolean
        get() = activeProfile != null && !activeProfile!!.publicKeyBase64.isBlank() && privateSeed != null

    @Volatile var onStateChanged: (() -> Unit)? = null
    @Volatile var onAccessRequested: ((PendingAccessRequest) -> Unit)? = null
    @Volatile var onShareInviteReceived: ((IncomingShareInvite) -> Unit)? = null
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
        pendingRequests.clear()
        incomingInvites.clear()
        presenceByPeer.clear()
        presenceUpdatedAtMsByPeer.clear()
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
        connectToPeerCore(hostAddr, port, sectionPageId, isReconnect = false)

    private suspend fun connectToPeerCore(
        hostAddr: String,
        port: Int,
        sectionPageId: String,
        isReconnect: Boolean
    ): ActivePeerSession {
        val localId = getLocalIdentity()
            ?: throw IllegalStateException("Anonymous P2P is prohibited. Sign in first.")
        val seed = privateSeed
            ?: throw IllegalStateException("Ed25519 private seed missing.")

        val conn = P2PPeerClient.connect(
            host = hostAddr,
            port = port,
            localIdentity = localId,
            privateSeed = seed,
            connectTimeoutMs = connectTimeoutMs,
            pingIntervalMs = heartbeatPingIntervalMs,
            pongTimeoutMs = heartbeatPongTimeoutMs
        )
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
                existingTarget.hostPort = port
                existingTarget.hostKeyFingerprint = conn.remotePeer.keyFingerprint
                existingTarget.exhaustedToOffline = false
                if (!isReconnect) {
                    existingTarget.loopJob?.cancel()
                }
            } else {
                reconnectTargets[resolvedSectionId] = ReconnectTarget(
                    sectionPageId = resolvedSectionId,
                    hostKeyFingerprint = conn.remotePeer.keyFingerprint,
                    hostIp = hostAddr,
                    hostPort = port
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
                    broadcastPresence(resolvedSectionId, null, 0)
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
        localHostIpOverride: String? = null
    ): PeerIdentity {
        if (!isAuthenticatedProfile) {
            throw IllegalStateException("Anonymous P2P is prohibited. Sign in first.")
        }
        val seed = privateSeed
            ?: throw IllegalStateException("Ed25519 private seed missing.")
        if (host == null) {
            runCatching { startHost(47820) }.recoverCatching { startHost(0) }.getOrThrow()
        }

        val currentPolicy = sharedSections[sectionPageId]
        val policy = (currentPolicy ?: SharePolicy(
            sectionPageId = sectionPageId,
            sectionTitle = sectionTitle,
            defaultAccess = accessLevel.wireValue
        )).copy(
            sectionTitle = sectionTitle,
            defaultAccess = accessLevel.wireValue
        )
        shareSection(policy)

        // Refresh localId after host binding so BoundPort is accurate
        val localId = getLocalIdentity()
            ?: throw IllegalStateException("Anonymous P2P is prohibited. Sign in first.")

        val conn = P2PPeerClient.connect(
            host = targetHost,
            port = targetPort,
            localIdentity = localId,
            privateSeed = seed,
            connectTimeoutMs = connectTimeoutMs,
            pingIntervalMs = heartbeatPingIntervalMs,
            pongTimeoutMs = heartbeatPongTimeoutMs
        )
        markIntentionalDisconnect(conn.connectionId)
        conn.startReceiveLoop()
        try {
            // Cryptographically verified remote fingerprint -> pre-approve case-insensitively for 1-tap Accept
            policy.approvePeer(conn.remotePeer.keyFingerprint, accessLevel)

            var advertiseIp = localHostIpOverride?.takeIf { it.isNotBlank() && it != "127.0.0.1" }
                ?: P2PNetworkInterfaceHelper.getPrimaryLanIp()
            if (targetHost == "127.0.0.1" || targetHost.equals("localhost", ignoreCase = true)) {
                advertiseIp = "127.0.0.1"
            }

            val payload = ShareInvitePayload(
                inviteId = UUID.randomUUID().toString().replace("-", ""),
                sectionPageId = sectionPageId,
                sectionTitle = sectionTitle,
                hostIp = advertiseIp,
                hostPort = boundPort,
                hostDisplayName = localId.displayName,
                hostDeviceName = deviceName,
                accessLevel = accessLevel.wireValue
            )
            val ackMsg = conn.request(
                P2PMessage.create(P2PMessageType.SHARE_INVITE, payload),
                timeoutMs = 6_000L
            )
            if (ackMsg.type == P2PMessageType.ERROR) {
                val err = runCatching { ackMsg.deserialize<P2PErrorPayload>() }.getOrNull()
                throw IllegalStateException(err?.message ?: "Target device rejected the invitation.")
            }
            return conn.remotePeer
        } finally {
            runCatching { conn.close() }
        }
    }

    suspend fun acceptShareInvite(inviteId: String): ActivePeerSession {
        val invite = incomingInvites[inviteId]
            ?: throw IllegalArgumentException("Invitation expired or not found.")
        val targetHost = invite.hostIp.takeIf { it.isNotBlank() && it != "0.0.0.0" }
            ?: invite.fromPeer.host
        val session = connectToPeer(targetHost, invite.hostPort, invite.sectionPageId)
        incomingInvites.remove(inviteId)
        onStateChanged?.invoke()
        return session
    }

    fun declineShareInvite(inviteId: String) {
        if (incomingInvites.remove(inviteId) != null) {
            onStateChanged?.invoke()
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
            pending.connection.close()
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
        presenceByPeer.remove(entry.info.peer.peerId)
        presenceUpdatedAtMsByPeer.remove(entry.info.peer.peerId)
        onPresenceChanged?.invoke(getAllPresence())
        runCatching {
            entry.connection.send(P2PMessage.create(P2PMessageType.KICK_REVOKE, KickRevokePayload(reason)))
        }
        entry.connection.close()
        onStateChanged?.invoke()
    }

    suspend fun broadcastPresence(pageId: String, blockId: String?, caretOffset: Int = 0) {
        val localId = getLocalIdentity() ?: return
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
            if (entry.connection.isOpen) {
                runCatching { entry.connection.send(msg) }
            }
        }
    }

    private fun seedConnectedPeerPresence(peer: PeerIdentity, pageId: String, access: ShareAccessLevel) {
        if (peer.peerId.isBlank() || pageId.isBlank()) return
        val devName = resolveDeviceNameForPeer(peer)
        val nowIso = Instant.now().toString()
        val nowMs = System.currentTimeMillis()
        presenceByPeer.compute(peer.peerId) { _, existing ->
            if (existing == null) {
                PeerPresenceState(
                    peerId = peer.peerId,
                    displayName = peer.displayName,
                    domainAccount = peer.domainAccount,
                    pageId = pageId,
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
        presenceUpdatedAtMsByPeer[peer.peerId] = nowMs
        onPresenceChanged?.invoke(getAllPresence())
    }

    private suspend fun presenceExpiryLoop() {
        try {
            while (currentCoroutineContext().isActive && !disposed.get()) {
                val pollMs = (presenceInactivityTimeoutMs / 4L).coerceIn(80L, 400L)
                delay(pollMs)
                if (presenceByPeer.isEmpty()) continue

                val nowMs = System.currentTimeMillis()
                val timeoutMs = presenceInactivityTimeoutMs
                var changed = false

                for ((peerId, state) in presenceByPeer.entries.toList()) {
                    val updatedMs = presenceUpdatedAtMsByPeer[peerId]
                        ?: runCatching { Instant.parse(state.updatedAtUtc).toEpochMilli() }.getOrDefault(nowMs)
                    if (nowMs - updatedMs < timeoutMs) continue

                    val stillConnected = sessions.values.any {
                        it.info.peer.peerId == peerId && it.connection.isOpen
                    }
                    if (!stillConnected) {
                        if (presenceByPeer.remove(peerId) != null) {
                            presenceUpdatedAtMsByPeer.remove(peerId)
                            changed = true
                        }
                    } else if (!state.blockId.isNullOrBlank()) {
                        // Clear active block highlight/badge after 15s inactivity while keeping header avatar alive
                        presenceByPeer[peerId] = state.copy(
                            blockId = null,
                            caretOffset = 0,
                            updatedAtUtc = Instant.now().toString()
                        )
                        presenceUpdatedAtMsByPeer[peerId] = nowMs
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
        for ((sid, entry) in sessions.entries.toList()) {
            if (!entry.info.isIncoming && entry.sectionPageId == sectionPageId) {
                sessions.remove(sid)
                markIntentionalDisconnect(sid)
                presenceByPeer.remove(entry.info.peer.peerId)
                presenceUpdatedAtMsByPeer.remove(entry.info.peer.peerId)
                entry.connection.close()
            }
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
        removePeerPresenceIfNoLiveSession(conn.remotePeer.peerId)
        if (kicked != null && !kicked.info.isIncoming) {
            reconnectTargets.remove(kicked.sectionPageId)?.loopJob?.cancel()
            remoteSections.remove(kicked.sectionPageId)
            remoteSectionStatuses[kicked.sectionPageId] = RemoteSectionStatus.OFFLINE
            onSectionDisconnected?.invoke(kicked.sectionPageId)
        }
        onKickedFromHost?.invoke(conn.connectionId, reason)
        onStateChanged?.invoke()
    }

    private fun removePeerPresenceIfNoLiveSession(peerId: String) {
        val stillConnected = sessions.values.any {
            it.info.peer.peerId == peerId && it.connection.isOpen
        }
        if (!stillConnected) {
            presenceByPeer.remove(peerId)
            presenceUpdatedAtMsByPeer.remove(peerId)
            onPresenceChanged?.invoke(getAllPresence())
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
                    // Enforce section-scope isolation: ignore any ops targeting sections outside this session
                    val scopedOps = payload.operations.filter { it.sectionPageId == session.sectionPageId }
                    if (scopedOps.isEmpty()) return
                    applyIncomingCrdtBatch(scopedOps)
                    if (session.info.isIncoming) {
                        val scopedMsg = if (scopedOps.size == payload.operations.size && payload.sectionPageId == session.sectionPageId) {
                            msg
                        } else {
                            P2PMessage.create(
                                P2PMessageType.CRDT_OPERATIONS,
                                CrdtOperationsPayload(session.sectionPageId, scopedOps)
                            )
                        }
                        for ((otherId, other) in sessions) {
                            if (otherId != conn.connectionId && other.sectionPageId == session.sectionPageId && other.connection.isOpen) {
                                runCatching { other.connection.send(scopedMsg) }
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
                    applyIncomingCrdtBatch(snap.operations)
                    for (hash in snap.referencedAssetHashes) {
                        triggerBackgroundAssetDownload(session.sectionPageId, hash)
                    }
                }
                P2PMessageType.PRESENCE_UPDATE -> {
                    pendingOutgoingSessions[conn.connectionId]?.await()
                    val session = sessions[conn.connectionId] ?: return
                    val p = msg.deserialize<PresenceUpdatePayload>()
                    cacheDeviceName(conn.remotePeer.keyFingerprint, p.state.deviceName)
                    val devName = p.state.deviceName.takeIf { it.isNotBlank() }
                        ?: resolveDeviceNameForPeer(conn.remotePeer)
                    val nowIso = Instant.now().toString()
                    val verified = p.state.copy(
                        peerId = conn.remotePeer.peerId,
                        displayName = conn.remotePeer.displayName,
                        domainAccount = conn.remotePeer.domainAccount,
                        accessLevel = session.accessLevel.wireValue,
                        baseColorHex = colorForPeer(conn.remotePeer.peerId),
                        updatedAtUtc = nowIso,
                        deviceName = devName
                    )
                    presenceByPeer[conn.remotePeer.peerId] = verified
                    presenceUpdatedAtMsByPeer[conn.remotePeer.peerId] = System.currentTimeMillis()
                    onPresenceChanged?.invoke(getAllPresence())

                    // Relay presence to other guests on the same section when acting as host
                    if (session.info.isIncoming) {
                        val relayMsg = P2PMessage.create(P2PMessageType.PRESENCE_UPDATE, PresenceUpdatePayload(verified))
                        for ((otherId, other) in sessions) {
                            if (otherId != conn.connectionId && other.sectionPageId == session.sectionPageId && other.connection.isOpen) {
                                runCatching { other.connection.send(relayMsg) }
                            }
                        }
                    }
                }
                P2PMessageType.SECTION_TREE_SYNC -> {
                    pendingOutgoingSessions[conn.connectionId]?.await()
                    val tree = msg.deserialize<SectionTreeSyncPayload>()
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
                    sessions[conn.connectionId] ?: return
                    val cs = chunkSync ?: return
                    val req = msg.deserialize<ChunkManifestRequestPayload>()
                    val resp = cs.handleManifestRequest(req)
                    conn.send(P2PMessage.create(P2PMessageType.CHUNK_MANIFEST_RESPONSE, resp, msg.correlationId))
                }
                P2PMessageType.CHUNK_DATA_REQUEST -> {
                    sessions[conn.connectionId] ?: return
                    val cs = chunkSync ?: return
                    val req = msg.deserialize<ChunkDataRequestPayload>()
                    val resp = cs.handleChunkDataRequest(req)
                    conn.send(P2PMessage.create(P2PMessageType.CHUNK_DATA_RESPONSE, resp, msg.correlationId))
                }
                P2PMessageType.KICK_REVOKE -> {
                    handleKickRevoke(conn, msg)
                }
                P2PMessageType.SHARE_INVITE -> {
                    val payload = msg.deserialize<ShareInvitePayload>()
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
                    val invite = IncomingShareInvite(
                        inviteId = payload.inviteId,
                        fromPeer = conn.remotePeer,
                        sectionPageId = payload.sectionPageId,
                        sectionTitle = payload.sectionTitle,
                        hostIp = effectiveHostIp,
                        hostPort = payload.hostPort,
                        hostDeviceName = payload.hostDeviceName,
                        accessLevel = ShareAccessLevel.fromWire(payload.accessLevel)
                    )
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
                P2PMessageType.ERROR -> {
                    val err = msg.deserialize<P2PErrorPayload>()
                    onProtocolError?.invoke(err.code, err.message)
                }
            }
        } catch (_: Exception) {
            // Keep receive loop resilient
        }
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
        scope.launch {
            for ((_, entry) in sessions) {
                if (entry.sectionPageId == sectionId && entry.connection.isOpen) {
                    runCatching { entry.connection.send(msg) }
                }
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
        // Only remove live presence if this peer has no other active open session (avoids wiping a fresh reconnect's presence)
        removePeerPresenceIfNoLiveSession(conn.remotePeer.peerId)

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
        return try {
            connectToPeerCore(target.hostIp, target.hostPort, target.sectionPageId, isReconnect = true)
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

    override fun close() {
        if (!disposed.compareAndSet(false, true)) return
        crdt.onLocalOperationsGenerated = null
        presenceSweepJob.cancel()
        stopHost()
        scope.cancel()
    }
}
