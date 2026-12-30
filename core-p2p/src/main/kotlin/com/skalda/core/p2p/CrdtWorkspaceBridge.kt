package com.skalda.core.p2p

import com.skalda.core.database.WorkspaceDatabase
import com.skalda.core.model.*
import com.skalda.core.storage.AssetStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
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
 * and `P2PCoordinator` (CRDT over TLS/WebSocket), 100% parity with Windows `CrdtWorkspaceBridge.cs` (`v0.4.0-beta.2`):
 * - Automatically queues SHA-256 chunk downloads (`asset:<sha256>` / `"hash":"<sha256>"`) in BOTH directions
 *   (Guest <- Host and Host <- Guest) upon receiving `SectionTreeSync`, `SetPageMeta`, or `BlockInsert`
 * - Reactively fires `onWorkspaceExternallyChanged` as soon as missing cover photos or block assets finish downloading
 *   so open tabs display the photo cover / media without manual reload.
 */
class CrdtWorkspaceBridge(
    private val db: WorkspaceDatabase,
    private val coordinator: P2PCoordinator,
    private val profileProvider: () -> UserProfile?,
    private val onWorkspaceExternallyChanged: () -> Unit = {}
) : Closeable {
    companion object {
        private val assetPrefixRegex = Regex("""asset:([0-9a-fA-F]{64})""")
        private val assetHashPropRegex = Regex(""""hash"\s*:\s*"([0-9a-fA-F]{64})"""")
        private val validationJson = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        fun extractAssetHashes(vararg values: String?): Set<String> {
            val found = LinkedHashSet<String>()
            for (v in values) {
                if (v.isNullOrEmpty()) continue
                assetPrefixRegex.findAll(v).forEach { found.add(it.groupValues[1].lowercase()) }
                assetHashPropRegex.findAll(v).forEach { found.add(it.groupValues[1].lowercase()) }
            }
            return found
        }

        fun isValidPropsJson(raw: String?): Boolean {
            if (raw.isNullOrBlank()) return true
            return runCatching { validationJson.parseToJsonElement(raw) is JsonObject }.getOrDefault(false)
        }

        fun isValidContentJson(raw: String?): Boolean {
            if (raw.isNullOrBlank()) return true
            return runCatching {
                val el = validationJson.parseToJsonElement(raw)
                if (el !is JsonArray) return false
                validationJson.decodeFromString<List<RichTextSpan>>(raw)
                true
            }.getOrDefault(false)
        }

        fun sanitizePropsJson(raw: String?, context: String): String {
            if (raw.isNullOrBlank()) return "{}"
            if (isValidPropsJson(raw)) return raw
            P2PLog.w("Rejected/sanitized malformed PropsJson ($context) to '{}'")
            return "{}"
        }

        fun sanitizeContentJson(raw: String?, context: String): String {
            if (raw.isNullOrBlank()) return "[]"
            if (isValidContentJson(raw)) return raw
            P2PLog.w("Rejected/sanitized malformed ContentJson ($context) to '[]'")
            return "[]"
        }
    }

    private val knownText = ConcurrentHashMap<String, String>()
    private val knownType = ConcurrentHashMap<String, String>()
    private val knownProps = ConcurrentHashMap<String, String>()
    private val knownPosition = ConcurrentHashMap<String, Pair<String?, String>>()
    private val knownMeta = ConcurrentHashMap<String, Triple<String, String?, String?>>()
    private val knownDbProps = ConcurrentHashMap<String, Triple<String, String, String>>()
    private val knownDbCells = ConcurrentHashMap<Pair<String, String>, String>()
    private val pagesWaitingForAsset = ConcurrentHashMap<String, MutableSet<String>>()
    private val blocksWaitingForAsset = ConcurrentHashMap<String, MutableSet<String>>()
    private val applyingRemote = object : ThreadLocal<AtomicInteger>() {
        override fun initialValue(): AtomicInteger = AtomicInteger(0)
        override fun get(): AtomicInteger = super.get() ?: AtomicInteger(0).also { set(it) }
    }
    private val gate = Any()
    private val disposed = AtomicBoolean(false)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    init {
        coordinator.sectionSeedProvider = { sectionId -> seedSectionSnapshot(sectionId, emitInitialOps = true) }
        coordinator.localSectionTreeProvider = { sectionId ->
            val includeSubpages = coordinator.getSharedSections()
                .firstOrNull { it.sectionPageId == sectionId }
                ?.includeSubpages ?: true
            P2PForkService.buildSectionTree(db, sectionId, includeSubpages = includeSubpages)
        }
        coordinator.localSectionForkProvider = { pageId, includeSubpages -> P2PForkService.buildForkResponse(db, pageId, includeSubpages) }
        coordinator.localSectionAssetHashesProvider = { sectionId ->
            val includeSubpages = coordinator.getSharedSections()
                .firstOrNull { it.sectionPageId == sectionId }
                ?.includeSubpages ?: true
            P2PForkService.buildForkResponse(db, sectionId, includeSubpages).assetHashes.toSet()
        }
        coordinator.onRemoteOperationsBatchApplied = { ops -> onRemoteOperationsBatchApplied(ops) }
        coordinator.onSectionTreeReceived = { tree -> onSectionTreeReceived(tree) }
        coordinator.onSectionDisconnected = { sectionId -> onSectionDisconnected(sectionId) }
        coordinator.onAssetDownloaded = { sectionId, assetHash -> onAssetDownloaded(sectionId, assetHash) }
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

    private fun hasLocalAsset(hash: String): Boolean {
        val cs = coordinator.chunkSync
        return cs != null && cs.hasLocalAsset(hash)
    }

    private fun queueAssetDownload(sectionPageId: String, assetHash: String, pageId: String?, blockId: String?) {
        if (disposed.get() || sectionPageId.isBlank() || !P2PChunkSyncService.isValidSha256Hex(assetHash)) return
        val normalized = assetHash.lowercase()
        if (!pageId.isNullOrBlank()) {
            pagesWaitingForAsset.computeIfAbsent(normalized) { ConcurrentHashMap.newKeySet() }.add(pageId)
        }
        if (!blockId.isNullOrBlank()) {
            blocksWaitingForAsset.computeIfAbsent(normalized) { ConcurrentHashMap.newKeySet() }.add(blockId)
        }
        coordinator.triggerBackgroundAssetDownload(sectionPageId, normalized)
    }

    private fun onAssetDownloaded(sectionPageId: String, assetHash: String) {
        if (disposed.get()) return
        val normalized = assetHash.lowercase()
        var shouldRefresh = false
        if (pagesWaitingForAsset.remove(normalized)?.isNotEmpty() == true) {
            shouldRefresh = true
        }
        if (blocksWaitingForAsset.remove(normalized)?.isNotEmpty() == true) {
            shouldRefresh = true
        }
        if (!shouldRefresh) {
            val refToken = AssetStore.REFERENCE_PREFIX + normalized
            if (knownMeta.values.any { (_, icon, cover) ->
                    cover.equals(refToken, ignoreCase = true) || icon.equals(refToken, ignoreCase = true)
                } || knownProps.values.any { it.contains(normalized, ignoreCase = true) }
            ) {
                shouldRefresh = true
            }
        }
        if (shouldRefresh || sectionPageId.isNotBlank()) {
            onWorkspaceExternallyChanged()
        }
    }

    fun seedSectionSnapshot(sectionPageId: String, emitInitialOps: Boolean = false) {
        if (disposed.get()) return
        val profile = profileProvider()
        val canEmit = emitInitialOps && profile != null && coordinator.isAuthenticatedProfile
        val existingOps = if (canEmit) {
            coordinator.crdt.allOperations().filter { it.sectionPageId == sectionPageId }
        } else emptyList()
        val existingInserts = if (canEmit) {
            existingOps
                .filter { it.kind == CrdtOpKind.BLOCK_INSERT }
                .map { it.blockId }
                .toMutableSet()
        } else null
        val latestMetaByPageAndKey = HashMap<Pair<String, String>, String?>()
        if (canEmit) {
            for (op in existingOps) {
                if (op.kind == CrdtOpKind.PAGE_META_UPDATE && op.metaKey != null) {
                    latestMetaByPageAndKey[op.pageId to op.metaKey] = op.metaValue
                }
            }
        }

        fun sanitizeAssetRef(value: String?): String? {
            if (value == null) return null
            // Never emit raw local file paths (`content://` or `/data/...`) over the wire!
            if (value.startsWith("content://", ignoreCase = true) || value.startsWith("/")) {
                return null
            }
            return value
        }

        fun emitMetaIfChanged(pageId: String, key: String, rawValue: String?) {
            val value = sanitizeAssetRef(rawValue)
            val mapKey = pageId to key
            if (latestMetaByPageAndKey.containsKey(mapKey)) {
                val prevVal = latestMetaByPageAndKey[mapKey]
                if (prevVal != value) {
                    coordinator.crdt.createPageMetaUpdate(
                        sectionPageId, pageId, key, value,
                        profile!!.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
                    )
                }
            } else if (!value.isNullOrEmpty()) {
                coordinator.crdt.createPageMetaUpdate(
                    sectionPageId, pageId, key, value,
                    profile!!.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
                )
            }
        }

        val includeSubpages = coordinator.getSharedSections()
            .firstOrNull { it.sectionPageId == sectionPageId }
            ?.includeSubpages ?: true

        fun walk(blockId: String) {
            val b = db.getBlock(blockId) ?: return
            if (b.deletedAt != null) return
            knownType[b.id] = b.type.wireName
            knownProps[b.id] = b.propsJson
            knownPosition[b.id] = b.parentId to b.sortKey
            if (b.type.isPageLike) {
                val meta = db.getPageMeta(b.id)
                val safeIcon = sanitizeAssetRef(meta?.icon)
                val safeCover = sanitizeAssetRef(meta?.cover)
                knownMeta[b.id] = Triple(meta?.title ?: "", safeIcon, safeCover)
                knownText[b.id] = ""
                if (canEmit) {
                    if (b.id != sectionPageId && existingInserts!!.add(b.id)) {
                        coordinator.crdt.createBlockInsert(
                            sectionPageId, b.pageId ?: sectionPageId, b.id, b.parentId, b.sortKey, b.type.wireName,
                            profile!!.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64, b.propsJson
                        )
                    }
                    // Always emit root AND subpage metadata updates (including `asset:<sha256>` covers!)
                    emitMetaIfChanged(b.id, "title", meta?.title)
                    emitMetaIfChanged(b.id, "icon", safeIcon)
                    emitMetaIfChanged(b.id, "cover", safeCover)
                    if (b.type == BlockType.DATABASE) {
                        syncDatabasePropertiesToCrdt(sectionPageId, b.id, profile!!)
                    } else if (b.type == BlockType.PAGE) {
                        val bParent = b.parentId
                        if (!bParent.isNullOrBlank()) {
                            val parentBlock = db.getBlock(bParent)
                            if (parentBlock?.type == BlockType.DATABASE) {
                                syncDatabaseRowCellsToCrdt(sectionPageId, b.id, profile!!)
                            }
                        }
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
                if (!includeSubpages && b.id == sectionPageId && child.type.isPageLike) continue
                walk(child.id)
            }
        }
        synchronized(gate) { walk(sectionPageId) }
    }

    fun onLocalBlockChanged(blockId: String) {
        if (disposed.get() || applyingRemote.get().get() > 0 || !coordinator.isAuthenticatedProfile) return
        val profile = profileProvider() ?: return
        synchronized(gate) {
            val b = db.getBlock(blockId) ?: return
            val pageId = if (b.type.isPageLike) b.id else (b.pageId ?: b.parentId ?: "")
            val sectionId = coordinator.isSectionSharedOrRemote(pageId) ?: return

            if (b.deletedAt != null) {
                if (knownType.remove(b.id) != null) {
                    knownText.remove(b.id)
                    knownProps.remove(b.id)
                    knownPosition.remove(b.id)
                    coordinator.crdt.createBlockDelete(
                        sectionId, pageId, b.id,
                        profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
                    )
                }
                return
            }

            val prevType = knownType[b.id]
            val curPos = b.parentId to b.sortKey
            if (prevType == null) {
                knownType[b.id] = b.type.wireName
                knownProps[b.id] = b.propsJson
                knownPosition[b.id] = curPos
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
                val prevPos = knownPosition[b.id]
                if (prevPos != null && prevPos != curPos) {
                    knownPosition[b.id] = curPos
                    coordinator.crdt.createBlockMove(
                        sectionId, pageId, b.id, b.parentId, b.sortKey,
                        profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
                    )
                } else {
                    knownPosition[b.id] = curPos
                }
                if (prevType != b.type.wireName) {
                    knownType[b.id] = b.type.wireName
                    coordinator.crdt.createBlockTypeChange(
                        sectionId, pageId, b.id, b.type.wireName,
                        profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
                    )
                }
                val prevProps = knownProps[b.id] ?: "{}"
                if (prevProps != b.propsJson && !b.type.isPageLike) {
                    knownProps[b.id] = b.propsJson
                    // Re-emit BlockInsert with higher Lamport clock carrying updated propsJson (e.g. todo checked, image/file asset hash)
                    coordinator.crdt.createBlockInsert(
                        sectionId, pageId, b.id, b.parentId, b.sortKey, b.type.wireName,
                        profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64, b.propsJson
                    )
                }
                val newText = b.plainText
                val oldText = knownText[b.id] ?: ""
                if (oldText != newText) {
                    knownText[b.id] = newText
                    coordinator.syncTextDelta(sectionId, pageId, b.id, oldText, newText)
                }
            }

            if (b.type == BlockType.DATABASE) {
                syncDatabasePropertiesToCrdt(sectionId, b.id, profile)
            } else if (b.type == BlockType.PAGE) {
                val bParent = b.parentId
                if (!bParent.isNullOrBlank()) {
                    val parentBlock = db.getBlock(bParent)
                    if (parentBlock?.type == BlockType.DATABASE) {
                        syncDatabaseRowCellsToCrdt(sectionId, b.id, profile)
                    }
                }
            }
        }
    }

    private fun syncDatabasePropertiesToCrdt(sectionId: String, databaseId: String, profile: UserProfile) {
        for (v in db.getDbViews(databaseId)) {
            val view = DatabaseViewPayload(v.id, v.ownerBlockId, v.name, v.type.wireName, v.configJson, v.sortKey)
            if (coordinator.crdt.getDatabaseView(databaseId, v.id) != view) {
                coordinator.crdt.createDatabaseViewUpsert(
                    sectionId, databaseId, view, profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
                )
            }
        }
        val props = db.getDbProperties(databaseId)
        for (p in props) {
            val cur = Triple(p.name, p.type.wireName, p.configJson)
            if (knownDbProps[p.id] != cur || coordinator.crdt.getDatabaseProperty(p.id)?.sortKey != p.sortKey) {
                knownDbProps[p.id] = cur
                coordinator.crdt.createDatabasePropertyUpsert(
                    sectionPageId = sectionId,
                    databaseId = databaseId,
                    propertyId = p.id,
                    sortKey = p.sortKey,
                    propertyName = p.name,
                    propertyType = p.type.wireName,
                    configJson = p.configJson,
                    authorId = profile.id,
                    authorName = profile.displayName,
                    authorDomainAccount = profile.domainAccount,
                    authorPublicKey = profile.publicKeyBase64
                )
            }
        }
    }

    private fun syncDatabaseRowCellsToCrdt(sectionId: String, rowPageId: String, profile: UserProfile) {
        val rows = db.driver.query(
            "SELECT property_id, value FROM db_values WHERE page_id = ?",
            arrayOf(rowPageId)
        ) { r -> (r.getString(0) ?: "") to (r.getString(1) ?: "") }
        for ((propId, valJson) in rows) {
            if (propId.isEmpty()) continue
            val key = rowPageId to propId
            if (knownDbCells[key] != valJson) {
                knownDbCells[key] = valJson
                coordinator.crdt.createDatabaseCellSet(
                    sectionId, rowPageId, propId, valJson,
                    profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
                )
            }
        }
    }

    fun onLocalDbPropertyChanged(databaseId: String, propertyId: String, name: String, type: String, configJson: String) {
        if (disposed.get() || applyingRemote.get().get() > 0 || !coordinator.isAuthenticatedProfile) return
        val profile = profileProvider() ?: return
        synchronized(gate) {
            val sectionId = coordinator.isSectionSharedOrRemote(databaseId) ?: return
            val cur = Triple(name, type, configJson)
            knownDbProps[propertyId] = cur
            coordinator.crdt.createDatabasePropertyUpsert(
                sectionPageId = sectionId,
                databaseId = databaseId,
                propertyId = propertyId,
                propertyName = name,
                propertyType = type,
                configJson = configJson,
                authorId = profile.id,
                authorName = profile.displayName,
                authorDomainAccount = profile.domainAccount,
                authorPublicKey = profile.publicKeyBase64
            )
        }
    }

    fun onLocalDbCellChanged(rowPageId: String, propertyId: String, valueJson: String) {
        if (disposed.get() || applyingRemote.get().get() > 0 || !coordinator.isAuthenticatedProfile) return
        val profile = profileProvider() ?: return
        synchronized(gate) {
            val rowBlock = db.getBlock(rowPageId)
            val ownerId = rowBlock?.parentId ?: rowPageId
            val sectionId = coordinator.isSectionSharedOrRemote(rowPageId)
                ?: coordinator.isSectionSharedOrRemote(ownerId)
                ?: return
            knownDbCells[rowPageId to propertyId] = valueJson
            coordinator.crdt.createDatabaseCellSet(
                sectionId, rowPageId, propertyId, valueJson,
                profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
            )
        }
    }

    fun onLocalCommentAdded(pageId: String, blockId: String?, commentId: String, body: String) {
        if (disposed.get() || applyingRemote.get().get() > 0 || !coordinator.isAuthenticatedProfile) return
        val profile = profileProvider() ?: return
        synchronized(gate) {
            val sectionId = coordinator.isSectionSharedOrRemote(pageId) ?: return
            coordinator.crdt.createCommentAdd(
                sectionId, pageId, blockId, commentId, body,
                profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
            )
        }
    }

    fun onLocalPageMetaChanged(pageId: String) {
        if (disposed.get() || applyingRemote.get().get() > 0 || !coordinator.isAuthenticatedProfile) return
        val profile = profileProvider() ?: return
        synchronized(gate) {
            val sectionId = coordinator.isSectionSharedOrRemote(pageId) ?: return
            val meta = db.getPageMeta(pageId) ?: return
            val safeIcon = meta.icon?.takeUnless { it.startsWith("content://", true) || it.startsWith("/") }
            val safeCover = meta.cover?.takeUnless { it.startsWith("content://", true) || it.startsWith("/") }
            val prev = knownMeta[pageId]
            if (prev?.first != meta.title) {
                coordinator.crdt.createPageMetaUpdate(
                    sectionId, pageId, "title", meta.title,
                    profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
                )
                coordinator.updateSectionOrPageTitle(pageId, meta.title)
            }
            if (prev?.second != safeIcon) {
                coordinator.crdt.createPageMetaUpdate(
                    sectionId, pageId, "icon", safeIcon,
                    profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
                )
            }
            if (prev?.third != safeCover) {
                coordinator.crdt.createPageMetaUpdate(
                    sectionId, pageId, "cover", safeCover,
                    profile.id, profile.displayName, profile.domainAccount, profile.publicKeyBase64
                )
            }
            knownMeta[pageId] = Triple(meta.title, safeIcon, safeCover)
        }
    }

    private fun onSectionTreeReceived(tree: SectionTreeSyncPayload) {
        if (disposed.get() || tree.pages.isEmpty()) return
        val missingAssets = mutableListOf<Pair<String, String>>()
        synchronized(gate) {
            applyingRemote.get().incrementAndGet()
            try {
                val now = System.currentTimeMillis()
                val remoteProps = """{"p2p_remote":"${tree.sectionPageId}"}"""
                // Topologically order pages (parents before children) so self-referencing parent_id FK never fails
                val byId = tree.pages.associateBy { it.pageId }
                val orderedPages = ArrayList<RemotePageNode>(tree.pages.size)
                val visited = HashSet<String>(tree.pages.size)
                fun visitPage(node: RemotePageNode) {
                    if (!visited.add(node.pageId)) return
                    val parentId = node.parentPageId
                    if (!parentId.isNullOrEmpty()) {
                        byId[parentId]?.let { visitPage(it) }
                    }
                    orderedPages.add(node)
                }
                tree.pages.forEach { visitPage(it) }

                db.driver.inTransaction {
                    for (p in orderedPages) {
                        val blockType = if (p.isDatabase) BlockType.DATABASE.wireName else BlockType.PAGE.wireName
                        val validParent = p.parentPageId?.takeIf { it.isNotEmpty() && byId.containsKey(it) }
                        db.driver.exec(
                            """
                            INSERT INTO blocks(id, type, parent_id, page_id, sort_key, content, props, created_at, updated_at, deleted_at, deleted_root)
                            VALUES(?, ?, ?, ?, ?, '[]', ?, ?, ?, NULL, 0)
                            ON CONFLICT(id) DO UPDATE SET
                                type=excluded.type,
                                parent_id=excluded.parent_id,
                                page_id=excluded.page_id,
                                sort_key=excluded.sort_key,
                                props=CASE WHEN blocks.props='{}' THEN excluded.props ELSE blocks.props END
                            """.trimIndent(),
                            arrayOf(
                                p.pageId,
                                blockType,
                                validParent,
                                validParent,
                                safeSortKey(p.sortKey),
                                remoteProps,
                                now,
                                now
                            )
                        )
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

                        for (hash in extractAssetHashes(p.cover, p.icon)) {
                            if (!hasLocalAsset(hash)) {
                                missingAssets.add(hash to p.pageId)
                            }
                        }
                    }
                }
            } finally {
                applyingRemote.get().decrementAndGet()
            }
        }
        onWorkspaceExternallyChanged()
        for ((hash, pageId) in missingAssets) {
            queueAssetDownload(tree.sectionPageId, hash, pageId, blockId = null)
        }
    }

    private fun onSectionDisconnected(sectionPageId: String) {
        if (disposed.get() || sectionPageId.isBlank()) return
        if (!coordinator.isSectionShared(sectionPageId) && !coordinator.hasActiveRemoteSectionOrSession(sectionPageId)) {
            coordinator.crdt.forgetSection(sectionPageId)
        }
        synchronized(gate) {
            // Guard against a fast reconnect race before cleanup runs
            if (coordinator.isSectionShared(sectionPageId) || coordinator.hasActiveRemoteSectionOrSession(sectionPageId)) {
                return
            }
            applyingRemote.get().incrementAndGet()
            try {
                val marker = """"p2p_remote":"$sectionPageId""""
                val remoteRoots = db.driver.query(
                    "SELECT id FROM blocks WHERE props LIKE ?",
                    arrayOf("%$marker%")
                ) { it.getString(0) ?: "" }.filter { it.isNotEmpty() }
                if (remoteRoots.isEmpty()) {
                    coordinator.crdt.forgetSection(sectionPageId)
                    return
                }

                val seen = linkedSetOf<String>()
                fun collect(id: String) {
                    if (!seen.add(id)) return
                    db.driver.query("SELECT id FROM blocks WHERE parent_id = ?", arrayOf(id)) {
                        it.getString(0) ?: ""
                    }.filter { it.isNotEmpty() }.forEach { collect(it) }
                }
                remoteRoots.forEach { collect(it) }

                // Strict topological bottom-up (leaves before parents) delete order via Kahn's algorithm
                // so self-referencing blocks.parent_id FK never fails regardless of scan/UUID order.
                val parentOf = HashMap<String, String?>(seen.size)
                val childCount = HashMap<String, Int>(seen.size)
                for (id in seen) childCount[id] = 0

                for (id in seen) {
                    val par = db.driver.scalarString("SELECT parent_id FROM blocks WHERE id = ?", arrayOf(id))
                    parentOf[id] = par
                    if (par != null && childCount.containsKey(par)) {
                        childCount[par] = (childCount[par] ?: 0) + 1
                    }
                }

                val orderedLeavesFirst = ArrayList<String>(seen.size)
                val ready = ArrayDeque<String>()
                for ((id, deg) in childCount) {
                    if (deg == 0) ready.addLast(id)
                }
                while (ready.isNotEmpty()) {
                    val leaf = ready.removeFirst()
                    orderedLeavesFirst.add(leaf)
                    val par = parentOf[leaf]
                    if (par != null && childCount.containsKey(par)) {
                        val rem = (childCount[par] ?: 1) - 1
                        childCount[par] = rem
                        if (rem == 0) ready.addLast(par)
                    }
                }
                val hasCycleRemainder = orderedLeavesFirst.size < seen.size
                if (hasCycleRemainder) {
                    for (id in seen) {
                        if (!orderedLeavesFirst.contains(id)) orderedLeavesFirst.add(id)
                    }
                }

                db.driver.inTransaction {
                    if (hasCycleRemainder) {
                        for (id in orderedLeavesFirst) {
                            db.driver.exec("UPDATE blocks SET parent_id = NULL WHERE id = ?", arrayOf(id))
                        }
                    }
                    for (id in orderedLeavesFirst) {
                        db.getDbProperties(id).forEach { knownDbProps.remove(it.id) }
                        db.driver.exec("DELETE FROM search WHERE block_id = ?", arrayOf(id))
                        db.driver.exec("DELETE FROM blocks WHERE id = ?", arrayOf(id))
                        knownType.remove(id)
                        knownText.remove(id)
                        knownProps.remove(id)
                        knownPosition.remove(id)
                        knownMeta.remove(id)
                    }
                }

                for (key in knownDbCells.keys.toList()) {
                    if (seen.contains(key.first)) knownDbCells.remove(key)
                }
                for ((_, waitingPages) in pagesWaitingForAsset) {
                    waitingPages.removeAll(seen)
                }
                for ((_, waitingBlocks) in blocksWaitingForAsset) {
                    waitingBlocks.removeAll(seen)
                }
                coordinator.crdt.forgetSection(sectionPageId)
            } finally {
                applyingRemote.get().decrementAndGet()
            }
        }
        onWorkspaceExternallyChanged()
    }

    private data class MissingAssetRef(
        val sectionId: String,
        val hash: String,
        val pageId: String?,
        val blockId: String?
    )

    private fun onRemoteOperationsBatchApplied(ops: List<CrdtOperation>) {
        if (disposed.get() || ops.isEmpty()) return
        val missingAssets = mutableListOf<MissingAssetRef>()
        synchronized(gate) {
            applyingRemote.get().incrementAndGet()
            try {
                db.driver.inTransaction {
                    for (op in ops) {
                        applyRemoteOpInTransaction(op, missingAssets)
                    }
                }
            } finally {
                applyingRemote.get().decrementAndGet()
            }
        }
        onWorkspaceExternallyChanged()
        for (item in missingAssets) {
            queueAssetDownload(item.sectionId, item.hash, item.pageId, item.blockId)
        }
    }

    private fun ensureRemotePagePlaceholder(sectionPageId: String, pageId: String, now: Long) {
        if (pageId.isBlank()) return
        val isLocalShared = coordinator.isSectionShared(sectionPageId) ||
            (coordinator.localSectionTreeProvider?.invoke(sectionPageId)?.any { it.pageId == pageId } == true)
        val remoteProps = if (sectionPageId.isBlank() || isLocalShared) "{}" else """{"p2p_remote":"$sectionPageId"}"""
        db.driver.exec(
            """
            INSERT OR IGNORE INTO blocks(id, type, parent_id, page_id, sort_key, content, props, created_at, updated_at, deleted_at, deleted_root)
            VALUES(?, 'page', NULL, NULL, 'V', '[]', ?, ?, ?, NULL, 0)
            """.trimIndent(),
            arrayOf(pageId, remoteProps, now, now)
        )
        db.driver.exec("INSERT OR IGNORE INTO pages(id, title) VALUES(?, '')", arrayOf(pageId))
    }

    private fun ensureRemoteBlockPlaceholder(blockId: String, pageId: String, now: Long) {
        if (blockId.isBlank()) return
        db.driver.exec(
            """
            INSERT OR IGNORE INTO blocks(id, type, parent_id, page_id, sort_key, content, props, created_at, updated_at, deleted_at, deleted_root)
            VALUES(?, 'paragraph', ?, ?, 'V', '[]', '{}', ?, ?, NULL, 0)
            """.trimIndent(),
            arrayOf(blockId, pageId.ifBlank { null }, pageId.ifBlank { null }, now, now)
        )
    }

    private fun applyRemoteOpInTransaction(op: CrdtOperation, missingAssets: MutableList<MissingAssetRef>) {
        val now = if (op.timestampUtcMs > 0) op.timestampUtcMs else System.currentTimeMillis()
        when (op.kind) {
            CrdtOpKind.BLOCK_INSERT -> {
                if (!op.propsJson.isNullOrBlank() && !isValidPropsJson(op.propsJson)) {
                    P2PLog.w("Rejected incoming CRDT BlockInsert with malformed PropsJson for block=${op.blockId} page=${op.pageId}")
                    return
                }
                val converged = coordinator.crdt.getBlock(op.blockId) ?: return
                ensureRemotePagePlaceholder(op.sectionPageId, op.pageId, now)
                val effectiveParent = converged.parentId ?: op.pageId
                if (effectiveParent.isNotBlank() && effectiveParent != op.pageId) {
                    ensureRemoteBlockPlaceholder(effectiveParent, op.pageId, now)
                }

                val bType = converged.blockType
                val propsJson = sanitizePropsJson(converged.propsJson, "CRDT BlockInsert block=${op.blockId}")
                val sortKey = safeSortKey(converged.sortKey)
                val crdtText = coordinator.crdt.getBlockText(op.blockId)
                val contentJson = if (crdtText.isEmpty()) "[]" else json.encodeToString(listOf(RichTextSpan(crdtText)))
                val deletedAtVal: Long? = if (converged.isDeleted) now else null
                val deletedRootVal = if (converged.isDeleted) 1 else 0
                db.driver.exec(
                    """
                    INSERT INTO blocks(id, type, parent_id, page_id, sort_key, content, props, created_at, updated_at, deleted_at, deleted_root)
                    VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(id) DO UPDATE SET
                        type=excluded.type,
                        parent_id=excluded.parent_id,
                        sort_key=excluded.sort_key,
                        content=CASE WHEN excluded.content <> '[]' THEN excluded.content ELSE blocks.content END,
                        props=excluded.props,
                        deleted_at=excluded.deleted_at,
                        deleted_root=excluded.deleted_root,
                        updated_at=excluded.updated_at
                    """.trimIndent(),
                    arrayOf(
                        op.blockId,
                        bType,
                        effectiveParent.ifBlank { null },
                        op.pageId.ifBlank { null },
                        sortKey,
                        contentJson,
                        propsJson,
                        now,
                        now,
                        deletedAtVal,
                        deletedRootVal
                    )
                )
                if (bType == BlockType.PAGE.wireName || bType == BlockType.DATABASE.wireName) {
                    db.driver.exec("INSERT OR IGNORE INTO pages(id, title) VALUES(?, '')", arrayOf(op.blockId))
                }
                if (converged.isDeleted) {
                    knownType.remove(op.blockId)
                    knownProps.remove(op.blockId)
                    knownPosition.remove(op.blockId)
                } else {
                    knownType[op.blockId] = bType
                    knownProps[op.blockId] = propsJson
                    knownPosition[op.blockId] = effectiveParent.ifBlank { null } to sortKey
                    knownText[op.blockId] = crdtText
                }
                insertRemoteRevision(op, RevisionAction.CREATED, null, bType)

                for (hash in extractAssetHashes(propsJson)) {
                    if (!hasLocalAsset(hash)) {
                        missingAssets.add(MissingAssetRef(op.sectionPageId, hash, op.pageId, op.blockId))
                    }
                }
            }
            CrdtOpKind.BLOCK_DELETE -> {
                val converged = coordinator.crdt.getBlock(op.blockId)
                if (converged != null && !converged.isDeleted) return
                db.driver.exec(
                    "UPDATE blocks SET deleted_at = ?, deleted_root = 1, updated_at = ? WHERE id = ?",
                    arrayOf(now, now, op.blockId)
                )
                knownType.remove(op.blockId)
                knownText.remove(op.blockId)
                knownProps.remove(op.blockId)
                knownPosition.remove(op.blockId)
                insertRemoteRevision(op, RevisionAction.DELETED, null, null)
            }
            CrdtOpKind.BLOCK_MOVE -> {
                val converged = coordinator.crdt.getBlock(op.blockId) ?: return
                val targetParent = converged.parentId
                if (!targetParent.isNullOrBlank()) {
                    if (targetParent == op.pageId) {
                        ensureRemotePagePlaceholder(op.sectionPageId, op.pageId, now)
                    } else {
                        ensureRemoteBlockPlaceholder(targetParent, op.pageId, now)
                    }
                }
                db.driver.exec(
                    "UPDATE blocks SET parent_id = ?, sort_key = ?, updated_at = ? WHERE id = ?",
                    arrayOf(converged.parentId, converged.sortKey, now, op.blockId)
                )
                knownPosition[op.blockId] = converged.parentId to converged.sortKey
                insertRemoteRevision(op, RevisionAction.MOVED, null, converged.sortKey)
            }
            CrdtOpKind.BLOCK_TYPE_CHANGE -> {
                val converged = coordinator.crdt.getBlock(op.blockId) ?: return
                val bType = converged.blockType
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
                for (hash in extractAssetHashes(crdtText)) {
                    if (!hasLocalAsset(hash)) {
                        missingAssets.add(MissingAssetRef(op.sectionPageId, hash, op.pageId, op.blockId))
                    }
                }
            }
            CrdtOpKind.PAGE_META_UPDATE -> {
                val col = when (op.metaKey) {
                    "title" -> "title"
                    "icon" -> "icon"
                    "cover" -> "cover"
                    else -> null
                }
                if (col != null) {
                    val convergedMeta = coordinator.crdt.getPageMeta(op.pageId, col)
                    val effectiveVal = if (convergedMeta != null) convergedMeta.first else op.metaValue
                    val dbVal = if (col == "title") (effectiveVal ?: "") else effectiveVal
                    ensureRemotePagePlaceholder(op.sectionPageId, op.pageId, now)
                    db.driver.exec(
                        "UPDATE pages SET $col = ? WHERE id = ?",
                        arrayOf(dbVal, op.pageId)
                    )
                    val prev = knownMeta[op.pageId] ?: Triple("", null, null)
                    knownMeta[op.pageId] = when (col) {
                        "title" -> Triple(dbVal ?: "", prev.second, prev.third)
                        "icon" -> Triple(prev.first, dbVal, prev.third)
                        "cover" -> Triple(prev.first, prev.second, dbVal)
                        else -> prev
                    }
                    if (col == "title") {
                        coordinator.updateSectionOrPageTitle(op.pageId, dbVal ?: "")
                    }
                    insertRemoteRevision(op, RevisionAction.PROPERTY_CHANGED, col, dbVal)

                    for (hash in extractAssetHashes(dbVal)) {
                        if (!hasLocalAsset(hash)) {
                            missingAssets.add(MissingAssetRef(op.sectionPageId, hash, op.pageId, null))
                        }
                    }
                }
            }
            CrdtOpKind.DATABASE_VIEW_UPSERT -> {
                val view = coordinator.crdt.getDatabaseView(op.pageId, op.view?.id ?: return) ?: return
                if (view.ownerBlock != null && db.getBlock(view.ownerBlock) == null) return
                ensureRemotePagePlaceholder(op.sectionPageId, op.pageId, now)
                db.driver.exec(
                    """
                    INSERT INTO db_views(id, database_id, owner_block, name, type, config, sort_key)
                    VALUES(?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(id) DO UPDATE SET owner_block=excluded.owner_block, name=excluded.name,
                        type=excluded.type, config=excluded.config, sort_key=excluded.sort_key
                    WHERE db_views.database_id=excluded.database_id
                    """.trimIndent(),
                    arrayOf(view.id, op.pageId, view.ownerBlock, view.name, view.type,
                        sanitizePropsJson(view.config, "view"), safeSortKey(view.sortKey))
                )
            }
            CrdtOpKind.DATABASE_PROPERTY_DELETE, CrdtOpKind.DATABASE_PROPERTY_UPSERT -> {
                val propId = op.propertyId?.takeIf { it.isNotBlank() } ?: return
                if (op.pageId.isBlank()) return
                val convergedProp = coordinator.crdt.getDatabaseProperty(propId)
                if (convergedProp?.databaseId != op.pageId) return
                if (convergedProp.isDeleted) {
                    db.driver.exec("DELETE FROM db_properties WHERE database_id=? AND id=? AND type <> 'title'", arrayOf(op.pageId, propId))
                    knownDbProps.remove(propId)
                    return
                }
                val propName = convergedProp.name
                val propType = convergedProp.type
                val rawConfig = convergedProp.configJson
                val propConfig = sanitizePropsJson(rawConfig, "CRDT DatabasePropertyUpsert prop=$propId")
                ensureRemotePagePlaceholder(op.sectionPageId, op.pageId, now)
                db.driver.exec(
                    """
                    INSERT INTO db_properties(id, database_id, name, type, config, sort_key)
                    VALUES(?, ?, ?, ?, ?, ?)
                    ON CONFLICT(id) DO UPDATE SET name=excluded.name, type=excluded.type, config=excluded.config, sort_key=excluded.sort_key
                    WHERE db_properties.database_id=excluded.database_id
                    """.trimIndent(),
                    arrayOf(propId, op.pageId, propName, propType, propConfig, safeSortKey(convergedProp.sortKey))
                )
                knownDbProps[propId] = Triple(propName, propType, propConfig)
                insertRemoteRevision(op, RevisionAction.PROPERTY_CHANGED, propId, propName)
            }
            CrdtOpKind.DATABASE_CELL_SET -> {
                val propId = op.propertyId?.takeIf { it.isNotBlank() } ?: return
                if (op.pageId.isBlank()) return
                // Guard FK constraints so out-of-order DatabaseCellSet never aborts the whole batch transaction
                val propExists = db.driver.scalarLong(
                    "SELECT 1 FROM db_properties WHERE id = ? LIMIT 1",
                    arrayOf(propId)
                ) != null
                if (!propExists) return
                ensureRemotePagePlaceholder(op.sectionPageId, op.pageId, now)
                val convergedCell = coordinator.crdt.getDbCell(op.pageId, propId)
                val effectiveVal = convergedCell?.valueJson ?: op.cellValueJson ?: ""
                db.driver.exec(
                    "INSERT OR REPLACE INTO db_values(page_id, property_id, value) VALUES(?, ?, ?)",
                    arrayOf(op.pageId, propId, effectiveVal)
                )
                knownDbCells[op.pageId to propId] = effectiveVal
                insertRemoteRevision(op, RevisionAction.PROPERTY_CHANGED, propId, effectiveVal)
            }
            CrdtOpKind.COMMENT_ADD -> {
                val cid = op.commentId ?: return
                val threadId = "p2p_thread_$cid"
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
        coordinator.sectionSeedProvider = null
        coordinator.localSectionAssetHashesProvider = null
        coordinator.onRemoteOperationsBatchApplied = null
        coordinator.onSectionTreeReceived = null
        coordinator.onSectionDisconnected = null
        coordinator.onAssetDownloaded = null
    }
}

internal fun safeSortKey(value: String?): String =
    value?.takeIf { it.isNotEmpty() && !it.endsWith('0') && it.all { c -> c in '0'..'9' || c in 'a'..'z' || c in 'A'..'Z' } } ?: "V"
