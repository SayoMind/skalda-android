package com.skalda.feature.editor

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skalda.core.designsystem.*
import com.skalda.core.designsystem.R as DsR
import com.skalda.core.model.*
import com.skalda.core.p2p.*
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageEditorScreen(
    page: PageMeta,
    blocks: List<BlockRecord>,
    backlinks: List<PageMeta>,
    comments: List<CommentThread>,
    revisions: List<RevisionEntry>,
    paperTextureEnabled: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    coverFile: File? = null,
    remoteMeta: RemotePageMetadata? = null,
    presencePeers: List<PeerPresenceState> = emptyList(),
    hasFloatingBottomBar: Boolean = true,
    onTopBarDarkSurfaceChanged: (Boolean) -> Unit = {},
    onTitleChange: (String) -> Unit,
    onBlockTextChange: (blockId: String, newText: String) -> Unit,
    onBlockToggleTodo: (blockId: String, checked: Boolean) -> Unit,
    onAddBlock: (type: BlockType, afterBlockId: String?) -> Unit,
    onMoveBlock: (blockId: String, up: Boolean) -> Unit,
    onDeleteBlock: (blockId: String) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenPageLink: (String) -> Unit,
    onAddComment: (blockId: String, body: String) -> Unit,
    onRestoreRevision: (RevisionEntry) -> Unit,
    onOpenShareP2P: () -> Unit,
    onSaveLocalCopy: () -> Unit = {},
    onDisconnectRemote: () -> Unit = {},
    onBlockPresenceChanged: (blockId: String?, caretOffset: Int) -> Unit = { _, _ -> },
    onPickCoverPhoto: () -> Unit,
    resolveAssetFile: (String) -> File? = { null },
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    val isDark = palette.isDark
    val isReadOnly = remoteMeta?.accessLevel == ShareAccessLevel.READ_ONLY
    val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    val customBgRgb = remember(page.background) { page.background?.let { Rgb.fromHex(it) } }
    val effectiveSheetRgb = customBgRgb ?: palette.tokens.sheetSurface
    val sheetBgColor = Color(effectiveSheetRgb.toComposeInt())
    val inkColor = remember(effectiveSheetRgb) {
        Color(AdaptiveContrastEngine.selectBestInk(effectiveSheetRgb, 7.0).toComposeInt())
    }
    val secondaryInkColor = remember(effectiveSheetRgb, palette) {
        Color(
            AdaptiveContrastEngine.adaptAccentForContrast(
                palette.tokens.inkSecondaryOnSheet,
                effectiveSheetRgb,
                AdaptiveContrastEngine.TEXT_RATIO
            ).toComposeInt()
        )
    }

    val fontFamily = when (page.font) {
        PageFont.SANS -> FontFamily.SansSerif
        PageFont.SERIF -> FontFamily.Serif
        PageFont.MONO -> FontFamily.Monospace
    }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showBlockPicker by remember { mutableStateOf(false) }
    var showCommentsSheet by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var showPresenceSheet by remember { mutableStateOf(false) }
    var focusedBlockId by remember { mutableStateOf<String?>(null) }
    var isEditorTextFocused by remember { mutableStateOf(false) }

    // Clear active block presence cleanly when navigating away or disposing this page screen
    DisposableEffect(page.id) {
        onDispose {
            onBlockPresenceChanged(null, 0)
        }
    }

    val coverFileExists = remember(coverFile?.absolutePath, coverFile?.length()) {
        coverFile != null && coverFile.exists() && coverFile.length() > 0L
    }
    val hasRenderableCover = remember(page.cover, coverFileExists) {
        TabletIndexCardGeometry.hasRenderableCover(page.cover, coverFileExists)
    }

    // Notify MainActivity whether the top status bar sits over a dark cover or the scrolled page sheet
    val isCoverAtTop by remember(hasRenderableCover) {
        derivedStateOf {
            hasRenderableCover && listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 260
        }
    }
    val isCoverDark = remember(page.cover, hasRenderableCover, palette.isDark) {
        if (!hasRenderableCover) {
            AdaptiveContrastEngine.isDarkSurface(effectiveSheetRgb)
        } else {
            when {
                page.cover?.startsWith("color:") == true -> {
                    val rgb = Rgb.fromHex(page.cover!!.removePrefix("color:"))
                    if (rgb != null) AdaptiveContrastEngine.isDarkSurface(rgb) else true
                }
                // CoverBanner always applies a protective top status-bar gradient scrim on gradients/photos
                else -> true
            }
        }
    }
    val topNeedsLightStatusIcons = if (isCoverAtTop) isCoverDark else AdaptiveContrastEngine.isDarkSurface(effectiveSheetRgb)
    LaunchedEffect(topNeedsLightStatusIcons) {
        onTopBarDarkSurfaceChanged(topNeedsLightStatusIcons)
    }

    val presenceByBlock = remember(presencePeers) {
        presencePeers.filter { !it.blockId.isNullOrBlank() }.groupBy { it.blockId!! }
    }

    val untitledStr = stringResource(DsR.string.untitled)
    val navBarsBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomScrollPadding = when {
        isImeVisible -> 28.dp
        hasFloatingBottomBar -> 112.dp + navBarsBottom
        else -> 36.dp
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(sheetBgColor)
    ) {
        PaperTextureOverlay(enabled = paperTextureEnabled, isDark = AdaptiveContrastEngine.isDarkSurface(effectiveSheetRgb))

        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = bottomScrollPadding)
            ) {
                // Cover Banner cleanly clipped inside the floating ContentSheet (`5776b3e` fallback: hidden while `asset:` is not yet cached, smoothly revealed once chunks finish downloading)
                item(key = "page_cover") {
                    AnimatedVisibility(visible = hasRenderableCover) {
                        CoverWithSheetCap(
                            cover = page.cover,
                            coverFile = coverFile,
                            sheetColor = sheetBgColor,
                            themeHue = palette.tokens.themeHue,
                            isDark = isDark,
                            readOnly = isReadOnly,
                            onPickCover = onPickCoverPhoto
                        )
                    }
                }

                // Remote Collaboration Banner (always sits in its own clean row above page icon & title — zero overlap!)
                if (remoteMeta != null) {
                    item(key = "remote_banner") {
                        RemotePageBanner(
                            meta = remoteMeta,
                            hasCoverAbove = hasRenderableCover,
                            onSaveLocalCopy = onSaveLocalCopy,
                            onDisconnect = onDisconnectRemote
                        )
                    }
                }

                // Page Header: Icon + Presence Avatars + One UI 9.5 Tonal Action Capsule + Expressive Title
                item(key = "page_header") {
                    val overlapIconOnCover = TabletIndexCardGeometry.shouldOverlapIconOnCover(
                        hasRenderableCover = hasRenderableCover,
                        isRemotePage = remoteMeta != null
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = 18.dp,
                                end = 18.dp,
                                top = if (overlapIconOnCover) 4.dp else 14.dp,
                                bottom = 6.dp
                            )
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = palette.tonalSurface
                                ) {
                                    Box(
                                        modifier = Modifier.size(52.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = page.icon?.takeIf { !it.startsWith("asset:") } ?: "📄",
                                            fontSize = 28.sp
                                        )
                                    }
                                }
                                if (presencePeers.isNotEmpty()) {
                                    PresenceAvatarStack(
                                        peers = presencePeers,
                                        onClick = { showPresenceSheet = true }
                                    )
                                }
                            }

                            // One UI 9.5 Tonal Action Capsule (48dp touch height, guaranteed breathing gap from page icon)
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterEnd
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(24.dp),
                                    color = palette.tonalSurface
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .horizontalScroll(rememberScrollState())
                                            .padding(horizontal = 4.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                    if (!isReadOnly) {
                                        CapsuleActionIcon(
                                            icon = Icons.AutoMirrored.Outlined.Undo,
                                            contentDescription = stringResource(DsR.string.action_undo),
                                            enabled = canUndo,
                                            tint = palette.inkPrimary,
                                            disabledTint = palette.inkSecondary.copy(alpha = 0.38f),
                                            onClick = onUndo
                                        )
                                        CapsuleActionIcon(
                                            icon = Icons.AutoMirrored.Outlined.Redo,
                                            contentDescription = stringResource(DsR.string.action_redo),
                                            enabled = canRedo,
                                            tint = palette.inkPrimary,
                                            disabledTint = palette.inkSecondary.copy(alpha = 0.38f),
                                            onClick = onRedo
                                        )
                                        if (!hasRenderableCover) {
                                            CapsuleActionIcon(
                                                icon = Icons.Outlined.Image,
                                                contentDescription = stringResource(DsR.string.editor_change_cover),
                                                tint = palette.inkPrimary,
                                                onClick = onPickCoverPhoto
                                            )
                                        }
                                    }
                                    CapsuleActionIcon(
                                        icon = if (page.favoriteKey != null) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                                        contentDescription = stringResource(DsR.string.editor_favorite),
                                        tint = if (page.favoriteKey != null) palette.accentText else palette.inkPrimary,
                                        onClick = onToggleFavorite
                                    )
                                    CapsuleActionIcon(
                                        icon = Icons.Outlined.ChatBubbleOutline,
                                        contentDescription = stringResource(DsR.string.editor_comments),
                                        tint = palette.inkPrimary,
                                        onClick = { showCommentsSheet = true }
                                    )
                                    CapsuleActionIcon(
                                        icon = Icons.Outlined.History,
                                        contentDescription = stringResource(DsR.string.editor_history),
                                        tint = palette.inkPrimary,
                                        onClick = { showHistorySheet = true }
                                    )
                                        CapsuleActionIcon(
                                            icon = Icons.Outlined.IosShare,
                                            contentDescription = stringResource(DsR.string.editor_share),
                                            tint = palette.accentText,
                                            onClick = onOpenShareP2P
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(14.dp))
                        val normalizedInitialTitle = if (page.title.trim().equals("Untitled", ignoreCase = true)) {
                            ""
                        } else {
                            page.title
                        }
                        var titleState by remember(page.id, normalizedInitialTitle) {
                            mutableStateOf(normalizedInitialTitle)
                        }
                        BasicTextField(
                            value = titleState,
                            onValueChange = {
                                if (!isReadOnly) {
                                    titleState = it
                                    onTitleChange(it)
                                }
                            },
                            readOnly = isReadOnly,
                            textStyle = TextStyle(
                                color = inkColor,
                                fontSize = 30.sp,
                                lineHeight = 36.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = fontFamily
                            ),
                            cursorBrush = SolidColor(palette.accentText),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged {
                                    isEditorTextFocused = it.isFocused
                                    if (it.isFocused) {
                                        focusedBlockId = null
                                        onBlockPresenceChanged(null, 0)
                                    }
                                },
                            decorationBox = { inner ->
                                if (titleState.isEmpty()) {
                                    Text(
                                        text = untitledStr,
                                        fontSize = 30.sp,
                                        lineHeight = 36.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = secondaryInkColor.copy(alpha = 0.65f)
                                    )
                                }
                                inner()
                            }
                        )

                        if (backlinks.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                backlinks.take(3).forEach { bl ->
                                    SkaldaTonalButton(
                                        text = "↗ ${SkaldaLocaleManager.resolveDisplayTitle(bl.title, untitledStr)}",
                                        onClick = { onOpenPageLink(bl.id) }
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }

                // Blocks with live Presence highlight, side accent stripe, and `Name · Device` badge
                itemsIndexed(blocks, key = { _, b -> b.id }) { idx, block ->
                    BlockRowItem(
                        block = block,
                        index = idx,
                        inkColor = inkColor,
                        secondaryInkColor = secondaryInkColor,
                        fontFamily = fontFamily,
                        readOnly = isReadOnly,
                        activePeersOnBlock = presenceByBlock[block.id].orEmpty(),
                        onFocusChanged = { focused, caretOffset ->
                            isEditorTextFocused = focused
                            if (focused) {
                                focusedBlockId = block.id
                                onBlockPresenceChanged(block.id, caretOffset)
                            } else if (focusedBlockId == block.id) {
                                focusedBlockId = null
                                onBlockPresenceChanged(null, 0)
                            }
                        },
                        onCaretChanged = { caretOffset ->
                            if (!isReadOnly && focusedBlockId == block.id) {
                                onBlockPresenceChanged(block.id, caretOffset)
                            }
                        },
                        onTextChange = { newText, caretOffset ->
                            if (isReadOnly) return@BlockRowItem
                            if (newText == "/") {
                                showBlockPicker = true
                            } else {
                                focusedBlockId = block.id
                                onBlockTextChange(block.id, newText)
                                onBlockPresenceChanged(block.id, caretOffset)
                            }
                        },
                        onToggleTodo = { checked -> if (!isReadOnly) onBlockToggleTodo(block.id, checked) },
                        onMoveUp = { if (!isReadOnly) onMoveBlock(block.id, true) },
                        onMoveDown = { if (!isReadOnly) onMoveBlock(block.id, false) },
                        onDelete = { if (!isReadOnly) onDeleteBlock(block.id) },
                        onOpenPageLink = onOpenPageLink,
                        resolveAssetFile = resolveAssetFile
                    )
                }

                if (!isReadOnly) {
                    item {
                        Box(modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
                            SkaldaTonalButton(
                                text = stringResource(DsR.string.editor_add_block_prompt),
                                icon = Icons.Outlined.Add,
                                onClick = { showBlockPicker = true }
                            )
                        }
                    }
                }
            }

            // STRICT MUTUAL EXCLUSION: Keyboard Formatting Bar renders ONLY when keyboard (IME) is open!
            if (isImeVisible && !isReadOnly) {
                Surface(
                    color = palette.tonalSurface,
                    tonalElevation = 0.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FormattingBarIcon(
                            icon = Icons.Outlined.AddCircleOutline,
                            contentDescription = stringResource(DsR.string.editor_insert_block),
                            onClick = { showBlockPicker = true }
                        )
                        FormattingBarIcon(
                            icon = Icons.Outlined.Title,
                            contentDescription = stringResource(DsR.string.block_h2),
                            onClick = { onAddBlock(BlockType.HEADING_2, focusedBlockId) }
                        )
                        FormattingBarIcon(
                            icon = Icons.Outlined.CheckBox,
                            contentDescription = stringResource(DsR.string.block_todo),
                            onClick = { onAddBlock(BlockType.TODO, focusedBlockId) }
                        )
                        FormattingBarIcon(
                            icon = Icons.AutoMirrored.Outlined.FormatListBulleted,
                            contentDescription = stringResource(DsR.string.block_bulleted),
                            onClick = { onAddBlock(BlockType.BULLETED, focusedBlockId) }
                        )
                        FormattingBarIcon(
                            icon = Icons.Outlined.Code,
                            contentDescription = stringResource(DsR.string.block_code),
                            onClick = { onAddBlock(BlockType.CODE, focusedBlockId) }
                        )
                        FormattingBarIcon(
                            icon = Icons.Outlined.Draw,
                            contentDescription = stringResource(DsR.string.block_sketch),
                            onClick = { onAddBlock(BlockType.SKETCH, focusedBlockId) }
                        )
                    }
                }
            }
        }
    }

    // Slash / `+` Block Inserter Bottom Sheet
    if (showBlockPicker && !isReadOnly) {
        val blockOptions = listOf(
            Triple(BlockType.PARAGRAPH, Icons.AutoMirrored.Outlined.Notes, stringResource(DsR.string.block_text)),
            Triple(BlockType.HEADING_1, Icons.Outlined.Title, stringResource(DsR.string.block_h1)),
            Triple(BlockType.HEADING_2, Icons.Outlined.Title, stringResource(DsR.string.block_h2)),
            Triple(BlockType.HEADING_3, Icons.Outlined.Title, stringResource(DsR.string.block_h3)),
            Triple(BlockType.TODO, Icons.Outlined.CheckBox, stringResource(DsR.string.block_todo)),
            Triple(BlockType.BULLETED, Icons.AutoMirrored.Outlined.FormatListBulleted, stringResource(DsR.string.block_bulleted)),
            Triple(BlockType.NUMBERED, Icons.Outlined.FormatListNumbered, stringResource(DsR.string.block_numbered)),
            Triple(BlockType.TOGGLE, Icons.Outlined.UnfoldMore, stringResource(DsR.string.block_toggle)),
            Triple(BlockType.CALLOUT, Icons.Outlined.Lightbulb, stringResource(DsR.string.block_callout)),
            Triple(BlockType.QUOTE, Icons.Outlined.FormatQuote, stringResource(DsR.string.block_quote)),
            Triple(BlockType.CODE, Icons.Outlined.Code, stringResource(DsR.string.block_code)),
            Triple(BlockType.SKETCH, Icons.Outlined.Draw, stringResource(DsR.string.block_sketch)),
            Triple(BlockType.EQUATION, Icons.Outlined.Functions, stringResource(DsR.string.block_equation)),
            Triple(BlockType.DIVIDER, Icons.Outlined.HorizontalRule, stringResource(DsR.string.block_divider))
        )
        ModalBottomSheet(
            onDismissRequest = { showBlockPicker = false },
            containerColor = palette.elevatedMenuSurface,
            contentColor = palette.inkPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    text = stringResource(DsR.string.editor_insert_block),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = palette.inkPrimary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                )
                LazyColumn(
                    modifier = Modifier.heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    itemsIndexed(blockOptions) { _, (type, iconVec, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable {
                                    onAddBlock(type, focusedBlockId)
                                    showBlockPicker = false
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Icon(iconVec, contentDescription = null, tint = palette.accentText)
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = palette.inkPrimary
                            )
                        }
                    }
                }
            }
        }
    }

    // Live Presence Sheet
    if (showPresenceSheet) {
        ModalBottomSheet(
            onDismissRequest = { showPresenceSheet = false },
            containerColor = palette.elevatedMenuSurface,
            contentColor = palette.inkPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(DsR.string.editor_participants_count_fmt, presencePeers.size),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = palette.inkPrimary
                )
                presencePeers.forEach { peer ->
                    val bg = Rgb.fromHex(peer.baseColorHex) ?: Rgb(37, 99, 235)
                    val fg = AdaptiveContrastEngine.selectBestInk(bg)
                    val role = if (peer.accessLevel == ShareAccessLevel.EDIT.wireValue) {
                        stringResource(DsR.string.p2p_edit)
                    } else {
                        stringResource(DsR.string.p2p_read_only)
                    }
                    OneUiSquircleIsland(containerColor = palette.tonalSurface) {
                        ListItem(
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            headlineContent = {
                                val titleLabel = if (peer.deviceName.isNotBlank()) {
                                    "${peer.displayName} · ${peer.deviceName}"
                                } else {
                                    peer.displayName
                                }
                                Text(titleLabel, fontWeight = FontWeight.SemiBold, color = palette.inkPrimary)
                            },
                            supportingContent = {
                                Text(
                                    listOfNotNull(peer.domainAccount, role).joinToString(" • "),
                                    color = palette.inkSecondary
                                )
                            },
                            leadingContent = {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(Color(bg.toComposeInt())),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = peer.displayName.take(2).uppercase(),
                                        color = Color(fg.toComposeInt()),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            },
                            modifier = Modifier.clickable {
                                val targetIdx = blocks.indexOfFirst { it.id == peer.blockId }
                                showPresenceSheet = false
                                if (targetIdx >= 0) {
                                    val headerOffset = if (remoteMeta != null) 3 else 2
                                    scope.launch { listState.animateScrollToItem(targetIdx + headerOffset) }
                                }
                            }
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    // Comments Sheet
    if (showCommentsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showCommentsSheet = false },
            containerColor = palette.elevatedMenuSurface,
            contentColor = palette.inkPrimary
        ) {
            var commentInput by remember { mutableStateOf("") }
            Column(
                modifier = Modifier
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                Text(
                    text = stringResource(DsR.string.editor_comments_count_fmt, comments.size),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = palette.inkPrimary
                )
                Spacer(Modifier.height(12.dp))
                comments.forEach { t ->
                    OneUiSquircleIsland(modifier = Modifier.padding(vertical = 4.dp)) {
                        Text(
                            text = t.quotedText ?: stringResource(DsR.string.editor_comment_item_fmt, t.status),
                            color = palette.inkPrimary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = commentInput,
                        onValueChange = { commentInput = it },
                        placeholder = { Text(stringResource(DsR.string.editor_comment_placeholder)) },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f)
                    )
                    SkaldaPrimaryButton(
                        text = stringResource(DsR.string.common_post),
                        onClick = {
                            val targetBlock = focusedBlockId ?: blocks.firstOrNull()?.id ?: page.id
                            if (commentInput.isNotBlank()) {
                                onAddComment(targetBlock, commentInput)
                                commentInput = ""
                            }
                        }
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // Revision History Sheet
    if (showHistorySheet) {
        ModalBottomSheet(
            onDismissRequest = { showHistorySheet = false },
            containerColor = palette.elevatedMenuSurface,
            contentColor = palette.inkPrimary
        ) {
            Column(
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                Text(
                    text = stringResource(DsR.string.editor_history_count_fmt, revisions.size),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = palette.inkPrimary
                )
                Spacer(Modifier.height(12.dp))
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    itemsIndexed(revisions) { _, rev ->
                        val actionStr = when (rev.action) {
                            RevisionAction.CREATED -> stringResource(DsR.string.rev_action_created)
                            RevisionAction.UPDATED -> stringResource(DsR.string.rev_action_updated)
                            RevisionAction.MOVED -> stringResource(DsR.string.rev_action_moved)
                            RevisionAction.DELETED -> stringResource(DsR.string.rev_action_deleted)
                            RevisionAction.PROPERTY_CHANGED -> stringResource(DsR.string.rev_action_property)
                            RevisionAction.COMMENTED -> stringResource(DsR.string.rev_action_commented)
                        }
                        ListItem(
                            headlineContent = {
                                Text(
                                    text = stringResource(DsR.string.editor_revision_by_fmt, actionStr, rev.authorName),
                                    color = palette.inkPrimary,
                                    fontWeight = FontWeight.Medium
                                )
                            },
                            supportingContent = {
                                Text(
                                    text = if (rev.signature != null) {
                                        stringResource(DsR.string.editor_revision_signed)
                                    } else {
                                        stringResource(DsR.string.editor_revision_p2p)
                                    },
                                    color = palette.inkSecondary
                                )
                            },
                            trailingContent = {
                                if (!isReadOnly) {
                                    SkaldaTonalButton(
                                        text = stringResource(DsR.string.action_restore),
                                        onClick = {
                                            onRestoreRevision(rev)
                                            showHistorySheet = false
                                        }
                                    )
                                }
                            }
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun CapsuleActionIcon(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
    enabled: Boolean = true,
    disabledTint: Color = tint.copy(alpha = 0.35f)
) {
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 42.dp, minHeight = 48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else disabledTint,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun FormattingBarIcon(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    val palette = LocalSkaldaPalette.current
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = palette.inkPrimary,
            modifier = Modifier.size(22.dp)
        )
    }
}

/**
 * Cover Banner inside the floating `ContentSheet`:
 * - Uses `AdaptiveContrastEngine.resolveCoverGradientStops` vertical gradient so the upper edge of the cover
 *   matches the active Tablet Index Card spine color (`0 px` seam)
 * - Rounded-top Skalda sheet cap (`24.dp` top corners, zero hard border stroke) smoothly transitioning into the page
 * - Support for uploaded photo covers (`coverFile`), solid colors, and OKLCH theme-harmonized gradients.
 */
@Composable
private fun CoverWithSheetCap(
    cover: String?,
    coverFile: File?,
    sheetColor: Color,
    themeHue: Double,
    isDark: Boolean,
    readOnly: Boolean,
    onPickCover: () -> Unit
) {
    val coverBitmap = remember(cover, coverFile?.absolutePath) {
        if (coverFile != null && coverFile.exists()) {
            runCatching { BitmapFactory.decodeFile(coverFile.absolutePath) }.getOrNull()
        } else null
    }

    val brush = remember(cover, themeHue, isDark) {
        when {
            cover?.startsWith("color:") == true -> {
                val rgb = Rgb.fromHex(cover.removePrefix("color:")) ?: Rgb(59, 130, 246)
                SolidColor(Color(rgb.toComposeInt()))
            }
            else -> {
                val (c1, c2, c3) = AdaptiveContrastEngine.resolveCoverGradientStops(themeHue, isDark)
                Brush.verticalGradient(
                    listOf(
                        Color(c1.toComposeInt()),
                        Color(c2.toComposeInt()),
                        Color(c3.toComposeInt())
                    )
                )
            }
        }
    }

    val pillBg = Rgb(17, 20, 28)
    val pillInk = AdaptiveContrastEngine.selectBestInk(pillBg)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(162.dp)
    ) {
        if (coverBitmap != null) {
            Image(
                bitmap = coverBitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (!readOnly) Modifier.clickable(onClick = onPickCover) else Modifier)
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(brush)
                    .then(if (!readOnly) Modifier.clickable(onClick = onPickCover) else Modifier)
            )
        }

        if (!readOnly) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color(pillBg.toComposeInt()).copy(alpha = 0.74f),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 28.dp)
                    .clickable(onClick = onPickCover)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        Icons.Outlined.Image,
                        contentDescription = null,
                        tint = Color(pillInk.toComposeInt()),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(DsR.string.editor_change_cover),
                        color = Color(pillInk.toComposeInt()),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        // Borderless rounded-top Skalda Floating Sheet cap overlapping the cover
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(20.dp)
                .align(Alignment.BottomCenter)
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(sheetColor)
        )
    }
}

@Composable
private fun RemotePageBanner(
    meta: RemotePageMetadata,
    hasCoverAbove: Boolean,
    onSaveLocalCopy: () -> Unit,
    onDisconnect: () -> Unit
) {
    val palette = LocalSkaldaPalette.current
    val pillBg = when (meta.status) {
        RemoteSectionStatus.ONLINE -> if (meta.accessLevel == ShareAccessLevel.EDIT) palette.tokens.accentFill else palette.tokens.tonalSurface
        RemoteSectionStatus.RECONNECTING -> palette.tokens.warningFill
        RemoteSectionStatus.OFFLINE -> palette.tokens.tonalSurface
    }
    val pillInk = AdaptiveContrastEngine.selectBestInk(pillBg)
    val roleLabel = if (meta.accessLevel == ShareAccessLevel.EDIT) {
        stringResource(DsR.string.p2p_edit)
    } else {
        stringResource(DsR.string.p2p_read_only)
    }
    val statusLabel = when (meta.status) {
        RemoteSectionStatus.ONLINE -> stringResource(DsR.string.p2p_status_online)
        RemoteSectionStatus.RECONNECTING -> stringResource(DsR.string.p2p_status_reconnecting)
        RemoteSectionStatus.OFFLINE -> stringResource(DsR.string.p2p_status_offline)
    }

    OneUiSquircleIsland(
        modifier = Modifier.padding(
            start = 16.dp,
            end = 16.dp,
            top = if (hasCoverAbove) 6.dp else 14.dp,
            bottom = 4.dp
        ),
        containerColor = palette.tonalSurface.copy(alpha = 0.72f),
        contentPadding = PaddingValues(14.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Outlined.WifiTethering,
                        contentDescription = null,
                        tint = palette.accentText,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (meta.hostMachineName.isNotBlank()) {
                            stringResource(
                                DsR.string.editor_remote_banner_fmt,
                                meta.hostDisplayName,
                                meta.hostMachineName
                            )
                        } else {
                            meta.hostDisplayName
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(pillBg.toComposeInt())
                ) {
                    Text(
                        text = "$roleLabel • $statusLabel",
                        color = Color(pillInk.toComposeInt()),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SkaldaPrimaryButton(
                    text = stringResource(DsR.string.p2p_save_local_copy),
                    icon = Icons.Outlined.Download,
                    onClick = onSaveLocalCopy,
                    modifier = Modifier.weight(1f)
                )
                SkaldaTonalButton(
                    text = stringResource(DsR.string.p2p_disconnect),
                    onClick = onDisconnect
                )
            }
        }
    }
}

@Composable
private fun PresenceAvatarStack(
    peers: List<PeerPresenceState>,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy((-6).dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        peers.take(4).forEach { p ->
            val bg = Rgb.fromHex(p.baseColorHex) ?: Rgb(37, 99, 235)
            val fg = AdaptiveContrastEngine.selectBestInk(bg)
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(Color(bg.toComposeInt())),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = p.displayName.take(2).uppercase(),
                    color = Color(fg.toComposeInt()),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

private val blockAssetHashRegex = Regex("""(?:asset:|"hash"\s*:\s*")([0-9a-fA-F]{64})""")

@Composable
private fun BlockRowItem(
    block: BlockRecord,
    index: Int,
    inkColor: Color,
    secondaryInkColor: Color,
    fontFamily: FontFamily,
    readOnly: Boolean,
    activePeersOnBlock: List<PeerPresenceState>,
    onFocusChanged: (Boolean, Int) -> Unit,
    onCaretChanged: (Int) -> Unit,
    onTextChange: (String, Int) -> Unit,
    onToggleTodo: (Boolean) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
    onOpenPageLink: (String) -> Unit,
    resolveAssetFile: (String) -> File? = { null }
) {
    val palette = LocalSkaldaPalette.current
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    var tfv by remember(block.id) {
        mutableStateOf(TextFieldValue(block.plainText, TextRange(block.plainText.length)))
    }
    LaunchedEffect(block.plainText) {
        if (block.plainText != tfv.text) {
            val safeSel = tfv.selection.end.coerceIn(0, block.plainText.length)
            tfv = TextFieldValue(block.plainText, TextRange(safeSel))
        }
    }
    val handleValueChange: (TextFieldValue) -> Unit = { next ->
        if (!readOnly) {
            val prevText = tfv.text
            val prevSel = tfv.selection
            tfv = next
            val caret = next.selection.end.coerceAtLeast(0)
            if (next.text != prevText) {
                onTextChange(next.text, caret)
            } else if (next.selection != prevSel) {
                onCaretChanged(caret)
            }
        }
    }
    var toggleOpen by remember { mutableStateOf(false) }

    val primaryPeer = activePeersOnBlock.firstOrNull()
    val peerRgb = primaryPeer?.let { Rgb.fromHex(it.baseColorHex) ?: Rgb(37, 99, 235) }
    val peerColor = peerRgb?.let { Color(it.toComposeInt()) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = peerColor?.copy(alpha = 0.11f) ?: Color.Transparent,
        border = peerColor?.let { BorderStroke(1.5.dp, it.copy(alpha = 0.80f)) },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 2.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            if (peerColor != null) {
                Box(
                    modifier = Modifier
                        .width(4.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp))
                        .background(peerColor)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                if (activePeersOnBlock.isNotEmpty()) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, top = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        activePeersOnBlock.forEach { p ->
                            val bg = Rgb.fromHex(p.baseColorHex) ?: Rgb(37, 99, 235)
                            val fg = AdaptiveContrastEngine.selectBestInk(bg, AdaptiveContrastEngine.TEXT_RATIO)
                            val badgeLabel = if (p.deviceName.isNotBlank()) {
                                "${p.displayName} · ${p.deviceName}"
                            } else {
                                p.displayName
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(bg.toComposeInt())
                            ) {
                                Text(
                                    text = badgeLabel,
                                    color = Color(fg.toComposeInt()),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!readOnly) {
                        var showMenu by remember { mutableStateOf(false) }
                        Box {
                            IconButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    showMenu = true
                                },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.DragIndicator,
                                    contentDescription = stringResource(DsR.string.editor_block_options),
                                    tint = secondaryInkColor,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            DropdownMenu(
                                expanded = showMenu,
                                onDismissRequest = { showMenu = false },
                                containerColor = palette.elevatedMenuSurface
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(DsR.string.editor_move_up), color = palette.inkPrimary) },
                                    onClick = { showMenu = false; onMoveUp() }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(DsR.string.editor_move_down), color = palette.inkPrimary) },
                                    onClick = { showMenu = false; onMoveDown() }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(DsR.string.common_delete), color = palette.dangerText) },
                                    onClick = { showMenu = false; onDelete() }
                                )
                            }
                        }
                    } else {
                        Spacer(Modifier.width(12.dp))
                    }

                    when (block.type) {
                        BlockType.DIVIDER -> {
                            HorizontalDivider(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = 14.dp, horizontal = 8.dp),
                                color = palette.borderSubtle
                            )
                        }
                        BlockType.IMAGE -> {
                            val assetHash = remember(block.propsJson, block.plainText) {
                                blockAssetHashRegex.find(block.propsJson)?.groupValues?.get(1)?.lowercase()
                                    ?: blockAssetHashRegex.find(block.plainText)?.groupValues?.get(1)?.lowercase()
                            }
                            val assetFile = assetHash?.let(resolveAssetFile)
                            val bmp = remember(assetFile?.absolutePath, assetFile?.length()) {
                                if (assetFile != null && assetFile.exists() && assetFile.length() > 0L) {
                                    runCatching { BitmapFactory.decodeFile(assetFile.absolutePath) }.getOrNull()
                                } else null
                            }
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = palette.tonalSurface,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = 4.dp, horizontal = 4.dp)
                            ) {
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = null,
                                        contentScale = ContentScale.FillWidth,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 96.dp, max = 320.dp)
                                            .clip(RoundedCornerShape(20.dp))
                                    )
                                } else {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 18.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            Icons.Outlined.Image,
                                            contentDescription = null,
                                            tint = palette.accentText,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Text(
                                            text = block.plainText.ifBlank { stringResource(DsR.string.editor_change_cover) },
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = palette.inkSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                        BlockType.SKETCH -> {
                            val strokes = remember { mutableStateListOf<List<Offset>>() }
                            var currentStroke by remember { mutableStateOf<List<Offset>>(emptyList()) }
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = palette.tonalSurface,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(164.dp)
                            ) {
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .then(
                                            if (!readOnly) {
                                                Modifier.pointerInput(Unit) {
                                                    detectDragGestures(
                                                        onDragStart = { pos -> currentStroke = listOf(pos) },
                                                        onDrag = { change, _ ->
                                                            change.consume()
                                                            currentStroke = currentStroke + change.position
                                                        },
                                                        onDragEnd = {
                                                            if (currentStroke.isNotEmpty()) {
                                                                strokes.add(currentStroke)
                                                                currentStroke = emptyList()
                                                            }
                                                        }
                                                    )
                                                }
                                            } else Modifier
                                        )
                                ) {
                                    val all = strokes + listOf(currentStroke)
                                    for (pts in all) {
                                        if (pts.size > 1) {
                                            val path = Path().apply {
                                                moveTo(pts[0].x, pts[0].y)
                                                for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
                                            }
                                            drawPath(path, color = palette.inkPrimary, style = Stroke(width = 4f))
                                        }
                                    }
                                }
                            }
                        }
                        BlockType.CODE -> {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = palette.tonalSurface,
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = stringResource(DsR.string.block_code),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.inkSecondary
                                        )
                                        IconButton(
                                            onClick = {
                                                context.getSystemService(ClipboardManager::class.java)
                                                    ?.setPrimaryClip(ClipData.newPlainText("code", tfv.text))
                                            },
                                            modifier = Modifier.size(44.dp)
                                        ) {
                                            Icon(
                                                Icons.Outlined.ContentCopy,
                                                contentDescription = stringResource(DsR.string.editor_copy_code),
                                                tint = palette.inkPrimary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                    BasicTextField(
                                        value = tfv,
                                        onValueChange = handleValueChange,
                                        readOnly = readOnly,
                                        textStyle = TextStyle(
                                            color = palette.inkPrimary,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 14.sp
                                        ),
                                        cursorBrush = SolidColor(palette.accentText),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .onFocusChanged { onFocusChanged(it.isFocused, tfv.selection.end.coerceAtLeast(0)) }
                                    )
                                }
                            }
                        }
                        BlockType.CALLOUT -> {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = palette.accentContainer,
                                modifier = Modifier.weight(1f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("💡", modifier = Modifier.padding(end = 10.dp), fontSize = 18.sp)
                                    BasicTextField(
                                        value = tfv,
                                        onValueChange = handleValueChange,
                                        readOnly = readOnly,
                                        textStyle = TextStyle(
                                            color = palette.onAccentContainer,
                                            fontFamily = fontFamily,
                                            fontSize = 15.sp,
                                            lineHeight = 22.sp
                                        ),
                                        cursorBrush = SolidColor(palette.onAccentContainer),
                                        modifier = Modifier
                                            .weight(1f)
                                            .onFocusChanged { onFocusChanged(it.isFocused, tfv.selection.end.coerceAtLeast(0)) }
                                    )
                                }
                            }
                        }
                        BlockType.TODO -> {
                            val checked = block.propsJson.contains("\"checked\":true")
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(checked = checked, enabled = !readOnly, onCheckedChange = onToggleTodo)
                                BasicTextField(
                                    value = tfv,
                                    onValueChange = handleValueChange,
                                    readOnly = readOnly,
                                    textStyle = TextStyle(
                                        color = if (checked) secondaryInkColor else inkColor,
                                        textDecoration = if (checked) TextDecoration.LineThrough else TextDecoration.None,
                                        fontFamily = fontFamily,
                                        fontSize = 16.sp,
                                        lineHeight = 23.sp
                                    ),
                                    cursorBrush = SolidColor(palette.accentText),
                                    modifier = Modifier
                                        .weight(1f)
                                        .onFocusChanged { onFocusChanged(it.isFocused, tfv.selection.end.coerceAtLeast(0)) }
                                )
                            }
                        }
                        BlockType.TOGGLE, BlockType.TOGGLE_HEADING_1, BlockType.TOGGLE_HEADING_2, BlockType.TOGGLE_HEADING_3 -> {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { toggleOpen = !toggleOpen },
                                        modifier = Modifier.size(44.dp)
                                    ) {
                                        Icon(
                                            if (toggleOpen) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight,
                                            contentDescription = stringResource(DsR.string.action_expand),
                                            tint = inkColor
                                        )
                                    }
                                    BasicTextField(
                                        value = tfv,
                                        onValueChange = handleValueChange,
                                        readOnly = readOnly,
                                        textStyle = TextStyle(
                                            color = inkColor,
                                            fontWeight = FontWeight.Medium,
                                            fontFamily = fontFamily,
                                            fontSize = 16.sp
                                        ),
                                        cursorBrush = SolidColor(palette.accentText),
                                        modifier = Modifier
                                            .weight(1f)
                                            .onFocusChanged { onFocusChanged(it.isFocused, tfv.selection.end.coerceAtLeast(0)) }
                                    )
                                }
                                AnimatedVisibility(visible = toggleOpen) {
                                    Text(
                                        text = stringResource(DsR.string.editor_toggle_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = secondaryInkColor,
                                        modifier = Modifier.padding(start = 44.dp, top = 4.dp)
                                    )
                                }
                            }
                        }
                        else -> {
                            val prefix = when (block.type) {
                                BlockType.BULLETED -> "• "
                                BlockType.NUMBERED -> "${index + 1}. "
                                BlockType.QUOTE -> "┃ "
                                else -> ""
                            }
                            val fontSize = when (block.type) {
                                BlockType.HEADING_1 -> 24.sp
                                BlockType.HEADING_2 -> 20.sp
                                BlockType.HEADING_3 -> 17.sp
                                else -> 16.sp
                            }
                            val weight = when (block.type) {
                                BlockType.HEADING_1, BlockType.HEADING_2, BlockType.HEADING_3 -> FontWeight.SemiBold
                                else -> FontWeight.Normal
                            }
                            val slashHint = stringResource(DsR.string.editor_type_slash_hint)
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = 6.dp)
                            ) {
                                if (prefix.isNotEmpty()) {
                                    Text(prefix, color = inkColor, fontSize = fontSize, fontWeight = weight)
                                }
                                BasicTextField(
                                    value = tfv,
                                    onValueChange = handleValueChange,
                                    readOnly = readOnly,
                                    textStyle = TextStyle(
                                        color = inkColor,
                                        fontSize = fontSize,
                                        lineHeight = (fontSize.value * 1.42f).sp,
                                        fontWeight = weight,
                                        fontStyle = if (block.type == BlockType.QUOTE) FontStyle.Italic else FontStyle.Normal,
                                        fontFamily = fontFamily
                                    ),
                                    cursorBrush = SolidColor(palette.accentText),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onFocusChanged { onFocusChanged(it.isFocused, tfv.selection.end.coerceAtLeast(0)) },
                                    decorationBox = { inner ->
                                        if (tfv.text.isEmpty() && !readOnly) {
                                            Text(
                                                text = slashHint,
                                                color = secondaryInkColor.copy(alpha = 0.72f),
                                                fontSize = fontSize
                                            )
                                        }
                                        inner()
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
