package com.skalda.core.p2p

import com.skalda.core.storage.AssetChunkManifest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant

object P2PConstants {
    /** Special Presence blockId emitted while a peer is focusing or editing a page's title. */
    const val TITLE_PRESENCE_BLOCK_ID = "__title__"
}

object P2PMessageType {
    const val HANDSHAKE_HELLO = 1
    const val HANDSHAKE_CHALLENGE = 2
    const val HANDSHAKE_PROOF = 3
    const val HANDSHAKE_COMPLETE = 4
    const val ACCESS_REQUEST = 10
    const val ACCESS_DECISION = 11
    const val CRDT_OPERATIONS = 20
    const val CRDT_SNAPSHOT_REQUEST = 21
    const val CRDT_SNAPSHOT_RESPONSE = 22
    const val SECTION_TREE_SYNC = 23
    const val SECTION_FORK_REQUEST = 24
    const val SECTION_FORK_RESPONSE = 25
    const val PRESENCE_UPDATE = 30
    const val CHUNK_MANIFEST_REQUEST = 40
    const val CHUNK_MANIFEST_RESPONSE = 41
    const val CHUNK_DATA_REQUEST = 42
    const val CHUNK_DATA_RESPONSE = 43
    const val KICK_REVOKE = 50
    const val SHARE_INVITE = 60
    const val SHARE_INVITE_ACK = 61
    const val ERROR = 99
}

@Serializable
data class P2PMessage(
    @SerialName("type") val type: Int,
    @SerialName("corr") val correlationId: String? = null,
    @SerialName("payload") val payloadJson: String
) {
    companion object {
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }

        inline fun <reified T> create(type: Int, payload: T, correlationId: String? = null): P2PMessage =
            P2PMessage(type, correlationId, json.encodeToString(payload))
    }

    inline fun <reified T> deserialize(): T = json.decodeFromString(payloadJson)
}

enum class ShareAccessLevel(val wireValue: Int) {
    READ_ONLY(0),
    EDIT(1);

    companion object {
        fun fromWire(v: Int): ShareAccessLevel = entries.firstOrNull { it.wireValue == v } ?: READ_ONLY
    }
}

enum class ShareAdmissionMode(val wireValue: Int) {
    MANUAL_APPROVAL(0),
    AD_DOMAIN_OR_GROUP(1);

    companion object {
        fun fromWire(v: Int): ShareAdmissionMode = entries.firstOrNull { it.wireValue == v } ?: MANUAL_APPROVAL
    }
}

enum class RemoteSectionStatus {
    ONLINE,
    RECONNECTING,
    OFFLINE
}

@Serializable
data class PeerIdentity(
    val peerId: String,
    val displayName: String,
    val domainAccount: String? = null,
    val groups: List<String> = emptyList(),
    val publicKeyBase64: String,
    val keyFingerprint: String,
    val host: String = "",
    val port: Int = 0
)

/**
 * Thrown strictly when the remote host explicitly rejects access (`AccessDecision.granted == false`),
 * as opposed to transient handshake/socket `SecurityException` errors during auto-reconnect.
 */
class P2PAccessDeniedException(message: String) : SecurityException(message)

@Serializable
data class SharePolicy(
    val sectionPageId: String,
    val sectionTitle: String,
    val admissionMode: Int = ShareAdmissionMode.MANUAL_APPROVAL.wireValue,
    val defaultAccess: Int = ShareAccessLevel.READ_ONLY.wireValue,
    val allowedDomain: String? = null,
    val allowedGroup: String? = null,
    val approvedPeers: MutableMap<String, Int> = mutableMapOf(),
    val includeSubpages: Boolean = true
) {
    fun findApprovedAccess(fingerprint: String?): ShareAccessLevel? {
        if (fingerprint.isNullOrBlank()) return null
        val normalized = fingerprint.trim().lowercase()
        val shortFp = normalized.take(16)
        val entry = approvedPeers.entries.firstOrNull { (k, _) ->
            val keyNorm = k.trim().lowercase()
            keyNorm == normalized || keyNorm == shortFp || keyNorm.take(16) == shortFp
        } ?: return null
        return ShareAccessLevel.fromWire(entry.value)
    }

    fun approvePeer(fingerprint: String, access: ShareAccessLevel) {
        val canonical = fingerprint.trim().lowercase().take(16)
        if (canonical.isEmpty()) return
        val staleKeys = approvedPeers.keys.filter { it.trim().lowercase().take(16) == canonical && it != canonical }
        staleKeys.forEach { approvedPeers.remove(it) }
        approvedPeers[canonical] = access.wireValue
    }

    fun revokePeer(fingerprint: String?) {
        if (fingerprint.isNullOrBlank()) return
        val shortFp = fingerprint.trim().lowercase().take(16)
        val matching = approvedPeers.keys.filter { it.trim().lowercase().take(16) == shortFp }
        matching.forEach { approvedPeers.remove(it) }
    }
}

@Serializable
data class DiscoveredPeer(
    val peerId: String,
    val displayName: String,
    val domainAccount: String? = null,
    val host: String,
    val port: Int,
    val keyFingerprint: String,
    val sharedSectionIds: List<String> = emptyList(),
    val deviceName: String = "",
    val sharedSectionTitles: List<String> = emptyList(),
    val lastSeenUtcMs: Long = System.currentTimeMillis(),
    val candidateHosts: List<String> = emptyList()
)

@Serializable
data class ActivePeerSession(
    val sessionId: String,
    val peer: PeerIdentity,
    val sectionPageId: String,
    val accessLevel: ShareAccessLevel,
    val isIncoming: Boolean,
    val connectedAtUtcMs: Long = System.currentTimeMillis()
)

@Serializable
data class PendingAccessRequest(
    val requestId: String,
    val peer: PeerIdentity,
    val sectionPageId: String,
    val sectionTitle: String,
    val requestedAtUtcMs: Long = System.currentTimeMillis()
)

@Serializable
data class PeerPresenceState(
    val peerId: String,
    val displayName: String,
    val domainAccount: String? = null,
    val pageId: String,
    val blockId: String? = null,
    val caretOffset: Int = 0,
    val accessLevel: Int = ShareAccessLevel.READ_ONLY.wireValue,
    val baseColorHex: String = "#C78D37",
    val updatedAtUtc: String = Instant.now().toString(),
    val deviceName: String = ""
)

@Serializable
data class HandshakeHelloPayload(val identity: PeerIdentity, val clientNonceBase64: String)

@Serializable
data class HandshakeChallengePayload(
    val hostIdentity: PeerIdentity,
    val serverNonceBase64: String,
    val tlsThumbprint: String,
    val hostProofSignatureBase64: String?
)

@Serializable
data class HandshakeProofPayload(val clientProofSignatureBase64: String)

@Serializable
data class HandshakeCompletePayload(val accepted: Boolean, val reason: String? = null)

@Serializable
data class AccessRequestPayload(val sectionPageId: String)

@Serializable
data class AccessDecisionPayload(
    val sectionPageId: String,
    val granted: Boolean,
    val accessLevel: Int,
    val reason: String? = null
)

@Serializable
data class CrdtOperationsPayload(val sectionPageId: String, val operations: List<CrdtOperation>)

@Serializable
data class CrdtSnapshotRequestPayload(val sectionPageId: String)

@Serializable
data class CrdtSnapshotResponsePayload(
    val sectionPageId: String,
    val operations: List<CrdtOperation>,
    val referencedAssetHashes: List<String> = emptyList()
)

@Serializable
data class PresenceUpdatePayload(val state: PeerPresenceState)

@Serializable
data class ChunkManifestRequestPayload(val assetHash: String)

@Serializable
data class ChunkManifestResponsePayload(
    val assetHash: String,
    val found: Boolean,
    val manifest: AssetChunkManifest? = null,
    val ext: String? = null,
    val mime: String? = null,
    val originalName: String? = null
)

@Serializable
data class ChunkDataRequestPayload(val assetHash: String, val chunkIndex: Int)

@Serializable
data class ChunkDataResponsePayload(
    val assetHash: String,
    val chunkIndex: Int,
    val found: Boolean,
    val dataBase64: String? = null,
    val sha256: String? = null
)

@Serializable
data class KickRevokePayload(val reason: String)

@Serializable
data class ShareInvitePayload(
    val inviteId: String,
    val sectionPageId: String,
    val sectionTitle: String,
    val hostIp: String,
    val hostPort: Int,
    val hostDisplayName: String,
    val hostDeviceName: String = "",
    val accessLevel: Int = ShareAccessLevel.EDIT.wireValue,
    val candidateHosts: List<String>? = null
)

@Serializable
data class ShareInviteAckPayload(
    val inviteId: String,
    val received: Boolean = true,
    val accepted: Boolean? = null,
    val status: String? = null,
    val sectionPageId: String? = null
)

@Serializable
data class IncomingShareInvite(
    val inviteId: String,
    val fromPeer: PeerIdentity,
    val sectionPageId: String,
    val sectionTitle: String,
    val hostIp: String,
    val hostPort: Int,
    val hostDeviceName: String,
    val accessLevel: ShareAccessLevel,
    val receivedAtUtcMs: Long = System.currentTimeMillis(),
    val candidateHosts: List<String> = emptyList()
)

data class ShareInviteDeclinedEvent(
    val inviteId: String,
    val sectionPageId: String,
    val peer: PeerIdentity
)

@Serializable
data class P2PErrorPayload(val code: String, val message: String)

@Serializable
data class RemotePageNode(
    val pageId: String,
    val parentPageId: String?,
    val title: String,
    val icon: String? = null,
    val cover: String? = null,
    val sortKey: String,
    val isDatabase: Boolean
)

@Serializable
data class SectionTreeSyncPayload(
    val sectionPageId: String,
    val sectionTitle: String,
    val hostPeerId: String,
    val hostDisplayName: String,
    val hostMachineName: String,
    val accessLevel: Int,
    val pages: List<RemotePageNode>
)

@Serializable
data class SectionForkRequestPayload(
    val pageId: String,
    val includeSubpages: Boolean
)

@Serializable
data class SectionForkPageDto(
    val id: String,
    val title: String,
    val icon: String? = null,
    val cover: String? = null,
    val coverOffset: Double = 0.5,
    val font: String = "sans",
    val smallText: Boolean = false,
    val fullWidth: Boolean = false,
    val background: String? = null,
    val headingSpacing: String = "standard"
)

@Serializable
data class SectionForkBlockDto(
    val id: String,
    val type: String,
    val parentId: String? = null,
    val pageId: String? = null,
    val sortKey: String,
    val contentJson: String,
    val propsJson: String,
    val createdAt: Long,
    val updatedAt: Long
)

@Serializable
data class SectionForkDbPropDto(
    val id: String,
    val databaseId: String,
    val name: String,
    val type: String,
    val configJson: String,
    val sortKey: String
)

@Serializable
data class SectionForkDbViewDto(
    val id: String,
    val databaseId: String,
    val ownerBlock: String? = null,
    val name: String,
    val type: String,
    val configJson: String,
    val sortKey: String
)

@Serializable
data class SectionForkDbValDto(
    val pageId: String,
    val propertyId: String,
    val valueJson: String
)

@Serializable
data class SectionForkResponsePayload(
    val rootPageId: String,
    val found: Boolean,
    val pages: List<SectionForkPageDto> = emptyList(),
    val blocks: List<SectionForkBlockDto> = emptyList(),
    val dbProperties: List<SectionForkDbPropDto> = emptyList(),
    val dbViews: List<SectionForkDbViewDto> = emptyList(),
    val dbValues: List<SectionForkDbValDto> = emptyList(),
    val assetHashes: List<String> = emptyList(),
    val error: String? = null
)

data class AssetTransferProgress(
    val assetHash: String,
    val fileName: String,
    val completedChunks: Int,
    val totalChunks: Int,
    val totalBytes: Long,
    val isCompleted: Boolean,
    val error: String? = null
) {
    val ratio: Double
        get() = if (totalChunks <= 0) (if (isCompleted) 1.0 else 0.0)
        else (completedChunks.toDouble() / totalChunks.toDouble()).coerceIn(0.0, 1.0)
}
