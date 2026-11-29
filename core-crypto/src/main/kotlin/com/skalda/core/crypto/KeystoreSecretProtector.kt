package com.skalda.core.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Keystore-backed AES-256-GCM protector for Ed25519 private seeds and SMB credentials.
 */
class KeystoreSecretProtector(private val context: Context) {
    private val keyAlias = "skalda_profile_master_key_v1"
    private val keystoreType = "AndroidKeyStore"

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(keystoreType).apply { load(null) }
        val existing = ks.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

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
        return generator.generateKey()
    }

    fun protectSeed(profileId: String, seed: ByteArray) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(seed)
        val dir = File(context.filesDir, "secrets").apply { mkdirs() }
        val outFile = File(dir, "$profileId.key")
        outFile.writeBytes(byteArrayOf(iv.size.toByte()) + iv + encrypted)
    }

    fun unprotectSeed(profileId: String): ByteArray? {
        val file = File(File(context.filesDir, "secrets"), "$profileId.key")
        if (!file.exists()) return null
        val data = file.readBytes()
        if (data.isEmpty()) return null
        val ivLen = data[0].toInt() and 0xFF
        if (data.size <= 1 + ivLen) return null
        val iv = data.copyOfRange(1, 1 + ivLen)
        val ciphertext = data.copyOfRange(1 + ivLen, data.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(ciphertext)
    }

    fun deleteSeed(profileId: String) {
        File(File(context.filesDir, "secrets"), "$profileId.key").delete()
    }
}
