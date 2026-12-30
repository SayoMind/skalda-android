package com.skalda.core.p2p

import com.skalda.core.database.WorkspaceDatabase
import com.skalda.core.model.*
import com.skalda.core.storage.AssetStore
import kotlinx.serialization.json.Json

data class LocalForkResult(
    val newRootPageId: String,
    val pageCount: Int,
    val assetCount: Int
)

sealed class ForkProgressStage {
    data object RequestingSnapshot : ForkProgressStage()
    data class VerifyingAsset(val current: Int, val total: Int) : ForkProgressStage()
    data class DownloadingAsset(val fileName: String, val percent: Int) : ForkProgressStage()
    data object SavingCopy : ForkProgressStage()
}

/**
 * Lossless section/page fork builder & materializer compatible with Windows `P2PForkService.cs`.
 * Collects subtree blocks, page metadata, databases, and SHA-256 assets on the host;
 * remaps IDs and internal `skalda://page/<id>` links and commits an autonomous offline copy.
 */
object P2PForkService {
    private val assetPrefixRegex = Regex("""asset:([0-9a-fA-F]{64})""")
    private val assetHashPropRegex = Regex(""""hash"\s*:\s*"([0-9a-fA-F]{64})"""")
    private val json = Json { ignoreUnknownKeys = true }

    fun buildSectionTree(
        db: WorkspaceDatabase,
        sectionPageId: String,
        includeSubpages: Boolean = true
    ): List<RemotePageNode> {
        val nodes = mutableListOf<RemotePageNode>()
        fun walk(pageId: String, parentPageId: String?) {
            val block = db.getBlock(pageId) ?: return
            if (block.deletedAt != null || !block.type.isPageLike) return
            val meta = db.getPageMeta(pageId)
            nodes.add(
                RemotePageNode(
                    pageId = pageId,
                    parentPageId = parentPageId,
                    title = meta?.title ?: "",
                    icon = meta?.icon,
                    cover = meta?.cover,
                    sortKey = block.sortKey,
                    isDatabase = block.type == BlockType.DATABASE
                )
            )
            if (!includeSubpages && pageId == sectionPageId) return
            for (child in db.getChildren(pageId)) {
                if (child.deletedAt == null && child.type.isPageLike) {
                    walk(child.id, pageId)
                }
            }
        }
        walk(sectionPageId, null)
        return nodes
    }

    fun buildForkResponse(db: WorkspaceDatabase, rootPageId: String, includeSubpages: Boolean): SectionForkResponsePayload {
        val rootBlock = db.getBlock(rootPageId)
            ?: return SectionForkResponsePayload(rootPageId, found = false, error = "Page not found.")
        if (rootBlock.deletedAt != null || !rootBlock.type.isPageLike) {
            return SectionForkResponsePayload(rootPageId, found = false, error = "Page not found.")
        }

        val collectedBlocks = mutableListOf<BlockRecord>()
        val pageIds = linkedSetOf<String>()
        val dbIds = linkedSetOf<String>()

        fun collectBlockTree(b: BlockRecord) {
            if (b.deletedAt != null) return
            collectedBlocks.add(b)
            if (b.type == BlockType.PAGE) pageIds.add(b.id)
            if (b.type == BlockType.DATABASE) {
                pageIds.add(b.id)
                dbIds.add(b.id)
            }
            for (child in db.getChildren(b.id)) {
                if (child.deletedAt != null) continue
                val isDirectDbRow = b.type == BlockType.DATABASE && child.type == BlockType.PAGE
                if (!includeSubpages && child.type.isPageLike && child.id != rootPageId && !isDirectDbRow) continue
                collectBlockTree(child)
            }
        }

        collectBlockTree(rootBlock)

        val assetHashes = linkedSetOf<String>()
        fun collectHashes(text: String?) {
            if (text.isNullOrEmpty()) return
            assetPrefixRegex.findAll(text).forEach { assetHashes.add(it.groupValues[1].lowercase()) }
            assetHashPropRegex.findAll(text).forEach { assetHashes.add(it.groupValues[1].lowercase()) }
        }

        val pages = pageIds.mapNotNull { pid ->
            val meta = db.getPageMeta(pid) ?: return@mapNotNull null
            collectHashes(meta.icon)
            collectHashes(meta.cover)
            SectionForkPageDto(
                id = pid,
                title = meta.title,
                icon = meta.icon,
                cover = meta.cover,
                coverOffset = meta.coverOffset,
                font = meta.font.wireName,
                smallText = meta.smallText,
                fullWidth = meta.fullWidth,
                background = meta.background,
                headingSpacing = meta.headingSpacing?.wireName ?: "standard"
            )
        }

        val blocks = collectedBlocks.map { b ->
            val contentJson = json.encodeToString(b.content)
            collectHashes(contentJson)
            collectHashes(b.propsJson)
            SectionForkBlockDto(
                id = b.id,
                type = b.type.wireName,
                parentId = b.parentId,
                pageId = b.pageId,
                sortKey = b.sortKey,
                contentJson = contentJson,
                propsJson = b.propsJson,
                createdAt = b.createdAt,
                updatedAt = b.updatedAt
            )
        }

        val dbProps = mutableListOf<SectionForkDbPropDto>()
        val dbViews = mutableListOf<SectionForkDbViewDto>()
        val dbVals = mutableListOf<SectionForkDbValDto>()
        for (dbId in dbIds) {
            db.getDbProperties(dbId).forEach { p ->
                dbProps.add(SectionForkDbPropDto(p.id, p.databaseId, p.name, p.type.wireName, p.configJson, p.sortKey))
            }
            db.getDbViews(dbId).forEach { v ->
                dbViews.add(SectionForkDbViewDto(v.id, v.databaseId, v.ownerBlockId, v.name, v.type.wireName, v.configJson, v.sortKey))
            }
            db.getDbRows(dbId).forEach { row ->
                row.cells.forEach { (propId, valJson) ->
                    collectHashes(valJson)
                    dbVals.add(SectionForkDbValDto(row.page.id, propId, valJson))
                }
            }
        }

        return SectionForkResponsePayload(
            rootPageId = rootPageId,
            found = true,
            pages = pages,
            blocks = blocks,
            dbProperties = dbProps,
            dbViews = dbViews,
            dbValues = dbVals,
            assetHashes = assetHashes.toList()
        )
    }

    fun materializeFork(
        db: WorkspaceDatabase,
        response: SectionForkResponsePayload,
        targetParentPageId: String? = null,
        downloadedAssetsCount: Int = 0
    ): LocalForkResult {
        require(response.found) { response.error ?: "Fork failed: page not found" }

        val idMap = mutableMapOf<String, String>()
        response.blocks.forEach { idMap[it.id] = db.newId() }
        response.pages.forEach { idMap.putIfAbsent(it.id, db.newId()) }
        response.dbProperties.forEach { idMap[it.id] = db.newId() }
        response.dbViews.forEach { idMap[it.id] = db.newId() }

        fun remapString(input: String?): String? {
            if (input == null) return null
            var out = input
            for ((oldId, newId) in idMap) {
                if (out!!.contains(oldId)) {
                    out = out.replace(oldId, newId)
                }
            }
            return out
        }

        val now = System.currentTimeMillis()
        db.driver.inTransaction {
            val lastSort = db.getChildren(targetParentPageId).lastOrNull()?.sortKey
            val rootSortKey = FractionalIndex.between(lastSort, null)

            for (b in response.blocks) {
                val newId = idMap[b.id]!!
                val isRoot = b.id == response.rootPageId
                val newParent = if (isRoot) targetParentPageId else b.parentId?.let { idMap[it] ?: targetParentPageId }
                val newPageId = if (isRoot) targetParentPageId else b.pageId?.let { idMap[it] }
                val sortKey = if (isRoot) rootSortKey else b.sortKey
                val remappedContent = CrdtWorkspaceBridge.sanitizeContentJson(
                    remapString(b.contentJson),
                    "Fork block=${b.id}"
                )
                val remappedProps = CrdtWorkspaceBridge.sanitizePropsJson(
                    remapString(b.propsJson),
                    "Fork block=${b.id}"
                )

                db.driver.exec(
                    """
                    INSERT INTO blocks(id, type, parent_id, page_id, sort_key, content, props, created_at, updated_at)
                    VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """.trimIndent(),
                    arrayOf(newId, b.type, newParent, newPageId, sortKey, remappedContent, remappedProps, b.createdAt.takeIf { it > 0 } ?: now, now)
                )
            }

            for (p in response.pages) {
                val newId = idMap[p.id]!!
                db.driver.exec(
                    """
                    INSERT INTO pages(id, title, icon, cover, cover_offset, font, small_text, full_width, background, heading_spacing)
                    VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """.trimIndent(),
                    arrayOf(
                        newId, p.title, p.icon, p.cover, p.coverOffset, p.font,
                        if (p.smallText) 1 else 0,
                        if (p.fullWidth) 1 else 0,
                        p.background,
                        p.headingSpacing
                    )
                )
                db.driver.exec(
                    "INSERT INTO search(page_id, block_id, title, body, deleted) VALUES(?, ?, ?, '', 0)",
                    arrayOf(newId, newId, p.title)
                )
            }

            for (prop in response.dbProperties) {
                db.driver.exec(
                    "INSERT INTO db_properties(id, database_id, name, type, config, sort_key) VALUES(?, ?, ?, ?, ?, ?)",
                    arrayOf(idMap[prop.id]!!, idMap[prop.databaseId]!!, prop.name, prop.type, remapString(prop.configJson) ?: "{}", prop.sortKey)
                )
            }

            for (view in response.dbViews) {
                db.driver.exec(
                    "INSERT INTO db_views(id, database_id, owner_block, name, type, config, sort_key) VALUES(?, ?, ?, ?, ?, ?, ?)",
                    arrayOf(idMap[view.id]!!, idMap[view.databaseId]!!, view.ownerBlock?.let { idMap[it] }, view.name, view.type, remapString(view.configJson) ?: "{}", view.sortKey)
                )
            }

            for (valDto in response.dbValues) {
                val newPage = idMap[valDto.pageId] ?: continue
                val newProp = idMap[valDto.propertyId] ?: continue
                db.driver.exec(
                    "INSERT OR REPLACE INTO db_values(page_id, property_id, value) VALUES(?, ?, ?)",
                    arrayOf(newPage, newProp, remapString(valDto.valueJson) ?: "")
                )
            }
        }

        val newRootId = idMap[response.rootPageId]!!
        return LocalForkResult(
            newRootPageId = newRootId,
            pageCount = response.pages.size,
            assetCount = downloadedAssetsCount
        )
    }

    /**
     * Full end-to-end "Save a local copy" workflow: requests snapshot from host, downloads & verifies
     * all missing SHA-256 assets in 64 KB chunks with progress reporting, remaps IDs & internal
     * `skalda://page/<id>` links, and commits an autonomous local copy into `destDb`.
     */
    suspend fun saveLocalForkWithStages(
        destDb: WorkspaceDatabase,
        coordinator: P2PCoordinator,
        sectionPageId: String,
        rootPageId: String,
        includeSubpages: Boolean,
        targetParentPageId: String? = null,
        onStageProgress: (completedAssets: Int, totalAssets: Int, stage: ForkProgressStage) -> Unit
    ): LocalForkResult {
        onStageProgress(0, 0, ForkProgressStage.RequestingSnapshot)
        val resp = coordinator.requestSectionFork(sectionPageId, rootPageId, includeSubpages)
            ?: throw IllegalStateException("Failed to fetch remote page snapshot.")
        if (!resp.found) {
            throw IllegalStateException(resp.error ?: "Remote page not found.")
        }

        val totalAssets = resp.assetHashes.size
        var downloaded = 0
        for ((idx, rawHash) in resp.assetHashes.withIndex()) {
            val hash = rawHash.lowercase()
            onStageProgress(idx, totalAssets, ForkProgressStage.VerifyingAsset(idx + 1, totalAssets))
            val cs = coordinator.chunkSync
            if (cs != null && cs.verifyLocalAsset(hash)) {
                continue
            }
            val ok = coordinator.downloadAssetFromSection(sectionPageId, hash) { prog ->
                onStageProgress(
                    idx,
                    totalAssets,
                    ForkProgressStage.DownloadingAsset(prog.fileName, (prog.ratio * 100).toInt().coerceIn(0, 100))
                )
            }
            if (!ok || (cs != null && !cs.verifyLocalAsset(hash))) {
                throw IllegalStateException("Asset $hash failed transfer or SHA-256 integrity verification.")
            }
            downloaded++
        }

        onStageProgress(totalAssets, totalAssets, ForkProgressStage.SavingCopy)
        return materializeFork(destDb, resp, targetParentPageId, downloaded)
    }

    suspend fun saveLocalFork(
        destDb: WorkspaceDatabase,
        coordinator: P2PCoordinator,
        sectionPageId: String,
        rootPageId: String,
        includeSubpages: Boolean,
        targetParentPageId: String? = null,
        onProgress: (completedAssets: Int, totalAssets: Int, currentStatus: String) -> Unit = { _, _, _ -> }
    ): LocalForkResult = saveLocalForkWithStages(
        destDb = destDb,
        coordinator = coordinator,
        sectionPageId = sectionPageId,
        rootPageId = rootPageId,
        includeSubpages = includeSubpages,
        targetParentPageId = targetParentPageId,
        onStageProgress = { completed, total, stage ->
            val label = when (stage) {
                ForkProgressStage.RequestingSnapshot -> "Requesting snapshot from host…"
                is ForkProgressStage.VerifyingAsset -> "Verifying asset ${stage.current}/${stage.total}…"
                is ForkProgressStage.DownloadingAsset -> "Downloading ${stage.fileName} (${stage.percent}%)…"
                ForkProgressStage.SavingCopy -> "Saving local copy…"
            }
            onProgress(completed, total, label)
        }
    )
}
