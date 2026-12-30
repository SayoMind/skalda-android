package com.skalda.core.p2p

import com.skalda.core.database.WorkspaceDatabase
import com.skalda.core.model.AssetMeta
import com.skalda.core.storage.AssetChunkManifest
import com.skalda.core.storage.AssetStore
import java.io.File
import java.security.MessageDigest
import java.util.Base64

/**
 * Chunked SHA-256 asset transfer service 100% bidirectional wire-compatible with Windows `P2PChunkSyncService.cs`:
 * - Supports both Android 64 KB `chunkHashes` manifests and Windows 256 KB `chunks` manifests.
 * - Verifies every chunk's SHA-256 and length plus the final assembled file SHA-256 before committing to `AssetStore`.
 */
class P2PChunkSyncService(
    private val db: WorkspaceDatabase,
    private val assetStore: AssetStore
) {
    companion object {
        const val MAX_CHUNK_PAYLOAD_BYTES = 512 * 1024
        const val MAX_ASSET_BYTES = 128L * 1024L * 1024L
        const val MAX_CHUNK_COUNT = 4096
        const val EMPTY_FILE_SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"

        fun isValidSha256Hex(hash: String?): Boolean {
            if (hash == null || hash.length != 64) return false
            for (ch in hash) {
                val ok = (ch in '0'..'9') || (ch in 'a'..'f') || (ch in 'A'..'F')
                if (!ok) return false
            }
            return true
        }
    }

    fun hasLocalAsset(assetHash: String): Boolean = verifyLocalAsset(assetHash)

    fun handleManifestRequest(req: ChunkManifestRequestPayload): ChunkManifestResponsePayload {
        if (!isValidSha256Hex(req.assetHash)) {
            return ChunkManifestResponsePayload(req.assetHash, found = false)
        }
        val hash = req.assetHash.lowercase()
        val manifest = assetStore.buildChunkManifest(hash)
            ?: return ChunkManifestResponsePayload(hash, found = false)
        val meta = queryAssetMeta(hash)
        val ext = meta?.ext ?: assetStore.findAssetFile(hash)?.extension ?: "bin"
        return ChunkManifestResponsePayload(
            assetHash = hash,
            found = true,
            manifest = manifest,
            ext = ext,
            mime = meta?.mime ?: guessMimeFromExt(ext),
            originalName = meta?.originalName ?: "$hash.$ext"
        )
    }

    fun handleChunkDataRequest(req: ChunkDataRequestPayload): ChunkDataResponsePayload {
        if (!isValidSha256Hex(req.assetHash) || req.chunkIndex < 0) {
            return ChunkDataResponsePayload(req.assetHash, req.chunkIndex, found = false)
        }
        val hash = req.assetHash.lowercase()
        val pair = assetStore.readChunk(hash, req.chunkIndex)
            ?: return ChunkDataResponsePayload(hash, req.chunkIndex, found = false)
        val (chunk, sha) = pair
        if (chunk.isEmpty() || chunk.size > MAX_CHUNK_PAYLOAD_BYTES) {
            return ChunkDataResponsePayload(hash, req.chunkIndex, found = false)
        }
        return ChunkDataResponsePayload(
            assetHash = hash,
            chunkIndex = req.chunkIndex,
            found = true,
            dataBase64 = Base64.getEncoder().encodeToString(chunk),
            sha256 = sha
        )
    }

    suspend fun syncAsset(
        assetHash: String,
        requestManifest: suspend (ChunkManifestRequestPayload) -> ChunkManifestResponsePayload,
        requestChunk: suspend (ChunkDataRequestPayload) -> ChunkDataResponsePayload,
        onProgress: (AssetTransferProgress) -> Unit = {}
    ): AssetMeta? {
        if (!isValidSha256Hex(assetHash)) return null
        val hash = assetHash.lowercase()
        val existingMeta = queryAssetMeta(hash)
        if (verifyLocalAsset(hash)) {
            val size = existingMeta?.size ?: assetStore.findAssetFile(hash)?.length() ?: 0L
            onProgress(AssetTransferProgress(hash, existingMeta?.originalName ?: hash.take(12), 1, 1, size, isCompleted = true))
            return existingMeta ?: AssetMeta(hash, "bin", "application/octet-stream", size, hash, System.currentTimeMillis())
        }

        val manifestResp = requestManifest(ChunkManifestRequestPayload(hash))
        val manifest: AssetChunkManifest = manifestResp.manifest
            ?: return null.also {
                onProgress(AssetTransferProgress(hash, hash.take(12), 0, 0, 0L, isCompleted = false, error = "Manifest not found"))
            }
        if (!manifestResp.found) return null

        val entries = manifest.resolvedEntries()
        val totalChunks = entries.size
        if (manifest.totalSize < 0L || manifest.totalSize > MAX_ASSET_BYTES) {
            onProgress(AssetTransferProgress(hash, hash.take(12), 0, totalChunks, manifest.totalSize, false, "Asset size exceeds limit"))
            return null
        }
        val isZeroByteAsset = manifest.totalSize == 0L && totalChunks == 0 &&
            hash.equals(EMPTY_FILE_SHA256, ignoreCase = true)
        if (!isZeroByteAsset && (totalChunks <= 0 || totalChunks > MAX_CHUNK_COUNT)) {
            onProgress(AssetTransferProgress(hash, hash.take(12), 0, totalChunks, manifest.totalSize, false, "Invalid chunk count"))
            return null
        }
        var declaredChunkSum = 0L
        var hasDeclaredLengths = true
        for (c in entries) {
            if (c.length < 0 || c.length > MAX_CHUNK_PAYLOAD_BYTES) {
                onProgress(AssetTransferProgress(hash, hash.take(12), 0, totalChunks, manifest.totalSize, false, "Invalid chunk length"))
                return null
            }
            if (c.length == 0) hasDeclaredLengths = false
            declaredChunkSum += c.length
            if (declaredChunkSum > MAX_ASSET_BYTES) {
                onProgress(AssetTransferProgress(hash, hash.take(12), 0, totalChunks, manifest.totalSize, false, "Chunk sum exceeds limit"))
                return null
            }
        }
        if (hasDeclaredLengths && manifest.totalSize > 0L && declaredChunkSum != manifest.totalSize) {
            onProgress(AssetTransferProgress(hash, hash.take(12), 0, totalChunks, manifest.totalSize, false, "Manifest TotalSize mismatch"))
            return null
        }

        val ext = (manifestResp.ext ?: manifestResp.originalName?.substringAfterLast('.', "") ?: "bin")
            .trimStart('.').lowercase().takeIf { it.matches(Regex("[a-z0-9]{1,16}")) } ?: "bin"
        val rawName = File(manifestResp.originalName ?: "$hash.$ext").name.ifBlank { "$hash.$ext" }
        val originalName = if (rawName.contains('.') && rawName.substringAfterLast('.').isNotBlank()) {
            rawName
        } else {
            "$rawName.$ext"
        }
        val mime = manifestResp.mime?.takeIf { it.isNotBlank() } ?: guessMimeFromExt(ext)

        onProgress(AssetTransferProgress(hash, originalName, 0, totalChunks, manifest.totalSize, isCompleted = false))

        assetStore.assetsDir.mkdirs()
        val tempFile = File.createTempFile("p2p-sync-", ".tmp", assetStore.assetsDir)
        try {
            val fullDigest = MessageDigest.getInstance("SHA-256")
            var totalWritten = 0L
            tempFile.outputStream().buffered().use { fileOut ->
                for (i in 0 until totalChunks) {
                    val expectedEntry = entries[i]
                    val chunkResp = requestChunk(ChunkDataRequestPayload(hash, i))
                    if (!chunkResp.found || chunkResp.dataBase64.isNullOrEmpty()) {
                        onProgress(AssetTransferProgress(hash, originalName, i, totalChunks, manifest.totalSize, false, "Missing chunk $i"))
                        return null
                    }
                    val bytes = P2PChunkVerifier.verifyChunk(chunkResp.dataBase64, expectedEntry.sha256)
                    if (bytes == null || bytes.size > MAX_CHUNK_PAYLOAD_BYTES || (expectedEntry.length > 0 && bytes.size != expectedEntry.length)) {
                        onProgress(AssetTransferProgress(hash, originalName, i, totalChunks, manifest.totalSize, false, "SHA-256 or size mismatch on chunk $i"))
                        return null
                    }
                    totalWritten += bytes.size
                    if (totalWritten > MAX_ASSET_BYTES || (manifest.totalSize > 0L && totalWritten > manifest.totalSize)) {
                        onProgress(AssetTransferProgress(hash, originalName, i, totalChunks, manifest.totalSize, false, "Written bytes exceed declared size"))
                        return null
                    }
                    fullDigest.update(bytes)
                    fileOut.write(bytes)
                    onProgress(AssetTransferProgress(hash, originalName, i + 1, totalChunks, manifest.totalSize, isCompleted = false))
                }
                fileOut.flush()
            }

            val actualFullSha = fullDigest.digest().joinToString("") { "%02x".format(it) }
            if (!actualFullSha.equals(hash, ignoreCase = true)) {
                onProgress(AssetTransferProgress(hash, originalName, totalChunks, totalChunks, manifest.totalSize, false, "Full asset SHA-256 mismatch"))
                return null
            }

            val storedMeta = tempFile.inputStream().buffered().use { inp ->
                assetStore.storeStream(inp, originalName, mime)
            }
            db.upsertAssetMeta(storedMeta)
            onProgress(AssetTransferProgress(hash, originalName, totalChunks, totalChunks, storedMeta.size, isCompleted = true))
            return storedMeta
        } finally {
            runCatching { if (tempFile.exists()) tempFile.delete() }
        }
    }

    fun verifyLocalAsset(expectedHash: String): Boolean {
        if (!isValidSha256Hex(expectedHash)) return false
        val normalized = expectedHash.lowercase()
        val file = assetStore.findAssetFile(normalized) ?: return false
        if (!file.exists() || !file.isFile) return false
        val len = file.length()
        if (len <= 0L && !normalized.equals(EMPTY_FILE_SHA256, ignoreCase = true)) return false
        val recordedMeta = runCatching { queryAssetMeta(normalized) }.getOrNull()
        if (recordedMeta != null && recordedMeta.size > 0L && len != recordedMeta.size) return false
        val actual = runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { inp ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val r = inp.read(buf)
                    if (r <= 0) break
                    digest.update(buf, 0, r)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }.getOrNull() ?: return false
        return actual.equals(normalized, ignoreCase = true)
    }

    private fun guessMimeFromExt(ext: String): String = when (ext.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "svg" -> "image/svg+xml"
        "pdf" -> "application/pdf"
        "md" -> "text/markdown"
        else -> "application/octet-stream"
    }

    private fun queryAssetMeta(hash: String): AssetMeta? =
        db.driver.query(
            "SELECT hash, ext, mime, size, original_name, created_at FROM assets WHERE hash = ?",
            arrayOf(hash)
        ) { r ->
            AssetMeta(
                hash = r.getString(0) ?: hash,
                ext = r.getString(1) ?: "bin",
                mime = r.getString(2) ?: "application/octet-stream",
                size = r.getLong(3),
                originalName = r.getString(4) ?: hash,
                createdAt = r.getLong(5)
            )
        }.firstOrNull()
}
