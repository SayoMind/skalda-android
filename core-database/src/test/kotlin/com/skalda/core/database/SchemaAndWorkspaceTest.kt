package com.skalda.core.database

import com.skalda.core.crypto.Ed25519Engine
import com.skalda.core.model.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

class JdbcTestSqlDriver(dbPath: String) : SkaldaSqlDriver {
    private val conn: Connection

    init {
        File(dbPath).parentFile?.mkdirs()
        conn = DriverManager.getConnection("jdbc:sqlite:$dbPath")
        conn.createStatement().use { st ->
            st.execute("PRAGMA journal_mode=WAL")
            st.execute("PRAGMA foreign_keys=ON")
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
            val res = block()
            conn.commit()
            res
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

class SchemaAndWorkspaceTest {
    @Test
    fun schemaV4_fts5_links_revisions_comments_and_formulas() {
        val tempDb = File.createTempFile("skalda-test-", ".db")
        tempDb.deleteOnExit()
        val driver = JdbcTestSqlDriver(tempDb.absolutePath)
        driver.use {
            val ws = WorkspaceDatabase(driver)
            assertEquals(4L, driver.scalarLong("PRAGMA user_version"))

            val target = ws.createPage(title = "Architecture Notes", icon = "📐")
            val home = ws.createPage(title = "Home", icon = "🏠")
            val block = ws.insertBlock(
                pageId = home.id,
                type = BlockType.PARAGRAPH,
                content = listOf(
                    RichTextSpan("See "),
                    RichTextSpan(text = "Architecture Notes", mentionPageId = target.id)
                )
            )

            // FTS5 search
            val hits = ws.search("Architecture")
            assertTrue(hits.isNotEmpty())

            // Backlinks
            val backlinks = ws.getBacklinks(target.id)
            assertEquals(1, backlinks.size)
            assertEquals(home.id, backlinks[0].id)

            // Revisions with Ed25519 signature
            val kp = Ed25519Engine.generateKeyPair()
            val profile = UserProfile(
                id = "u1",
                displayName = "Alice",
                publicKeyBase64 = kp.publicKeyBase64,
                keyFingerprint = kp.keyFingerprint
            )
            val rev = ws.recordRevision(home.id, block.id, RevisionAction.UPDATED, profile, "old", "new", kp.privateSeed)
            assertNotNull(rev.signature)
            assertEquals(1, ws.getRevisions(home.id).size)

            // Comments
            val thread = ws.createCommentThread(home.id, block.id, profile, "Looks great!")
            assertEquals(1, ws.getComments(thread.id).size)

            // Trash & Restore
            ws.softDeleteBlock(block.id)
            assertEquals(1, ws.getTrashItems().size)
            ws.restoreFromTrash(block.id)
            assertEquals(0, ws.getTrashItems().size)

            // Formula Engine
            val result = FormulaEngine.evaluate(
                """if(prop("Score") >= 80, concat("Pass: ", prop("Name")), "Retry")""",
                mapOf("Score" to FormulaValue.Number(92.0), "Name" to FormulaValue.Text("Bob"))
            )
            assertEquals(FormulaValue.Text("Pass: Bob"), result)
        }
    }
}
