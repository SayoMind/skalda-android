package com.skalda.core.p2p

import com.skalda.core.model.RevisionAction
import com.skalda.core.model.RevisionEntry
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Deterministic total-order operation ID matching Windows (`Skalda.Core.P2P.Crdt.CrdtOpId`).
 */
@Serializable
data class CrdtOpId(
    @SerialName("l") val lamport: Long,
    @SerialName("p") val peerId: String,
    @SerialName("s") val seq: Long
) : Comparable<CrdtOpId> {
    override fun compareTo(other: CrdtOpId): Int {
        val lCmp = lamport.compareTo(other.lamport)
        if (lCmp != 0) return lCmp
        val pCmp = peerId.compareTo(other.peerId)
        if (pCmp != 0) return pCmp
        return seq.compareTo(other.seq)
    }

    companion object {
        val ZERO = CrdtOpId(0L, "", 0L)
    }
}

class VectorClock {
    private val clock = mutableMapOf<String, Long>()

    fun get(peerId: String): Long = clock[peerId] ?: 0L

    fun increment(peerId: String): Long {
        val next = get(peerId) + 1L
        clock[peerId] = next
        return next
    }

    fun merge(remote: Map<String, Long>?) {
        if (remote == null) return
        for ((peerId, v) in remote) {
            val cur = clock[peerId] ?: 0L
            if (v > cur) clock[peerId] = v
        }
    }

    fun snapshot(): Map<String, Long> = clock.toMap()
}

object CrdtOpKind {
    const val BLOCK_INSERT = 1
    const val BLOCK_MOVE = 2
    const val BLOCK_DELETE = 3
    const val BLOCK_TYPE_CHANGE = 4
    const val TEXT_INSERT = 5
    const val TEXT_DELETE = 6
    const val DATABASE_PROPERTY_UPSERT = 7
    const val DATABASE_CELL_SET = 8
    const val COMMENT_ADD = 9
    const val PAGE_META_UPDATE = 10
    const val DATABASE_VIEW_UPSERT = 11
    const val DATABASE_PROPERTY_DELETE = 12
}

@Serializable
data class DatabaseViewPayload(
    val id: String,
    val ownerBlock: String? = null,
    val name: String,
    val type: String,
    val config: String,
    val sortKey: String
)

@Serializable
data class CrdtOperation(
    val id: CrdtOpId,
    val kind: Int,
    val sectionPageId: String,
    val pageId: String,
    val blockId: String,
    val authorId: String,
    val authorName: String,
    val authorDomainAccount: String? = null,
    val authorPublicKey: String? = null,
    val timestampUtcMs: Long,
    val parentId: String? = null,
    val sortKey: String? = null,
    val blockType: String? = null,
    val propsJson: String? = null,
    val anchorOpId: CrdtOpId? = null,
    val targetOpId: CrdtOpId? = null,
    val textValue: String? = null,
    val utf16Unit: Int? = null,
    val view: DatabaseViewPayload? = null,
    val propertyId: String? = null,
    val propertyName: String? = null,
    val propertyType: String? = null,
    val propertyConfigJson: String? = null,
    val cellValueJson: String? = null,
    val commentId: String? = null,
    val commentBody: String? = null,
    val metaKey: String? = null,
    val metaValue: String? = null,
    val vectorClock: Map<String, Long>? = null
)

/**
 * Replicated Growable Array (RGA) character buffer matching Windows `RgaTextBuffer`.
 */
class RgaTextBuffer {
    private class Node(
        val id: CrdtOpId,
        val ch: Char,
        var deleted: Boolean = false
    )

    private val nodes = mutableListOf<Node>()
    private val indexById = HashMap<CrdtOpId, Int>()
    private val pendingOrphans = mutableListOf<CrdtOperation>()

    fun getText(): String {
        val sb = StringBuilder(nodes.size)
        for (n in nodes) {
            if (!n.deleted) sb.append(n.ch)
        }
        return sb.toString()
    }

    val visibleLength: Int get() = nodes.count { !it.deleted }

    fun getOpIdAtVisibleIndex(visibleIndex: Int): CrdtOpId? {
        if (visibleIndex < 0) return null
        var seen = 0
        for (n in nodes) {
            if (n.deleted) continue
            if (seen == visibleIndex) return n.id
            seen++
        }
        return null
    }

    fun applyInsert(id: CrdtOpId, anchorOpId: CrdtOpId?, ch: Char, caretRef: IntArray): Boolean {
        if (indexById.containsKey(id)) return false
        var insertAt = when {
            anchorOpId == null -> 0
            indexById.containsKey(anchorOpId) -> indexById[anchorOpId]!! + 1
            else -> return false
        }
        while (insertAt < nodes.size && nodes[insertAt].id > id) {
            insertAt++
        }
        var visibleBefore = 0
        for (i in 0 until insertAt) {
            if (!nodes[i].deleted) visibleBefore++
        }
        nodes.add(insertAt, Node(id, ch))
        rebuildIndex()
        if (visibleBefore <= caretRef[0]) caretRef[0]++
        return true
    }

    fun applyDelete(targetOpId: CrdtOpId, caretRef: IntArray): Boolean {
        val idx = indexById[targetOpId] ?: return false
        val node = nodes[idx]
        if (node.deleted) return true
        var visibleBefore = 0
        for (i in 0 until idx) {
            if (!nodes[i].deleted) visibleBefore++
        }
        node.deleted = true
        if (visibleBefore < caretRef[0] && caretRef[0] > 0) caretRef[0]--
        return true
    }

    private fun rebuildIndex() {
        indexById.clear()
        for (i in nodes.indices) {
            indexById[nodes[i].id] = i
        }
    }

    internal fun queuePending(op: CrdtOperation) {
        pendingOrphans.add(op)
    }

    internal fun drainPending(caretRef: IntArray) {
        if (pendingOrphans.isEmpty()) return
        var progressed: Boolean
        do {
            progressed = false
            for (i in pendingOrphans.lastIndex downTo 0) {
                val op = pendingOrphans[i]
                val ok = when (op.kind) {
                    CrdtOpKind.TEXT_INSERT -> !op.textValue.isNullOrEmpty() &&
                        applyInsert(op.id, op.anchorOpId, op.character(), caretRef)
                    CrdtOpKind.TEXT_DELETE -> op.targetOpId != null &&
                        applyDelete(op.targetOpId, caretRef)
                    else -> false
                }
                if (ok) {
                    pendingOrphans.removeAt(i)
                    progressed = true
                }
            }
        } while (progressed)
    }
}

class CrdtBlockState(val blockId: String) {
    var sectionPageId: String = ""
    var pageId: String = ""
    var parentId: String? = null
    var sortKey: String = "V"
    var blockType: String = "paragraph"
    var propsJson: String = "{}"
    var isDeleted: Boolean = false
    val text: RgaTextBuffer = RgaTextBuffer()

    internal var insertClock: CrdtOpId = CrdtOpId.ZERO
    internal var moveClock: CrdtOpId = CrdtOpId.ZERO
    internal var typeClock: CrdtOpId = CrdtOpId.ZERO
    internal var deleteClock: CrdtOpId = CrdtOpId.ZERO
}

data class CrdtDbPropertyState(
    val propertyId: String,
    val databaseId: String,
    val name: String,
    val type: String,
    val configJson: String,
    val clock: CrdtOpId,
    val sortKey: String? = null,
    val isDeleted: Boolean = false
)

data class CrdtDbCellState(
    val pageId: String,
    val propertyId: String,
    val valueJson: String,
    val clock: CrdtOpId
)

data class CrdtCommentState(
    val commentId: String,
    val pageId: String,
    val blockId: String?,
    val authorId: String,
    val authorName: String,
    val authorDomainAccount: String?,
    val body: String,
    val timestampUtcMs: Long
)

/**
 * Operational CRDT engine 100% compatible with Windows `CrdtDocumentEngine.cs`:
 * VectorClock + Lamport + deterministic PeerId tie-breaker, RGA text, blocks,
 * page metadata (`SetPageMeta`), DB properties/cells, comments, deduplication, and RevisionEntry attribution.
 */
class CrdtDocumentEngine(private val localPeerId: String) {
    init {
        require(localPeerId.isNotBlank()) { "Local peer ID is required." }
    }

    private var lamport = 0L
    private var seq = 0L
    private val vectorClock = VectorClock()
    private val seenOpIds = HashSet<CrdtOpId>()
    private val log = mutableListOf<CrdtOperation>()
    private val blocks = HashMap<String, CrdtBlockState>()
    private val pageMeta = HashMap<Pair<String, String>, Pair<String?, CrdtOpId>>()
    private val dbViews = HashMap<Pair<String, String>, CrdtOperation>()
    private val dbProperties = HashMap<String, CrdtDbPropertyState>()
    private val dbCells = HashMap<Pair<String, String>, CrdtDbCellState>()
    private val comments = HashMap<String, CrdtCommentState>()
    private val gate = Any()

    @Volatile var onRevisionRecorded: ((RevisionEntry) -> Unit)? = null
    @Volatile var onLocalOperationsGenerated: ((List<CrdtOperation>) -> Unit)? = null

    val lamportClock: Long get() = synchronized(gate) { lamport }

    fun allOperations(): List<CrdtOperation> = synchronized(gate) { log.toList() }

    fun getBlockText(blockId: String): String = synchronized(gate) { blocks[blockId]?.text?.getText() ?: "" }

    fun getBlock(blockId: String): CrdtBlockState? = synchronized(gate) { blocks[blockId] }

    fun getPageMeta(pageId: String, metaKey: String): Pair<String?, CrdtOpId>? =
        synchronized(gate) { pageMeta[pageId to metaKey] }

    fun getDatabaseProperty(propertyId: String): CrdtDbPropertyState? =
        synchronized(gate) { dbProperties[propertyId] }

    fun getDbCell(pageId: String, propertyId: String): CrdtDbCellState? =
        synchronized(gate) { dbCells[pageId to propertyId] }

    /**
     * Clears all CRDT operations, deduplication history (`seenOpIds`), and in-memory state
     * belonging to `sectionPageId` so a subsequent reconnect and `CrdtSnapshotResponse`
     * fully restores all blocks and metadata instead of dropping them as duplicates.
     * Matches Windows `CrdtDocumentEngine.ForgetSection`.
     */
    fun forgetSection(sectionPageId: String) {
        if (sectionPageId.isBlank()) return
        synchronized(gate) {
            val pageIds = hashSetOf(sectionPageId)
            val blockIds = HashSet<String>()
            val propIds = HashSet<String>()
            val commentIds = HashSet<String>()

            for (i in log.lastIndex downTo 0) {
                val op = log[i]
                if (op.sectionPageId != sectionPageId) continue
                seenOpIds.remove(op.id)
                if (op.pageId.isNotEmpty()) pageIds.add(op.pageId)
                if (op.blockId.isNotEmpty()) blockIds.add(op.blockId)
                if (!op.propertyId.isNullOrEmpty()) propIds.add(op.propertyId)
                if (!op.commentId.isNullOrEmpty()) commentIds.add(op.commentId)
                log.removeAt(i)
            }

            for (key in blocks.keys.toList()) {
                val b = blocks[key] ?: continue
                if (b.sectionPageId == sectionPageId || blockIds.contains(key) || pageIds.contains(b.pageId)) {
                    blocks.remove(key)
                }
            }

            for (key in pageMeta.keys.toList()) {
                if (pageIds.contains(key.first)) {
                    pageMeta.remove(key)
                }
            }

            dbViews.keys.removeAll { it.first in pageIds }
            for (key in dbProperties.keys.toList()) {
                val p = dbProperties[key] ?: continue
                if (propIds.contains(key) || pageIds.contains(p.databaseId)) {
                    dbProperties.remove(key)
                }
            }

            for (key in dbCells.keys.toList()) {
                if (pageIds.contains(key.first) || propIds.contains(key.second)) {
                    dbCells.remove(key)
                }
            }

            for (key in comments.keys.toList()) {
                val c = comments[key] ?: continue
                if (commentIds.contains(key) || pageIds.contains(c.pageId)) {
                    comments.remove(key)
                }
            }
        }
    }

    fun nextOpId(): CrdtOpId = synchronized(gate) {
        lamport++
        seq++
        vectorClock.increment(localPeerId)
        CrdtOpId(lamport, localPeerId, seq)
    }

    fun createPageMetaUpdate(
        sectionPageId: String,
        pageId: String,
        metaKey: String,
        metaValue: String?,
        authorId: String,
        authorName: String,
        authorDomainAccount: String? = null,
        authorPublicKey: String? = null
    ): CrdtOperation {
        val op = synchronized(gate) {
            val id = nextOpId()
            CrdtOperation(
                id = id,
                kind = CrdtOpKind.PAGE_META_UPDATE,
                sectionPageId = sectionPageId,
                pageId = pageId,
                blockId = pageId,
                authorId = authorId,
                authorName = authorName,
                authorDomainAccount = authorDomainAccount,
                authorPublicKey = authorPublicKey,
                timestampUtcMs = System.currentTimeMillis(),
                metaKey = metaKey,
                metaValue = metaValue,
                vectorClock = vectorClock.snapshot()
            ).also { applyOperation(it, isRemote = false) }
        }
        onLocalOperationsGenerated?.invoke(listOf(op))
        return op
    }

    fun createBlockInsert(
        sectionPageId: String,
        pageId: String,
        blockId: String,
        parentId: String?,
        sortKey: String,
        blockType: String,
        authorId: String,
        authorName: String,
        authorDomainAccount: String? = null,
        authorPublicKey: String? = null,
        propsJson: String? = "{}"
    ): CrdtOperation {
        val op = synchronized(gate) {
            val id = nextOpId()
            CrdtOperation(
                id = id,
                kind = CrdtOpKind.BLOCK_INSERT,
                sectionPageId = sectionPageId,
                pageId = pageId,
                blockId = blockId,
                authorId = authorId,
                authorName = authorName,
                authorDomainAccount = authorDomainAccount,
                authorPublicKey = authorPublicKey,
                timestampUtcMs = System.currentTimeMillis(),
                parentId = parentId,
                sortKey = sortKey,
                blockType = blockType,
                propsJson = propsJson ?: "{}",
                vectorClock = vectorClock.snapshot()
            ).also { applyOperation(it, isRemote = false) }
        }
        onLocalOperationsGenerated?.invoke(listOf(op))
        return op
    }

    fun createBlockMove(
        sectionPageId: String,
        pageId: String,
        blockId: String,
        parentId: String?,
        sortKey: String,
        authorId: String,
        authorName: String,
        authorDomainAccount: String? = null,
        authorPublicKey: String? = null
    ): CrdtOperation {
        val op = synchronized(gate) {
            val id = nextOpId()
            CrdtOperation(
                id = id,
                kind = CrdtOpKind.BLOCK_MOVE,
                sectionPageId = sectionPageId,
                pageId = pageId,
                blockId = blockId,
                authorId = authorId,
                authorName = authorName,
                authorDomainAccount = authorDomainAccount,
                authorPublicKey = authorPublicKey,
                timestampUtcMs = System.currentTimeMillis(),
                parentId = parentId,
                sortKey = sortKey,
                vectorClock = vectorClock.snapshot()
            ).also { applyOperation(it, isRemote = false) }
        }
        onLocalOperationsGenerated?.invoke(listOf(op))
        return op
    }

    fun createBlockDelete(
        sectionPageId: String,
        pageId: String,
        blockId: String,
        authorId: String,
        authorName: String,
        authorDomainAccount: String? = null,
        authorPublicKey: String? = null
    ): CrdtOperation {
        val op = synchronized(gate) {
            val id = nextOpId()
            CrdtOperation(
                id = id,
                kind = CrdtOpKind.BLOCK_DELETE,
                sectionPageId = sectionPageId,
                pageId = pageId,
                blockId = blockId,
                authorId = authorId,
                authorName = authorName,
                authorDomainAccount = authorDomainAccount,
                authorPublicKey = authorPublicKey,
                timestampUtcMs = System.currentTimeMillis(),
                vectorClock = vectorClock.snapshot()
            ).also { applyOperation(it, isRemote = false) }
        }
        onLocalOperationsGenerated?.invoke(listOf(op))
        return op
    }

    fun createBlockTypeChange(
        sectionPageId: String,
        pageId: String,
        blockId: String,
        blockType: String,
        authorId: String,
        authorName: String,
        authorDomainAccount: String? = null,
        authorPublicKey: String? = null
    ): CrdtOperation {
        val op = synchronized(gate) {
            val id = nextOpId()
            CrdtOperation(
                id = id,
                kind = CrdtOpKind.BLOCK_TYPE_CHANGE,
                sectionPageId = sectionPageId,
                pageId = pageId,
                blockId = blockId,
                authorId = authorId,
                authorName = authorName,
                authorDomainAccount = authorDomainAccount,
                authorPublicKey = authorPublicKey,
                timestampUtcMs = System.currentTimeMillis(),
                blockType = blockType,
                vectorClock = vectorClock.snapshot()
            ).also { applyOperation(it, isRemote = false) }
        }
        onLocalOperationsGenerated?.invoke(listOf(op))
        return op
    }

    fun createTextInsert(
        sectionPageId: String,
        pageId: String,
        blockId: String,
        visibleIndex: Int,
        text: String,
        authorId: String,
        authorName: String,
        authorDomainAccount: String? = null,
        authorPublicKey: String? = null
    ): List<CrdtOperation> {
        if (text.isEmpty()) return emptyList()
        val generated = mutableListOf<CrdtOperation>()
        synchronized(gate) {
            val block = getOrCreateBlock(sectionPageId, pageId, blockId)
            var anchor = if (visibleIndex <= 0) null else block.text.getOpIdAtVisibleIndex(visibleIndex - 1)
            val caretRef = intArrayOf(visibleIndex)
            for (ch in text) {
                val id = nextOpId()
                val op = CrdtOperation(
                    id = id,
                    kind = CrdtOpKind.TEXT_INSERT,
                    sectionPageId = sectionPageId,
                    pageId = pageId,
                    blockId = blockId,
                    authorId = authorId,
                    authorName = authorName,
                    authorDomainAccount = authorDomainAccount,
                    authorPublicKey = authorPublicKey,
                    timestampUtcMs = System.currentTimeMillis(),
                    anchorOpId = anchor,
                    textValue = if (ch.isSurrogate()) "\uFFFD" else ch.toString(),
                    utf16Unit = ch.code.takeIf { ch.isSurrogate() },
                    vectorClock = vectorClock.snapshot()
                )
                applyOperation(op, isRemote = false, caretRef = caretRef)
                generated.add(op)
                anchor = id
            }
        }
        if (generated.isNotEmpty()) onLocalOperationsGenerated?.invoke(generated)
        return generated
    }

    fun createTextDelete(
        sectionPageId: String,
        pageId: String,
        blockId: String,
        visibleIndex: Int,
        length: Int,
        authorId: String,
        authorName: String,
        authorDomainAccount: String? = null,
        authorPublicKey: String? = null
    ): List<CrdtOperation> {
        if (length <= 0) return emptyList()
        val generated = mutableListOf<CrdtOperation>()
        synchronized(gate) {
            val block = getOrCreateBlock(sectionPageId, pageId, blockId)
            val caretRef = intArrayOf(visibleIndex)
            for (i in 0 until length) {
                val target = block.text.getOpIdAtVisibleIndex(visibleIndex) ?: break
                val id = nextOpId()
                val op = CrdtOperation(
                    id = id,
                    kind = CrdtOpKind.TEXT_DELETE,
                    sectionPageId = sectionPageId,
                    pageId = pageId,
                    blockId = blockId,
                    authorId = authorId,
                    authorName = authorName,
                    authorDomainAccount = authorDomainAccount,
                    authorPublicKey = authorPublicKey,
                    timestampUtcMs = System.currentTimeMillis(),
                    targetOpId = target,
                    vectorClock = vectorClock.snapshot()
                )
                applyOperation(op, isRemote = false, caretRef = caretRef)
                generated.add(op)
            }
        }
        if (generated.isNotEmpty()) onLocalOperationsGenerated?.invoke(generated)
        return generated
    }

    fun getDatabaseView(databaseId: String, id: String): DatabaseViewPayload? =
        synchronized(gate) { dbViews[databaseId to id]?.view }

    fun createDatabaseViewUpsert(
        sectionPageId: String, databaseId: String, view: DatabaseViewPayload,
        authorId: String, authorName: String, domain: String? = null, publicKey: String? = null
    ): CrdtOperation {
        val op = synchronized(gate) {
            CrdtOperation(
                id = nextOpId(), kind = CrdtOpKind.DATABASE_VIEW_UPSERT, sectionPageId = sectionPageId,
                pageId = databaseId, blockId = databaseId, authorId = authorId, authorName = authorName,
                authorDomainAccount = domain, authorPublicKey = publicKey, timestampUtcMs = System.currentTimeMillis(),
                view = view, vectorClock = vectorClock.snapshot()
            ).also { applyOperation(it, isRemote = false) }
        }
        onLocalOperationsGenerated?.invoke(listOf(op))
        return op
    }

    fun createDatabasePropertyUpsert(
        sectionPageId: String,
        databaseId: String,
        propertyId: String,
        propertyName: String,
        propertyType: String,
        configJson: String,
        authorId: String,
        authorName: String,
        authorDomainAccount: String? = null,
        authorPublicKey: String? = null,
        sortKey: String? = null,
        deleted: Boolean = false
    ): CrdtOperation {
        val op = synchronized(gate) {
            val id = nextOpId()
            CrdtOperation(
                id = id,
                kind = if (deleted) CrdtOpKind.DATABASE_PROPERTY_DELETE else CrdtOpKind.DATABASE_PROPERTY_UPSERT,
                sortKey = sortKey,
                sectionPageId = sectionPageId,
                pageId = databaseId,
                blockId = databaseId,
                authorId = authorId,
                authorName = authorName,
                authorDomainAccount = authorDomainAccount,
                authorPublicKey = authorPublicKey,
                timestampUtcMs = System.currentTimeMillis(),
                propertyId = propertyId,
                propertyName = propertyName,
                propertyType = propertyType,
                propertyConfigJson = configJson,
                vectorClock = vectorClock.snapshot()
            ).also { applyOperation(it, isRemote = false) }
        }
        onLocalOperationsGenerated?.invoke(listOf(op))
        return op
    }

    fun createDatabaseCellSet(
        sectionPageId: String,
        rowPageId: String,
        propertyId: String,
        valueJson: String,
        authorId: String,
        authorName: String,
        authorDomainAccount: String? = null,
        authorPublicKey: String? = null
    ): CrdtOperation {
        val op = synchronized(gate) {
            val id = nextOpId()
            CrdtOperation(
                id = id,
                kind = CrdtOpKind.DATABASE_CELL_SET,
                sectionPageId = sectionPageId,
                pageId = rowPageId,
                blockId = rowPageId,
                authorId = authorId,
                authorName = authorName,
                authorDomainAccount = authorDomainAccount,
                authorPublicKey = authorPublicKey,
                timestampUtcMs = System.currentTimeMillis(),
                propertyId = propertyId,
                cellValueJson = valueJson,
                vectorClock = vectorClock.snapshot()
            ).also { applyOperation(it, isRemote = false) }
        }
        onLocalOperationsGenerated?.invoke(listOf(op))
        return op
    }

    fun createCommentAdd(
        sectionPageId: String,
        pageId: String,
        blockId: String?,
        commentId: String,
        body: String,
        authorId: String,
        authorName: String,
        authorDomainAccount: String? = null,
        authorPublicKey: String? = null
    ): CrdtOperation {
        val op = synchronized(gate) {
            val id = nextOpId()
            CrdtOperation(
                id = id,
                kind = CrdtOpKind.COMMENT_ADD,
                sectionPageId = sectionPageId,
                pageId = pageId,
                blockId = blockId ?: pageId,
                authorId = authorId,
                authorName = authorName,
                authorDomainAccount = authorDomainAccount,
                authorPublicKey = authorPublicKey,
                timestampUtcMs = System.currentTimeMillis(),
                commentId = commentId,
                commentBody = body,
                vectorClock = vectorClock.snapshot()
            ).also { applyOperation(it, isRemote = false) }
        }
        onLocalOperationsGenerated?.invoke(listOf(op))
        return op
    }

    /**
     * Convenience wrapper preserving backward compatibility for unit tests.
     */
    fun createLocalOp(
        kind: Int,
        sectionPageId: String,
        pageId: String,
        blockId: String,
        authorName: String,
        textValue: String? = null,
        blockType: String? = null
    ): CrdtOperation {
        return when (kind) {
            CrdtOpKind.TEXT_INSERT -> createTextInsert(
                sectionPageId, pageId, blockId, getBlockText(blockId).length, textValue.orEmpty(),
                localPeerId, authorName
            ).last()
            CrdtOpKind.BLOCK_DELETE -> createBlockDelete(sectionPageId, pageId, blockId, localPeerId, authorName)
            else -> createBlockInsert(sectionPageId, pageId, blockId, pageId, "V", blockType ?: "paragraph", localPeerId, authorName)
        }
    }

    fun applyOperation(op: CrdtOperation, senderAccess: ShareAccessLevel): Boolean {
        if (senderAccess != ShareAccessLevel.EDIT) return false
        return applyOperation(op, isRemote = true)
    }

    fun applyOperation(op: CrdtOperation, isRemote: Boolean, caretRef: IntArray = intArrayOf(0)): Boolean {
        var revision: RevisionEntry? = null
        synchronized(gate) {
            if (!seenOpIds.add(op.id)) return false
            lamport = maxOf(lamport, op.id.lamport) + 1L
            vectorClock.merge(op.vectorClock)
            log.add(op)

            when (op.kind) {
                CrdtOpKind.BLOCK_INSERT -> {
                    val b = getOrCreateBlock(op.sectionPageId, op.pageId, op.blockId)
                    if (op.id >= b.insertClock) {
                        b.pageId = op.pageId
                        b.propsJson = op.propsJson ?: b.propsJson
                        b.insertClock = op.id
                        if (op.id > b.deleteClock) b.isDeleted = false
                    }
                    // Independent LWW registers for position and block type so concurrent
                    // BlockInsert (e.g. props/checkbox update) never rolls back newer BlockMove/BlockTypeChange
                    if (op.id >= b.moveClock) {
                        b.parentId = op.parentId
                        b.sortKey = op.sortKey ?: b.sortKey
                        b.moveClock = op.id
                    }
                    if (op.id >= b.typeClock && op.blockType != null) {
                        b.blockType = op.blockType
                        b.typeClock = op.id
                    }
                    revision = makeRevision(op, RevisionAction.CREATED, null, b.blockType)
                }
                CrdtOpKind.BLOCK_MOVE -> {
                    val b = getOrCreateBlock(op.sectionPageId, op.pageId, op.blockId)
                    if (op.id >= b.moveClock) {
                        b.parentId = op.parentId
                        b.sortKey = op.sortKey ?: b.sortKey
                        b.moveClock = op.id
                    }
                    revision = makeRevision(op, RevisionAction.MOVED, null, b.sortKey)
                }
                CrdtOpKind.BLOCK_DELETE -> {
                    val b = getOrCreateBlock(op.sectionPageId, op.pageId, op.blockId)
                    if (op.id >= b.deleteClock) {
                        b.isDeleted = true
                        b.deleteClock = op.id
                    }
                    revision = makeRevision(op, RevisionAction.DELETED, null, null)
                }
                CrdtOpKind.BLOCK_TYPE_CHANGE -> {
                    val b = getOrCreateBlock(op.sectionPageId, op.pageId, op.blockId)
                    val prev = b.blockType
                    if (op.id >= b.typeClock && op.blockType != null) {
                        b.blockType = op.blockType
                        b.typeClock = op.id
                    }
                    revision = makeRevision(op, RevisionAction.UPDATED, prev, b.blockType)
                }
                CrdtOpKind.TEXT_INSERT -> {
                    val b = getOrCreateBlock(op.sectionPageId, op.pageId, op.blockId)
                    val prevText = b.text.getText()
                    val textVal = op.textValue
                    if (!textVal.isNullOrEmpty()) {
                        val ch = op.character()
                        if (!b.text.applyInsert(op.id, op.anchorOpId, ch, caretRef)) {
                            b.text.queuePending(op)
                        } else {
                            b.text.drainPending(caretRef)
                        }
                    }
                    revision = makeRevision(op, RevisionAction.UPDATED, prevText, b.text.getText())
                }
                CrdtOpKind.TEXT_DELETE -> {
                    val b = getOrCreateBlock(op.sectionPageId, op.pageId, op.blockId)
                    val prevText = b.text.getText()
                    val target = op.targetOpId
                    if (target != null) {
                        if (!b.text.applyDelete(target, caretRef)) {
                            b.text.queuePending(op)
                        } else {
                            b.text.drainPending(caretRef)
                        }
                    }
                    revision = makeRevision(op, RevisionAction.UPDATED, prevText, b.text.getText())
                }
                CrdtOpKind.PAGE_META_UPDATE -> {
                    val key = op.metaKey
                    if (key != null) {
                        val mapKey = op.pageId to key
                        val existing = pageMeta[mapKey]
                        if (existing == null || op.id >= existing.second) {
                            pageMeta[mapKey] = op.metaValue to op.id
                        }
                    }
                    revision = makeRevision(op, RevisionAction.PROPERTY_CHANGED, op.metaKey, op.metaValue)
                }
                CrdtOpKind.DATABASE_VIEW_UPSERT -> {
                    op.view?.let { view ->
                        val key = op.pageId to view.id
                        if (op.id >= (dbViews[key]?.id ?: CrdtOpId.ZERO)) dbViews[key] = op
                    }
                }
                CrdtOpKind.DATABASE_PROPERTY_DELETE, CrdtOpKind.DATABASE_PROPERTY_UPSERT -> {
                    val propId = op.propertyId
                    if (propId != null) {
                        val existing = dbProperties[propId]
                        if (existing == null || op.id >= existing.clock) {
                            dbProperties[propId] = CrdtDbPropertyState(
                                propertyId = propId,
                                databaseId = op.pageId,
                                name = op.propertyName ?: "",
                                type = op.propertyType ?: "text",
                                configJson = op.propertyConfigJson ?: "{}",
                                sortKey = op.sortKey ?: existing?.sortKey,
                                isDeleted = op.kind == CrdtOpKind.DATABASE_PROPERTY_DELETE,
                                clock = op.id
                            )
                        }
                        revision = makeRevision(op, RevisionAction.PROPERTY_CHANGED, existing?.name, op.propertyName)
                    }
                }
                CrdtOpKind.DATABASE_CELL_SET -> {
                    val propId = op.propertyId
                    if (propId != null) {
                        val key = op.pageId to propId
                        val existing = dbCells[key]
                        if (existing == null || op.id >= existing.clock) {
                            dbCells[key] = CrdtDbCellState(op.pageId, propId, op.cellValueJson ?: "null", op.id)
                        }
                        revision = makeRevision(op, RevisionAction.PROPERTY_CHANGED, existing?.valueJson, op.cellValueJson)
                    }
                }
                CrdtOpKind.COMMENT_ADD -> {
                    val cid = op.commentId
                    if (cid != null && !comments.containsKey(cid)) {
                        comments[cid] = CrdtCommentState(
                            commentId = cid,
                            pageId = op.pageId,
                            blockId = if (op.blockId == op.pageId) null else op.blockId,
                            authorId = op.authorId,
                            authorName = op.authorName,
                            authorDomainAccount = op.authorDomainAccount,
                            body = op.commentBody ?: "",
                            timestampUtcMs = op.timestampUtcMs
                        )
                        revision = makeRevision(op, RevisionAction.COMMENTED, null, op.commentBody)
                    }
                }
            }
        }
        if (isRemote && revision != null) {
            onRevisionRecorded?.invoke(revision!!)
        }
        return true
    }

    private fun getOrCreateBlock(sectionPageId: String, pageId: String, blockId: String): CrdtBlockState {
        val existing = blocks[blockId]
        if (existing != null) {
            if (existing.sectionPageId.isEmpty() && sectionPageId.isNotEmpty()) {
                existing.sectionPageId = sectionPageId
            }
            return existing
        }
        return CrdtBlockState(blockId).also {
            it.sectionPageId = sectionPageId
            it.pageId = pageId
            blocks[blockId] = it
        }
    }

    private fun makeRevision(op: CrdtOperation, action: RevisionAction, prev: String?, next: String?): RevisionEntry =
        RevisionEntry(
            id = "${op.id.lamport}-${op.id.peerId}-${op.id.seq}",
            pageId = op.pageId,
            blockId = op.blockId,
            action = action,
            authorId = op.authorId,
            authorName = op.authorName,
            authorDomain = op.authorDomainAccount,
            authorKey = op.authorPublicKey,
            timestamp = op.timestampUtcMs,
            groupStart = op.timestampUtcMs,
            previousJson = prev,
            newJson = next,
            signature = null
        )
}

private fun CrdtOperation.character(): Char =
    utf16Unit?.takeIf { it in 0..65535 }?.toChar() ?: textValue!!.first()
