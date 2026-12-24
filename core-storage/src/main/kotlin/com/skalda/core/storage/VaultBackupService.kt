package com.skalda.core.storage

import com.skalda.core.database.WorkspaceDatabase
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@Serializable
data class BackupManifest(
    val formatVersion: Int = 1,
    val createdAtUtcMs: Long,
    val schemaVersion: Int,
    val files: Map<String, String> // relativePath -> sha256Hex
)

data class BackupProgress(
    val phase: String,
    val completed: Int,
    val total: Int
)

/**
 * Hot online backup and integrity-verified restore for `.skalda.zip` archives.
 */
object VaultBackupService {
    private const val MAX_UNPACKED_BYTES = 16L * 1024 * 1024 * 1024
    private const val MAX_ENTRIES = 500_000
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    fun exportBackup(
        vaultRoot: File,
        db: WorkspaceDatabase,
        output: OutputStream,
        onProgress: (BackupProgress) -> Unit = {}
    ): BackupManifest {
        val stageDir = File(vaultRoot, ".backup-stage-${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            onProgress(BackupProgress("checkpoint", 0, 1))
            val stagedDb = File(stageDir, "skalda.db")
            db.driver.checkpointWalTruncate()
            db.driver.vacuumInto(stagedDb.absolutePath)

            val entries = mutableListOf<Pair<String, File>>()
            entries.add("skalda.db" to stagedDb)
            val vaultJson = File(vaultRoot, "vault.json")
            if (vaultJson.exists()) entries.add("vault.json" to vaultJson)

            val assetsDir = File(vaultRoot, "assets")
            if (assetsDir.exists()) {
                assetsDir.walkTopDown().filter { it.isFile }.forEach { f ->
                    val rel = "assets/" + f.relativeTo(assetsDir).invariantSeparatorsPath
                    entries.add(rel to f)
                }
            }

            val hashes = linkedMapOf<String, String>()
            ZipOutputStream(output).use { zos ->
                entries.forEachIndexed { idx, (relPath, file) ->
                    onProgress(BackupProgress("packing", idx + 1, entries.size))
                    zos.putNextEntry(ZipEntry(relPath))
                    val digest = MessageDigest.getInstance("SHA-256")
                    file.inputStream().use { input ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            digest.update(buf, 0, r)
                            zos.write(buf, 0, r)
                        }
                    }
                    zos.closeEntry()
                    hashes[relPath] = digest.digest().joinToString("") { "%02x".format(it) }
                }
                val manifest = BackupManifest(
                    formatVersion = 1,
                    createdAtUtcMs = System.currentTimeMillis(),
                    schemaVersion = 4,
                    files = hashes
                )
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write(json.encodeToString(manifest).toByteArray(Charsets.UTF_8))
                zos.closeEntry()
                return manifest
            }
        } finally {
            stageDir.deleteRecursively()
        }
    }

    fun restoreBackup(
        input: InputStream,
        targetVaultRoot: File,
        onProgress: (BackupProgress) -> Unit = {}
    ): BackupManifest {
        val tempExtract = File(targetVaultRoot.parentFile ?: targetVaultRoot, ".restore-${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            var totalBytes = 0L
            var entryCount = 0
            val actualHashes = mutableMapOf<String, String>()
            var manifest: BackupManifest? = null

            ZipInputStream(input).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entryCount++
                    if (entryCount > MAX_ENTRIES) throw SecurityException("Archive exceeds max entry limit")
                    val name = entry.name.replace('\\', '/')
                    if (name.startsWith("/") || name.contains("..")) {
                        throw SecurityException("Unsafe zip path: $name")
                    }
                    if (entry.isDirectory) continue

                    if (name == "manifest.json") {
                        val bytes = zis.readBytes()
                        manifest = json.decodeFromString<BackupManifest>(bytes.toString(Charsets.UTF_8))
                    } else {
                        val outFile = File(tempExtract, name)
                        val canonicalRoot = tempExtract.canonicalPath
                        if (!outFile.canonicalPath.startsWith(canonicalRoot)) {
                            throw SecurityException("Zip-slip attempt: $name")
                        }
                        outFile.parentFile?.mkdirs()
                        val digest = MessageDigest.getInstance("SHA-256")
                        outFile.outputStream().use { out ->
                            val buf = ByteArray(32 * 1024)
                            while (true) {
                                val r = zis.read(buf)
                                if (r <= 0) break
                                totalBytes += r
                                if (totalBytes > MAX_UNPACKED_BYTES) throw SecurityException("Archive exceeds max size")
                                digest.update(buf, 0, r)
                                out.write(buf, 0, r)
                            }
                        }
                        actualHashes[name] = digest.digest().joinToString("") { "%02x".format(it) }
                    }
                    onProgress(BackupProgress("extracting", entryCount, entryCount))
                }
            }

            val verifiedManifest = manifest ?: throw IllegalArgumentException("Missing manifest.json in .skalda.zip")
            for ((path, expectedSha) in verifiedManifest.files) {
                val actualSha = actualHashes[path]
                    ?: throw SecurityException("Missing expected file in archive: $path")
                if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                    throw SecurityException("SHA-256 mismatch for $path (expected $expectedSha, got $actualSha)")
                }
            }

            targetVaultRoot.mkdirs()
            // Remove stale WAL/SHM sidecars before replacing skalda.db so SQLite never replays old WAL frames over the restored DB
            listOf("skalda.db-wal", "skalda.db-shm", "skalda.db-journal").forEach { sidecar ->
                File(targetVaultRoot, sidecar).takeIf { it.exists() }?.delete()
            }
            tempExtract.listFiles()?.forEach { child ->
                val dest = File(targetVaultRoot, child.name)
                if (dest.exists()) dest.deleteRecursively()
                if (!child.renameTo(dest)) {
                    child.copyRecursively(dest, overwrite = true)
                    child.deleteRecursively()
                }
            }
            return verifiedManifest
        } finally {
            tempExtract.deleteRecursively()
        }
    }
}
