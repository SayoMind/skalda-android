package com.skalda.core.storage

import com.skalda.core.model.AssetMeta
import kotlinx.serialization.Serializable
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

@Serializable
data class AssetChunkManifest(
    val assetHash: String,
    val chunkSize: Int,
    val totalSize: Long,
    val chunkHashes: List<String>
)

/**
 * Content-addressed asset store (`assets/<ab>/<sha256>.ext`) with 64 KB chunking
 * compatible with Skalda Windows (`Skalda.Core/Assets/`).
 */
class AssetStore(private val vaultRoot: File) {
    companion object {
        const val CHUNK_SIZE = 64 * 1024
    }

    val assetsDir: File = File(vaultRoot, "assets")

    fun storeStream(input: InputStream, originalName: String, mime: String): AssetMeta {
        assetsDir.mkdirs()
        val tempFile = File.createTempFile("asset-", ".tmp", assetsDir)
        val digest = MessageDigest.getInstance("SHA-256")
        var totalBytes = 0L
        tempFile.outputStream().use { out ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
                out.write(buf, 0, read)
                totalBytes += read
            }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        val ext = originalName.substringAfterLast('.', "").lowercase().let { if (it.isEmpty()) "bin" else it }
        val target = assetFile(hash, ext)
        target.parentFile?.mkdirs()
        if (!target.exists()) {
            tempFile.renameTo(target)
        } else {
            tempFile.delete()
        }
        return AssetMeta(
            hash = hash,
            ext = ext,
            mime = mime,
            size = totalBytes,
            originalName = originalName,
            createdAt = System.currentTimeMillis()
        )
    }

    fun assetFile(hash: String, ext: String): File {
        val prefix = hash.take(2).ifEmpty { "00" }
        val cleanExt = ext.trimStart('.').ifEmpty { "bin" }
        return File(File(assetsDir, prefix), "$hash.$cleanExt")
    }

    fun findAssetFile(hash: String): File? {
        val prefixDir = File(assetsDir, hash.take(2))
        if (!prefixDir.exists()) return null
        return prefixDir.listFiles()?.firstOrNull { it.name.startsWith("$hash.") }
    }

    fun buildChunkManifest(hash: String): AssetChunkManifest? {
        val file = findAssetFile(hash) ?: return null
        val chunkHashes = mutableListOf<String>()
        val buf = ByteArray(CHUNK_SIZE)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                val chunkHash = MessageDigest.getInstance("SHA-256")
                    .digest(buf.copyOfRange(0, read))
                    .joinToString("") { "%02x".format(it) }
                chunkHashes.add(chunkHash)
            }
        }
        return AssetChunkManifest(
            assetHash = hash,
            chunkSize = CHUNK_SIZE,
            totalSize = file.length(),
            chunkHashes = chunkHashes
        )
    }

    fun readChunk(hash: String, chunkIndex: Int): Pair<ByteArray, String>? {
        val file = findAssetFile(hash) ?: return null
        val offset = chunkIndex.toLong() * CHUNK_SIZE
        if (offset >= file.length()) return null
        file.inputStream().use { input ->
            input.skip(offset)
            val buf = ByteArray(CHUNK_SIZE)
            val read = input.read(buf)
            if (read <= 0) return null
            val slice = buf.copyOfRange(0, read)
            val sha = MessageDigest.getInstance("SHA-256").digest(slice).joinToString("") { "%02x".format(it) }
            return slice to sha
        }
    }
}
