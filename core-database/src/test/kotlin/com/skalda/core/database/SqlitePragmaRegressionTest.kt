package com.skalda.core.database

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager

class SqlitePragmaRegressionTest {
    private val rowReturningPragmas = listOf(
        "journal_mode",
        "busy_timeout",
        "wal_checkpoint",
        "integrity_check",
        "quick_check",
        "optimize",
        "table_info",
        "user_version"
    )

    @Test
    fun noDirectExecSqlForRowReturningPragmas() {
        val root = File(".").canonicalFile.let { if (it.name == "core-database") it.parentFile else it }
        val ktFiles = root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && !it.path.contains("${File.separator}build${File.separator}") }
            .toList()

        for (file in ktFiles) {
            val text = file.readText()
            for (pragma in rowReturningPragmas) {
                // Allow PRAGMA user_version = <n> (write-only), forbid reading PRAGMA user_version via execSQL
                val pattern = if (pragma == "user_version") {
                    Regex("""execSQL\s*\(\s*"[^"]*PRAGMA\s+user_version\s*(?!=)""", RegexOption.IGNORE_CASE)
                } else {
                    Regex("""execSQL\s*\(\s*"[^"]*PRAGMA\s+$pragma""", RegexOption.IGNORE_CASE)
                }
                assertFalse(
                    "Found forbidden execSQL with row-returning PRAGMA '$pragma' in ${file.name}",
                    pattern.containsMatchIn(text)
                )
            }
        }
    }

    @Test
    fun allMigrationsV1ToV4AndFts5Succeed() {
        val tempDb = File.createTempFile("skalda-mig-test", ".db").apply { deleteOnExit() }
        val driver = JdbcTestSqlDriver(tempDb.absolutePath)
        try {
            val version = SchemaMigrations.apply(driver)
            assertEquals(SchemaMigrations.LATEST_VERSION, version)
            assertEquals(4L, driver.scalarLong("PRAGMA user_version"))

            // Idempotent re-apply must remain at v4
            assertEquals(4, SchemaMigrations.apply(driver))

            // Verify v3 (background) & v4 (heading_spacing) columns exist on pages
            val cols = driver.query("PRAGMA table_info(pages)") { it.getString(1) ?: "" }
            assertTrue("pages.background missing", cols.contains("background"))
            assertTrue("pages.heading_spacing missing", cols.contains("heading_spacing"))

            // Verify FTS5 table works
            val ws = WorkspaceDatabase(driver)
            val page = ws.createPage("SQLite Regression Check", icon = "🧪")
            val hits = ws.search("Regression")
            assertEquals(1, hits.size)
            assertEquals(page.id, hits.first().pageId)

            // Verify WAL checkpoint executes without throwing
            driver.checkpointWalTruncate()
        } finally {
            driver.close()
            tempDb.delete()
        }
    }
}
