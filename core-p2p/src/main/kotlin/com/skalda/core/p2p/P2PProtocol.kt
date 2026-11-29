package com.skalda.core.p2p

import com.skalda.core.storage.AssetChunkManifest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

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
    const val PRESENCE_UPDATE = 30
    const val CHUNK_MANIFEST_REQUEST = 40
    const val CHUNK_MANIFEST_RESPONSE = 41
    const val CHUNK_DATA_REQUEST = 42
    const val CHUNK_DATA_RESPONSE = 43
    const val KICK_REVOKE = 50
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
    AD_DOMAIN_OR_GROUP(1)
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

@Serializable
data class SharePolicy(
    val sectionPageId: String,
    val sectionTitle: String,
    val admissionMode: Int = ShareAdmissionMode.MANUAL_APPROVAL.wireValue,
    val defaultAccess: Int = ShareAccessLevel.READ_ONLY.wireValue,
    val allowedDomain: String? = null,
    val allowedGroup: String? = null,
    val approvedPeers: MutableMap<String, Int> = mutableMapOf()
)

@Serializable
data class DiscoveredPeer(
    val peerId: String,
    val displayName: String,
    val domainAccount: String? = null,
    val host: String,
    val port: Int,
    val keyFingerprint: String,
    val sharedSectionIds: List<String> = emptyList(),
    val lastSeenUtcMs: Long = System.currentTimeMillis()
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
    val baseColorHex: String = "#60A5FA",
    val updatedAtUtcMs: Long = System.currentTimeMillis()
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
