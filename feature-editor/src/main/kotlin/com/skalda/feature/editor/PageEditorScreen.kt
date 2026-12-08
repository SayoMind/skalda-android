package com.skalda.feature.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skalda.core.designsystem.*
import com.skalda.core.model.*
import com.skalda.core.p2p.*
import kotlinx.coroutines.launch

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
    remoteMeta: RemotePageMetadata? = null,
    presencePeers: List<PeerPresenceState> = emptyList(),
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
    onBlockFocusChanged: (String?) -> Unit = {},
    onPickCoverPhoto: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = isSystemInDarkTheme()
    val isReadOnly = remoteMeta?.accessLevel == ShareAccessLevel.READ_ONLY
    val customBgRgb = page.background?.let { Rgb.fromHex(it) }
    val pageBgColor = customBgRgb?.let { Color(it.toComposeInt()) } ?: MaterialTheme.colorScheme.background
    val effectiveBgRgb = customBgRgb ?: if (isDark) Rgb(10, 10, 12) else Rgb(246, 247, 250)
    val inkColor = Color(AdaptiveContrastEngine.selectBestInk(effectiveBgRgb).toComposeInt())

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

    val presenceByBlock = remember(presencePeers) {
        presencePeers.filter { !it.blockId.isNullOrBlank() }.groupBy { it.blockId!! }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(pageBgColor)
    ) {
        PaperTextureOverlay(enabled = paperTextureEnabled, isDark = isDark)

        Column(modifier = Modifier.fillMaxSize().imePadding()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 128.dp)
            ) {
                // Edge-to-Edge Cover Banner
                item {
                    CoverBanner(
                        cover = page.cover,
                        readOnly = isReadOnly,
                        onPickCover = onPickCoverPhoto
                    )
                }

                // One UI 9 Remote Page Banner ("Shared page • Host: <Owner> (<Device>)")
                if (remoteMeta != null) {
                    item {
                        RemotePageBanner(
                            meta = remoteMeta,
                            onSaveLocalCopy = onSaveLocalCopy,
                            onDisconnect = onDisconnectRemote
                        )
                    }
                }

                // Page Header (Icon + Title + Presence Avatar Stack + Quick Actions)
                item {
                    Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(text = page.icon ?: "📄", fontSize = 36.sp)
                                if (presencePeers.isNotEmpty()) {
                                    PresenceAvatarStack(
                                        peers = presencePeers,
                                        onClick = { showPresenceSheet = true }
                                    )
                                }
                            }
                            Row {
                                if (!isReadOnly) {
                                    IconButton(onClick = onUndo, enabled = canUndo) {
                                        Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = "Undo", tint = inkColor)
                                    }
                                    IconButton(onClick = onRedo, enabled = canRedo) {
                                        Icon(Icons.AutoMirrored.Outlined.Redo, contentDescription = "Redo", tint = inkColor)
                                    }
                                }
                                IconButton(onClick = onToggleFavorite) {
                                    Icon(
                                        if (page.favoriteKey != null) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                                        contentDescription = "Favorite",
                                        tint = inkColor
                                    )
                                }
                                IconButton(onClick = { showCommentsSheet = true }) {
                                    Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = "Comments", tint = inkColor)
                                }
                                IconButton(onClick = { showHistorySheet = true }) {
                                    Icon(Icons.Outlined.History, contentDescription = "History", tint = inkColor)
                                }
                                IconButton(onClick = onOpenShareP2P) {
                                    Icon(Icons.Outlined.Share, contentDescription = "Share LAN P2P", tint = inkColor)
                                }
                            }
                        }

                        Spacer(Modifier.height(8.dp))
                        var titleState by remember(page.id, page.title) { mutableStateOf(page.title) }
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
                                fontWeight = FontWeight.Bold,
                                fontFamily = fontFamily
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.fillMaxWidth(),
                            decorationBox = { inner ->
                                if (titleState.isEmpty()) {
                                    Text("Untitled", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = inkColor.copy(alpha = 0.4f))
                                }
                                inner()
                            }
                        )

                        if (backlinks.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                backlinks.take(3).forEach { bl ->
                                    AssistChip(
                                        onClick = { onOpenPageLink(bl.id) },
                                        label = { Text("↗ ${bl.title.ifBlank { "Page" }}") }
                                    )
                                }
                            }
                        }
                    }
                }

                // Blocks with live Presence highlight & author badge
                itemsIndexed(blocks, key = { _, b -> b.id }) { idx, block ->
                    BlockRowItem(
                        block = block,
                        index = idx,
                        inkColor = inkColor,
                        fontFamily = fontFamily,
                        readOnly = isReadOnly,
                        activePeersOnBlock = presenceByBlock[block.id].orEmpty(),
                        onFocusChanged = { focused ->
                            if (focused) {
                                focusedBlockId = block.id
                                onBlockFocusChanged(block.id)
                            }
                        },
                        onTextChange = { newText ->
                            if (isReadOnly) return@BlockRowItem
                            if (newText == "/") {
                                showBlockPicker = true
                            } else {
                                focusedBlockId = block.id
                                onBlockTextChange(block.id, newText)
                            }
                        },
                        onToggleTodo = { checked -> if (!isReadOnly) onBlockToggleTodo(block.id, checked) },
                        onMoveUp = { if (!isReadOnly) onMoveBlock(block.id, true) },
                        onMoveDown = { if (!isReadOnly) onMoveBlock(block.id, false) },
                        onDelete = { if (!isReadOnly) onDeleteBlock(block.id) },
                        onOpenPageLink = onOpenPageLink
                    )
                }

                if (!isReadOnly) {
                    item {
                        TextButton(
                            onClick = { showBlockPicker = true },
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Add block or type /")
                        }
                    }
                }
            }

            // One UI keyboard accessory formatting bar (hidden in Read-Only mode)
            if (!isReadOnly) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    tonalElevation = 2.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        IconButton(onClick = { showBlockPicker = true }) {
                            Icon(Icons.Outlined.AddCircleOutline, contentDescription = "Insert block")
                        }
                        IconButton(onClick = { onAddBlock(BlockType.HEADING_2, focusedBlockId) }) {
                            Icon(Icons.Outlined.Title, contentDescription = "Heading")
                        }
                        IconButton(onClick = { onAddBlock(BlockType.TODO, focusedBlockId) }) {
                            Icon(Icons.Outlined.CheckBox, contentDescription = "Checklist")
                        }
                        IconButton(onClick = { onAddBlock(BlockType.BULLETED, focusedBlockId) }) {
                            Icon(Icons.AutoMirrored.Outlined.FormatListBulleted, contentDescription = "List")
                        }
                        IconButton(onClick = { onAddBlock(BlockType.CODE, focusedBlockId) }) {
                            Icon(Icons.Outlined.Code, contentDescription = "Code")
                        }
                        IconButton(onClick = { onAddBlock(BlockType.SKETCH, focusedBlockId) }) {
                            Icon(Icons.Outlined.Draw, contentDescription = "S Pen Sketch")
                        }
                    }
                }
            }
        }
    }

    if (showBlockPicker && !isReadOnly) {
        ModalBottomSheet(onDismissRequest = { showBlockPicker = false }) {
            val blockOptions = listOf(
                BlockType.PARAGRAPH to "Text",
                BlockType.HEADING_1 to "Heading 1",
                BlockType.HEADING_2 to "Heading 2",
                BlockType.HEADING_3 to "Heading 3",
                BlockType.TODO to "To-do list",
                BlockType.BULLETED to "Bulleted list",
                BlockType.NUMBERED to "Numbered list",
                BlockType.TOGGLE to "Toggle",
                BlockType.CALLOUT to "Callout",
                BlockType.QUOTE to "Quote",
                BlockType.CODE to "Code block",
                BlockType.SKETCH to "S Pen Sketch",
                BlockType.EQUATION to "Equation",
                BlockType.DIVIDER to "Divider"
            )
            LazyColumn(
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                itemsIndexed(blockOptions) { _, (type, label) ->
                    ListItem(
                        headlineContent = { Text(label) },
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .clickable {
                                onAddBlock(type, focusedBlockId)
                                showBlockPicker = false
                            }
                    )
                }
            }
        }
    }

    if (showPresenceSheet) {
        ModalBottomSheet(onDismissRequest = { showPresenceSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Connected Participants (${presencePeers.size})", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                presencePeers.forEach { peer ->
                    val bg = Rgb.fromHex(peer.baseColorHex) ?: Rgb(37, 99, 235)
                    val fg = AdaptiveContrastEngine.selectBestInk(bg)
                    val role = if (peer.accessLevel == ShareAccessLevel.EDIT.wireValue) "Edit" else "Read-Only"
                    OneUiSquircleIsland {
                        ListItem(
                            headlineContent = { Text(peer.displayName, fontWeight = FontWeight.SemiBold) },
                            supportingContent = {
                                Text(listOfNotNull(peer.domainAccount, role).joinToString(" • "))
                            },
                            leadingContent = {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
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

    if (showCommentsSheet) {
        ModalBottomSheet(onDismissRequest = { showCommentsSheet = false }) {
            var commentInput by remember { mutableStateOf("") }
            Column(
                modifier = Modifier
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(16.dp)
            ) {
                Text("Comments (${comments.size})", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(12.dp))
                comments.forEach { t ->
                    OneUiSquircleIsland(modifier = Modifier.padding(vertical = 4.dp)) {
                        Text(
                            text = t.quotedText ?: "Block comment (${t.status})",
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = commentInput,
                        onValueChange = { commentInput = it },
                        placeholder = { Text("Add a comment...") },
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = {
                        val targetBlock = focusedBlockId ?: blocks.firstOrNull()?.id ?: page.id
                        if (commentInput.isNotBlank()) {
                            onAddComment(targetBlock, commentInput)
                            commentInput = ""
                        }
                    }) { Text("Post") }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showHistorySheet) {
        ModalBottomSheet(onDismissRequest = { showHistorySheet = false }) {
            Column(
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(16.dp)
            ) {
                Text("Revision History (${revisions.size})", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(12.dp))
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    itemsIndexed(revisions) { _, rev ->
                        ListItem(
                            headlineContent = { Text("${rev.action.wireName} by ${rev.authorName}") },
                            supportingContent = {
                                Text(if (rev.signature != null) "Ed25519 Signed" else "P2P / Unsigned")
                            },
                            trailingContent = {
                                if (!isReadOnly) {
                                    TextButton(onClick = {
                                        onRestoreRevision(rev)
                                        showHistorySheet = false
                                    }) { Text("Restore") }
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
private fun RemotePageBanner(
    meta: RemotePageMetadata,
    onSaveLocalCopy: () -> Unit,
    onDisconnect: () -> Unit
) {
    val roleBg = if (meta.accessLevel == ShareAccessLevel.EDIT) Rgb(37, 99, 235) else Rgb(100, 116, 139)
    val roleInk = AdaptiveContrastEngine.selectBestInk(roleBg)
    val roleLabel = if (meta.accessLevel == ShareAccessLevel.EDIT) "Edit" else "Read-Only"
    val statusLabel = when (meta.status) {
        RemoteSectionStatus.ONLINE -> "Online"
        RemoteSectionStatus.RECONNECTING -> "Reconnecting"
        RemoteSectionStatus.OFFLINE -> "Offline"
    }

    OneUiSquircleIsland(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        containerColor = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Shared page • Host: ${meta.hostDisplayName} (${meta.hostMachineName})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(roleBg.toComposeInt())
                ) {
                    Text(
                        text = "$roleLabel • $statusLabel",
                        color = Color(roleInk.toComposeInt()),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onSaveLocalCopy) {
                    Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save copy to my vault")
                }
                OutlinedButton(onClick = onDisconnect) {
                    Text("Disconnect")
                }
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
            .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy((-6).dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        peers.take(4).forEach { p ->
            val bg = Rgb.fromHex(p.baseColorHex) ?: Rgb(37, 99, 235)
            val fg = AdaptiveContrastEngine.selectBestInk(bg)
            Box(
                modifier = Modifier
                    .size(28.dp)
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

@Composable
private fun CoverBanner(cover: String?, readOnly: Boolean, onPickCover: () -> Unit) {
    val brush = when {
        cover?.startsWith("color:") == true -> {
            val rgb = Rgb.fromHex(cover.removePrefix("color:")) ?: Rgb(96, 165, 250)
            SolidColor(Color(rgb.toComposeInt()))
        }
        else -> Brush.linearGradient(
            listOf(Color(0xFF1E293B), Color(0xFF4F46E5), Color(0xFF60A5FA))
        )
    }
    val chipBg = Rgb(15, 23, 42)
    val chipInk = AdaptiveContrastEngine.selectBestInk(chipBg)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(148.dp)
            .background(brush)
            .then(if (!readOnly) Modifier.clickable(onClick = onPickCover) else Modifier)
            .statusBarsPadding(),
        contentAlignment = Alignment.BottomEnd
    ) {
        if (!readOnly) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(chipBg.toComposeInt()).copy(alpha = 0.72f),
                modifier = Modifier.padding(12.dp)
            ) {
                Text(
                    text = "Change cover",
                    color = Color(chipInk.toComposeInt()),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun BlockRowItem(
    block: BlockRecord,
    index: Int,
    inkColor: Color,
    fontFamily: FontFamily,
    readOnly: Boolean,
    activePeersOnBlock: List<PeerPresenceState>,
    onFocusChanged: (Boolean) -> Unit,
    onTextChange: (String) -> Unit,
    onToggleTodo: (Boolean) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
    onOpenPageLink: (String) -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val clipboard = LocalClipboardManager.current
    var text by remember(block.id, block.plainText) { mutableStateOf(block.plainText) }
    var toggleOpen by remember { mutableStateOf(false) }

    val primaryPeer = activePeersOnBlock.firstOrNull()
    val peerRgb = primaryPeer?.let { Rgb.fromHex(it.baseColorHex) ?: Rgb(37, 99, 235) }
    val peerColor = peerRgb?.let { Color(it.toComposeInt()) }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = peerColor?.copy(alpha = 0.08f) ?: Color.Transparent,
        border = peerColor?.let { BorderStroke(1.5.dp, it.copy(alpha = 0.7f)) },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 2.dp)
    ) {
        Column {
            if (activePeersOnBlock.isNotEmpty()) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    activePeersOnBlock.forEach { p ->
                        val bg = Rgb.fromHex(p.baseColorHex) ?: Rgb(37, 99, 235)
                        val fg = AdaptiveContrastEngine.selectBestInk(bg)
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(bg.toComposeInt())
                        ) {
                            Text(
                                text = p.displayName,
                                color = Color(fg.toComposeInt()),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.Top
            ) {
                if (!readOnly) {
                    var showMenu by remember { mutableStateOf(false) }
                    Box {
                        IconButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                showMenu = true
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                Icons.Outlined.DragIndicator,
                                contentDescription = "Block options",
                                tint = inkColor.copy(alpha = 0.45f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            DropdownMenuItem(text = { Text("Move up") }, onClick = { showMenu = false; onMoveUp() })
                            DropdownMenuItem(text = { Text("Move down") }, onClick = { showMenu = false; onMoveDown() })
                            DropdownMenuItem(text = { Text("Delete") }, onClick = { showMenu = false; onDelete() })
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
                                .padding(vertical = 14.dp),
                            color = inkColor.copy(alpha = 0.2f)
                        )
                    }
                    BlockType.SKETCH -> {
                        val strokes = remember { mutableStateListOf<List<Offset>>() }
                        var currentStroke by remember { mutableStateOf<List<Offset>>(emptyList()) }
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .weight(1f)
                                .height(160.dp)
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
                                        drawPath(path, color = inkColor, style = Stroke(width = 4f))
                                    }
                                }
                            }
                        }
                    }
                    BlockType.CODE -> {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.weight(1f)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Code", style = MaterialTheme.typography.labelSmall, color = inkColor.copy(alpha = 0.7f))
                                    IconButton(
                                        onClick = { clipboard.setText(AnnotatedString(text)) },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy code", modifier = Modifier.size(16.dp))
                                    }
                                }
                                BasicTextField(
                                    value = text,
                                    onValueChange = { if (!readOnly) { text = it; onTextChange(it) } },
                                    readOnly = readOnly,
                                    textStyle = TextStyle(color = inkColor, fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onFocusChanged { onFocusChanged(it.isFocused) }
                                )
                            }
                        }
                    }
                    BlockType.CALLOUT -> {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("💡", modifier = Modifier.padding(end = 10.dp))
                                BasicTextField(
                                    value = text,
                                    onValueChange = { if (!readOnly) { text = it; onTextChange(it) } },
                                    readOnly = readOnly,
                                    textStyle = TextStyle(color = inkColor, fontFamily = fontFamily, fontSize = 15.sp),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    modifier = Modifier
                                        .weight(1f)
                                        .onFocusChanged { onFocusChanged(it.isFocused) }
                                )
                            }
                        }
                    }
                    BlockType.TODO -> {
                        val checked = block.propsJson.contains("\"checked\":true")
                        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = checked, enabled = !readOnly, onCheckedChange = onToggleTodo)
                            BasicTextField(
                                value = text,
                                onValueChange = { if (!readOnly) { text = it; onTextChange(it) } },
                                readOnly = readOnly,
                                textStyle = TextStyle(
                                    color = if (checked) inkColor.copy(alpha = 0.5f) else inkColor,
                                    textDecoration = if (checked) TextDecoration.LineThrough else TextDecoration.None,
                                    fontFamily = fontFamily,
                                    fontSize = 16.sp
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier
                                    .weight(1f)
                                    .onFocusChanged { onFocusChanged(it.isFocused) }
                            )
                        }
                    }
                    BlockType.TOGGLE, BlockType.TOGGLE_HEADING_1, BlockType.TOGGLE_HEADING_2, BlockType.TOGGLE_HEADING_3 -> {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { toggleOpen = !toggleOpen }, modifier = Modifier.size(28.dp)) {
                                    Icon(
                                        if (toggleOpen) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight,
                                        contentDescription = "Toggle",
                                        tint = inkColor
                                    )
                                }
                                BasicTextField(
                                    value = text,
                                    onValueChange = { if (!readOnly) { text = it; onTextChange(it) } },
                                    readOnly = readOnly,
                                    textStyle = TextStyle(color = inkColor, fontWeight = FontWeight.Medium, fontFamily = fontFamily, fontSize = 16.sp),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    modifier = Modifier
                                        .weight(1f)
                                        .onFocusChanged { onFocusChanged(it.isFocused) }
                                )
                            }
                            AnimatedVisibility(visible = toggleOpen) {
                                Text(
                                    text = "Toggle content",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = inkColor.copy(alpha = 0.6f),
                                    modifier = Modifier.padding(start = 32.dp, top = 4.dp)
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
                        Row(modifier = Modifier.weight(1f).padding(vertical = 4.dp)) {
                            if (prefix.isNotEmpty()) {
                                Text(prefix, color = inkColor, fontSize = fontSize, fontWeight = weight)
                            }
                            BasicTextField(
                                value = text,
                                onValueChange = { if (!readOnly) { text = it; onTextChange(it) } },
                                readOnly = readOnly,
                                textStyle = TextStyle(
                                    color = inkColor,
                                    fontSize = fontSize,
                                    fontWeight = weight,
                                    fontStyle = if (block.type == BlockType.QUOTE) FontStyle.Italic else FontStyle.Normal,
                                    fontFamily = fontFamily
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { onFocusChanged(it.isFocused) },
                                decorationBox = { inner ->
                                    if (text.isEmpty() && !readOnly) {
                                        Text("Type '/' for commands…", color = inkColor.copy(alpha = 0.35f), fontSize = fontSize)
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
