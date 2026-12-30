package com.skalda.feature.workspace

import com.skalda.core.crypto.Ed25519Engine
import com.skalda.core.crypto.KeystoreSecretProtector
import com.skalda.core.crypto.PasswordHasher
import com.skalda.core.model.UserProfile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
private data class ProfilesFile(
    val activeProfileId: String? = null,
    val profiles: List<UserProfile> = emptyList()
)

/**
 * Persists local profiles (`profiles.json`) and manages Ed25519 keypairs via `KeystoreSecretProtector`.
 * Any created local profile immediately receives a valid Ed25519 keypair and unlocks P2P without restart.
 */
class ProfileStore(
    private val file: File,
    private val protector: KeystoreSecretProtector
) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    fun loadAll(): Pair<String?, List<UserProfile>> {
        if (!file.exists()) return null to emptyList()
        return runCatching {
            val parsed = json.decodeFromString<ProfilesFile>(file.readText())
            parsed.activeProfileId to parsed.profiles
        }.getOrElse { null to emptyList() }
    }

    fun saveAll(activeProfileId: String?, profiles: List<UserProfile>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(json.encodeToString(ProfilesFile(activeProfileId, profiles)))
        java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }

    fun createLocalProfile(
        displayName: String,
        avatarEmoji: String = "🦊",
        pin: String? = null
    ): Pair<UserProfile, ByteArray> {
        val id = "local_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val kp = Ed25519Engine.generateKeyPair()
        protector.protectSeed(id, kp.privateSeed)
        val profile = UserProfile(
            id = id,
            displayName = displayName.trim().ifBlank { "Skalda User" },
            avatarEmoji = avatarEmoji.ifBlank { "🦊" },
            publicKeyBase64 = kp.publicKeyBase64,
            keyFingerprint = kp.keyFingerprint.take(16),
            pinHash = pin?.takeIf { it.length >= 4 }?.let { PasswordHasher.hash(it) }
        )
        val (_, existing) = loadAll()
        saveAll(profile.id, existing + profile)
        return profile to kp.privateSeed
    }

    fun loadOrRegenerateSeed(profile: UserProfile): Pair<UserProfile, ByteArray> {
        val existingSeed = protector.unprotectSeed(profile.id)
        if (existingSeed != null && existingSeed.size == 32) {
            val kp = Ed25519Engine.fromPrivateSeed(existingSeed)
            val normalized = profile.copy(
                publicKeyBase64 = kp.publicKeyBase64,
                keyFingerprint = kp.keyFingerprint.take(16)
            )
            return normalized to existingSeed
        }
        val kp = Ed25519Engine.generateKeyPair()
        protector.protectSeed(profile.id, kp.privateSeed)
        val updated = profile.copy(
            publicKeyBase64 = kp.publicKeyBase64,
            keyFingerprint = kp.keyFingerprint.take(16)
        )
        val (activeId, existing) = loadAll()
        val nextList = existing.map { if (it.id == updated.id) updated else it }
            .ifEmpty { listOf(updated) }
        saveAll(activeId ?: updated.id, nextList)
        return updated to kp.privateSeed
    }

    fun updateProfile(updated: UserProfile) {
        val (activeId, existing) = loadAll()
        val next = existing.map { if (it.id == updated.id) updated else it }
        saveAll(activeId, next)
    }

    fun setActiveProfile(profileId: String?) {
        val (_, existing) = loadAll()
        saveAll(profileId, existing)
    }
}
