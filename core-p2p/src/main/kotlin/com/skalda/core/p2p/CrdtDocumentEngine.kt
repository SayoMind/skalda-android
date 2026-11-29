package com.skalda.core.p2p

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
}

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
    val propertyId: String? = null,
    val propertyName: String? = null,
    val propertyType: String? = null,
    val propertyConfigJson: String? = null,
    val cellValueJson: String? = null,
    val commentId: String? = null,
    val commentBody: String? = null,
    val vectorClock: Map<String, Long>? = null
)

/**
 * Operational CRDT engine with Lamport + VectorClock + RGA-style deterministic convergence
 * and strict ReadOnly access enforcement.
 */
class CrdtDocumentEngine(private val localPeerId: String) {
    private var lamport = 0L
    private var seq = 0L
    private val vectorClock = VectorClock()
    private val seenOpIds = HashSet<CrdtOpId>()
    private val log = mutableListOf<CrdtOperation>()

    // Materialized block text state keyed by blockId
    private val blockTexts = mutableMapOf<String, String>()
    private val deletedBlocks = HashSet<String>()

    @Synchronized
    fun createLocalOp(
        kind: Int,
        sectionPageId: String,
        pageId: String,
        blockId: String,
        authorName: String,
        textValue: String? = null,
        blockType: String? = null
    ): CrdtOperation {
        lamport++
        seq++
        vectorClock.increment(localPeerId)
        val op = CrdtOperation(
            id = CrdtOpId(lamport, localPeerId, seq),
            kind = kind,
            sectionPageId = sectionPageId,
            pageId = pageId,
            blockId = blockId,
            authorId = localPeerId,
            authorName = authorName,
            timestampUtcMs = System.currentTimeMillis(),
            blockType = blockType,
            textValue = textValue,
            vectorClock = vectorClock.snapshot()
        )
        applyOperation(op, ShareAccessLevel.EDIT)
        return op
    }

    @Synchronized
    fun applyOperation(op: CrdtOperation, senderAccess: ShareAccessLevel): Boolean {
        if (senderAccess != ShareAccessLevel.EDIT) {
            return false // Protocol-level ReadOnly enforcement
        }
        if (!seenOpIds.add(op.id)) {
            return false // Deduplicate echo loops
        }
        if (op.id.lamport > lamport) lamport = op.id.lamport
        vectorClock.merge(op.vectorClock)
        log.add(op)
        log.sortBy { it.id }
        rebuildMaterializedState()
        return true
    }

    private fun rebuildMaterializedState() {
        blockTexts.clear()
        deletedBlocks.clear()
        for (op in log) {
            when (op.kind) {
                CrdtOpKind.BLOCK_DELETE -> deletedBlocks.add(op.blockId)
                CrdtOpKind.BLOCK_INSERT, CrdtOpKind.TEXT_INSERT -> {
                    if (!deletedBlocks.contains(op.blockId)) {
                        val cur = blockTexts[op.blockId] ?: ""
                        blockTexts[op.blockId] = if (op.kind == CrdtOpKind.BLOCK_INSERT) {
                            op.textValue.orEmpty()
                        } else {
                            cur + op.textValue.orEmpty()
                        }
                    }
                }
                CrdtOpKind.TEXT_DELETE -> {
                    val cur = blockTexts[op.blockId] ?: ""
                    val count = op.textValue?.length ?: 1
                    blockTexts[op.blockId] = cur.dropLast(count.coerceAtMost(cur.length))
                }
            }
        }
    }

    @Synchronized
    fun getBlockText(blockId: String): String = blockTexts[blockId] ?: ""

    @Synchronized
    fun allOperations(): List<CrdtOperation> = log.toList()
}
