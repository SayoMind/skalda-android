package com.skalda.core.p2p

import com.skalda.core.database.WorkspaceDatabase
import com.skalda.core.model.*
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class RemotePageMetadata(
    val sectionPageId: String,
    val hostPeerId: String,
    val hostDisplayName: String,
    val hostMachineName: String,
    val accessLevel: ShareAccessLevel,
    val status: RemoteSectionStatus
)

/**
 * Bidirectional, echo-loop-free, thread-safe bridge between local `WorkspaceDatabase` (SQLite)
 * and `P2PCoordinator` (CRDT over TLS/WebSocket), 100% parity with Windows `CrdtWorkspaceBridge.cs`.
 */
class CrdtWorkspaceBridge(
    private val db: WorkspaceDatabase,
    private val coordinator: P2PCoordinator,
    private val profileProvider: () -> UserProfile?,
    private val onWorkspaceExternallyChanged: () -> Unit = {}
) : Closeable {
    private val knownText = ConcurrentHashMap<String, String>()
    private val knownType = ConcurrentHashMap<String, String>()
    private val knownMeta = ConcurrentHashMap<String, Triple<String, String?, String?>>()
    private val applyingRemote = AtomicInteger(0)
    private val gate = Any()
    private val disposed = AtomicBoolean(false)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    init {
        coordinator.localSectionTreeProvider = { sectionId -> P2PForkService.buildSectionTree(db, sectionId) }
        coordinator.localSectionForkProvider = { pageId, includeSubpages -> P2PForkService.buildForkResponse(db, pageId, includeSubpages) }
        coordinator.onRemoteOperationsBatchApplied = { ops -> onRemoteOperationsBatchApplied(ops) }
        coordinator.onSectionTreeReceived = { tree -> onSectionTreeReceived(tree) }
        coordinator.onSectionDisconnected = { sectionId -> onSectionDisconnected(sectionId) }
    }

    fun isRemotePage(pageId: String): Boolean = getRemoteMetadataForPage(pageId) != null

    fun getRemoteMetadataForPage(pageId: String): RemotePageMetadata? {
        val tree = coordinator.getRemoteSectionForPage(pageId) ?: return null
        return RemotePageMetadata(
            sectionPageId = tree.sectionPageId,
            hostPeerId = tree.hostPeerId,
            hostDisplayName = tree.hostDisplayName,
            hostMachineName = tree.hostMachineName,
            accessLevel = ShareAccessLevel.fromWire(tree.accessLevel),
            status = coordinator.getRemoteSectionStatus(tree.sectionPageId)
        )
    }

    fun getRemotePageIds(): Set<String> =
        coordinator.getRemoteSections().flatMap { it.pages.map { p -> p.pageId } }.toSet()

    fun seedSectionSnapshot(sectionPageId: String, emitInitialOps: Boolean = false) {
        val profile = profileProvider()
        val canEmit = emitInitialOps && profile != null && coordinator.isAuthenticatedProfile
        val existingInserts = if (canEmit) {
            coordinator.crdt.allOperations()
                .filter { it.sectionPageId == sectionPageId && it.kind == CrdtOpKind.BLOCK_INSERT }
                .map { it.blockId }
                .toMutableSet()
        } else null

        fun walk(blockId: String) {
            val b = db.getBlock(blockId) ?: return
            if (b.deletedAt != null) return
            knownType[b.id] = b.type.wireName
            if (b.type.isPageLike) {
                val meta = db.getPageMeta(b.id)
                knownMeta[b.id] = Triple(meta?.title ?: "", meta?.icon, meta?.cover)
                knownText[b.id] = ""
                if (canEmit && b.id != sectionPageId && existingInserts!!.add(b.id)) {
                    coordinator.crdt.createBlockInsert(
                        sectionPageId, b.pageId ?: sectionPageId, b.id, b.parentId, b.sortKey, b.type.wireName,
                        profile!!.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64, b.propsJson
                    )
                    if (!meta?.title.isNullOrEmpty()) {
                        coordinator.crdt.createPageMetaUpdate(
                            sectionPageId, b.id, "title", meta!!.title,
                            profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
                        )
                    }
                    if (!meta?.icon.isNullOrEmpty()) {
                        coordinator.crdt.createPageMetaUpdate(
                            sectionPageId, b.id, "icon", meta!!.icon,
                            profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
                        )
                    }
                    if (!meta?.cover.isNullOrEmpty()) {
                        coordinator.crdt.createPageMetaUpdate(
                            sectionPageId, b.id, "cover", meta!!.cover,
                            profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
                        )
                    }
                }
            } else {
                val plain = b.plainText
                knownText[b.id] = plain
                val ownerPage = b.pageId ?: sectionPageId
                if (canEmit && existingInserts!!.add(b.id)) {
                    coordinator.crdt.createBlockInsert(
                        sectionPageId, ownerPage, b.id, b.parentId, b.sortKey, b.type.wireName,
                        profile!!.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64, b.propsJson
                    )
                    if (plain.isNotEmpty()) {
                        coordinator.crdt.createTextInsert(
                            sectionPageId, ownerPage, b.id, 0, plain,
                            profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
                        )
                    }
                }
            }
            for (child in db.getChildren(b.id)) {
                walk(child.id)
            }
        }
        synchronized(gate) { walk(sectionPageId) }
    }

    fun onLocalBlockChanged(blockId: String) {
        if (disposed.get() || !coordinator.isAuthenticatedProfile) return
        val profile = profileProvider() ?: return
        synchronized(gate) {
            val b = db.getBlock(blockId) ?: return
            val pageId = if (b.type.isPageLike) b.id else (b.pageId ?: b.parentId ?: "")
            val sectionId = coordinator.isSectionSharedOrRemote(pageId) ?: return

            if (b.deletedAt != null) {
                if (knownType.remove(b.id) != null) {
                    knownText.remove(b.id)
                    coordinator.crdt.createBlockDelete(
                        sectionId, pageId, b.id,
                        profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
                    )
                }
                return
            }

            val prevType = knownType[b.id]
            if (prevType == null) {
                knownType[b.id] = b.type.wireName
                coordinator.crdt.createBlockInsert(
                    sectionId, pageId, b.id, b.parentId, b.sortKey, b.type.wireName,
                    profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64, b.propsJson
                )
                val initText = b.plainText
                knownText[b.id] = initText
                if (initText.isNotEmpty()) {
                    coordinator.crdt.createTextInsert(
                        sectionId, pageId, b.id, 0, initText,
                        profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
                    )
                }
            } else {
                if (prevType != b.type.wireName) {
                    knownType[b.id] = b.type.wireName
                    coordinator.crdt.createBlockTypeChange(
                        sectionId, pageId, b.id, b.type.wireName,
                        profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
                    )
                }
                val newText = b.plainText
                val oldText = knownText[b.id] ?: ""
                if (oldText != newText) {
                    knownText[b.id] = newText
                    coordinator.syncTextDelta(sectionId, pageId, b.id, oldText, newText)
                }
            }
        }
    }

    fun onLocalPageMetaChanged(pageId: String) {
        if (disposed.get() || !coordinator.isAuthenticatedProfile) return
        val profile = profileProvider() ?: return
        synchronized(gate) {
            val sectionId = coordinator.isSectionSharedOrRemote(pageId) ?: return
            val meta = db.getPageMeta(pageId) ?: return
            val prev = knownMeta[pageId]
            if (prev?.first != meta.title) {
                coordinator.crdt.createPageMetaUpdate(
                    sectionId, pageId, "title", meta.title,
                    profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
                )
            }
            if (prev?.second != meta.icon) {
                coordinator.crdt.createPageMetaUpdate(
                    sectionId, pageId, "icon", meta.icon,
                    profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
                )
            }
            if (prev?.third != meta.cover) {
                coordinator.crdt.createPageMetaUpdate(
                    sectionId, pageId, "cover", meta.cover,
                    profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
                )
            }
            knownMeta[pageId] = Triple(meta.title, meta.icon, meta.cover)
        }
    }

    private fun onSectionTreeReceived(tree: SectionTreeSyncPayload) {
        if (disposed.get() || tree.pages.isEmpty()) return
        synchronized(gate) {
            applyingRemote.incrementAndGet()
            try {
                val now = System.currentTimeMillis()
                db.driver.inTransaction {
                    for (p in tree.pages) {
                        val existing = db.getBlock(p.pageId)
                        val blockType = if (p.isDatabase) BlockType.DATABASE.wireName else BlockType.PAGE.wireName
                        if (existing == null) {
                            db.driver.exec(
                                """
                                INSERT OR IGNORE INTO blocks(id, type, parent_id, page_id, sort_key, content, props, created_at, updated_at, deleted_at, deleted_root)
                                VALUES(?, ?, ?, ?, ?, '[]', ?, ?, ?, NULL, 0)
                                """.trimIndent(),
                                arrayOf(
                                    p.pageId,
                                    blockType,
                                    p.parentPageId,
                                    p.parentPageId,
                                    p.sortKey.ifEmpty { "a0" },
                                    """{"p2p_remote":"${tree.sectionPageId}"}""",
                                    now,
                                    now
                                )
                            )
                        }
                        db.driver.exec(
                            """
                            INSERT INTO pages(id, title, icon, cover)
                            VALUES(?, ?, ?, ?)
                            ON CONFLICT(id) DO UPDATE SET title=excluded.title, icon=excluded.icon, cover=excluded.cover
                            """.trimIndent(),
                            arrayOf(p.pageId, p.title, p.icon, p.cover)
                        )
                        knownType[p.pageId] = blockType
                        knownMeta[p.pageId] = Triple(p.title, p.icon, p.cover)
                    }
                }
            } finally {
                applyingRemote.decrementAndGet()
            }
        }
        onWorkspaceExternallyChanged()
    }

    private fun onSectionDisconnected(sectionPageId: String) {
        if (disposed.get() || sectionPageId.isBlank()) return
        synchronized(gate) {
            applyingRemote.incrementAndGet()
            try {
                val marker = """"p2p_remote":"$sectionPageId""""
                val remoteRoots = db.driver.query(
                    "SELECT id FROM blocks WHERE props LIKE ?",
                    arrayOf("%$marker%")
                ) { it.getString(0) ?: "" }.filter { it.isNotEmpty() }
                if (remoteRoots.isEmpty()) return

                val allToRemove = linkedSetOf<String>()
                fun collect(id: String) {
                    if (!allToRemove.add(id)) return
                    db.driver.query("SELECT id FROM blocks WHERE parent_id = ?", arrayOf(id)) {
                        it.getString(0) ?: ""
                    }.filter { it.isNotEmpty() }.forEach { collect(it) }
                }
                remoteRoots.forEach { collect(it) }

                // Delete leaf-first so self-referencing blocks.parent_id FK never fails
                val orderedDelete = allToRemove.toList().reversed()
                db.driver.inTransaction {
                    for (id in orderedDelete) {
                        db.driver.exec("DELETE FROM search WHERE block_id = ?", arrayOf(id))
                        db.driver.exec("DELETE FROM blocks WHERE id = ?", arrayOf(id))
                        knownType.remove(id)
                        knownText.remove(id)
                        knownMeta.remove(id)
                    }
                }
            } finally {
                applyingRemote.decrementAndGet()
            }
        }
        onWorkspaceExternallyChanged()
    }

    private fun onRemoteOperationsBatchApplied(ops: List<CrdtOperation>) {
        if (disposed.get() || ops.isEmpty()) return
        synchronized(gate) {
            applyingRemote.incrementAndGet()
            try {
                db.driver.inTransaction {
                    for (op in ops) {
                        applyRemoteOpInTransaction(op)
                    }
                }
            } finally {
                applyingRemote.decrementAndGet()
            }
        }
        onWorkspaceExternallyChanged()
    }

    private fun applyRemoteOpInTransaction(op: CrdtOperation) {
        val now = if (op.timestampUtcMs > 0) op.timestampUtcMs else System.currentTimeMillis()
        when (op.kind) {
            CrdtOpKind.BLOCK_INSERT -> {
                val bType = op.blockType ?: BlockType.PARAGRAPH.wireName
                db.driver.exec(
                    """
                    INSERT OR IGNORE INTO blocks(id, type, parent_id, page_id, sort_key, content, props, created_at, updated_at, deleted_at, deleted_root)
                    VALUES(?, ?, ?, ?, ?, '[]', ?, ?, ?, NULL, 0)
                    """.trimIndent(),
                    arrayOf(op.blockId, bType, op.parentId ?: op.pageId, op.pageId, op.sortKey ?: "a0", op.propsJson ?: "{}", now, now)
                )
                if (bType == BlockType.PAGE.wireName || bType == BlockType.DATABASE.wireName) {
                    db.driver.exec("INSERT OR IGNORE INTO pages(id, title) VALUES(?, '')", arrayOf(op.blockId))
                }
                knownType[op.blockId] = bType
                knownText.putIfAbsent(op.blockId, "")
                insertRemoteRevision(op, RevisionAction.CREATED, null, bType)
            }
            CrdtOpKind.BLOCK_DELETE -> {
                db.driver.exec(
                    "UPDATE blocks SET deleted_at = ?, deleted_root = 1, updated_at = ? WHERE id = ?",
                    arrayOf(now, now, op.blockId)
                )
                knownType.remove(op.blockId)
                knownText.remove(op.blockId)
                insertRemoteRevision(op, RevisionAction.DELETED, null, null)
            }
            CrdtOpKind.BLOCK_MOVE -> {
                db.driver.exec(
                    "UPDATE blocks SET parent_id = ?, sort_key = ?, updated_at = ? WHERE id = ?",
                    arrayOf(op.parentId, op.sortKey ?: "a0", now, op.blockId)
                )
                insertRemoteRevision(op, RevisionAction.MOVED, null, op.sortKey)
            }
            CrdtOpKind.BLOCK_TYPE_CHANGE -> {
                val bType = op.blockType ?: BlockType.PARAGRAPH.wireName
                db.driver.exec(
                    "UPDATE blocks SET type = ?, updated_at = ? WHERE id = ?",
                    arrayOf(bType, now, op.blockId)
                )
                knownType[op.blockId] = bType
                insertRemoteRevision(op, RevisionAction.UPDATED, null, bType)
            }
            CrdtOpKind.TEXT_INSERT, CrdtOpKind.TEXT_DELETE -> {
                val crdtText = coordinator.crdt.getBlockText(op.blockId)
                val richJson = json.encodeToString(listOf(RichTextSpan(crdtText)))
                db.driver.exec(
                    "UPDATE blocks SET content = ?, updated_at = ? WHERE id = ?",
                    arrayOf(richJson, now, op.blockId)
                )
                val prev = knownText[op.blockId]
                knownText[op.blockId] = crdtText
                insertRemoteRevision(op, RevisionAction.UPDATED, prev, crdtText)
            }
            CrdtOpKind.PAGE_META_UPDATE -> {
                val col = when (op.metaKey) {
                    "title" -> "title"
                    "icon" -> "icon"
                    "cover" -> "cover"
                    else -> null
                }
                if (col != null) {
                    db.driver.exec(
                        "UPDATE pages SET $col = ? WHERE id = ?",
                        arrayOf(op.metaValue, op.pageId)
                    )
                    val prev = knownMeta[op.pageId] ?: Triple("", null, null)
                    knownMeta[op.pageId] = when (col) {
                        "title" -> Triple(op.metaValue ?: "", prev.second, prev.third)
                        "icon" -> Triple(prev.first, op.metaValue, prev.third)
                        "cover" -> Triple(prev.first, prev.second, op.metaValue)
                        else -> prev
                    }
                    insertRemoteRevision(op, RevisionAction.PROPERTY_CHANGED, op.metaKey, op.metaValue)
                }
            }
            CrdtOpKind.DATABASE_CELL_SET -> {
                val propId = op.propertyId ?: return
                db.driver.exec(
                    "INSERT OR REPLACE INTO db_values(page_id, property_id, value) VALUES(?, ?, ?)",
                    arrayOf(op.pageId, propId, op.cellValueJson ?: "")
                )
                insertRemoteRevision(op, RevisionAction.PROPERTY_CHANGED, propId, op.cellValueJson)
            }
            CrdtOpKind.COMMENT_ADD -> {
                val cid = op.commentId ?: return
                val threadId = "p2p_thread_${op.blockId}"
                db.driver.exec(
                    "INSERT OR IGNORE INTO comment_threads(id, page_id, block_id, status, created_at) VALUES(?, ?, ?, 'open', ?)",
                    arrayOf(threadId, op.pageId, op.blockId, now)
                )
                db.driver.exec(
                    """
                    INSERT OR IGNORE INTO comments(id, thread_id, author_id, author_name, author_domain, body, created_at)
                    VALUES(?, ?, ?, ?, ?, ?, ?)
                    """.trimIndent(),
                    arrayOf(cid, threadId, op.authorId, op.authorName, op.authorDomainAccount, op.commentBody ?: "", now)
                )
                insertRemoteRevision(op, RevisionAction.COMMENTED, null, op.commentBody)
            }
        }
    }

    private fun insertRemoteRevision(op: CrdtOperation, action: RevisionAction, prev: String?, next: String?) {
        val revId = "${op.id.lamport}-${op.id.peerId}-${op.id.seq}"
        db.driver.exec(
            """
            INSERT OR IGNORE INTO revisions(id, page_id, block_id, action, author_id, author_name, author_domain, author_key, timestamp, group_start, previous_json, new_json, signature)
            VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NULL)
            """.trimIndent(),
            arrayOf(
                revId,
                op.pageId,
                op.blockId,
                action.wireName,
                op.authorId,
                op.authorName,
                op.authorDomainAccount,
                op.authorPublicKey,
                op.timestampUtcMs,
                op.timestampUtcMs,
                prev,
                next
            )
        )
    }

    override fun close() {
        if (!disposed.compareAndSet(false, true)) return
        coordinator.onRemoteOperationsBatchApplied = null
        coordinator.onSectionTreeReceived = null
        coordinator.onSectionDisconnected = null
    }
}
