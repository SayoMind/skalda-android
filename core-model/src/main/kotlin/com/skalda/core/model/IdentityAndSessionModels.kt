package com.skalda.core.model

import kotlinx.serialization.Serializable

@Serializable
data class VaultInfo(
    val formatVersion: Int = 1,
    val name: String,
    val id: String
)

@Serializable
data class AssetMeta(
    val hash: String,
    val ext: String,
    val mime: String,
    val size: Long,
    val originalName: String,
    val createdAt: Long
)

@Serializable
data class SnapshotEntry(
    val id: String,
    val pageId: String,
    val createdAt: Long,
    val reason: String,
    val payload: ByteArray
)

enum class RevisionAction(val wireName: String) {
    CREATED("Created"),
    UPDATED("Updated"),
    MOVED("Moved"),
    DELETED("Deleted"),
    PROPERTY_CHANGED("PropertyChanged"),
    COMMENTED("Commented");

    companion object {
        fun fromWire(value: String): RevisionAction =
            entries.firstOrNull { it.wireName == value } ?: UPDATED
    }
}

@Serializable
data class RevisionEntry(
    val id: String,
    val pageId: String?,
    val blockId: String?,
    val action: RevisionAction,
    val authorId: String,
    val authorName: String,
    val authorDomain: String? = null,
    val authorKey: String? = null,
    val timestamp: Long,
    val groupStart: Long,
    val previousJson: String? = null,
    val newJson: String? = null,
    val signature: String? = null
)

@Serializable
data class CommentThread(
    val id: String,
    val pageId: String,
    val blockId: String,
    val startOffset: Int? = null,
    val endOffset: Int? = null,
    val quotedText: String? = null,
    val status: String = "open",
    val detached: Boolean = false,
    val createdAt: Long,
    val resolvedAt: Long? = null,
    val resolvedBy: String? = null
)

@Serializable
data class CommentItem(
    val id: String,
    val threadId: String,
    val parentId: String? = null,
    val authorId: String,
    val authorName: String,
    val authorDomain: String? = null,
    val body: String,
    val createdAt: Long,
    val editedAt: Long? = null,
    val deleted: Boolean = false
)

@Serializable
data class CommentReaction(
    val commentId: String,
    val authorId: String,
    val authorName: String,
    val emoji: String
)

enum class ProfileKind { LOCAL, DOMAIN }

@Serializable
data class UserProfile(
    val id: String,
    val kind: ProfileKind = ProfileKind.LOCAL,
    val displayName: String,
    val nickname: String = "",
    val avatarEmoji: String = "👤",
    val domainAccount: String? = null,
    val groups: List<String> = emptyList(),
    val publicKeyBase64: String,
    val keyFingerprint: String,
    val pinHash: String? = null,
    val biometricEnabled: Boolean = false
)

@Serializable
data class TabSessionState(
    val pageId: String,
    val scrollIndex: Int = 0,
    val scrollOffset: Int = 0,
    val activeDbViewId: String? = null
)

@Serializable
data class SessionState(
    val vaultId: String,
    val tabs: List<TabSessionState> = emptyList(),
    val activeTabIndex: Int = 0,
    val expandedPageIds: Set<String> = emptySet()
)

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class AuraMode { COVER, ACCENT, NEUTRAL }

@Serializable
data class ThemeSpec(
    val colors: List<String> = listOf("#356CA6"),
    val harmony: String = "analogous",
    val angle: Float = 135f,
    val spread: Float = 0.6f,
    val intensity: Float = 0.7f,
    val grain: Float = 0.022f,
    val zone: String = "frame"
)

@Serializable
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val auraMode: AuraMode = AuraMode.COVER,
    val useDynamicColor: Boolean = false,
    val disableTransparency: Boolean = false,
    val paperTextureEnabled: Boolean = true,
    val restoreSession: Boolean = true,
    val animationMultiplier: Float = 1.0f,
    val languageTag: String = "system",
    val appIcon: String = "paper",
    val activeTheme: ThemeSpec = ThemeSpec(),
    val activeProfileId: String? = null,
    val activeVaultPath: String? = null,
    val stylus: StylusSettings = StylusSettings()
)

@Serializable
data class SearchHit(
    val pageId: String,
    val blockId: String,
    val title: String,
    val snippet: String,
    val isDeleted: Boolean
)
