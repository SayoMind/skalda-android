package com.skalda.core.database

import com.skalda.core.model.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

class InkStorageAndFtsTest {

    private class JdbcSqliteDriver(path: String) : SkaldaSqlDriver {
        private val conn: Connection = DriverManager.getConnection("jdbc:sqlite:$path")

        init {
            conn.createStatement().use { st ->
                st.execute("PRAGMA foreign_keys = ON;")
            }
        }

        override fun exec(sql: String, args: Array<Any?>) {
            conn.prepareStatement(sql).use { ps ->
                args.forEachIndexed { idx, v -> ps.setObject(idx + 1, v) }
                ps.execute()
            }
        }

        override fun <T> query(sql: String, args: Array<Any?>, mapper: (SqlRow) -> T): List<T> {
            val out = mutableListOf<T>()
            conn.prepareStatement(sql).use { ps ->
                args.forEachIndexed { idx, v -> ps.setObject(idx + 1, v) }
                ps.executeQuery().use { rs ->
                    val wrapper = object : SqlRow {
                        override fun getString(index: Int): String? = rs.getString(index + 1)
                        override fun getLong(index: Int): Long = rs.getLong(index + 1)
                        override fun getDouble(index: Int): Double = rs.getDouble(index + 1)
                        override fun getBlob(index: Int): ByteArray? = rs.getBytes(index + 1)
                        override fun isNull(index: Int): Boolean {
                            rs.getObject(index + 1)
                            return rs.wasNull()
                        }
                    }
                    while (rs.next()) out.add(mapper(wrapper))
                }
            }
            return out
        }

        override fun scalarLong(sql: String, args: Array<Any?>): Long? =
            query(sql, args) { it.getLong(0) }.firstOrNull()

        override fun scalarString(sql: String, args: Array<Any?>): String? =
            query(sql, args) { it.getString(0) }.firstOrNull()

        override fun checkpointWalTruncate() {
            conn.createStatement().use { it.execute("PRAGMA wal_checkpoint(TRUNCATE);") }
        }

        override fun vacuumInto(destPath: String) {
            val escaped = destPath.replace("'", "''")
            conn.createStatement().use { it.execute("VACUUM INTO '$escaped';") }
        }

        override fun <T> inTransaction(block: () -> T): T {
            val prev = conn.autoCommit
            if (prev) conn.autoCommit = false
            return try {
                val r = block()
                if (prev) conn.commit()
                r
            } catch (t: Throwable) {
                if (prev) runCatching { conn.rollback() }
                throw t
            } finally {
                if (prev) conn.autoCommit = true
            }
        }

        override fun close() = conn.close()
    }

    @Test
    fun inkDocumentSerialization_roundTripAndLegacySketchCompat() {
        val sampleHash = "a".repeat(64)
        val original = InkDocument(
            version = 1,
            paperTemplate = InkPaperTemplate.CORNELL,
            canvasWidth = 1200f,
            canvasHeight = 960f,
            strokes = listOf(
                InkStroke(
                    id = "st1",
                    tool = InkTool.FOUNTAIN_PEN,
                    colorRole = InkColorRole.CRANBERRY.wireName,
                    baseWidth = 4.5f,
                    points = listOf(
                        InkPoint(10f, 20f, 0.7f, 0.3f, 1000L),
                        InkPoint(40f, 55f, 0.8f, 0.35f, 1020L)
                    )
                )
            ),
            previewAsset = "asset:$sampleHash",
            recognizedText = "Конспект архитектуры",
            languageTag = "ru"
        )
        val encoded = InkDocumentSerializer.encode(original)
        assertTrue("Encoded JSON must include P2P asset: prefix", encoded.contains("asset:$sampleHash"))
        assertTrue("Encoded JSON must include hash field", encoded.contains("\"hash\":\"$sampleHash\""))

        val decoded = InkDocumentSerializer.decode(encoded)
        assertEquals(InkPaperTemplate.CORNELL, decoded.paperTemplate)
        assertEquals(1, decoded.strokes.size)
        assertEquals(InkTool.FOUNTAIN_PEN, decoded.strokes[0].tool)
        assertEquals("Конспект архитектуры", decoded.recognizedText)
        assertEquals(sampleHash, decoded.previewHash)

        // Legacy sketch format compatibility
        val legacyJson = """{"strokes":[[[10.0,20.0],[30.0,45.0]]]}"""
        val decodedLegacy = InkDocumentSerializer.decode(legacyJson)
        assertEquals(1, decodedLegacy.strokes.size)
        assertEquals(2, decodedLegacy.strokes[0].points.size)
    }

    @Test
    fun inkPageCreation_reusableInsertion_andFts5RecognizedTextSearch() {
        val dbFile = File.createTempFile("skalda-ink-test-", ".db")
        dbFile.deleteOnExit()
        val driver = JdbcSqliteDriver(dbFile.absolutePath)
        try {
            val db = WorkspaceDatabase(driver)

            // 1. Create Mode A Ink Page (schema v4 remains intact)
            val inkPage = db.createInkPage(title = "Лекция по физике", template = InkPaperTemplate.DOT_GRID)
            assertTrue(db.isInkPage(inkPage.id))
            assertEquals(4L, driver.scalarLong("PRAGMA user_version"))

            val inkBlock = db.getPageBlocks(inkPage.id).first()
            assertEquals(BlockType.INK, inkBlock.type)

            // 2. Save strokes + recognized Russian handwriting text -> indexed in SQLite FTS5!
            val docWithStrokes = InkDocument(
                paperTemplate = InkPaperTemplate.DOT_GRID,
                strokes = listOf(
                    InkStroke(
                        id = "s1",
                        tool = InkTool.PENCIL,
                        points = listOf(InkPoint(10f, 10f), InkPoint(50f, 40f))
                    )
                ),
                recognizedText = "Квантовая механика и уравнения Максвелла"
            )
            db.updateBlock(inkBlock.id, propsJson = InkDocumentSerializer.encode(docWithStrokes))

            // 3. Global FTS5 search finds handwritten note by recognized Cyrillic phrase!
            val hits = db.search("Максвелла")
            assertEquals(1, hits.size)
            assertEquals(inkPage.id, hits[0].pageId)
            assertEquals(inkBlock.id, hits[0].blockId)

            // 4. Saved ink library lists it and allows inserting into another regular page (copy & reference)
            val library = db.listSavedInkBlocks()
            assertEquals(1, library.size)
            assertEquals(inkBlock.id, library[0].blockId)

            val regularPage = db.createPage(title = "Итоговый отчёт")
            assertFalse(db.isInkPage(regularPage.id))

            val copyBlock = db.insertExistingInkBlock(regularPage.id, inkBlock.id, asReference = false)
            assertNotNull(copyBlock)
            val copyDoc = InkDocumentSerializer.decode(copyBlock!!.propsJson)
            assertNull(copyDoc.sourceRefBlockId)
            assertEquals(1, copyDoc.strokes.size)

            val refBlock = db.insertExistingInkBlock(regularPage.id, inkBlock.id, asReference = true)
            assertNotNull(refBlock)
            val refDoc = InkDocumentSerializer.decode(refBlock!!.propsJson)
            assertEquals(inkBlock.id, refDoc.sourceRefBlockId)
        } finally {
            driver.close()
            dbFile.delete()
        }
    }
}
