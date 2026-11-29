package com.skalda.feature.workspace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.skalda.core.designsystem.OneUiCollapsibleHeader
import com.skalda.core.designsystem.OneUiSquircleIsland
import com.skalda.core.model.BlockRecord
import com.skalda.core.model.PageMeta
import com.skalda.core.model.PageTreeNode
import com.skalda.core.model.SearchHit

@Composable
fun WorkspaceSidebarContent(
    vaultName: String,
    tree: List<PageTreeNode>,
    activePageId: String?,
    expandedIds: Set<String>,
    onToggleExpand: (String) -> Unit,
    onSelectPage: (String) -> Unit,
    onCreatePage: (parentId: String?, isDatabase: Boolean) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenP2P: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    val favorites = remember(tree) {
        val list = mutableListOf<PageMeta>()
        fun walk(nodes: List<PageTreeNode>) {
            for (n in nodes) {
                if (n.page.favoriteKey != null) list.add(n.page)
                walk(n.children)
            }
        }
        walk(tree)
        list.sortedBy { it.favoriteKey }
    }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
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
                    if (tree.isEmpty()) {
                        Text(
                            text = "No pages yet",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    } else {
                        tree.forEach { node ->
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
            actions = {
                IconButton(onClick = onClose) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close")
                }
            }
        )

        LazyColumn(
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
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        OneUiCollapsibleHeader(
            title = "Trash",
            subtitle = "${items.size} deleted items",
            actions = {
                IconButton(onClick = onClose) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close")
                }
            }
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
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
