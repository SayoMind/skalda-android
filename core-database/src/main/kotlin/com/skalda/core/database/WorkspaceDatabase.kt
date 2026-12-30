package com.skalda.core.database

import com.skalda.core.crypto.Ed25519Engine
import com.skalda.core.model.*
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

class WorkspaceDatabase(
    val driver: SkaldaSqlDriver,
    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }
) {
    init {
        SchemaMigrations.apply(driver)
    }

    fun newId(): String = UUID.randomUUID().toString().replace("-", "")

    // --- Blocks & Pages ---

    fun createPage(
        title: String,
        parentId: String? = null,
        icon: String? = null,
        isDatabase: Boolean = false,
        id: String = newId()
    ): PageMeta {
        val now = System.currentTimeMillis()
        val lastSort = getChildren(parentId).lastOrNull()?.sortKey
        val sortKey = FractionalIndex.between(lastSort, null)
        val type = if (isDatabase) BlockType.DATABASE else BlockType.PAGE
        val pageId = parentId

        driver.inTransaction {
            driver.exec(
                """
                INSERT INTO blocks(id, type, parent_id, page_id, sort_key, content, props, created_at, updated_at)
                VALUES(?, ?, ?, ?, ?, '[]', '{}', ?, ?)
                """.trimIndent(),
                arrayOf(id, type.wireName, parentId, pageId, sortKey, now, now)
            )
            driver.exec(
                "INSERT INTO pages(id, title, icon) VALUES(?, ?, ?)",
                arrayOf(id, title, icon)
            )
            upsertSearchIndex(id, id, title, "", deleted = false)
            if (isDatabase) {
                createDefaultDatabaseStructure(id)
            }
        }
        return getPageMeta(id)!!
    }

    private fun createDefaultDatabaseStructure(databaseId: String) {
        val namePropId = newId()
        val statusPropId = newId()
        val datePropId = newId()
        driver.exec(
            "INSERT INTO db_properties(id, database_id, name, type, config, sort_key) VALUES(?, ?, ?, ?, '{}', ?)",
            arrayOf(namePropId, databaseId, "Name", DbPropertyType.TITLE.wireName, "a")
        )
        driver.exec(
            "INSERT INTO db_properties(id, database_id, name, type, config, sort_key) VALUES(?, ?, ?, ?, ?, ?)",
            arrayOf(
                statusPropId,
                databaseId,
                "Status",
                DbPropertyType.STATUS.wireName,
                """{"options":[{"id":"todo","name":"To Do","color":"gray"},{"id":"doing","name":"In Progress","color":"blue"},{"id":"done","name":"Done","color":"green"}]}""",
                "b"
            )
        )
        driver.exec(
            "INSERT INTO db_properties(id, database_id, name, type, config, sort_key) VALUES(?, ?, ?, ?, '{}', ?)",
            arrayOf(datePropId, databaseId, "Date", DbPropertyType.DATE.wireName, "c")
        )
        driver.exec(
            "INSERT INTO db_views(id, database_id, owner_block, name, type, config, sort_key) VALUES(?, ?, NULL, ?, ?, '{}', ?)",
            arrayOf(newId(), databaseId, "Table", DbViewType.TABLE.wireName, "a")
        )
        driver.exec(
            "INSERT INTO db_views(id, database_id, owner_block, name, type, config, sort_key) VALUES(?, ?, NULL, ?, ?, ?, ?)",
            arrayOf(newId(), databaseId, "Board", DbViewType.BOARD.wireName, """{"groupBy":"$statusPropId"}""", "b")
        )
    }

    fun insertBlock(
        pageId: String,
        parentId: String = pageId,
        type: BlockType = BlockType.PARAGRAPH,
        content: List<RichTextSpan> = emptyList(),
        propsJson: String = "{}",
        afterBlockId: String? = null,
        id: String = newId()
    ): BlockRecord {
        val now = System.currentTimeMillis()
        val siblings = getChildren(parentId)
        val sortKey = if (afterBlockId == null) {
            FractionalIndex.between(siblings.lastOrNull()?.sortKey, null)
        } else {
            val idx = siblings.indexOfFirst { it.id == afterBlockId }
            if (idx < 0) {
                FractionalIndex.between(siblings.lastOrNull()?.sortKey, null)
            } else {
                FractionalIndex.between(siblings[idx].sortKey, siblings.getOrNull(idx + 1)?.sortKey)
            }
        }
        val contentJson = json.encodeToString(content)
        val block = BlockRecord(
            id = id,
            type = type,
            parentId = parentId,
            pageId = pageId,
            sortKey = sortKey,
            content = content,
            propsJson = propsJson,
            createdAt = now,
            updatedAt = now
        )
        driver.inTransaction {
            driver.exec(
                """
                INSERT INTO blocks(id, type, parent_id, page_id, sort_key, content, props, created_at, updated_at)
                VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                arrayOf(id, type.wireName, parentId, pageId, sortKey, contentJson, propsJson, now, now)
            )
            upsertSearchIndex(pageId, id, "", searchableBodyForBlock(block), deleted = false)
            syncLinksForBlock(id, pageId, content)
        }
        return block
    }

    fun updateBlock(
        blockId: String,
        content: List<RichTextSpan>? = null,
        type: BlockType? = null,
        propsJson: String? = null
    ) {
        val existing = getBlock(blockId) ?: return
        val now = System.currentTimeMillis()
        val newContent = content ?: existing.content
        val newType = type ?: existing.type
        val newProps = propsJson ?: existing.propsJson
        val contentJson = json.encodeToString(newContent)
        val updated = existing.copy(
            type = newType,
            content = newContent,
            propsJson = newProps,
            updatedAt = now
        )
        driver.inTransaction {
            driver.exec(
                "UPDATE blocks SET type = ?, content = ?, props = ?, updated_at = ? WHERE id = ?",
                arrayOf(newType.wireName, contentJson, newProps, now, blockId)
            )
            val pageTitle = if (newType.isPageLike) getPageMeta(blockId)?.title ?: "" else ""
            upsertSearchIndex(existing.pageId ?: blockId, blockId, pageTitle, searchableBodyForBlock(updated), deleted = existing.deletedAt != null)
            syncLinksForBlock(blockId, existing.pageId ?: blockId, newContent)
        }
    }

    // --- Ink Pages & Reusable Ink Blocks ---

    fun createInkPage(
        title: String = "",
        parentId: String? = null,
        icon: String? = "🖋️",
        template: InkPaperTemplate = InkPaperTemplate.RULED,
        id: String = newId()
    ): PageMeta {
        val meta = createPage(title = title, parentId = parentId, icon = icon, isDatabase = false, id = id)
        val pageProps = InkDocumentSerializer.buildInkPageProps(template)
        val initialDoc = InkDocument(
            paperTemplate = template,
            canvasWidth = 1200f,
            canvasHeight = 1600f
        )
        driver.inTransaction {
            driver.exec(
                "UPDATE blocks SET props = ? WHERE id = ?",
                arrayOf(pageProps, meta.id)
            )
        }
        insertBlock(
            pageId = meta.id,
            parentId = meta.id,
            type = BlockType.INK,
            content = emptyList(),
            propsJson = InkDocumentSerializer.encode(initialDoc)
        )
        return meta
    }

    fun isInkPage(pageId: String): Boolean {
        val block = getBlock(pageId) ?: return false
        return block.type == BlockType.PAGE && InkDocumentSerializer.isInkPageProps(block.propsJson)
    }

    fun updateInkRecognizedText(blockId: String, recognizedText: String) {
        val block = getBlock(blockId) ?: return
        if (block.type != BlockType.INK && block.type != BlockType.SKETCH) return
        val doc = InkDocumentSerializer.decode(block.propsJson)
        val normalized = recognizedText.trim()
        if (doc.recognizedText == normalized) return
        val updatedJson = InkDocumentSerializer.encode(doc.copy(recognizedText = normalized))
        updateBlock(blockId, propsJson = updatedJson)
    }

    fun listSavedInkBlocks(excludeBlockId: String? = null): List<SavedInkLibraryItem> {
        val rows = driver.query(
            """
            SELECT b.id, COALESCE(b.page_id, b.parent_id, ''), b.props, b.updated_at,
                   COALESCE(p.title, ''), p.icon, COALESCE(pb.props, '{}')
            FROM blocks b
            LEFT JOIN pages p ON p.id = COALESCE(b.page_id, b.parent_id)
            LEFT JOIN blocks pb ON pb.id = COALESCE(b.page_id, b.parent_id)
            WHERE b.type IN ('ink', 'sketch') AND b.deleted_at IS NULL
            ORDER BY b.updated_at DESC
            """.trimIndent()
        ) { row ->
            val bid = row.getString(0)!!
            val pid = row.getString(1) ?: ""
            val props = row.getString(2) ?: "{}"
            val updatedAt = row.getLong(3)
            val title = row.getString(4) ?: ""
            val icon = row.getString(5)
            val pageProps = row.getString(6) ?: "{}"
            val doc = InkDocumentSerializer.decode(props)
            SavedInkLibraryItem(
                blockId = bid,
                pageId = pid,
                pageTitle = title,
                pageIcon = icon,
                isInkPage = InkDocumentSerializer.isInkPageProps(pageProps),
                strokeCount = doc.strokes.size,
                previewAssetHash = doc.previewHash ?: doc.previewAsset?.removePrefix("asset:"),
                recognizedText = doc.recognizedText,
                updatedAt = updatedAt
            )
        }
        return rows.filter { it.blockId != excludeBlockId && (it.strokeCount > 0 || it.recognizedText.isNotBlank()) }
    }

    /**
     * Inserts an existing saved Ink block/page into [targetPageId] either as a deep copy
     * (`asReference = false`) or as a linked reference (`asReference = true`) storing `sourceRefBlockId`.
     */
    fun insertExistingInkBlock(
        targetPageId: String,
        sourceBlockId: String,
        asReference: Boolean = false,
        afterBlockId: String? = null
    ): BlockRecord? {
        val source = getBlock(sourceBlockId) ?: return null
        val sourceDoc = InkDocumentSerializer.decode(source.propsJson)
        val clonedDoc = if (asReference) {
            sourceDoc.copy(sourceRefBlockId = sourceBlockId)
        } else {
            sourceDoc.copy(
                sourceRefBlockId = null,
                strokes = sourceDoc.strokes.map { s -> s.copy(id = newId()) }
            )
        }
        return insertBlock(
            pageId = targetPageId,
            parentId = targetPageId,
            type = BlockType.INK,
            content = emptyList(),
            propsJson = InkDocumentSerializer.encode(clonedDoc),
            afterBlockId = afterBlockId
        )
    }

    private fun searchableBodyForBlock(block: BlockRecord): String {
        val base = block.plainText
        if (block.type != BlockType.INK && block.type != BlockType.SKETCH) return base
        val rec = InkDocumentSerializer.extractRecognizedText(block.propsJson)
        return when {
            base.isBlank() -> rec
            rec.isBlank() -> base
            else -> "$base\n$rec"
        }
    }

    fun moveBlock(blockId: String, newParentId: String?, beforeSortKey: String?, afterSortKey: String?) {
        val now = System.currentTimeMillis()
        val newSort = FractionalIndex.between(beforeSortKey, afterSortKey)
        driver.inTransaction {
            driver.exec(
                "UPDATE blocks SET parent_id = ?, sort_key = ?, updated_at = ? WHERE id = ?",
                arrayOf(newParentId, newSort, now, blockId)
            )
        }
    }

    fun updatePageMeta(meta: PageMeta) {
        val now = System.currentTimeMillis()
        driver.inTransaction {
            driver.exec(
                """
                UPDATE pages
                SET title = ?, icon = ?, cover = ?, cover_offset = ?, font = ?,
                    small_text = ?, full_width = ?, locked = ?, favorite_key = ?,
                    background = ?, heading_spacing = ?
                WHERE id = ?
                """.trimIndent(),
                arrayOf(
                    meta.title,
                    meta.icon,
                    meta.cover,
                    meta.coverOffset,
                    meta.font.wireName,
                    if (meta.smallText) 1 else 0,
                    if (meta.fullWidth) 1 else 0,
                    if (meta.locked) 1 else 0,
                    meta.favoriteKey,
                    meta.background,
                    meta.headingSpacing?.wireName,
                    meta.id
                )
            )
            driver.exec("UPDATE blocks SET updated_at = ? WHERE id = ?", arrayOf(now, meta.id))
            upsertSearchIndex(meta.id, meta.id, meta.title, "", deleted = false)
        }
    }

    fun softDeleteBlock(blockId: String) {
        val now = System.currentTimeMillis()
        driver.inTransaction {
            val subtreeIds = collectSubtreeIds(blockId)
            for (id in subtreeIds) {
                val rootFlag = if (id == blockId) 1 else 0
                driver.exec(
                    "UPDATE blocks SET deleted_at = ?, deleted_root = ? WHERE id = ?",
                    arrayOf(now, rootFlag, id)
                )
                driver.exec("UPDATE search SET deleted = 1 WHERE block_id = ?", arrayOf(id))
            }
        }
    }

    fun restoreFromTrash(blockId: String) {
        driver.inTransaction {
            val subtreeIds = collectSubtreeIds(blockId, includeDeleted = true)
            for (id in subtreeIds) {
                driver.exec("UPDATE blocks SET deleted_at = NULL, deleted_root = 0 WHERE id = ?", arrayOf(id))
                driver.exec("UPDATE search SET deleted = 0 WHERE block_id = ?", arrayOf(id))
            }
        }
    }

    fun purgeBlock(blockId: String) {
        driver.inTransaction {
            val subtreeIds = collectSubtreeIds(blockId, includeDeleted = true).reversed()
            for (id in subtreeIds) {
                driver.exec("DELETE FROM search WHERE block_id = ?", arrayOf(id))
                driver.exec("DELETE FROM blocks WHERE id = ?", arrayOf(id))
            }
        }
    }

    fun getTrashItems(): List<Pair<BlockRecord, String>> {
        return driver.query(
            """
            SELECT b.id, b.type, b.parent_id, b.page_id, b.sort_key, b.content, b.props,
                   b.created_at, b.updated_at, b.deleted_at, b.deleted_root, COALESCE(p.title, '')
            FROM blocks b
            LEFT JOIN pages p ON p.id = b.id
            WHERE b.deleted_root = 1
            ORDER BY b.deleted_at DESC
            """.trimIndent()
        ) { row ->
            mapBlock(row) to (row.getString(11) ?: "")
        }
    }

    fun getBlock(blockId: String): BlockRecord? =
        driver.query(
            """
            SELECT id, type, parent_id, page_id, sort_key, content, props, created_at, updated_at, deleted_at, deleted_root
            FROM blocks WHERE id = ?
            """.trimIndent(),
            arrayOf(blockId),
            ::mapBlock
        ).firstOrNull()

    fun getChildren(parentId: String?): List<BlockRecord> {
        return if (parentId == null) {
            driver.query(
                """
                SELECT id, type, parent_id, page_id, sort_key, content, props, created_at, updated_at, deleted_at, deleted_root
                FROM blocks WHERE parent_id IS NULL AND deleted_at IS NULL
                ORDER BY sort_key ASC
                """.trimIndent(),
                emptyArray(),
                ::mapBlock
            )
        } else {
            driver.query(
                """
                SELECT id, type, parent_id, page_id, sort_key, content, props, created_at, updated_at, deleted_at, deleted_root
                FROM blocks WHERE parent_id = ? AND deleted_at IS NULL
                ORDER BY sort_key ASC
                """.trimIndent(),
                arrayOf(parentId),
                ::mapBlock
            )
        }
    }

    fun getPageBlocks(pageId: String): List<BlockRecord> =
        driver.query(
            """
            SELECT id, type, parent_id, page_id, sort_key, content, props, created_at, updated_at, deleted_at, deleted_root
            FROM blocks WHERE page_id = ? AND deleted_at IS NULL
            ORDER BY sort_key ASC
            """.trimIndent(),
            arrayOf(pageId),
            ::mapBlock
        )

    fun getPageMeta(pageId: String): PageMeta? =
        driver.query(
            """
            SELECT id, title, icon, cover, cover_offset, font, small_text, full_width, locked, favorite_key, background, heading_spacing
            FROM pages WHERE id = ?
            """.trimIndent(),
            arrayOf(pageId)
        ) { row ->
            PageMeta(
                id = row.getString(0)!!,
                title = row.getString(1) ?: "",
                icon = row.getString(2),
                cover = row.getString(3),
                coverOffset = row.getDouble(4),
                font = PageFont.fromWire(row.getString(5)),
                smallText = row.getLong(6) != 0L,
                fullWidth = row.getLong(7) != 0L,
                locked = row.getLong(8) != 0L,
                favoriteKey = row.getString(9),
                background = row.getString(10),
                headingSpacing = row.getString(11)?.let { HeadingSpacing.fromWire(it) }
            )
        }.firstOrNull()

    fun getPageTree(): List<PageTreeNode> {
        val rows = driver.query(
            """
            SELECT b.id, b.parent_id, b.sort_key, b.type,
                   p.title, p.icon, p.cover, p.cover_offset, p.font, p.small_text, p.full_width, p.locked, p.favorite_key, p.background, p.heading_spacing
            FROM blocks b
            JOIN pages p ON p.id = b.id
            LEFT JOIN blocks parent_b ON parent_b.id = b.parent_id
            WHERE b.deleted_at IS NULL
              AND (b.parent_id IS NULL OR parent_b.type != 'database')
            ORDER BY b.sort_key ASC
            """.trimIndent()
        ) { row ->
            val meta = PageMeta(
                id = row.getString(0)!!,
                title = row.getString(4) ?: "",
                icon = row.getString(5),
                cover = row.getString(6),
                coverOffset = row.getDouble(7),
                font = PageFont.fromWire(row.getString(8)),
                smallText = row.getLong(9) != 0L,
                fullWidth = row.getLong(10) != 0L,
                locked = row.getLong(11) != 0L,
                favoriteKey = row.getString(12),
                background = row.getString(13),
                headingSpacing = row.getString(14)?.let { HeadingSpacing.fromWire(it) }
            )
            Triple(meta, row.getString(1), row.getString(2)!! to (row.getString(3) == BlockType.DATABASE.wireName))
        }

        val byParent = rows.groupBy { it.second }
        fun build(parentId: String?): List<PageTreeNode> {
            return (byParent[parentId] ?: emptyList()).map { (meta, pId, sortAndDb) ->
                PageTreeNode(
                    page = meta,
                    parentId = pId,
                    sortKey = sortAndDb.first,
                    isDatabase = sortAndDb.second,
                    children = build(meta.id)
                )
            }
        }
        return build(null)
    }

    // --- FTS5 Search ---

    fun search(query: String, includeTrash: Boolean = false, limit: Int = 50): List<SearchHit> {
        val sanitized = query.trim().replace("\"", "\"\"")
        if (sanitized.isEmpty()) return emptyList()
        val ftsQuery = "\"$sanitized\"*"
        val trashFilter = if (includeTrash) "" else "AND deleted = 0"
        return driver.query(
            """
            SELECT page_id, block_id, title,
                   snippet(search, 3, '[', ']', '…', 12) AS snip,
                   deleted
            FROM search
            WHERE search MATCH ? $trashFilter
            LIMIT ?
            """.trimIndent(),
            arrayOf(ftsQuery, limit)
        ) { row ->
            SearchHit(
                pageId = row.getString(0) ?: "",
                blockId = row.getString(1) ?: "",
                title = row.getString(2) ?: "",
                snippet = row.getString(3) ?: "",
                isDeleted = row.getLong(4) != 0L
            )
        }
    }

    private fun upsertSearchIndex(pageId: String, blockId: String, title: String, body: String, deleted: Boolean) {
        driver.exec("DELETE FROM search WHERE block_id = ?", arrayOf(blockId))
        driver.exec(
            "INSERT INTO search(page_id, block_id, title, body, deleted) VALUES(?, ?, ?, ?, ?)",
            arrayOf(pageId, blockId, title, body, if (deleted) 1 else 0)
        )
    }

    // --- Links & Backlinks ---

    private fun syncLinksForBlock(blockId: String, sourcePageId: String, content: List<RichTextSpan>) {
        driver.exec("DELETE FROM links WHERE source_block = ?", arrayOf(blockId))
        val targets = content.mapNotNull { span ->
            span.mentionPageId ?: span.marks?.link?.takeIf { it.startsWith("skalda://page/") }?.removePrefix("skalda://page/")
        }.distinct()
        for (target in targets) {
            driver.exec(
                "INSERT OR IGNORE INTO links(source_block, source_page, target_page) VALUES(?, ?, ?)",
                arrayOf(blockId, sourcePageId, target)
            )
        }
    }

    fun getBacklinks(targetPageId: String): List<PageMeta> {
        val sourcePageIds = driver.query(
            "SELECT DISTINCT source_page FROM links WHERE target_page = ?",
            arrayOf(targetPageId)
        ) { it.getString(0)!! }
        return sourcePageIds.mapNotNull { getPageMeta(it) }
    }

    // --- Databases ---

    fun getDbProperties(databaseId: String): List<DbProperty> =
        driver.query(
            "SELECT id, database_id, name, type, config, sort_key FROM db_properties WHERE database_id = ? ORDER BY sort_key ASC",
            arrayOf(databaseId)
        ) { row ->
            DbProperty(
                id = row.getString(0)!!,
                databaseId = row.getString(1)!!,
                name = row.getString(2)!!,
                type = DbPropertyType.fromWire(row.getString(3)!!),
                configJson = row.getString(4) ?: "{}",
                sortKey = row.getString(5)!!
            )
        }

    fun addDbProperty(databaseId: String, name: String, type: DbPropertyType, configJson: String = "{}"): DbProperty {
        val id = newId()
        val sortKey = FractionalIndex.between(getDbProperties(databaseId).lastOrNull()?.sortKey, null)
        driver.exec(
            "INSERT INTO db_properties(id, database_id, name, type, config, sort_key) VALUES(?, ?, ?, ?, ?, ?)",
            arrayOf(id, databaseId, name, type.wireName, configJson, sortKey)
        )
        return DbProperty(id, databaseId, name, type, configJson, sortKey)
    }

    fun getDbViews(databaseId: String): List<DbView> =
        driver.query(
            "SELECT id, database_id, owner_block, name, type, config, sort_key FROM db_views WHERE database_id = ? ORDER BY sort_key ASC",
            arrayOf(databaseId)
        ) { row ->
            DbView(
                id = row.getString(0)!!,
                databaseId = row.getString(1)!!,
                ownerBlockId = row.getString(2),
                name = row.getString(3)!!,
                type = DbViewType.fromWire(row.getString(4)!!),
                configJson = row.getString(5) ?: "{}",
                sortKey = row.getString(6)!!
            )
        }

    fun addDbRow(databaseId: String, title: String): DbRow {
        val page = createPage(title = title, parentId = databaseId, isDatabase = false)
        val block = getBlock(page.id)!!
        return DbRow(page, block.createdAt, block.updatedAt, emptyMap())
    }

    fun setDbCellValue(pageId: String, propertyId: String, valueJson: String) {
        driver.exec(
            """
            INSERT INTO db_values(page_id, property_id, value) VALUES(?, ?, ?)
            ON CONFLICT(page_id, property_id) DO UPDATE SET value = excluded.value
            """.trimIndent(),
            arrayOf(pageId, propertyId, valueJson)
        )
    }

    fun getDbRows(databaseId: String): List<DbRow> {
        val rowBlocks = driver.query(
            """
            SELECT b.id, b.created_at, b.updated_at
            FROM blocks b
            WHERE b.parent_id = ? AND b.type = 'page' AND b.deleted_at IS NULL
            ORDER BY b.sort_key ASC
            """.trimIndent(),
            arrayOf(databaseId)
        ) { Triple(it.getString(0)!!, it.getLong(1), it.getLong(2)) }

        return rowBlocks.mapNotNull { (rowId, createdAt, updatedAt) ->
            val meta = getPageMeta(rowId) ?: return@mapNotNull null
            val cells = driver.query(
                "SELECT property_id, value FROM db_values WHERE page_id = ?",
                arrayOf(rowId)
            ) { it.getString(0)!! to (it.getString(1) ?: "") }.toMap()
            DbRow(meta, createdAt, updatedAt, cells)
        }
    }

    // --- Assets ---

    fun upsertAssetMeta(meta: AssetMeta) {
        driver.exec(
            """
            INSERT OR IGNORE INTO assets(hash, ext, mime, size, original_name, created_at)
            VALUES(?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            arrayOf(meta.hash, meta.ext, meta.mime, meta.size, meta.originalName, meta.createdAt)
        )
    }

    fun getAllAssetMetas(): List<AssetMeta> =
        driver.query("SELECT hash, ext, mime, size, original_name, created_at FROM assets") { row ->
            AssetMeta(
                hash = row.getString(0)!!,
                ext = row.getString(1)!!,
                mime = row.getString(2)!!,
                size = row.getLong(3),
                originalName = row.getString(4)!!,
                createdAt = row.getLong(5)
            )
        }

    // --- Revisions & Snapshots ---

    fun recordRevision(
        pageId: String?,
        blockId: String?,
        action: RevisionAction,
        author: UserProfile,
        previousJson: String?,
        newJson: String?,
        privateSeed: ByteArray? = null
    ): RevisionEntry {
        val id = newId()
        val now = System.currentTimeMillis()
        val payload = "skalda-revision-v1|$id|${pageId.orEmpty()}|${blockId.orEmpty()}|${action.wireName}|${author.id}|$now|${sha256Hex(previousJson.orEmpty())}|${sha256Hex(newJson.orEmpty())}"
        val signature = privateSeed?.let { Ed25519Engine.signBase64(it, payload.toByteArray()) }

        driver.exec(
            """
            INSERT INTO revisions(id, page_id, block_id, action, author_id, author_name, author_domain, author_key, timestamp, group_start, previous_json, new_json, signature)
            VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            arrayOf(
                id, pageId, blockId, action.wireName,
                author.id, author.displayName, author.domainAccount, author.publicKeyBase64,
                now, now, previousJson, newJson, signature
            )
        )
        return RevisionEntry(
            id, pageId, blockId, action,
            author.id, author.displayName, author.domainAccount, author.publicKeyBase64,
            now, now, previousJson, newJson, signature
        )
    }

    fun getRevisions(pageId: String): List<RevisionEntry> =
        driver.query(
            """
            SELECT id, page_id, block_id, action, author_id, author_name, author_domain, author_key,
                   timestamp, group_start, previous_json, new_json, signature
            FROM revisions WHERE page_id = ? ORDER BY timestamp DESC
            """.trimIndent(),
            arrayOf(pageId)
        ) { row ->
            RevisionEntry(
                id = row.getString(0)!!,
                pageId = row.getString(1),
                blockId = row.getString(2),
                action = RevisionAction.fromWire(row.getString(3)!!),
                authorId = row.getString(4)!!,
                authorName = row.getString(5)!!,
                authorDomain = row.getString(6),
                authorKey = row.getString(7),
                timestamp = row.getLong(8),
                groupStart = row.getLong(9),
                previousJson = row.getString(10),
                newJson = row.getString(11),
                signature = row.getString(12)
            )
        }

    fun saveSnapshot(pageId: String, reason: String, jsonPayload: String): String {
        val id = newId()
        val now = System.currentTimeMillis()
        val gzipped = ByteArrayOutputStream().use { baos ->
            GZIPOutputStream(baos).use { it.write(jsonPayload.toByteArray(Charsets.UTF_8)) }
            baos.toByteArray()
        }
        driver.exec(
            "INSERT INTO snapshots(id, page_id, created_at, reason, payload) VALUES(?, ?, ?, ?, ?)",
            arrayOf(id, pageId, now, reason, gzipped)
        )
        return id
    }

    fun readSnapshotPayload(snapshotId: String): String? {
        val bytes = driver.query(
            "SELECT payload FROM snapshots WHERE id = ?",
            arrayOf(snapshotId)
        ) { it.getBlob(0) }.firstOrNull() ?: return null
        return GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes().toString(Charsets.UTF_8) }
    }

    // --- Comments ---

    fun createCommentThread(
        pageId: String,
        blockId: String,
        author: UserProfile,
        body: String,
        quotedText: String? = null,
        startOffset: Int? = null,
        endOffset: Int? = null,
        commentId: String = newId()
    ): CommentThread {
        val threadId = newId()
        val now = System.currentTimeMillis()
        driver.inTransaction {
            driver.exec(
                """
                INSERT INTO comment_threads(id, page_id, block_id, start_offset, end_offset, quoted_text, status, detached, created_at)
                VALUES(?, ?, ?, ?, ?, ?, 'open', 0, ?)
                """.trimIndent(),
                arrayOf(threadId, pageId, blockId, startOffset, endOffset, quotedText, now)
            )
            driver.exec(
                """
                INSERT INTO comments(id, thread_id, parent_id, author_id, author_name, author_domain, body, created_at)
                VALUES(?, ?, NULL, ?, ?, ?, ?, ?)
                """.trimIndent(),
                arrayOf(commentId, threadId, author.id, author.displayName, author.domainAccount, body, now)
            )
        }
        return CommentThread(threadId, pageId, blockId, startOffset, endOffset, quotedText, "open", false, now)
    }

    fun getCommentThreads(pageId: String): List<CommentThread> =
        driver.query(
            """
            SELECT id, page_id, block_id, start_offset, end_offset, quoted_text, status, detached, created_at, resolved_at, resolved_by
            FROM comment_threads WHERE page_id = ? ORDER BY created_at ASC
            """.trimIndent(),
            arrayOf(pageId)
        ) { row ->
            CommentThread(
                id = row.getString(0)!!,
                pageId = row.getString(1)!!,
                blockId = row.getString(2)!!,
                startOffset = if (row.isNull(3)) null else row.getLong(3).toInt(),
                endOffset = if (row.isNull(4)) null else row.getLong(4).toInt(),
                quotedText = row.getString(5),
                status = row.getString(6) ?: "open",
                detached = row.getLong(7) != 0L,
                createdAt = row.getLong(8),
                resolvedAt = if (row.isNull(9)) null else row.getLong(9),
                resolvedBy = row.getString(10)
            )
        }

    fun getComments(threadId: String): List<CommentItem> =
        driver.query(
            """
            SELECT id, thread_id, parent_id, author_id, author_name, author_domain, body, created_at, edited_at, deleted
            FROM comments WHERE thread_id = ? ORDER BY created_at ASC
            """.trimIndent(),
            arrayOf(threadId)
        ) { row ->
            CommentItem(
                id = row.getString(0)!!,
                threadId = row.getString(1)!!,
                parentId = row.getString(2),
                authorId = row.getString(3)!!,
                authorName = row.getString(4)!!,
                authorDomain = row.getString(5),
                body = row.getString(6) ?: "",
                createdAt = row.getLong(7),
                editedAt = if (row.isNull(8)) null else row.getLong(8),
                deleted = row.getLong(9) != 0L
            )
        }

    // --- Helpers ---

    private fun collectSubtreeIds(rootId: String, includeDeleted: Boolean = false): List<String> {
        val result = mutableListOf<String>()
        val queue = ArrayDeque<String>()
        queue.add(rootId)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            result.add(cur)
            val deletedClause = if (includeDeleted) "" else "AND deleted_at IS NULL"
            val children = driver.query(
                "SELECT id FROM blocks WHERE parent_id = ? $deletedClause",
                arrayOf(cur)
            ) { it.getString(0)!! }
            queue.addAll(children)
        }
        return result
    }

    private fun mapBlock(row: SqlRow): BlockRecord {
        val contentStr = row.getString(5) ?: "[]"
        val spans = runCatching { json.decodeFromString<List<RichTextSpan>>(contentStr) }.getOrDefault(emptyList())
        return BlockRecord(
            id = row.getString(0)!!,
            type = BlockType.fromWire(row.getString(1)!!),
            parentId = row.getString(2),
            pageId = row.getString(3),
            sortKey = row.getString(4)!!,
            content = spans,
            propsJson = row.getString(6) ?: "{}",
            createdAt = row.getLong(7),
            updatedAt = row.getLong(8),
            deletedAt = if (row.isNull(9)) null else row.getLong(9),
            deletedRoot = row.getLong(10) != 0L
        )
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
