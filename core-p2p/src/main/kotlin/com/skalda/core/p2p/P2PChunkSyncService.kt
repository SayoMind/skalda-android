package com.skalda.core.p2p

import com.skalda.core.database.WorkspaceDatabase
import com.skalda.core.model.AssetMeta
import com.skalda.core.storage.AssetChunkManifest
import com.skalda.core.storage.AssetStore
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64

/**
 * Chunked SHA-256 asset transfer service compatible with Windows `P2PChunkSyncService.cs`.
 * Transfers 64 KB chunks, verifies every chunk SHA-256 and full-asset SHA-256 before committing.
 */
class P2PChunkSyncService(
    private val db: WorkspaceDatabase,
    private val assetStore: AssetStore
) {
    fun handleManifestRequest(req: ChunkManifestRequestPayload): ChunkManifestResponsePayload {
        val hash = req.assetHash.lowercase()
        val manifest = assetStore.buildChunkManifest(hash)
            ?: return ChunkManifestResponsePayload(hash, found = false)
        val meta = queryAssetMeta(hash)
        return ChunkManifestResponsePayload(
            assetHash = hash,
            found = true,
            manifest = manifest,
            ext = meta?.ext ?: assetStore.findAssetFile(hash)?.extension,
            mime = meta?.mime ?: "application/octet-stream",
            originalName = meta?.originalName ?: "$hash.${meta?.ext ?: "bin"}"
        )
    }

    fun handleChunkDataRequest(req: ChunkDataRequestPayload): ChunkDataResponsePayload {
        val hash = req.assetHash.lowercase()
        val pair = assetStore.readChunk(hash, req.chunkIndex)
            ?: return ChunkDataResponsePayload(hash, req.chunkIndex, found = false)
        val (chunk, sha) = pair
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

        val originalName = manifestResp.originalName ?: "$hash.${manifestResp.ext ?: "bin"}"
        val mime = manifestResp.mime ?: "application/octet-stream"
        val totalChunks = manifest.chunkHashes.size
        val assembled = ByteArrayOutputStream(manifest.totalSize.toInt().coerceAtLeast(0))

        for (i in 0 until totalChunks) {
            val expectedChunkSha = manifest.chunkHashes[i]
            val chunkResp = requestChunk(ChunkDataRequestPayload(hash, i))
            if (!chunkResp.found || chunkResp.dataBase64 == null) {
                onProgress(AssetTransferProgress(hash, originalName, i, totalChunks, manifest.totalSize, false, "Missing chunk $i"))
                return null
            }
            val bytes = P2PChunkVerifier.verifyChunk(chunkResp.dataBase64, expectedChunkSha)
            if (bytes == null) {
                onProgress(AssetTransferProgress(hash, originalName, i, totalChunks, manifest.totalSize, false, "SHA-256 mismatch on chunk $i"))
                return null
            }
            assembled.write(bytes)
            onProgress(AssetTransferProgress(hash, originalName, i + 1, totalChunks, manifest.totalSize, isCompleted = false))
        }

        val fullBytes = assembled.toByteArray()
        val actualFullSha = sha256Hex(fullBytes)
        if (!actualFullSha.equals(hash, ignoreCase = true)) {
            onProgress(AssetTransferProgress(hash, originalName, totalChunks, totalChunks, manifest.totalSize, false, "Full asset SHA-256 mismatch"))
            return null
        }

        val storedMeta = assetStore.storeStream(fullBytes.inputStream(), originalName, mime)
        db.upsertAssetMeta(storedMeta)
        onProgress(AssetTransferProgress(hash, originalName, totalChunks, totalChunks, storedMeta.size, isCompleted = true))
        return storedMeta
    }

    fun verifyLocalAsset(expectedHash: String): Boolean {
        val file = assetStore.findAssetFile(expectedHash.lowercase()) ?: return false
        if (!file.exists()) return false
        val actual = sha256Hex(file.readBytes())
        return actual.equals(expectedHash, ignoreCase = true)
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

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
