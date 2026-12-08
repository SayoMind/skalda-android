package com.skalda.feature.workspace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.skalda.core.designsystem.AdaptiveContrastEngine
import com.skalda.core.designsystem.OneUiCollapsibleHeader
import com.skalda.core.designsystem.OneUiSquircleIsland
import com.skalda.core.designsystem.Rgb
import com.skalda.core.model.BlockRecord
import com.skalda.core.model.PageMeta
import com.skalda.core.model.PageTreeNode
import com.skalda.core.model.SearchHit
import com.skalda.core.p2p.RemoteSectionStatus
import com.skalda.core.p2p.SectionTreeSyncPayload

@Composable
fun WorkspaceSidebarContent(
    vaultName: String,
    tree: List<PageTreeNode>,
    remoteSections: List<SectionTreeSyncPayload> = emptyList(),
    remoteStatuses: Map<String, RemoteSectionStatus> = emptyMap(),
    activePageId: String?,
    expandedIds: Set<String>,
    onToggleExpand: (String) -> Unit,
    onSelectPage: (String) -> Unit,
    onCreatePage: (parentId: String?, isDatabase: Boolean) -> Unit,
    onDisconnectRemoteSection: (String) -> Unit = {},
    onOpenSearch: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenP2P: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    val remotePageIds = remember(remoteSections) {
        remoteSections.flatMap { it.pages.map { p -> p.pageId } }.toSet()
    }
    // Strictly separate local workspace pages from remote P2P sections
    val localTree = remember(tree, remotePageIds) {
        fun filterLocal(nodes: List<PageTreeNode>): List<PageTreeNode> =
            nodes.filter { !remotePageIds.contains(it.page.id) }
                .map { it.copy(children = filterLocal(it.children)) }
        filterLocal(tree)
    }

    val favorites = remember(localTree) {
        val list = mutableListOf<PageMeta>()
        fun walk(nodes: List<PageTreeNode>) {
            for (n in nodes) {
                if (n.page.favoriteKey != null) list.add(n.page)
                walk(n.children)
            }
        }
        walk(localTree)
        list.sortedBy { it.favoriteKey }
    }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = vaultName,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onCreatePage(null, false)
            }) {
                Icon(Icons.Outlined.NoteAdd, contentDescription = "New page")
            }
            IconButton(onClick = { onCreatePage(null, true) }) {
                Icon(Icons.Outlined.TableChart, contentDescription = "New database")
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (favorites.isNotEmpty()) {
                item {
                    Text(
                        text = "Favorites",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                    OneUiSquircleIsland {
                        favorites.forEach { fav ->
                            SidebarRowItem(
                                title = fav.title.ifBlank { "Untitled" },
                                icon = fav.icon,
                                isDatabase = false,
                                isSelected = fav.id == activePageId,
                                depth = 0,
                                hasChildren = false,
                                isExpanded = false,
                                onToggleExpand = {},
                                onClick = { onSelectPage(fav.id) },
                                onAddChild = { onCreatePage(fav.id, false) }
                            )
                        }
                    }
                }
            }

            item {
                Text(
                    text = "Workspace",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
                OneUiSquircleIsland {
                    if (localTree.isEmpty()) {
                        Text(
                            text = "No pages yet",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    } else {
                        localTree.forEach { node ->
                            SidebarTreeBranch(
                                node = node,
                                depth = 0,
                                activePageId = activePageId,
                                expandedIds = expandedIds,
                                onToggleExpand = onToggleExpand,
                                onSelectPage = onSelectPage,
                                onAddChild = { onCreatePage(it, false) }
                            )
                        }
                    }
                }
            }

            // Dedicated "Shared over network" section grouped by host
            if (remoteSections.isNotEmpty()) {
                item {
                    Text(
                        text = "Shared over network",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }
                items(remoteSections, key = { it.sectionPageId }) { sec ->
                    val status = remoteStatuses[sec.sectionPageId] ?: RemoteSectionStatus.ONLINE
                    val statusBg = when (status) {
                        RemoteSectionStatus.ONLINE -> Rgb(5, 150, 105)
                        RemoteSectionStatus.RECONNECTING -> Rgb(217, 119, 6)
                        RemoteSectionStatus.OFFLINE -> Rgb(100, 116, 139)
                    }
                    val statusInk = AdaptiveContrastEngine.selectBestInk(statusBg)
                    val statusLabel = when (status) {
                        RemoteSectionStatus.ONLINE -> "Online"
                        RemoteSectionStatus.RECONNECTING -> "Reconnecting"
                        RemoteSectionStatus.OFFLINE -> "Offline"
                    }

                    OneUiSquircleIsland {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        Icons.Outlined.WifiTethering,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "${sec.hostDisplayName} (${sec.hostMachineName})",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(Modifier.height(2.dp))
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = Color(statusBg.toComposeInt())
                                ) {
                                    Text(
                                        text = statusLabel,
                                        color = Color(statusInk.toComposeInt()),
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                    )
                                }
                            }
                            IconButton(
                                onClick = { onDisconnectRemoteSection(sec.sectionPageId) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Outlined.LinkOff, contentDescription = "Disconnect", modifier = Modifier.size(16.dp))
                            }
                        }

                        sec.pages.forEach { remotePage ->
                            val isSelected = remotePage.pageId == activePageId
                            val bg = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surface
                            val depth = if (remotePage.parentPageId == null || remotePage.pageId == sec.sectionPageId) 0 else 1
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(bg)
                                    .clickable { onSelectPage(remotePage.pageId) }
                                    .padding(start = (12 + depth * 14).dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (!remotePage.icon.isNullOrBlank() && !remotePage.icon!!.startsWith("asset:")) {
                                    Text(text = remotePage.icon!!, modifier = Modifier.padding(end = 8.dp))
                                } else {
                                    Icon(
                                        imageVector = if (remotePage.isDatabase) Icons.Outlined.TableChart else Icons.Outlined.Public,
                                        contentDescription = null,
                                        modifier = Modifier.padding(end = 8.dp).size(16.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    text = remotePage.title.ifBlank { "Untitled" },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        OneUiSquircleIsland {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                IconButton(onClick = onOpenSearch) {
                    Icon(Icons.Outlined.Search, contentDescription = "Search")
                }
                IconButton(onClick = onOpenP2P) {
                    Icon(Icons.Outlined.WifiTethering, contentDescription = "LAN P2P")
                }
                IconButton(onClick = onOpenTrash) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Trash")
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Outlined.Settings, contentDescription = "Settings")
                }
            }
        }
    }
}

@Composable
private fun SidebarTreeBranch(
    node: PageTreeNode,
    depth: Int,
    activePageId: String?,
    expandedIds: Set<String>,
    onToggleExpand: (String) -> Unit,
    onSelectPage: (String) -> Unit,
    onAddChild: (String) -> Unit
) {
    val isExpanded = expandedIds.contains(node.page.id)
    SidebarRowItem(
        title = node.page.title.ifBlank { "Untitled" },
        icon = node.page.icon,
        isDatabase = node.isDatabase,
        isSelected = node.page.id == activePageId,
        depth = depth,
        hasChildren = node.children.isNotEmpty(),
        isExpanded = isExpanded,
        onToggleExpand = { onToggleExpand(node.page.id) },
        onClick = { onSelectPage(node.page.id) },
        onAddChild = { onAddChild(node.page.id) }
    )
    AnimatedVisibility(visible = isExpanded && node.children.isNotEmpty()) {
        Column {
            node.children.forEach { child ->
                SidebarTreeBranch(
                    node = child,
                    depth = (depth + 1).coerceAtMost(5),
                    activePageId = activePageId,
                    expandedIds = expandedIds,
                    onToggleExpand = onToggleExpand,
                    onSelectPage = onSelectPage,
                    onAddChild = onAddChild
                )
            }
        }
    }
}

@Composable
private fun SidebarRowItem(
    title: String,
    icon: String?,
    isDatabase: Boolean,
    isSelected: Boolean,
    depth: Int,
    hasChildren: Boolean,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onClick: () -> Unit,
    onAddChild: () -> Unit
) {
    val bg = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(start = (8 + depth * 14).dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (hasChildren) {
            IconButton(onClick = onToggleExpand, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = if (isExpanded) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight,
                    contentDescription = "Expand",
                    modifier = Modifier.size(18.dp)
                )
            }
        } else {
            Spacer(Modifier.width(8.dp))
        }
        if (!icon.isNullOrBlank() && !icon.startsWith("asset:")) {
            Text(text = icon, modifier = Modifier.padding(end = 8.dp))
        } else {
            Icon(
                imageVector = if (isDatabase) Icons.Outlined.TableChart else Icons.AutoMirrored.Outlined.InsertDriveFile,
                contentDescription = null,
                modifier = Modifier
                    .padding(end = 8.dp)
                    .size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onAddChild, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Outlined.Add, contentDescription = "Add subpage", modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
fun GlobalSearchScreen(
    query: String,
    includeTrash: Boolean,
    hits: List<SearchHit>,
    onQueryChange: (String) -> Unit,
    onToggleIncludeTrash: () -> Unit,
    onSelectHit: (SearchHit) -> Unit,
    onClose: () -> Unit
) {
    val listState = rememberLazyListState()
    val collapsedFraction by remember {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / 200f).coerceIn(0f, 1f)
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .imePadding()
    ) {
        OneUiCollapsibleHeader(
            title = "Search",
            subtitle = "${hits.size} results",
            collapsedFraction = collapsedFraction,
            actions = {
                IconButton(onClick = onClose) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close")
                }
            }
        )

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(hits, key = { "${it.pageId}-${it.blockId}" }) { hit ->
                OneUiSquircleIsland {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectHit(hit) }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = hit.title.ifBlank { "Page" },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (hit.snippet.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = hit.snippet,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // One UI 9 bottom-anchored search bar in thumb reach
        OneUiSquircleIsland(
            modifier = Modifier
                .padding(16.dp)
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Outlined.Search, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    placeholder = { Text("Search pages & blocks...") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                FilterChip(
                    selected = includeTrash,
                    onClick = onToggleIncludeTrash,
                    label = { Text("Trash") }
                )
            }
        }
    }
}

@Composable
fun TrashScreen(
    items: List<Pair<BlockRecord, String>>,
    onRestore: (String) -> Unit,
    onPurge: (String) -> Unit,
    onClose: () -> Unit
) {
    val listState = rememberLazyListState()
    val collapsedFraction by remember {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / 200f).coerceIn(0f, 1f)
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        OneUiCollapsibleHeader(
            title = "Trash",
            subtitle = "${items.size} deleted items",
            collapsedFraction = collapsedFraction,
            actions = {
                IconButton(onClick = onClose) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close")
                }
            }
        )
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(items, key = { it.first.id }) { (block, title) ->
                OneUiSquircleIsland {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title.ifBlank { block.plainText.ifBlank { block.type.wireName } },
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = block.type.wireName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { onRestore(block.id) }) {
                            Icon(Icons.Outlined.RestoreFromTrash, contentDescription = "Restore")
                        }
                        IconButton(onClick = { onPurge(block.id) }) {
                            Icon(Icons.Outlined.DeleteForever, contentDescription = "Delete forever")
                        }
                    }
                }
            }
        }
    }
}
