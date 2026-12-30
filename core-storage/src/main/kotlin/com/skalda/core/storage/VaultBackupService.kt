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
        val parent = targetVaultRoot.absoluteFile.parentFile
        parent.mkdirs()
        val tempExtract = java.nio.file.Files.createTempDirectory(parent.toPath(), ".restore-").toFile()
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
                        require(manifest == null) { "Duplicate manifest" }
                        val bytes = zis.readBytes()
                        manifest = json.decodeFromString<BackupManifest>(bytes.toString(Charsets.UTF_8))
                    } else {
                        require(name == "skalda.db" || name == "vault.json" || name.startsWith("assets/")) {
                            "Unsupported backup entry"
                        }
                        val outFile = File(tempExtract, name)
                        require(!outFile.exists()) { "Duplicate backup entry" }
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

            require(verifiedManifest.formatVersion == 1 && verifiedManifest.files.keys == actualHashes.keys) {
                "Unsupported or incomplete backup manifest"
            }
            val header = File(tempExtract, "skalda.db").inputStream().use { input ->
                ByteArray(16).also { java.io.DataInputStream(input).readFully(it) }
            }
            require(header.decodeToString() == "SQLite format 3\u0000") { "Invalid database header" }

            // Keep the original database, sidecars and assets together until the whole replacement succeeds.
            targetVaultRoot.mkdirs()
            val rollback = java.nio.file.Files.createTempDirectory(parent.toPath(), ".previous-").toFile()
            val installed = mutableListOf<File>()
            val staged = requireNotNull(tempExtract.listFiles())
            val names = staged.map { it.name } + listOf("skalda.db-wal", "skalda.db-shm", "skalda.db-journal")
            try {
                for (name in names) {
                    val original = File(targetVaultRoot, name)
                    if (original.exists()) check(original.renameTo(File(rollback, name))) { "Cannot stage $name" }
                }
                for (child in staged) {
                    val dest = File(targetVaultRoot, child.name)
                    check(child.renameTo(dest)) { "Cannot install ${child.name}" }
                    installed.add(dest)
                }
            } catch (failure: Exception) {
                installed.forEach { it.deleteRecursively() }
                rollback.listFiles()?.forEach { old ->
                    if (!old.renameTo(File(targetVaultRoot, old.name))) {
                        failure.addSuppressed(IllegalStateException("Previous ${old.name} retained in ${rollback.name}"))
                    }
                }
                rollback.delete()
                throw failure
            }
            rollback.deleteRecursively()
            return verifiedManifest
        } finally {
            tempExtract.deleteRecursively()
        }
    }
}
