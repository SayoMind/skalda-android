package com.skalda.core.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Android Keystore-backed AES-256-GCM protector for Ed25519 private seeds and SMB credentials,
 * with resilient recovery and app-private fallback if AndroidKeyStore is unavailable or reset.
 */
class KeystoreSecretProtector(private val context: Context) {
    private val keyAlias = "skalda_profile_master_key_v1"
    private val keystoreType = "AndroidKeyStore"
    private val secretsDir: File get() = File(context.filesDir, "secrets").apply { mkdirs() }
    private val fallbackKeyFile: File get() = File(secretsDir, ".master_fallback.bin")

    private fun getOrCreateKeystoreKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance(keystoreType).apply { load(null) }
        val existing = ks.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return@runCatching existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, keystoreType)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        generator.generateKey()
    }.getOrNull()

    private fun getOrCreateFallbackKey(): SecretKey {
        val raw = if (fallbackKeyFile.exists() && fallbackKeyFile.length() == 32L) {
            fallbackKeyFile.readBytes()
        } else {
            ByteArray(32).also {
                SecureRandom().nextBytes(it)
                fallbackKeyFile.writeBytes(it)
            }
        }
        return SecretKeySpec(raw, "AES")
    }

    fun protectSeed(profileId: String, seed: ByteArray) {
        val ksKey = getOrCreateKeystoreKey()
        val (versionByte, key) = if (ksKey != null) {
            1.toByte() to ksKey
        } else {
            2.toByte() to getOrCreateFallbackKey()
        }
        val encrypted = runCatching { encryptWith(key, seed) }.getOrElse {
            val fb = getOrCreateFallbackKey()
            val payload = encryptWith(fb, seed)
            File(secretsDir, "$profileId.key").writeBytes(byteArrayOf(2.toByte()) + payload)
            return
        }
        File(secretsDir, "$profileId.key").writeBytes(byteArrayOf(versionByte) + encrypted)
    }

    fun unprotectSeed(profileId: String): ByteArray? {
        val file = File(secretsDir, "$profileId.key")
        if (!file.exists()) return null
        val data = runCatching { file.readBytes() }.getOrNull() ?: return null
        if (data.size < 2) return null

        return when (data[0].toInt()) {
            1 -> {
                val key = getOrCreateKeystoreKey() ?: return null
                runCatching { decryptWith(key, data, offset = 1) }.getOrNull()
            }
            2 -> {
                val key = getOrCreateFallbackKey()
                runCatching { decryptWith(key, data, offset = 1) }.getOrNull()
            }
            else -> {
                // Legacy v0 format: [ivLen][iv][ciphertext] encrypted with AndroidKeyStore
                val key = getOrCreateKeystoreKey() ?: return null
                runCatching { decryptWith(key, data, offset = 0) }.getOrNull()
            }
        }
    }

    private fun encryptWith(key: SecretKey, plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plain)
        return byteArrayOf(iv.size.toByte()) + iv + ciphertext
    }

    private fun decryptWith(key: SecretKey, data: ByteArray, offset: Int): ByteArray? {
        if (data.size <= offset) return null
        val ivLen = data[offset].toInt() and 0xFF
        val cipherStart = offset + 1 + ivLen
        if (ivLen == 0 || data.size <= cipherStart) return null
        val iv = data.copyOfRange(offset + 1, cipherStart)
        val ciphertext = data.copyOfRange(cipherStart, data.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        return cipher.doFinal(ciphertext)
    }

    fun deleteSeed(profileId: String) {
        File(secretsDir, "$profileId.key").delete()
    }
}
