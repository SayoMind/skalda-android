package com.skalda.feature.workspace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.unit.sp
import com.skalda.core.model.AuraMode
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.MenuOpen
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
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
import com.skalda.core.model.AppSettings
import com.skalda.core.model.BlockRecord
import com.skalda.core.model.PageMeta
import com.skalda.core.model.PageTreeNode
import com.skalda.core.model.SearchHit
import com.skalda.core.model.ThemeMode
import com.skalda.core.model.UserProfile
import com.skalda.core.p2p.RemoteSectionStatus
import com.skalda.core.p2p.SectionTreeSyncPayload

/** Phone drawer matching canonical B5 (`?screen=overlays`): profile header with live dot,
 * scrollable Pages island with cover dots & accent-veil active highlight, live L0 Aura switcher,
 * and pinned bottom 3-action accent-tinted glass veil footer (zero empty bottom void). */
@Composable
fun WorkspaceSidebarContent(
    vaultName: String,
    profile: UserProfile?,
    tree: List<PageTreeNode>,
    remoteSections: List<SectionTreeSyncPayload> = emptyList(),
    remoteStatuses: Map<String, RemoteSectionStatus> = emptyMap(),
    activePageId: String?,
    expandedIds: Set<String>,
    openTabsCount: Int = 1,
    auraMode: AuraMode = AuraMode.COVER,
    onUpdateAuraMode: (AuraMode) -> Unit = {},
    onToggleExpand: (String) -> Unit,
    onSelectPage: (String) -> Unit,
    onCreatePage: (parentId: String?, isDatabase: Boolean) -> Unit,
    onCreateInkPage: (parentId: String?) -> Unit = { onCreatePage(it, false) },
    onDeletePage: (String) -> Unit = {},
    onRenamePage: (String, String) -> Unit = { _, _ -> },
    onDuplicatePage: (String) -> Unit = {},
    onDisconnectRemoteSection: (String) -> Unit = {},
    onOpenTabSwitcher: (() -> Unit)? = null,
    onOpenProfile: () -> Unit = {},
    onOpenTrash: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenSettings: () -> Unit,
    appIconKey: String = SkaldaAppIconSkin.Default.key,
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    val untitledStr = stringResource(DsR.string.untitled)
    val untitledDbStr = stringResource(DsR.string.untitled_database)

    val remotePageIds = remember(remoteSections) {
        remoteSections.flatMap { it.pages.map { p -> p.pageId } }.toSet()
    }
    val localTree = remember(tree, remotePageIds) {
        fun filterLocal(nodes: List<PageTreeNode>): List<PageTreeNode> =
            nodes.filter { !remotePageIds.contains(it.page.id) }
                .map { it.copy(children = filterLocal(it.children)) }
        filterLocal(tree)
    }
    val favorites = remember(localTree) { collectFavorites(localTree) }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .background(palette.shellBackdrop)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        // 1. Compact Profile Header Island with live green status dot
        OneUiSquircleIsland(
            containerColor = palette.cardSurface,
            cornerRadius = 22.dp,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 11.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onOpenProfile)
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(11.dp)
                ) {
                    Box(modifier = Modifier.size(40.dp)) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(palette.accentFill.copy(alpha = if (palette.isDark) 0.24f else 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = profile?.avatarEmoji ?: "🦊",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .size(11.dp)
                                .clip(CircleShape)
                                .background(palette.cardSurface)
                                .padding(2.dp)
                                .clip(CircleShape)
                                .background(palette.successFill)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = profile?.displayName?.ifBlank { vaultName } ?: vaultName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = palette.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            SkaldaAppIcon(
                                skin = SkaldaAppIconSkin.fromKey(appIconKey),
                                size = 14.dp
                            )
                            Text(
                                text = vaultName,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.inkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (openTabsCount > 1 && onOpenTabSwitcher != null) {
                    val tabBtnInt = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .b5SpringPress(tabBtnInt, pressedScale = 0.88f)
                            .clip(RoundedCornerShape(11.dp))
                            .background(palette.tonalSurface)
                            .clickable(interactionSource = tabBtnInt, indication = null, onClick = onOpenTabSwitcher),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = openTabsCount.toString(),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.accentText
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // 2. Scrollable Pages & Create Tools
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            workspaceIslandsItems(
                favorites = favorites,
                localTree = localTree,
                remoteSections = remoteSections,
                remoteStatuses = remoteStatuses,
                activePageId = activePageId,
                expandedIds = expandedIds,
                untitledStr = untitledStr,
                untitledDbStr = untitledDbStr,
                palette = palette,
                onToggleExpand = onToggleExpand,
                onSelectPage = onSelectPage,
                onCreateSubpage = { parentId -> onCreatePage(parentId, false) },
                onDeletePage = onDeletePage,
                onRenamePage = onRenamePage,
                onDuplicatePage = onDuplicatePage,
                onDisconnectRemoteSection = onDisconnectRemoteSection
            )
            item {
                OneUiSquircleIsland(
                    containerColor = palette.cardSurface,
                    cornerRadius = 22.dp,
                    contentPadding = PaddingValues(vertical = 4.dp)
                ) {
                    WorkspaceTool(Icons.Outlined.Draw, stringResource(DsR.string.action_new_ink_page)) { onCreateInkPage(null) }
                    OneUiIslandDivider()
                    WorkspaceTool(Icons.Outlined.TableChart, stringResource(DsR.string.action_new_database)) { onCreatePage(null, true) }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // 3. Dedicated L0 Backdrop Aura live selector island
        OneUiSquircleIsland(
            containerColor = palette.cardSurface,
            cornerRadius = 20.dp,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp)
        ) {
            Text(
                text = stringResource(DsR.string.settings_aura_title),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.inkSecondary,
                modifier = Modifier.padding(start = 4.dp, bottom = 7.dp)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                listOf(
                    AuraMode.COVER to stringResource(DsR.string.settings_aura_cover),
                    AuraMode.ACCENT to stringResource(DsR.string.settings_aura_accent),
                    AuraMode.NEUTRAL to stringResource(DsR.string.settings_aura_neutral)
                ).forEach { (mode, label) ->
                    val selected = auraMode == mode
                    val modeInt = remember(mode) { MutableInteractionSource() }
                    val bg by animateColorAsState(
                        targetValue = if (selected) palette.accentFill.copy(alpha = if (palette.isDark) 0.24f else 0.16f)
                        else palette.tonalSurface,
                        animationSpec = tween(180),
                        label = "drawerAuraBg"
                    )
                    val fg by animateColorAsState(
                        targetValue = if (selected) palette.accentText else palette.inkSecondary,
                        animationSpec = tween(180),
                        label = "drawerAuraFg"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                            .b5SpringPress(modeInt, pressedScale = 0.94f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(bg)
                            .clickable(interactionSource = modeInt, indication = null) {
                                onUpdateAuraMode(mode)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // 4. Pinned Bottom 3-Action Accent-Tinted Glass Veil Footer (Trash | Appearance | Settings)
        val footerBg = palette.accentFill.copy(alpha = if (palette.isDark) 0.14f else 0.10f)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(palette.cardSurface)
                .background(footerBg)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DrawerFooterAction(
                icon = Icons.Outlined.DeleteOutline,
                label = stringResource(DsR.string.nav_trash),
                onClick = onOpenTrash,
                modifier = Modifier.weight(1f)
            )
            DrawerFooterAction(
                icon = Icons.Outlined.Palette,
                label = stringResource(DsR.string.nav_appearance),
                onClick = onOpenAppearance,
                modifier = Modifier.weight(1f)
            )
            DrawerFooterAction(
                icon = Icons.Outlined.Settings,
                label = stringResource(DsR.string.nav_settings),
                onClick = onOpenSettings,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun DrawerFooterAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .b5SpringPress(interaction, pressedScale = 0.92f)
            .clip(RoundedCornerShape(14.dp))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(icon, contentDescription = label, tint = palette.accentText, modifier = Modifier.size(19.dp))
        Text(
            text = label,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            color = palette.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun WorkspaceTool(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    val palette = LocalSkaldaPalette.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 50.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = palette.inkSecondary)
        Text(label, color = palette.inkPrimary, style = MaterialTheme.typography.bodyLarge)
    }
}

/**
 * Expanded (`>= 600dp` Tablet / Fold / Samsung DeX) Monolithic Collapsible Skalda Sidebar in One UI 9 style:
 * - Sits cleanly in the `ShellOuterGap` (`12.dp`) grid
 * - `Row 0 (top)`: Unified tonal capsule — Collapse/Expand button + Search + Quick `+` (Page / DB)
 * - `Row 1 (center, weight 1f)`: Scrollable "Pages" & "Shared over network" squircle islands
 * - `Row 2 (bottom)`: Unified tonal utility capsule — Profile, Nearby / P2P (with active green dot), Trash, Settings
 * - Collapses smoothly into a `64.dp` monolithic rail with zero clipped or escaping buttons.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ExpandedWorkspaceSidebar(
    collapsed: Boolean,
    profile: UserProfile?,
    tree: List<PageTreeNode>,
    remoteSections: List<SectionTreeSyncPayload> = emptyList(),
    remoteStatuses: Map<String, RemoteSectionStatus> = emptyMap(),
    activePageId: String?,
    expandedIds: Set<String>,
    hasActiveP2P: Boolean,
    onToggleCollapsed: () -> Unit,
    onToggleExpand: (String) -> Unit,
    onSelectPage: (String) -> Unit,
    onCreatePage: (parentId: String?, isDatabase: Boolean) -> Unit,
    onCreateInkPage: (parentId: String?) -> Unit = { onCreatePage(it, false) },
    onDeletePage: (String) -> Unit = {},
    onRenamePage: (String, String) -> Unit = { _, _ -> },
    onDuplicatePage: (String) -> Unit = {},
    onDisconnectRemoteSection: (String) -> Unit = {},
    onOpenSearch: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenP2P: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    val haptics = LocalHapticFeedback.current
    val untitledStr = stringResource(DsR.string.untitled)
    val untitledDbStr = stringResource(DsR.string.untitled_database)

    val targetWidth = if (collapsed) {
        TabletIndexCardGeometry.collapsedSidebarRailWidth
    } else {
        TabletIndexCardGeometry.expandedSidebarWidth
    }
    val animatedWidth by animateDpAsState(
        targetValue = targetWidth,
        animationSpec = SkaldaMotion.springSpec(),
        label = "sidebarWidth"
    )

    val remotePageIds = remember(remoteSections) {
        remoteSections.flatMap { it.pages.map { p -> p.pageId } }.toSet()
    }
    val localTree = remember(tree, remotePageIds) {
        fun filterLocal(nodes: List<PageTreeNode>): List<PageTreeNode> =
            nodes.filter { !remotePageIds.contains(it.page.id) }
                .map { it.copy(children = filterLocal(it.children)) }
        filterLocal(tree)
    }
    val favorites = remember(localTree) { collectFavorites(localTree) }

    var showCreateMenu by remember { mutableStateOf(false) }

    val railCapsuleColor = if (palette.disableTransparency) palette.tonalSurface else palette.glassyPlateColor
    val railInnerRadius = concentricInnerRadius(24.dp, 6.dp)

    if (collapsed) {
        // Scrollable collapsed rail: pins top & bottom capsules to opposite edges on tall screens,
        // and scrolls smoothly without crushing 48dp buttons on short landscape screens (411dp height).
        BoxWithConstraints(
            modifier = modifier
                .width(animatedWidth)
                .fillMaxHeight()
        ) {
            val railMaxHeight = maxHeight
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = railMaxHeight)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Top)
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = railCapsuleColor,
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        IconButton(onClick = onToggleCollapsed, modifier = Modifier.size(48.dp)) {
                            Icon(
                                Icons.Outlined.Menu,
                                contentDescription = stringResource(DsR.string.nav_toggle_sidebar),
                                tint = palette.inkPrimary
                            )
                        }
                        IconButton(onClick = onOpenSearch, modifier = Modifier.size(48.dp)) {
                            Icon(
                                Icons.Outlined.Search,
                                contentDescription = stringResource(DsR.string.nav_search),
                                tint = palette.inkPrimary
                            )
                        }
                        Box {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(railInnerRadius))
                                    .background(palette.accentFill)
                                    .combinedClickable(
                                        onClick = { onCreatePage(null, false) },
                                        onLongClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            showCreateMenu = true
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Outlined.Add,
                                    contentDescription = stringResource(DsR.string.action_new_page),
                                    tint = palette.onAccentFill
                                )
                            }
                            QuickCreateDropdownMenu(
                                expanded = showCreateMenu,
                                onDismiss = { showCreateMenu = false },
                                onNewPage = { showCreateMenu = false; onCreatePage(null, false) },
                                onNewInkPage = { showCreateMenu = false; onCreateInkPage(null) },
                                onNewDatabase = { showCreateMenu = false; onCreatePage(null, true) }
                            )
                        }
                    }
                }

                // Expand spacer only when extra height exists beyond the two capsules (~390dp total)
                val extraGap = (railMaxHeight - 388.dp).coerceAtLeast(0.dp)
                if (extraGap > 0.dp) {
                    Spacer(Modifier.height(extraGap))
                }

                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = railCapsuleColor,
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        SidebarUtilityButtons(
                            profileEmoji = profile?.avatarEmoji ?: "🦊",
                            hasActiveP2P = hasActiveP2P,
                            cutoutColor = railCapsuleColor.copy(alpha = 1f),
                            onOpenProfile = onOpenProfile,
                            onOpenP2P = onOpenP2P,
                            onOpenTrash = onOpenTrash,
                            onOpenSettings = onOpenSettings
                        )
                    }
                }
            }
        }
        return
    }

    Column(
        modifier = modifier
            .width(animatedWidth)
            .fillMaxHeight(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Row 0: Unified Top Tonal Capsule (Toggle Sidebar + Search + Quick `+`)
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = railCapsuleColor,
            border = BorderStroke(1.dp, palette.borderSubtle),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(onClick = onToggleCollapsed, modifier = Modifier.size(48.dp)) {
                    Icon(
                        Icons.AutoMirrored.Outlined.MenuOpen,
                        contentDescription = stringResource(DsR.string.nav_toggle_sidebar),
                        tint = palette.inkPrimary
                    )
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(railInnerRadius))
                        .background(palette.sheetSurface)
                        .clickable(onClick = onOpenSearch)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Outlined.Search,
                        contentDescription = null,
                        tint = palette.inkSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = stringResource(DsR.string.nav_search),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = palette.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Box {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(railInnerRadius))
                            .background(palette.accentFill)
                            .combinedClickable(
                                onClick = { onCreatePage(null, false) },
                                onLongClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    showCreateMenu = true
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Outlined.Add,
                            contentDescription = stringResource(DsR.string.action_new_page),
                            tint = palette.onAccentFill
                        )
                    }
                    QuickCreateDropdownMenu(
                        expanded = showCreateMenu,
                        onDismiss = { showCreateMenu = false },
                        onNewPage = { showCreateMenu = false; onCreatePage(null, false) },
                        onNewInkPage = { showCreateMenu = false; onCreateInkPage(null) },
                        onNewDatabase = { showCreateMenu = false; onCreatePage(null, true) }
                    )
                }
            }
        }

        // Row 1: Center Scrollable Islands
        Spacer(Modifier.height(10.dp))
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            workspaceIslandsItems(
                favorites = favorites,
                localTree = localTree,
                remoteSections = remoteSections,
                remoteStatuses = remoteStatuses,
                activePageId = activePageId,
                expandedIds = expandedIds,
                untitledStr = untitledStr,
                untitledDbStr = untitledDbStr,
                palette = palette,
                onToggleExpand = onToggleExpand,
                onSelectPage = onSelectPage,
                onCreateSubpage = { parentId -> onCreatePage(parentId, false) },
                onDeletePage = onDeletePage,
                onRenamePage = onRenamePage,
                onDuplicatePage = onDuplicatePage,
                onDisconnectRemoteSection = onDisconnectRemoteSection
            )
        }
        Spacer(Modifier.height(10.dp))

        // Row 2: Unified Bottom Tonal Utility Capsule (Profile, Nearby / P2P, Trash, Settings)
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = railCapsuleColor,
            border = BorderStroke(1.dp, palette.borderSubtle),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SidebarUtilityButtons(
                    profileEmoji = profile?.avatarEmoji ?: "🦊",
                    hasActiveP2P = hasActiveP2P,
                    cutoutColor = railCapsuleColor.copy(alpha = 1f),
                    onOpenProfile = onOpenProfile,
                    onOpenP2P = onOpenP2P,
                    onOpenTrash = onOpenTrash,
                    onOpenSettings = onOpenSettings
                )
            }
        }
    }
}

@Composable
private fun SidebarUtilityButtons(
    profileEmoji: String,
    hasActiveP2P: Boolean,
    cutoutColor: Color,
    onOpenProfile: () -> Unit,
    onOpenP2P: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val palette = LocalSkaldaPalette.current

    // 1. Profile
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(onClick = onOpenProfile),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(palette.accentContainer),
            contentAlignment = Alignment.Center
        ) {
            Text(text = profileEmoji, style = MaterialTheme.typography.bodyMedium)
        }
    }

    // 2. Nearby / P2P (with active green indicator dot)
    Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        IconButton(onClick = onOpenP2P, modifier = Modifier.size(48.dp)) {
            Icon(
                Icons.Outlined.WifiTethering,
                contentDescription = stringResource(DsR.string.nav_p2p),
                tint = if (hasActiveP2P) palette.accentText else palette.inkPrimary
            )
        }
        if (hasActiveP2P) {
            P2PActiveStatusDot(cutoutColor = cutoutColor)
        }
    }

    // 3. Trash
    IconButton(onClick = onOpenTrash, modifier = Modifier.size(48.dp)) {
        Icon(
            Icons.Outlined.DeleteOutline,
            contentDescription = stringResource(DsR.string.nav_trash),
            tint = palette.inkPrimary
        )
    }

    // 4. Settings
    IconButton(onClick = onOpenSettings, modifier = Modifier.size(48.dp)) {
        Icon(
            Icons.Outlined.Settings,
            contentDescription = stringResource(DsR.string.nav_settings),
            tint = palette.inkPrimary
        )
    }
}

@Composable
fun QuickCreateDropdownMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onNewPage: () -> Unit,
    onNewInkPage: () -> Unit = onNewPage,
    onNewDatabase: () -> Unit
) {
    val palette = LocalSkaldaPalette.current
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = palette.elevatedMenuSurface
    ) {
        DropdownMenuItem(
            leadingIcon = {
                Icon(Icons.AutoMirrored.Outlined.NoteAdd, contentDescription = null, tint = palette.accentText)
            },
            text = {
                Text(
                    stringResource(DsR.string.action_new_page),
                    color = palette.inkPrimary,
                    fontWeight = FontWeight.Medium
                )
            },
            onClick = onNewPage
        )
        DropdownMenuItem(
            leadingIcon = {
                Icon(Icons.Outlined.Draw, contentDescription = null, tint = palette.accentText)
            },
            text = {
                Text(
                    stringResource(DsR.string.action_new_ink_page),
                    color = palette.inkPrimary,
                    fontWeight = FontWeight.Medium
                )
            },
            onClick = onNewInkPage
        )
        DropdownMenuItem(
            leadingIcon = {
                Icon(Icons.Outlined.TableChart, contentDescription = null, tint = palette.accentText)
            },
            text = {
                Text(
                    stringResource(DsR.string.action_new_database),
                    color = palette.inkPrimary,
                    fontWeight = FontWeight.Medium
                )
            },
            onClick = onNewDatabase
        )
    }
}

/**
 * Fast One UI 9 Appearance & Theme Bottom Sheet opened from the Compact Drawer Footer's
 * Appearance button (Light/Dark/System, Wallpaper Dynamic Color, OKLCH swatches, Paper Texture, Solid Surfaces).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickAppearanceBottomSheet(
    settings: AppSettings,
    profile: UserProfile? = null,
    onUpdateSettings: (AppSettings) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalSkaldaPalette.current
    val currentAccentHex = settings.activeTheme.colors.firstOrNull()
        ?: ConceptATokens.DefaultAccent.lightFill.toHex()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.elevatedMenuSurface,
        contentColor = palette.inkPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (profile != null) {
                OneUiSquircleIsland(
                    containerColor = palette.cardSurface,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(palette.accentContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(profile.avatarEmoji, style = MaterialTheme.typography.titleMedium)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = profile.displayName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = palette.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = stringResource(
                                    DsR.string.settings_profile_key_fmt,
                                    profile.keyFingerprint.take(12)
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.inkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Text(
                text = stringResource(DsR.string.settings_appearance),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = palette.inkPrimary
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SkaldaSelectablePill(
                    text = stringResource(DsR.string.settings_theme_system),
                    selected = settings.themeMode == ThemeMode.SYSTEM,
                    onClick = { onUpdateSettings(settings.copy(themeMode = ThemeMode.SYSTEM)) },
                    modifier = Modifier.weight(1f)
                )
                SkaldaSelectablePill(
                    text = stringResource(DsR.string.settings_theme_light),
                    selected = settings.themeMode == ThemeMode.LIGHT,
                    onClick = { onUpdateSettings(settings.copy(themeMode = ThemeMode.LIGHT)) },
                    modifier = Modifier.weight(1f)
                )
                SkaldaSelectablePill(
                    text = stringResource(DsR.string.settings_theme_dark),
                    selected = settings.themeMode == ThemeMode.DARK,
                    onClick = { onUpdateSettings(settings.copy(themeMode = ThemeMode.DARK)) },
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                val activePresetId = ConceptATokens.findAccentPreset(currentAccentHex)?.id
                ConceptATokens.Accents.forEach { preset ->
                    val swatchRgb = preset.fillForTheme(palette.isDark)
                    val checkInk = preset.onAccentForTheme(palette.isDark)
                    val isSelected = !settings.useDynamicColor && activePresetId == preset.id
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color(swatchRgb.toComposeInt()))
                            .border(
                                width = if (isSelected) 2.5.dp else 1.dp,
                                color = if (isSelected) palette.inkPrimary else palette.borderSubtle,
                                shape = CircleShape
                            )
                            .clickable {
                                onUpdateSettings(
                                    settings.copy(
                                        useDynamicColor = false,
                                        activeTheme = settings.activeTheme.copy(colors = listOf(preset.lightFill.toHex()))
                                    )
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (isSelected) {
                            Icon(
                                Icons.Outlined.Check,
                                contentDescription = null,
                                tint = Color(checkInk.toComposeInt()),
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }

            OneUiSquircleIsland(
                containerColor = palette.cardSurface,
                contentPadding = PaddingValues(vertical = 4.dp)
            ) {
                QuickToggleRow(
                    title = stringResource(DsR.string.settings_dynamic_color),
                    checked = settings.useDynamicColor,
                    onCheckedChange = { onUpdateSettings(settings.copy(useDynamicColor = it)) }
                )
                OneUiIslandDivider()
                QuickToggleRow(
                    title = stringResource(DsR.string.settings_paper_texture),
                    checked = settings.paperTextureEnabled,
                    onCheckedChange = { onUpdateSettings(settings.copy(paperTextureEnabled = it)) }
                )
                OneUiIslandDivider()
                QuickToggleRow(
                    title = stringResource(DsR.string.settings_disable_transparency),
                    checked = settings.disableTransparency,
                    onCheckedChange = { onUpdateSettings(settings.copy(disableTransparency = it)) }
                )
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun QuickToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val palette = LocalSkaldaPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = palette.inkPrimary,
            modifier = Modifier.weight(1f)
        )
        SkaldaSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun collectFavorites(localTree: List<PageTreeNode>): List<Pair<PageMeta, Boolean>> {
    val list = mutableListOf<Pair<PageMeta, Boolean>>()
    fun walk(nodes: List<PageTreeNode>) {
        for (n in nodes) {
            if (n.page.favoriteKey != null) list.add(n.page to n.isDatabase)
            walk(n.children)
        }
    }
    walk(localTree)
    return list.sortedBy { it.first.favoriteKey }
}

private fun LazyListScope.workspaceIslandsItems(
    favorites: List<Pair<PageMeta, Boolean>>,
    localTree: List<PageTreeNode>,
    remoteSections: List<SectionTreeSyncPayload>,
    remoteStatuses: Map<String, RemoteSectionStatus>,
    activePageId: String?,
    expandedIds: Set<String>,
    untitledStr: String,
    untitledDbStr: String,
    palette: SkaldaComposePalette,
    onToggleExpand: (String) -> Unit,
    onSelectPage: (String) -> Unit,
    onCreateSubpage: (String) -> Unit,
    onDeletePage: (String) -> Unit,
    onRenamePage: (String, String) -> Unit,
    onDuplicatePage: (String) -> Unit,
    onDisconnectRemoteSection: (String) -> Unit
) {
    if (favorites.isNotEmpty()) {
        item {
            OneUiSectionHeader(stringResource(DsR.string.sidebar_favorites))
            OneUiSquircleIsland(contentPadding = PaddingValues(6.dp)) {
                favorites.forEach { (fav, isDb) ->
                    SidebarRowItem(
                        title = SkaldaLocaleManager.resolveDisplayTitle(
                            fav.title,
                            untitledStr,
                            isDb,
                            untitledDbStr
                        ),
                        rawTitle = fav.title,
                        icon = fav.icon,
                        coverSpec = fav.cover,
                        isDatabase = isDb,
                        isSelected = fav.id == activePageId,
                        depth = 0,
                        hasChildren = false,
                        isExpanded = false,
                        onToggleExpand = {},
                        onClick = { onSelectPage(fav.id) },
                        onAddChild = { onCreateSubpage(fav.id) },
                        onDelete = { onDeletePage(fav.id) },
                        onRename = { newTitle -> onRenamePage(fav.id, newTitle) },
                        onDuplicate = { onDuplicatePage(fav.id) }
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
                        untitledDbStr = untitledDbStr,
                        onToggleExpand = onToggleExpand,
                        onSelectPage = onSelectPage,
                        onAddChild = onCreateSubpage,
                        onDeletePage = onDeletePage,
                        onRenamePage = onRenamePage,
                        onDuplicatePage = onDuplicatePage
                    )
                }
            }
        }
    }

    if (remoteSections.isNotEmpty()) {
        item {
            OneUiSectionHeader(stringResource(DsR.string.p2p_shared_over_network))
        }
        items(remoteSections, key = { it.sectionPageId }) { sec ->
            val status = remoteStatuses[sec.sectionPageId] ?: RemoteSectionStatus.ONLINE
            val statusBg = when (status) {
                RemoteSectionStatus.ONLINE -> palette.tokens.successFill
                RemoteSectionStatus.RECONNECTING -> palette.tokens.warningFill
                RemoteSectionStatus.OFFLINE -> palette.tokens.offlineFill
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
                            shape = RoundedCornerShape(concentricInnerRadius(26.dp, 16.dp)),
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
                            .clip(RoundedCornerShape(concentricInnerRadius(26.dp, 8.dp)))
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
                            text = SkaldaLocaleManager.resolveDisplayTitle(
                                remotePage.title,
                                untitledStr,
                                remotePage.isDatabase,
                                untitledDbStr
                            ),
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

@Composable
private fun SidebarTreeBranch(
    node: PageTreeNode,
    depth: Int,
    activePageId: String?,
    expandedIds: Set<String>,
    untitledStr: String,
    untitledDbStr: String,
    onToggleExpand: (String) -> Unit,
    onSelectPage: (String) -> Unit,
    onAddChild: (String) -> Unit,
    onDeletePage: (String) -> Unit,
    onRenamePage: (String, String) -> Unit,
    onDuplicatePage: (String) -> Unit
) {
    val isExpanded = expandedIds.contains(node.page.id)
    SidebarRowItem(
        title = SkaldaLocaleManager.resolveDisplayTitle(
            node.page.title,
            untitledStr,
            node.isDatabase,
            untitledDbStr
        ),
        rawTitle = node.page.title,
        icon = node.page.icon,
        coverSpec = node.page.cover,
        isDatabase = node.isDatabase,
        isSelected = node.page.id == activePageId,
        depth = depth,
        hasChildren = node.children.isNotEmpty(),
        isExpanded = isExpanded,
        onToggleExpand = { onToggleExpand(node.page.id) },
        onClick = { onSelectPage(node.page.id) },
        onAddChild = { onAddChild(node.page.id) },
        onDelete = { onDeletePage(node.page.id) },
        onRename = { newTitle -> onRenamePage(node.page.id, newTitle) },
        onDuplicate = { onDuplicatePage(node.page.id) }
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
                    untitledDbStr = untitledDbStr,
                    onToggleExpand = onToggleExpand,
                    onSelectPage = onSelectPage,
                    onAddChild = onAddChild,
                    onDeletePage = onDeletePage,
                    onRenamePage = onRenamePage,
                    onDuplicatePage = onDuplicatePage
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SidebarRowItem(
    title: String,
    rawTitle: String = title,
    icon: String?,
    coverSpec: String? = null,
    isDatabase: Boolean,
    isSelected: Boolean,
    depth: Int,
    hasChildren: Boolean,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onClick: () -> Unit,
    onAddChild: () -> Unit,
    onDelete: () -> Unit = {},
    onRename: (String) -> Unit = {},
    onDuplicate: () -> Unit = {}
) {
    val palette = LocalSkaldaPalette.current
    val haptics = LocalHapticFeedback.current
    val targetBg = if (isSelected) {
        if (palette.disableTransparency) palette.accentContainer
        else palette.accentFill.copy(alpha = if (palette.isDark) 0.20f else 0.14f)
    } else {
        Color.Transparent
    }
    val bg by animateColorAsState(targetBg, tween(180), label = "sidebarRowBg")
    val fg = if (isSelected && palette.disableTransparency) palette.onAccentContainer else palette.inkPrimary
    val mutedFg = if (isSelected) palette.accentText else palette.inkSecondary
    val coverDotColor = remember(coverSpec) {
        ConceptACovers.resolveOrFallback(coverSpec)?.accentA?.let { Color(it.toComposeInt()) }
    }
    var showContextMenu by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }

    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 46.dp)
                .padding(vertical = 1.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(bg)
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        showContextMenu = true
                    }
                )
                .padding(start = (6 + depth * 14).dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (hasChildren) {
                IconButton(onClick = onToggleExpand, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = if (isExpanded) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight,
                        contentDescription = stringResource(DsR.string.action_expand),
                        tint = mutedFg,
                        modifier = Modifier.size(18.dp)
                    )
                }
            } else {
                Spacer(Modifier.width(10.dp))
            }
            if (!icon.isNullOrBlank() && !icon.startsWith("asset:")) {
                Text(text = icon, modifier = Modifier.padding(end = 9.dp))
            } else {
                Icon(
                    imageVector = if (isDatabase) Icons.Outlined.TableChart else Icons.AutoMirrored.Outlined.InsertDriveFile,
                    contentDescription = null,
                    modifier = Modifier
                        .padding(end = 9.dp)
                        .size(18.dp),
                    tint = mutedFg
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (coverDotColor != null) {
                Box(
                    modifier = Modifier
                        .padding(horizontal = 6.dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(coverDotColor)
                )
            }
            IconButton(onClick = onAddChild, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Outlined.Add,
                    contentDescription = stringResource(DsR.string.action_add_subpage),
                    tint = mutedFg.copy(alpha = 0.72f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        DropdownMenu(
            expanded = showContextMenu,
            onDismissRequest = { showContextMenu = false },
            containerColor = palette.elevatedMenuSurface
        ) {
            DropdownMenuItem(
                leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null, tint = palette.inkPrimary) },
                text = { Text(stringResource(DsR.string.action_rename), color = palette.inkPrimary) },
                onClick = {
                    showContextMenu = false
                    showRenameDialog = true
                }
            )
            DropdownMenuItem(
                leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null, tint = palette.inkPrimary) },
                text = { Text(stringResource(DsR.string.action_duplicate), color = palette.inkPrimary) },
                onClick = {
                    showContextMenu = false
                    onDuplicate()
                }
            )
            DropdownMenuItem(
                leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = palette.dangerText) },
                text = { Text(stringResource(DsR.string.action_delete_page), color = palette.dangerText) },
                onClick = {
                    showContextMenu = false
                    onDelete()
                }
            )
        }
    }

    if (showRenameDialog) {
        var renameInput by remember(rawTitle) { mutableStateOf(rawTitle) }
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            containerColor = palette.elevatedMenuSurface,
            title = {
                Text(
                    text = stringResource(DsR.string.action_rename),
                    color = palette.inkPrimary,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    singleLine = true,
                    shape = RoundedCornerShape(concentricInnerRadius(28.dp, 12.dp)),
                    colors = skaldaOutlinedTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                SkaldaPrimaryButton(
                    text = stringResource(DsR.string.common_save),
                    onClick = {
                        onRename(renameInput.trim())
                        showRenameDialog = false
                    }
                )
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) {
                    Text(stringResource(DsR.string.common_cancel), color = palette.inkSecondary)
                }
            }
        )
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
    val untitledStr = stringResource(DsR.string.untitled)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.shellBackdrop)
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
                                text = SkaldaLocaleManager.resolveDisplayTitle(hit.title, untitledStr),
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
                    shape = RoundedCornerShape(concentricInnerRadius(26.dp, 10.dp)),
                    colors = skaldaOutlinedTextFieldColors(),
                    modifier = Modifier.weight(1f)
                )
                SkaldaSelectablePill(
                    text = stringResource(DsR.string.nav_trash),
                    selected = includeTrash,
                    onClick = onToggleIncludeTrash,
                    cornerRadius = concentricInnerRadius(26.dp, 10.dp)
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
            .background(palette.shellBackdrop)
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
                    val resolvedTitle = if (title.isNotBlank()) {
                        SkaldaLocaleManager.resolveDisplayTitle(title, untitledStr)
                    } else {
                        block.plainText.ifBlank { untitledStr }
                    }
                    OneUiSquircleIsland(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = resolvedTitle,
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
