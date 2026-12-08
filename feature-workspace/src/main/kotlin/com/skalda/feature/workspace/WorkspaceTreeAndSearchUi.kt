package com.skalda.feature.workspace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.skalda.core.designsystem.*
import com.skalda.core.designsystem.R as DsR
import com.skalda.core.model.BlockRecord
import com.skalda.core.model.PageMeta
import com.skalda.core.model.PageTreeNode
import com.skalda.core.model.SearchHit
import com.skalda.core.model.UserProfile
import com.skalda.core.p2p.RemoteSectionStatus
import com.skalda.core.p2p.SectionTreeSyncPayload

@Composable
fun WorkspaceSidebarContent(
    vaultName: String,
    profile: UserProfile?,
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
    val palette = LocalSkaldaPalette.current
    val haptics = LocalHapticFeedback.current
    val untitledStr = stringResource(DsR.string.untitled)

    val remotePageIds = remember(remoteSections) {
        remoteSections.flatMap { it.pages.map { p -> p.pageId } }.toSet()
    }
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
            .background(palette.canvasBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        // Compact Profile + Vault One UI 9 Header Card
        OneUiSquircleIsland(
            containerColor = palette.cardSurface,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(palette.accentContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = profile?.avatarEmoji ?: "🦊",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = vaultName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (profile != null) {
                        Text(
                            text = profile.displayName,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.inkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                OneUiTonalIconButton(
                    icon = Icons.Outlined.NoteAdd,
                    contentDescription = stringResource(DsR.string.action_new_page),
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onCreatePage(null, false)
                    }
                )
                OneUiTonalIconButton(
                    icon = Icons.Outlined.TableChart,
                    contentDescription = stringResource(DsR.string.action_new_database),
                    onClick = { onCreatePage(null, true) }
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (favorites.isNotEmpty()) {
                item {
                    OneUiSectionHeader(stringResource(DsR.string.sidebar_favorites))
                    OneUiSquircleIsland(contentPadding = PaddingValues(6.dp)) {
                        favorites.forEach { fav ->
                            SidebarRowItem(
                                title = fav.title.ifBlank { untitledStr },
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
                OneUiSectionHeader(stringResource(DsR.string.sidebar_workspace))
                OneUiSquircleIsland(contentPadding = PaddingValues(6.dp)) {
                    if (localTree.isEmpty()) {
                        Text(
                            text = stringResource(DsR.string.sidebar_empty_pages),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.inkSecondary,
                            modifier = Modifier.padding(16.dp)
                        )
                    } else {
                        localTree.forEach { node ->
                            SidebarTreeBranch(
                                node = node,
                                depth = 0,
                                activePageId = activePageId,
                                expandedIds = expandedIds,
                                untitledStr = untitledStr,
                                onToggleExpand = onToggleExpand,
                                onSelectPage = onSelectPage,
                                onAddChild = { onCreatePage(it, false) }
                            )
                        }
                    }
                }
            }

            // Dedicated "Общие по сети" ("Shared over network") section
            if (remoteSections.isNotEmpty()) {
                item {
                    OneUiSectionHeader(stringResource(DsR.string.p2p_shared_over_network))
                }
                items(remoteSections, key = { it.sectionPageId }) { sec ->
                    val status = remoteStatuses[sec.sectionPageId] ?: RemoteSectionStatus.ONLINE
                    val statusBg = when (status) {
                        RemoteSectionStatus.ONLINE -> palette.tokens.successFill
                        RemoteSectionStatus.RECONNECTING -> palette.tokens.warningFill
                        RemoteSectionStatus.OFFLINE -> palette.tokens.tonalSurface
                    }
                    val statusInk = AdaptiveContrastEngine.selectBestInk(statusBg)
                    val statusLabel = when (status) {
                        RemoteSectionStatus.ONLINE -> stringResource(DsR.string.p2p_status_online)
                        RemoteSectionStatus.RECONNECTING -> stringResource(DsR.string.p2p_status_reconnecting)
                        RemoteSectionStatus.OFFLINE -> stringResource(DsR.string.p2p_status_offline)
                    }

                    OneUiSquircleIsland(contentPadding = PaddingValues(8.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp),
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
                                        modifier = Modifier.size(16.dp),
                                        tint = palette.accentText
                                    )
                                    Text(
                                        text = "${sec.hostDisplayName} • ${sec.hostMachineName}",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.inkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = Color(statusBg.toComposeInt())
                                ) {
                                    Text(
                                        text = statusLabel,
                                        color = Color(statusInk.toComposeInt()),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            OneUiTonalIconButton(
                                icon = Icons.Outlined.LinkOff,
                                contentDescription = stringResource(DsR.string.p2p_disconnect),
                                onClick = { onDisconnectRemoteSection(sec.sectionPageId) }
                            )
                        }

                        sec.pages.forEach { remotePage ->
                            val isSelected = remotePage.pageId == activePageId
                            val rowBg = if (isSelected) palette.accentContainer else Color.Transparent
                            val rowInk = if (isSelected) palette.onAccentContainer else palette.inkPrimary
                            val depth = if (remotePage.parentPageId == null || remotePage.pageId == sec.sectionPageId) 0 else 1
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .padding(vertical = 2.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(rowBg)
                                    .clickable { onSelectPage(remotePage.pageId) }
                                    .padding(start = (12 + depth * 14).dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (!remotePage.icon.isNullOrBlank() && !remotePage.icon!!.startsWith("asset:")) {
                                    Text(text = remotePage.icon!!, modifier = Modifier.padding(end = 8.dp))
                                } else {
                                    Icon(
                                        imageVector = if (remotePage.isDatabase) Icons.Outlined.TableChart else Icons.Outlined.Public,
                                        contentDescription = null,
                                        modifier = Modifier.padding(end = 8.dp).size(18.dp),
                                        tint = if (isSelected) palette.onAccentContainer else palette.accentText
                                    )
                                }
                                Text(
                                    text = remotePage.title.ifBlank { untitledStr },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = rowInk,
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

        Spacer(Modifier.height(10.dp))

        // Bottom Tonal Quick-Actions Capsule safely inside WindowInsets
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = palette.tonalSurface,
            border = BorderStroke(1.dp, palette.borderSubtle),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onOpenSearch, modifier = Modifier.size(48.dp)) {
                    Icon(
                        Icons.Outlined.Search,
                        contentDescription = stringResource(DsR.string.nav_search),
                        tint = palette.inkPrimary
                    )
                }
                IconButton(onClick = onOpenP2P, modifier = Modifier.size(48.dp)) {
                    Icon(
                        Icons.Outlined.WifiTethering,
                        contentDescription = stringResource(DsR.string.nav_p2p),
                        tint = palette.accentText
                    )
                }
                IconButton(onClick = onOpenTrash, modifier = Modifier.size(48.dp)) {
                    Icon(
                        Icons.Outlined.DeleteOutline,
                        contentDescription = stringResource(DsR.string.nav_trash),
                        tint = palette.inkPrimary
                    )
                }
                IconButton(onClick = onOpenSettings, modifier = Modifier.size(48.dp)) {
                    Icon(
                        Icons.Outlined.Settings,
                        contentDescription = stringResource(DsR.string.nav_settings),
                        tint = palette.inkPrimary
                    )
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
    untitledStr: String,
    onToggleExpand: (String) -> Unit,
    onSelectPage: (String) -> Unit,
    onAddChild: (String) -> Unit
) {
    val isExpanded = expandedIds.contains(node.page.id)
    SidebarRowItem(
        title = node.page.title.ifBlank { untitledStr },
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
                    untitledStr = untitledStr,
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
    val palette = LocalSkaldaPalette.current
    val bg = if (isSelected) palette.accentContainer else Color.Transparent
    val fg = if (isSelected) palette.onAccentContainer else palette.inkPrimary
    val mutedFg = if (isSelected) palette.onAccentContainer else palette.inkSecondary

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .padding(vertical = 1.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(start = (6 + depth * 14).dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (hasChildren) {
            IconButton(onClick = onToggleExpand, modifier = Modifier.size(38.dp)) {
                Icon(
                    imageVector = if (isExpanded) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight,
                    contentDescription = stringResource(DsR.string.action_expand),
                    tint = mutedFg,
                    modifier = Modifier.size(18.dp)
                )
            }
        } else {
            Spacer(Modifier.width(12.dp))
        }
        if (!icon.isNullOrBlank() && !icon.startsWith("asset:")) {
            Text(text = icon, modifier = Modifier.padding(end = 10.dp))
        } else {
            Icon(
                imageVector = if (isDatabase) Icons.Outlined.TableChart else Icons.AutoMirrored.Outlined.InsertDriveFile,
                contentDescription = null,
                modifier = Modifier
                    .padding(end = 10.dp)
                    .size(18.dp),
                tint = mutedFg
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onAddChild, modifier = Modifier.size(40.dp)) {
            Icon(
                Icons.Outlined.Add,
                contentDescription = stringResource(DsR.string.action_add_subpage),
                tint = mutedFg,
                modifier = Modifier.size(18.dp)
            )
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
    val palette = LocalSkaldaPalette.current
    val listState = rememberLazyListState()
    val collapsedFraction by remember {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / 200f).coerceIn(0f, 1f)
        }
    }
    val defaultPageStr = stringResource(DsR.string.common_page)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.canvasBg)
            .statusBarsPadding()
            .imePadding()
    ) {
        OneUiCollapsibleHeader(
            title = stringResource(DsR.string.nav_search),
            subtitle = stringResource(DsR.string.search_results_count_fmt, hits.size),
            collapsedFraction = collapsedFraction,
            actions = {
                OneUiTonalIconButton(
                    icon = Icons.Outlined.Close,
                    contentDescription = stringResource(DsR.string.common_close),
                    onClick = onClose
                )
            }
        )

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (hits.isEmpty()) {
                item {
                    OneUiSquircleIsland(contentPadding = PaddingValues(24.dp)) {
                        Text(
                            text = stringResource(DsR.string.search_empty),
                            style = MaterialTheme.typography.bodyLarge,
                            color = palette.inkSecondary
                        )
                    }
                }
            } else {
                items(hits, key = { "${it.pageId}-${it.blockId}" }) { hit ->
                    OneUiSquircleIsland(contentPadding = PaddingValues(0.dp)) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectHit(hit) }
                                .padding(horizontal = 18.dp, vertical = 14.dp)
                        ) {
                            Text(
                                text = hit.title.ifBlank { defaultPageStr },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.inkPrimary
                            )
                            if (hit.snippet.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = hit.snippet,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.inkSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        // One UI 9 bottom-anchored search bar in thumb reach
        OneUiSquircleIsland(
            modifier = Modifier
                .padding(16.dp)
                .navigationBarsPadding(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    placeholder = { Text(stringResource(DsR.string.search_placeholder)) },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.weight(1f)
                )
                SkaldaSelectablePill(
                    text = stringResource(DsR.string.nav_trash),
                    selected = includeTrash,
                    onClick = onToggleIncludeTrash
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
    val palette = LocalSkaldaPalette.current
    val untitledStr = stringResource(DsR.string.untitled)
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
            .background(palette.canvasBg)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        OneUiCollapsibleHeader(
            title = stringResource(DsR.string.nav_trash),
            subtitle = stringResource(DsR.string.trash_items_count_fmt, items.size),
            collapsedFraction = collapsedFraction,
            actions = {
                OneUiTonalIconButton(
                    icon = Icons.Outlined.Close,
                    contentDescription = stringResource(DsR.string.common_close),
                    onClick = onClose
                )
            }
        )
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (items.isEmpty()) {
                item {
                    OneUiSquircleIsland(contentPadding = PaddingValues(24.dp)) {
                        Text(
                            text = stringResource(DsR.string.trash_empty),
                            style = MaterialTheme.typography.bodyLarge,
                            color = palette.inkSecondary
                        )
                    }
                }
            } else {
                items(items, key = { it.first.id }) { (block, title) ->
                    OneUiSquircleIsland(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = title.ifBlank { block.plainText.ifBlank { untitledStr } },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.inkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OneUiTonalIconButton(
                                icon = Icons.Outlined.RestoreFromTrash,
                                contentDescription = stringResource(DsR.string.action_restore),
                                onClick = { onRestore(block.id) }
                            )
                            OneUiTonalIconButton(
                                icon = Icons.Outlined.DeleteForever,
                                contentDescription = stringResource(DsR.string.action_delete_forever),
                                onClick = { onPurge(block.id) }
                            )
                        }
                    }
                }
            }
        }
    }
}
