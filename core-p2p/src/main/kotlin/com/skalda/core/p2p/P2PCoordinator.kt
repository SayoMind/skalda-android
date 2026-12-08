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
 * Central P2P session coordinator 100% compatible with Windows `P2PCoordinator.cs`:
 * - Enforces non-anonymous Ed25519 identity
 * - Outgoing session registration barrier (`pendingOutgoingSessions`) so initial CRDT snapshots
 *   arriving immediately after `AccessDecision` are never dropped
 * - Manual approval & AD group/domain admission
 * - Protocol-level ReadOnly rejection (`ERROR: READ_ONLY`)
 * - Kick/Revoke (drops socket + clears approval so reconnect requires fresh approval)
 * - SectionTreeSync, SectionFork, SHA-256 ChunkSync, and Live Presence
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

    private val sharedSections = ConcurrentHashMap<String, SharePolicy>()
    private val remoteSections = ConcurrentHashMap<String, SectionTreeSyncPayload>()
    private val remoteSectionStatuses = ConcurrentHashMap<String, RemoteSectionStatus>()
    private val sessions = ConcurrentHashMap<String, ActiveSessionEntry>()
    private val pendingOutgoingSessions = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val connectionQueues = ConcurrentHashMap<String, Channel<P2PMessage>>()
    private val pendingRequests = ConcurrentHashMap<String, PendingRequestEntry>()
    private val incomingInvites = ConcurrentHashMap<String, IncomingShareInvite>()
    private val presenceByPeer = ConcurrentHashMap<String, PeerPresenceState>()
    @Volatile private var lastSharedSectionId: String? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val disposed = AtomicBoolean(false)

    @Volatile private var host: P2PTransportHost? = null
    @Volatile private var activeProfile: UserProfile? = null
    @Volatile private var privateSeed: ByteArray? = null
    @Volatile private var authorGroups: List<String> = emptyList()

    val crdt: CrdtDocumentEngine = CrdtDocumentEngine(localPeerId)

    @Volatile var chunkSync: P2PChunkSyncService? = null
    @Volatile var localSectionTreeProvider: ((String) -> List<RemotePageNode>)? = null
    @Volatile var localSectionForkProvider: ((String, Boolean) -> SectionForkResponsePayload)? = null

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

    init {
        crdt.onLocalOperationsGenerated = { ops -> onLocalCrdtGenerated(ops) }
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
        if (host != null) return
        val h = P2PTransportHost(
            identityProvider = { getLocalIdentity() ?: error("No active identity") },
            privateSeedProvider = { privateSeed ?: error("No private seed") }
        )
        h.onClientConnected = { conn -> onIncomingClientConnected(conn) }
        h.start(port)
        host = h
        onStateChanged?.invoke()
    }

    fun stopHost() {
        host?.close()
        host = null
        val allSessions = sessions.values.toList()
        sessions.clear()
        allSessions.forEach { it.connection.close() }
        pendingRequests.clear()
        incomingInvites.clear()
        presenceByPeer.clear()
        onPresenceChanged?.invoke(emptyList())
        onStateChanged?.invoke()
    }

    fun shareSection(policy: SharePolicy) {
        if (!isAuthenticatedProfile) throw IllegalStateException("Anonymous P2P is prohibited.")
        sharedSections[policy.sectionPageId] = policy
        lastSharedSectionId = policy.sectionPageId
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
        onStateChanged?.invoke()
    }

    fun getSharedSections(): List<SharePolicy> = sharedSections.values.toList()
    fun isSectionShared(sectionPageId: String): Boolean = sharedSections.containsKey(sectionPageId)
    fun getActiveSessions(): List<ActivePeerSession> = sessions.values.map { it.info.copy(accessLevel = it.accessLevel) }
    fun getPendingRequests(): List<PendingAccessRequest> = pendingRequests.values.map { it.request }
    fun getIncomingInvites(): List<IncomingShareInvite> =
        incomingInvites.values.sortedByDescending { it.receivedAtUtcMs }
    fun getRemoteSections(): List<SectionTreeSyncPayload> = remoteSections.values.toList()
    fun getRemoteSectionStatus(sectionPageId: String): RemoteSectionStatus =
        remoteSectionStatuses[sectionPageId] ?: RemoteSectionStatus.OFFLINE

    fun getPresenceForPage(pageId: String): List<PeerPresenceState> =
        presenceByPeer.values.filter { it.pageId == pageId }.sortedBy { it.displayName.lowercase() }

    fun getAllPresence(): List<PeerPresenceState> =
        presenceByPeer.values.sortedBy { it.displayName.lowercase() }

    suspend fun connectToPeer(hostAddr: String, port: Int, sectionPageId: String): ActivePeerSession {
        val localId = getLocalIdentity()
            ?: throw IllegalStateException("Anonymous P2P is prohibited. Sign in first.")
        val seed = privateSeed
            ?: throw IllegalStateException("Ed25519 private seed missing.")

        val conn = P2PPeerClient.connect(hostAddr, port, localId, seed)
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
                conn.close()
                throw SecurityException(decision.reason ?: "Access denied by host.")
            }

            val resolvedSectionId = decision.sectionPageId.ifBlank { sectionPageId }
            val access = ShareAccessLevel.fromWire(decision.accessLevel)
            val session = ActivePeerSession(
                sessionId = conn.connectionId,
                peer = conn.remotePeer,
                sectionPageId = resolvedSectionId,
                accessLevel = access,
                isIncoming = false
            )
            sessions[conn.connectionId] = ActiveSessionEntry(session, conn, access, resolvedSectionId)
            remoteSectionStatuses[resolvedSectionId] = RemoteSectionStatus.ONLINE
            sessionReady.complete(Unit)
            pendingOutgoingSessions.remove(conn.connectionId)
            onStateChanged?.invoke()
            return session
        } finally {
            sessionReady.complete(Unit)
            pendingOutgoingSessions.remove(conn.connectionId)
        }
    }

    /**
     * One-tap human P2P share: verifies the target peer over Ed25519+TLS, pre-approves its verified
     * fingerprint on `sectionPageId` with `accessLevel`, and pushes a `SHARE_INVITE` card to the peer.
     */
    suspend fun sendShareInviteToPeer(
        targetHost: String,
        targetPort: Int,
        sectionPageId: String,
        sectionTitle: String,
        accessLevel: ShareAccessLevel,
        localHostIpOverride: String? = null
    ): PeerIdentity {
        val localId = getLocalIdentity()
            ?: throw IllegalStateException("Anonymous P2P is prohibited. Sign in first.")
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

        val conn = P2PPeerClient.connect(targetHost, targetPort, localId, seed)
        conn.startReceiveLoop()
        try {
            // Cryptographically verified remote fingerprint -> pre-approve for seamless 1-tap Accept
            policy.approvedPeers[conn.remotePeer.keyFingerprint] = accessLevel.wireValue
            val advertiseIp = localHostIpOverride?.takeIf { it.isNotBlank() && it != "127.0.0.1" }
                ?: P2PNetworkInterfaceHelper.getPrimaryLanIp()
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
            runCatching {
                conn.request(
                    P2PMessage.create(P2PMessageType.SHARE_INVITE, payload),
                    timeoutMs = 5_000L
                )
            }
            return conn.remotePeer
        } finally {
            runCatching { conn.close() }
        }
    }

    suspend fun acceptShareInvite(inviteId: String): ActivePeerSession {
        val invite = incomingInvites.remove(inviteId)
            ?: throw IllegalArgumentException("Invitation expired or not found.")
        onStateChanged?.invoke()
        val targetHost = invite.hostIp.takeIf { it.isNotBlank() && it != "0.0.0.0" }
            ?: invite.fromPeer.host
        return connectToPeer(targetHost, invite.hostPort, invite.sectionPageId)
    }

    fun declineShareInvite(inviteId: String) {
        incomingInvites.remove(inviteId)
        onStateChanged?.invoke()
    }

    suspend fun resolvePendingRequest(
        requestId: String,
        grant: Boolean,
        accessLevel: ShareAccessLevel = ShareAccessLevel.READ_ONLY
    ) {
        val pending = pendingRequests.remove(requestId) ?: return
        if (!grant) {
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
        sharedSections[pending.request.sectionPageId]?.approvedPeers?.put(
            pending.request.peer.keyFingerprint,
            accessLevel.wireValue
        )
        admitIncomingPeer(pending.connection, pending.request.sectionPageId, accessLevel, pending.correlationId)
    }

    suspend fun updatePeerAccess(sessionId: String, newAccess: ShareAccessLevel) {
        val entry = sessions[sessionId] ?: return
        entry.accessLevel = newAccess
        sharedSections[entry.sectionPageId]?.approvedPeers?.put(
            entry.info.peer.keyFingerprint,
            newAccess.wireValue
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
        sharedSections[entry.sectionPageId]?.approvedPeers?.remove(entry.info.peer.keyFingerprint)
        presenceByPeer.remove(entry.info.peer.peerId)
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
            updatedAtUtc = Instant.now().toString()
        )
        val msg = P2PMessage.create(P2PMessageType.PRESENCE_UPDATE, PresenceUpdatePayload(state))
        for ((_, entry) in sessions) {
            if (entry.connection.isOpen) {
                runCatching { entry.connection.send(msg) }
            }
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

    suspend fun downloadAssetFromSection(
        sectionPageId: String,
        assetHash: String,
        onProgress: (AssetTransferProgress) -> Unit = {}
    ): Boolean {
        val cs = chunkSync ?: return false
        val entry = sessions.values.firstOrNull { !it.info.isIncoming && it.sectionPageId == sectionPageId && it.connection.isOpen }
            ?: return false
        val meta = cs.syncAsset(
            assetHash = assetHash,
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
        return meta != null
    }

    fun disconnectFromSection(sectionPageId: String) {
        remoteSections.remove(sectionPageId)
        remoteSectionStatuses[sectionPageId] = RemoteSectionStatus.OFFLINE
        for ((sid, entry) in sessions.entries.toList()) {
            if (!entry.info.isIncoming && entry.sectionPageId == sectionPageId) {
                sessions.remove(sid)
                presenceByPeer.remove(entry.info.peer.peerId)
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
                        val appliedBatch = mutableListOf<CrdtOperation>()
                        for (op in payload.operations) {
                            if (crdt.applyOperation(op, isRemote = true)) {
                                appliedBatch.add(op)
                                onRemoteOperationApplied?.invoke(op)
                            }
                        }
                        if (appliedBatch.isNotEmpty()) {
                            onRemoteOperationsBatchApplied?.invoke(appliedBatch)
                        }
                        if (session.info.isIncoming) {
                            for ((otherId, other) in sessions) {
                                if (otherId != conn.connectionId && other.sectionPageId == payload.sectionPageId && other.connection.isOpen) {
                                    runCatching { other.connection.send(msg) }
                                }
                            }
                        }
                    }
                    P2PMessageType.PRESENCE_UPDATE -> {
                        pendingOutgoingSessions[conn.connectionId]?.await()
                        val session = sessions[conn.connectionId] ?: return
                        val p = msg.deserialize<PresenceUpdatePayload>()
                        val verified = p.state.copy(
                            peerId = conn.remotePeer.peerId,
                            displayName = conn.remotePeer.displayName,
                            domainAccount = conn.remotePeer.domainAccount,
                            accessLevel = session.accessLevel.wireValue,
                            baseColorHex = colorForPeer(conn.remotePeer.peerId)
                        )
                        presenceByPeer[conn.remotePeer.peerId] = verified
                        onPresenceChanged?.invoke(getAllPresence())
                    }
                    P2PMessageType.SECTION_TREE_SYNC -> {
                        pendingOutgoingSessions[conn.connectionId]?.await()
                        val tree = msg.deserialize<SectionTreeSyncPayload>()
                        remoteSections[tree.sectionPageId] = tree
                        remoteSectionStatuses[tree.sectionPageId] = RemoteSectionStatus.ONLINE
                        onSectionTreeReceived?.invoke(tree)
                        onStateChanged?.invoke()
                    }
                    P2PMessageType.SECTION_FORK_REQUEST -> {
                        val provider = localSectionForkProvider ?: return
                        sessions[conn.connectionId] ?: return
                        val req = msg.deserialize<SectionForkRequestPayload>()
                        val resp = provider(req.pageId, req.includeSubpages)
                        conn.send(P2PMessage.create(P2PMessageType.SECTION_FORK_RESPONSE, resp, msg.correlationId))
                    }
                    P2PMessageType.CHUNK_MANIFEST_REQUEST -> {
                        val cs = chunkSync ?: return
                        val req = msg.deserialize<ChunkManifestRequestPayload>()
                        val resp = cs.handleManifestRequest(req)
                        conn.send(P2PMessage.create(P2PMessageType.CHUNK_MANIFEST_RESPONSE, resp, msg.correlationId))
                    }
                    P2PMessageType.CHUNK_DATA_REQUEST -> {
                        val cs = chunkSync ?: return
                        val req = msg.deserialize<ChunkDataRequestPayload>()
                        val resp = cs.handleChunkDataRequest(req)
                        conn.send(P2PMessage.create(P2PMessageType.CHUNK_DATA_RESPONSE, resp, msg.correlationId))
                    }
                    P2PMessageType.KICK_REVOKE -> {
                        val kick = msg.deserialize<KickRevokePayload>()
                        val kicked = sessions.remove(conn.connectionId)
                        if (kicked != null && !kicked.info.isIncoming) {
                            remoteSections.remove(kicked.sectionPageId)
                            remoteSectionStatuses[kicked.sectionPageId] = RemoteSectionStatus.OFFLINE
                            presenceByPeer.remove(kicked.info.peer.peerId)
                            onPresenceChanged?.invoke(getAllPresence())
                            onSectionDisconnected?.invoke(kicked.sectionPageId)
                        }
                        onKickedFromHost?.invoke(conn.connectionId, kick.reason)
                        onStateChanged?.invoke()
                    }
                    P2PMessageType.SHARE_INVITE -> {
                        val payload = msg.deserialize<ShareInvitePayload>()
                        val effectiveHostIp = conn.remotePeer.host.takeIf {
                            it.isNotBlank() && it != "0.0.0.0" && (payload.hostIp.isBlank() || payload.hostIp == "127.0.0.1")
                        } ?: payload.hostIp.ifBlank { conn.remotePeer.host }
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
                    AccessDecisionPayload(req.sectionPageId, false, ShareAccessLevel.READ_ONLY.wireValue, "Section is not shared"),
                    correlationId
                )
            )
            return
        }

        val explicitAccess = policy.approvedPeers[conn.remotePeer.keyFingerprint]
        if (explicitAccess != null) {
            admitIncomingPeer(conn, resolvedSectionId, ShareAccessLevel.fromWire(explicitAccess), correlationId)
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

    private fun onConnectionDisconnected(conn: P2PConnection, reason: String?) {
        connectionQueues.remove(conn.connectionId)?.close()
        val removed = sessions.remove(conn.connectionId)
        presenceByPeer.remove(conn.remotePeer.peerId)
        if (removed != null && !removed.info.isIncoming) {
            remoteSectionStatuses[removed.sectionPageId] = RemoteSectionStatus.OFFLINE
        }
        onPresenceChanged?.invoke(getAllPresence())
        onStateChanged?.invoke()
    }

    override fun close() {
        if (!disposed.compareAndSet(false, true)) return
        crdt.onLocalOperationsGenerated = null
        stopHost()
        scope.cancel()
    }
}
