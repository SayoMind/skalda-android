package com.skalda.core.storage

import com.skalda.core.database.SkaldaSqlDriver
import com.skalda.core.database.SqlRow
import com.skalda.core.database.WorkspaceDatabase
import com.skalda.core.model.BlockType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class StorageTestJdbcDriver(dbPath: String) : SkaldaSqlDriver {
    private val conn = DriverManager.getConnection("jdbc:sqlite:$dbPath").apply {
        createStatement().use {
            it.execute("PRAGMA journal_mode=WAL")
            it.execute("PRAGMA foreign_keys=ON")
        }
    }

    override fun exec(sql: String, args: Array<Any?>) {
        conn.prepareStatement(sql).use { ps ->
            args.forEachIndexed { i, arg -> ps.setObject(i + 1, arg) }
            ps.execute()
        }
    }

    override fun <T> query(sql: String, args: Array<Any?>, mapper: (SqlRow) -> T): List<T> {
        val list = mutableListOf<T>()
        conn.prepareStatement(sql).use { ps ->
            args.forEachIndexed { i, arg -> ps.setObject(i + 1, arg) }
            ps.executeQuery().use { rs ->
                val row = object : SqlRow {
                    override fun getString(index: Int): String? = rs.getString(index + 1)
                    override fun getLong(index: Int): Long = rs.getLong(index + 1)
                    override fun getDouble(index: Int): Double = rs.getDouble(index + 1)
                    override fun getBlob(index: Int): ByteArray? = rs.getBytes(index + 1)
                    override fun isNull(index: Int): Boolean = rs.getObject(index + 1) == null
                }
                while (rs.next()) list.add(mapper(row))
            }
        }
        return list
    }

    override fun scalarLong(sql: String, args: Array<Any?>): Long? =
        query(sql, args) { if (it.isNull(0)) null else it.getLong(0) }.firstOrNull()

    override fun scalarString(sql: String, args: Array<Any?>): String? =
        query(sql, args) { it.getString(0) }.firstOrNull()

    override fun <T> inTransaction(block: () -> T): T {
        conn.autoCommit = false
        return try {
            block().also { conn.commit() }
        } catch (t: Throwable) {
            conn.rollback()
            throw t
        } finally {
            conn.autoCommit = true
        }
    }

    override fun checkpointWalTruncate() {
        conn.createStatement().use { it.execute("PRAGMA wal_checkpoint(TRUNCATE)") }
    }

    override fun vacuumInto(destPath: String) {
        File(destPath).delete()
        exec("VACUUM INTO ?", arrayOf(destPath))
    }

    override fun close() = conn.close()
}

class VaultBackupAndMarkdownTest {
    @Test
    fun skaldaZip_roundTrip_and_sha256TamperDetection() {
        val vaultDir = Files.createTempDirectory("skalda-vault-").toFile()
        val restoreDir = Files.createTempDirectory("skalda-restore-").toFile()
        try {
            File(vaultDir, "vault.json").writeText("""{"formatVersion":1,"name":"Test","id":"v1"}""")
            val dbFile = File(vaultDir, "skalda.db")
            val zipBytes = ByteArrayOutputStream()
            StorageTestJdbcDriver(dbFile.absolutePath).use { driver ->
                val db = WorkspaceDatabase(driver)
                val page = db.createPage("Backup Page")
                db.insertBlock(page.id, type = BlockType.PARAGRAPH)
                val store = AssetStore(vaultDir)
                store.storeStream(ByteArrayInputStream("hello asset".toByteArray()), "note.txt", "text/plain")

                val manifest = VaultBackupService.exportBackup(vaultDir, db, zipBytes)
                assertTrue(manifest.files.containsKey("skalda.db"))
                assertTrue(manifest.files.containsKey("vault.json"))
            }

            // Restore succeeds
            VaultBackupService.restoreBackup(ByteArrayInputStream(zipBytes.toByteArray()), restoreDir)
            assertTrue(File(restoreDir, "skalda.db").exists())

            // Tamper with vault.json inside zip -> must throw SecurityException
            val tamperedBytes = ByteArrayOutputStream()
            ZipInputStream(ByteArrayInputStream(zipBytes.toByteArray())).use { zis ->
                ZipOutputStream(tamperedBytes).use { zos ->
                    while (true) {
                        val e = zis.nextEntry ?: break
                        zos.putNextEntry(ZipEntry(e.name))
                        if (e.name == "vault.json") {
                            zos.write("""{"formatVersion":1,"name":"HACKED","id":"v1"}""".toByteArray())
                        } else {
                            zos.write(zis.readBytes())
                        }
                        zos.closeEntry()
                    }
                }
            }
            var failed = false
            try {
                VaultBackupService.restoreBackup(ByteArrayInputStream(tamperedBytes.toByteArray()), restoreDir)
            } catch (_: SecurityException) {
                failed = true
            }
            assertTrue("Tampered archive must be rejected", failed)
        } finally {
            vaultDir.deleteRecursively()
            restoreDir.deleteRecursively()
        }
    }

    @Test
    fun markdown_importAndExport_preservesStructure() {
        val tempDb = File.createTempFile("skalda-md-", ".db").apply { deleteOnExit() }
        StorageTestJdbcDriver(tempDb.absolutePath).use { driver ->
            val db = WorkspaceDatabase(driver)
            val md = """
                ## Heading Two
                - [x] Done task
                ```kotlin
                println("Skalda")
                ```
            """.trimIndent()
            val page = MarkdownService.importMarkdown("MD Test", md, db)
            val exported = MarkdownService.exportPageMarkdown(page.id, db)
            assertEquals(3, db.getPageBlocks(page.id).size)
            assertTrue(exported.contains("## Heading Two"))
            assertTrue(exported.contains("- [x] Done task"))
            assertTrue(exported.contains("println(\"Skalda\")"))
        }
    }

    @Test
    fun restoreBackup_cleansStaleWalAndShmSidecars() {
        val vaultDir = Files.createTempDirectory("skalda-wal-src-").toFile()
        val restoreDir = Files.createTempDirectory("skalda-wal-dst-").toFile()
        try {
            File(vaultDir, "vault.json").writeText("""{"formatVersion":1,"name":"Test","id":"v1"}""")
            val dbFile = File(vaultDir, "skalda.db")
            val zipBytes = ByteArrayOutputStream()
            StorageTestJdbcDriver(dbFile.absolutePath).use { driver ->
                val db = WorkspaceDatabase(driver)
                db.createPage("Restored OK")
                VaultBackupService.exportBackup(vaultDir, db, zipBytes)
            }

            // Plant stale WAL/SHM sidecars in destination vault before restore
            val staleWal = File(restoreDir, "skalda.db-wal").apply { writeText("STALE_WAL_GARBAGE") }
            val staleShm = File(restoreDir, "skalda.db-shm").apply { writeText("STALE_SHM_GARBAGE") }
            assertTrue(staleWal.exists() && staleShm.exists())

            VaultBackupService.restoreBackup(ByteArrayInputStream(zipBytes.toByteArray()), restoreDir)

            assertTrue(!staleWal.exists())
            assertTrue(!staleShm.exists())
            assertTrue(File(restoreDir, "skalda.db").exists())
            StorageTestJdbcDriver(File(restoreDir, "skalda.db").absolutePath).use { restoredDriver ->
                val restoredDb = WorkspaceDatabase(restoredDriver)
                assertTrue(restoredDb.getPageTree().any { it.page.title == "Restored OK" })
            }
        } finally {
            vaultDir.deleteRecursively()
            restoreDir.deleteRecursively()
        }
    }
}
