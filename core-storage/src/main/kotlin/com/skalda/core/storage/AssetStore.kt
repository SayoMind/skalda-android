package com.skalda.core.storage

import com.skalda.core.model.AssetMeta
import kotlinx.serialization.Serializable
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

@Serializable
data class AssetChunkEntry(
    val index: Int,
    val offset: Long,
    val length: Int,
    val sha256: String
)

/**
 * Chunk manifest 100% bidirectional wire-compatible with Windows `AssetChunkManifest`:
 * - Android generates 64 KB chunks (`chunkHashes` + `chunks`), Windows generates 256 KB chunks (`chunks` + `chunkHashes`).
 * - `resolvedEntries()` accepts either representation seamlessly so both 64 KB and 256 KB manifests verify cleanly.
 */
@Serializable
data class AssetChunkManifest(
    val version: Int = 1,
    val assetHash: String = "",
    val chunkSize: Int = AssetStore.CHUNK_SIZE,
    val totalSize: Long = 0L,
    val chunkHashes: List<String> = emptyList(),
    val chunks: List<AssetChunkEntry> = emptyList(),
    val indexedAtMs: Long = 0L
) {
    fun resolvedEntries(): List<AssetChunkEntry> {
        if (chunks.isNotEmpty()) {
            return chunks.map { it.copy(sha256 = it.sha256.lowercase()) }
        }
        val effSize = if (chunkSize > 0) chunkSize else AssetStore.CHUNK_SIZE
        return chunkHashes.mapIndexed { idx, hash ->
            val offset = idx.toLong() * effSize
            val rem = if (totalSize > offset) totalSize - offset else 0L
            val len = if (totalSize > 0L) minOf(effSize.toLong(), rem).toInt() else 0
            AssetChunkEntry(
                index = idx,
                offset = offset,
                length = len,
                sha256 = hash.lowercase()
            )
        }
    }

    fun resolvedChunkHashes(): List<String> =
        if (chunkHashes.isNotEmpty()) chunkHashes.map { it.lowercase() }
        else chunks.map { it.sha256.lowercase() }
}

/**
 * Content-addressed asset store (`assets/<ab>/<sha256>.ext`) with 64 KB chunking
 * compatible with Skalda Windows (`Skalda.Core/Assets/`).
 */
class AssetStore(private val vaultRoot: File) {
    companion object {
        const val CHUNK_SIZE = 64 * 1024
        const val REFERENCE_PREFIX = "asset:"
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
        if (!isValidOnDisk(target, hash, totalBytes)) {
            if (target.exists()) {
                target.delete()
            }
            if (!tempFile.renameTo(target)) {
                tempFile.copyTo(target, overwrite = true)
                tempFile.delete()
            }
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

    private fun isValidOnDisk(file: File, expectedHash: String, expectedSize: Long): Boolean {
        return runCatching {
            if (!file.exists() || !file.isFile) return false
            if (file.length() != expectedSize) return false
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { inp ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val r = inp.read(buf)
                    if (r <= 0) break
                    md.update(buf, 0, r)
                }
            }
            val actual = md.digest().joinToString("") { "%02x".format(it) }
            actual.equals(expectedHash, ignoreCase = true)
        }.getOrDefault(false)
    }

    fun assetFile(hash: String, ext: String): File {
        val normalized = hash.lowercase()
        val prefix = normalized.take(2).ifEmpty { "00" }
        val cleanExt = ext.trimStart('.').ifEmpty { "bin" }
        return File(File(assetsDir, prefix), "$normalized.$cleanExt")
    }

    fun findAssetFile(hash: String): File? {
        val normalized = hash.trim().lowercase()
        if (normalized.length < 2) return null
        val prefixDir = File(assetsDir, normalized.take(2))
        if (!prefixDir.exists()) return null
        return prefixDir.listFiles()?.firstOrNull {
            it.isFile &&
                it.name.startsWith("$normalized.", ignoreCase = true) &&
                !it.name.endsWith(".chunks.json", ignoreCase = true) &&
                !it.name.endsWith(".tmp", ignoreCase = true)
        }
    }

    fun buildChunkManifest(hash: String, chunkSize: Int = CHUNK_SIZE): AssetChunkManifest? {
        val normalized = hash.lowercase()
        val file = findAssetFile(normalized) ?: return null
        val effSize = if (chunkSize > 0) chunkSize else CHUNK_SIZE
        val chunkHashes = mutableListOf<String>()
        val entries = mutableListOf<AssetChunkEntry>()
        val buf = ByteArray(effSize)
        var offset = 0L
        var index = 0
        file.inputStream().use { input ->
            while (true) {
                val read = readExactOrEof(input, buf, effSize)
                if (read <= 0) break
                val chunkHash = MessageDigest.getInstance("SHA-256")
                    .digest(buf.copyOfRange(0, read))
                    .joinToString("") { "%02x".format(it) }
                chunkHashes.add(chunkHash)
                entries.add(AssetChunkEntry(index++, offset, read, chunkHash))
                offset += read
            }
        }
        return AssetChunkManifest(
            version = 1,
            assetHash = normalized,
            chunkSize = effSize,
            totalSize = file.length(),
            chunkHashes = chunkHashes,
            chunks = entries,
            indexedAtMs = System.currentTimeMillis()
        )
    }

    fun readChunk(hash: String, chunkIndex: Int, chunkSize: Int = CHUNK_SIZE): Pair<ByteArray, String>? {
        if (chunkIndex < 0) return null
        val file = findAssetFile(hash.lowercase()) ?: return null
        val effSize = if (chunkSize > 0) chunkSize else CHUNK_SIZE
        val offset = chunkIndex.toLong() * effSize
        if (offset >= file.length()) return null
        file.inputStream().use { input ->
            skipExact(input, offset)
            val buf = ByteArray(effSize)
            val read = readExactOrEof(input, buf, effSize)
            if (read <= 0) return null
            val slice = buf.copyOfRange(0, read)
            val sha = MessageDigest.getInstance("SHA-256").digest(slice).joinToString("") { "%02x".format(it) }
            return slice to sha
        }
    }

    private fun readExactOrEof(input: InputStream, buf: ByteArray, count: Int): Int {
        var total = 0
        while (total < count) {
            val r = input.read(buf, total, count - total)
            if (r <= 0) break
            total += r
        }
        return total
    }

    private fun skipExact(input: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val scratch = ByteArray(8192)
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val read = input.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
                if (read <= 0) break
                remaining -= read
            }
        }
    }
}
