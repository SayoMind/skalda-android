package com.skalda.feature.editor

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.rounded.Check
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.foundation.verticalScroll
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
import com.skalda.feature.editor.ink.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private val PAGE_ICON_CHOICES = listOf(
    "📄", "✨", "📝", "📚", "💡", "🎯", "🚀", "📌",
    "🗂️", "📋", "📅", "🔥", "⭐", "💎", "🌿", "🦊",
    "⚙️", "🔐", "🎨", "🧠", "📊", "🌍", "💬", "🎵"
)

private val COVER_GRADIENT_IDS = AdaptiveContrastEngine.COVER_GRADIENT_PRESETS

private fun decodeSampledBitmap(path: String, reqWidth: Int, reqHeight: Int): Bitmap? = runCatching {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, opts)
    if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
    var sample = 1
    while ((opts.outHeight / sample) > reqHeight * 2 && (opts.outWidth / sample) > reqWidth * 2) {
        sample *= 2
    }
    BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    })
}.getOrNull()

@Composable
private fun rememberSampledBitmap(
    file: File?,
    assetVersion: Int,
    reqWidth: Int,
    reqHeight: Int
): Bitmap? {
    val path = file?.absolutePath
    val len = file?.takeIf { it.exists() }?.length() ?: 0L
    val state by produceState<Bitmap?>(initialValue = null, path, len, assetVersion) {
        value = if (path != null && len > 0L) {
            withContext(Dispatchers.IO) { decodeSampledBitmap(path, reqWidth, reqHeight) }
        } else {
            null
        }
    }
    return state
}

private fun parseSketchStrokes(propsJson: String): List<List<Offset>> {
    val keyIdx = propsJson.indexOf("\"strokes\"")
    if (keyIdx < 0) return emptyList()
    val startBracket = propsJson.indexOf('[', keyIdx)
    if (startBracket < 0) return emptyList()
    val strokes = mutableListOf<List<Offset>>()
    val strokeRegex = Regex("""\[\s*(\[\s*-?\d+(?:\.\d+)?\s*,\s*-?\d+(?:\.\d+)?\s*](?:\s*,\s*\[\s*-?\d+(?:\.\d+)?\s*,\s*-?\d+(?:\.\d+)?\s*])*)\s*]""")
    val pointRegex = Regex("""\[\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*]""")
    val sub = propsJson.substring(startBracket)
    for (sm in strokeRegex.findAll(sub)) {
        val pts = mutableListOf<Offset>()
        for (pm in pointRegex.findAll(sm.groupValues[1])) {
            val x = pm.groupValues[1].toFloatOrNull() ?: continue
            val y = pm.groupValues[2].toFloatOrNull() ?: continue
            pts.add(Offset(x, y))
        }
        if (pts.size > 1) strokes.add(pts)
    }
    return strokes
}

private fun serializeSketchStrokes(strokes: List<List<Offset>>): String {
    val sb = StringBuilder("{\"strokes\":[")
    strokes.forEachIndexed { sIdx, pts ->
        if (sIdx > 0) sb.append(',')
        sb.append('[')
        pts.forEachIndexed { pIdx, pt ->
            if (pIdx > 0) sb.append(',')
            sb.append('[')
            sb.append(String.format(Locale.US, "%.1f", pt.x))
            sb.append(',')
            sb.append(String.format(Locale.US, "%.1f", pt.y))
            sb.append(']')
        }
        sb.append(']')
    }
    sb.append("]}")
    return sb.toString()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageEditorScreen(
    onFullscreenChange: (Boolean) -> Unit,
    page: PageMeta,
    blocks: List<BlockRecord>,
    backlinks: List<PageMeta>,
    comments: List<CommentThread>,
    revisions: List<RevisionEntry>,
    paperTextureEnabled: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    coverFile: File? = null,
    assetVersion: Int = 0,
    remoteMeta: RemotePageMetadata? = null,
    presencePeers: List<PeerPresenceState> = emptyList(),
    hasFloatingBottomBar: Boolean = true,
    showEmbeddedCover: Boolean = true,
    auraMode: AuraMode = AuraMode.COVER,
    isP2PActive: Boolean = false,
    openCoverSignal: Int = 0,
    openMoreActionsSignal: Int = 0,
    onCycleAuraMode: (() -> Unit)? = null,
    onTopBarDarkSurfaceChanged: (Boolean) -> Unit = {},
    onTitleChange: (String) -> Unit,
    onBlockTextChange: (blockId: String, newText: String) -> Unit,
    onBlockToggleTodo: (blockId: String, checked: Boolean) -> Unit,
    onAddBlock: (type: BlockType, afterBlockId: String?) -> Unit,
    onConvertBlockType: (blockId: String, type: BlockType) -> Unit = { _, _ -> },
    onUpdateBlockProps: (blockId: String, propsJson: String) -> Unit = { _, _ -> },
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
    onUpdatePageIcon: (String?) -> Unit = {},
    onUpdatePageBackground: (String?) -> Unit = {},
    onUpdatePageCover: (String?) -> Unit = {},
    onDeletePage: () -> Unit = {},
    resolveAssetFile: (String) -> File? = { null },
    stylusSettings: StylusSettings = StylusSettings(),
    activeLanguageTag: String = "en-US",
    languageModels: List<InkLanguageModelInfo> = emptyList(),
    savedInkLibrary: List<SavedInkLibraryItem> = emptyList(),
    liveInkDocuments: Map<String, InkDocument> = emptyMap(),
    recognizer: HandwritingRecognizer? = null,
    onUpdateStylusSettings: (StylusSettings) -> Unit = {},
    onUpdateInkDocument: (blockId: String, doc: InkDocument) -> Unit = { _, _ -> },
    onInsertExistingInkBlock: (sourceBlockId: String, asReference: Boolean, afterBlockId: String?) -> Unit = { _, _, _ -> },
    onConvertInkToTextBlocks: (blockId: String, lines: List<RecognizedLine>, replaceInk: Boolean) -> Unit = { _, _, _ -> },
    onDownloadLanguageModel: (String) -> Unit = {},
    onDeleteLanguageModel: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    val isDark = palette.isDark
    val isReadOnly = remoteMeta?.accessLevel == ShareAccessLevel.READ_ONLY
    val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    val pagePalette = remember(page.background, isDark) {
        PageColors.adapt(page.background, isDark) ?: PageColors.defaultPalette(isDark)
    }
    val effectiveSheetRgb = pagePalette.background
    val baseSheetColor = Color(effectiveSheetRgb.toComposeInt())
    val activeCoverTopColor = remember(page.cover) {
        ConceptACovers.resolveOrFallback(page.cover)?.top?.let { Color(it.toComposeInt()) }
    }
    val sheetBgColor = if (page.background.isNullOrBlank() && activeCoverTopColor != null && !palette.disableTransparency && auraMode == AuraMode.COVER) {
        androidx.compose.ui.graphics.lerp(baseSheetColor, activeCoverTopColor, if (isDark) 0.08f else 0.025f)
    } else {
        baseSheetColor
    }
    val inkColor = Color(pagePalette.text.toComposeInt())
    val secondaryInkColor = Color(pagePalette.secondaryText.toComposeInt())
    val pageElevatedCardColor = Color(pagePalette.elevatedCard.toComposeInt())
    val pageCodeWellColor = Color(pagePalette.codeWell.toComposeInt())
    val pageBorderColor = Color(pagePalette.borderTint.toComposeInt()).copy(
        alpha = if (palette.disableTransparency) 0.14f else 0.11f
    )
    val pageAccentRgb = remember(palette.tokens.accentFill, pagePalette, page.background, isDark) {
        AdaptiveContrastEngine.harmonizePageAccent(
            rawAccent = palette.tokens.accentFill,
            pageSheet = pagePalette.background,
            pageHue = PageColors.hueOf(page.background),
            isDark = isDark
        )
    }
    val onPageAccentRgb = remember(pageAccentRgb) {
        AdaptiveContrastEngine.selectBestInk(pageAccentRgb, AdaptiveContrastEngine.TEXT_RATIO)
    }
    val pageAccentColor = Color(pageAccentRgb.toComposeInt())
    val onPageAccentColor = Color(onPageAccentRgb.toComposeInt())

    val fontFamily = when (page.font) {
        PageFont.SANS -> FontFamily.SansSerif
        PageFont.SERIF -> FontFamily.Serif
        PageFont.MONO -> FontFamily.Monospace
    }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showBlockPicker by remember { mutableStateOf(false) }
    var slashSourceBlockId by remember { mutableStateOf<String?>(null) }
    var showCommentsSheet by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var showPresenceSheet by remember { mutableStateOf(false) }
    var showStyleSheet by remember { mutableStateOf(false) }
    var showCoverSheet by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showPageActionsSheet by remember { mutableStateOf(false) }
    var showInkLibrarySheet by remember { mutableStateOf(false) }

    LaunchedEffect(openCoverSignal) {
        if (openCoverSignal > 0 && !isReadOnly) showCoverSheet = true
    }
    LaunchedEffect(openMoreActionsSignal) {
        if (openMoreActionsSignal > 0) showPageActionsSheet = true
    }
    var fullscreenInkBlockId by remember(page.id) { mutableStateOf<String?>(null) }
    androidx.compose.runtime.DisposableEffect(fullscreenInkBlockId, page.id) {
        onFullscreenChange(fullscreenInkBlockId != null)
        onDispose { onFullscreenChange(false) }
    }
    var fullscreenInkInitialDoc by remember { mutableStateOf<InkDocument?>(null) }
    var inlineRecognitionTargetBlockId by remember { mutableStateOf<String?>(null) }
    var inlineRecognitionStrokes by remember { mutableStateOf<List<InkStroke>>(emptyList()) }
    var isInlineRecognizing by remember { mutableStateOf(false) }
    var inlineRecognitionOutput by remember { mutableStateOf<RecognitionOutput?>(null) }
    var showLiveInkStrip by remember { mutableStateOf(stylusSettings.liveInkToTextEnabled) }
    var lastLiveBlockId by remember { mutableStateOf<String?>(null) }
    var focusedBlockId by remember { mutableStateOf<String?>(null) }
    var isEditorTextFocused by remember { mutableStateOf(false) }

    val triggerInlineRecognition: (String, List<InkStroke>, String) -> Unit = { blkId, strokes, langBcp ->
        if (recognizer != null) {
            inlineRecognitionTargetBlockId = blkId
            inlineRecognitionStrokes = strokes
            isInlineRecognizing = true
            // Open sheet immediately in loading state if not already shown
            if (inlineRecognitionOutput == null) {
                inlineRecognitionOutput = RecognitionOutput(
                    fullText = "",
                    lines = emptyList(),
                    languageTag = langBcp,
                    status = RecognitionStatus.NO_TEXT_RECOGNIZED,
                    inputStrokeCount = strokes.size
                )
            }
            scope.launch {
                val res = recognizer.recognize(
                    strokes = strokes,
                    primaryLanguageTag = langBcp,
                    secondaryLanguageTag = stylusSettings.secondaryLanguageTag
                )
                isInlineRecognizing = false
                inlineRecognitionOutput = res
            }
        }
    }

    // Clear active block presence cleanly only when a block on this page had focus (prevents overwriting a newly selected page)
    DisposableEffect(page.id) {
        onDispose {
            if (focusedBlockId != null) {
                onBlockPresenceChanged(null, 0)
            }
        }
    }

    val coverFileExists = remember(coverFile?.absolutePath, coverFile?.length(), assetVersion) {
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
                ConceptACovers.resolveOrFallback(page.cover) != null -> {
                    val cDef = ConceptACovers.resolveOrFallback(page.cover)!!
                    AdaptiveContrastEngine.isDarkSurface(cDef.top)
                }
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
                // Cover Banner cleanly clipped inside the floating ContentSheet (hidden on phones where B5PullDownCoverDeck owns the draggable L1 cover)
                if (showEmbeddedCover) {
                    item(key = "page_cover") {
                        AnimatedVisibility(visible = hasRenderableCover) {
                            CoverWithSheetCap(
                                cover = page.cover,
                                coverFile = coverFile,
                                assetVersion = assetVersion,
                                sheetColor = sheetBgColor,
                                themeHue = palette.tokens.themeHue,
                                isDark = isDark,
                                readOnly = isReadOnly,
                                onPickCover = { showCoverSheet = true }
                            )
                        }
                    }
                }

                // Remote Collaboration Banner (always sits in its own clean row above page icon & title — zero overlap!)
                if (remoteMeta != null) {
                    item(key = "remote_banner") {
                        RemotePageBanner(
                            meta = remoteMeta,
                            hasCoverAbove = hasRenderableCover,
                            containerColor = pageElevatedCardColor,
                            borderColor = pageBorderColor,
                            inkColor = inkColor,
                            accentColor = pageAccentColor,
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
                                start = 20.dp,
                                end = 20.dp,
                                top = if (!showEmbeddedCover) 18.dp else if (overlapIconOnCover) 4.dp else 14.dp,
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
                                val iconAssetFile = remember(page.icon, assetVersion) {
                                    if (page.icon?.startsWith("asset:") == true) {
                                        resolveAssetFile(page.icon!!.removePrefix("asset:"))
                                    } else null
                                }
                                val iconBitmap = rememberSampledBitmap(iconAssetFile, assetVersion, 128, 128)
                                if (showEmbeddedCover) {
                                    Surface(
                                        shape = RoundedCornerShape(20.dp),
                                        color = pageElevatedCardColor,
                                        border = BorderStroke(1.dp, pageBorderColor),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(20.dp))
                                            .then(if (!isReadOnly) Modifier.clickable { showStyleSheet = true } else Modifier)
                                    ) {
                                        Box(
                                            modifier = Modifier.size(52.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (iconBitmap != null) {
                                                Image(
                                                    bitmap = iconBitmap.asImageBitmap(),
                                                    contentDescription = stringResource(DsR.string.editor_pick_icon),
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier
                                                        .size(44.dp)
                                                        .clip(RoundedCornerShape(concentricInnerRadius(20.dp, 4.dp)))
                                                )
                                            } else {
                                                Text(
                                                    text = page.icon?.takeIf { !it.startsWith("asset:") } ?: "📄",
                                                    fontSize = 28.sp
                                                )
                                            }
                                        }
                                    }
                                } else {
                                    val iconInt = remember { MutableInteractionSource() }
                                    Box(
                                        modifier = Modifier
                                            .size(42.dp)
                                            .b5SpringPress(iconInt, pressedScale = 0.88f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .then(
                                                if (!isReadOnly) Modifier.clickable(
                                                    interactionSource = iconInt,
                                                    indication = null
                                                ) { showStyleSheet = true } else Modifier
                                            ),
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        if (iconBitmap != null) {
                                            Image(
                                                bitmap = iconBitmap.asImageBitmap(),
                                                contentDescription = stringResource(DsR.string.editor_pick_icon),
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .size(38.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                            )
                                        } else {
                                            Text(
                                                text = page.icon?.takeIf { !it.startsWith("asset:") } ?: "📄",
                                                fontSize = 33.sp
                                            )
                                        }
                                    }
                                }
                                if (presencePeers.isNotEmpty()) {
                                    PresenceAvatarStack(
                                        peers = presencePeers,
                                        sheetRgb = effectiveSheetRgb,
                                        isDark = isDark,
                                        onClick = { showPresenceSheet = true }
                                    )
                                }
                            }

                            // On compact B5 phone mode at rest, the floating cover pill [★ | 🎨 | •••] owns actions
                            // so the paper sheet remains 100% editorial and clutter-free (matching skalda-android-canonical.html).
                            if (showEmbeddedCover) {
                            BoxWithConstraints(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterEnd
                            ) {
                                val compact = maxWidth < 328.dp && !isReadOnly && remoteMeta == null
                                val showInlineCoverShortcut = !hasRenderableCover && maxWidth >= 368.dp
                                Surface(
                                    shape = RoundedCornerShape(24.dp),
                                    color = pageElevatedCardColor,
                                    border = null
                                ) {
                                    FlowRow(
                                        modifier = Modifier
                                            .padding(horizontal = 4.dp, vertical = 2.dp)
                                    ) {
                                        if (!isReadOnly) {
                                            CapsuleActionIcon(
                                                icon = Icons.AutoMirrored.Outlined.Undo,
                                                contentDescription = stringResource(DsR.string.action_undo),
                                                enabled = canUndo,
                                                tint = inkColor,
                                                disabledTint = secondaryInkColor.copy(alpha = 0.38f),
                                                onClick = onUndo
                                            )
                                            CapsuleActionIcon(
                                                icon = Icons.AutoMirrored.Outlined.Redo,
                                                contentDescription = stringResource(DsR.string.action_redo),
                                                enabled = canRedo,
                                                tint = inkColor,
                                                disabledTint = secondaryInkColor.copy(alpha = 0.38f),
                                                onClick = onRedo
                                            )
                                            if (showInlineCoverShortcut) {
                                                CapsuleActionIcon(
                                                    icon = Icons.Outlined.Image,
                                                    contentDescription = stringResource(DsR.string.editor_change_cover),
                                                    tint = inkColor,
                                                    onClick = { showCoverSheet = true }
                                                )
                                            }
                                            CapsuleActionIcon(
                                                icon = Icons.Outlined.Draw,
                                                contentDescription = stringResource(DsR.string.ink_live_strip_title),
                                                tint = if (showLiveInkStrip) pageAccentColor else inkColor,
                                                onClick = { showLiveInkStrip = !showLiveInkStrip }
                                            )
                                        }
                                        if (!compact) {
                                            CapsuleActionIcon(
                                                icon = if (page.favoriteKey != null) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                                                contentDescription = stringResource(DsR.string.editor_favorite),
                                                tint = if (page.favoriteKey != null) pageAccentColor else inkColor,
                                                onClick = onToggleFavorite
                                            )
                                            CapsuleActionIcon(
                                                icon = Icons.Outlined.ChatBubbleOutline,
                                                contentDescription = stringResource(DsR.string.editor_comments),
                                                tint = inkColor,
                                                onClick = { showCommentsSheet = true }
                                            )
                                            CapsuleActionIcon(
                                                icon = Icons.Outlined.History,
                                                contentDescription = stringResource(DsR.string.editor_history),
                                                tint = inkColor,
                                                onClick = { showHistorySheet = true }
                                            )
                                        }
                                        CapsuleActionIcon(
                                            icon = Icons.Outlined.IosShare,
                                            contentDescription = stringResource(DsR.string.editor_share),
                                            tint = pageAccentColor,
                                            onClick = onOpenShareP2P
                                        )
                                        if (!isReadOnly && remoteMeta == null) {
                                            Box {
                                                CapsuleActionIcon(
                                                    icon = Icons.Outlined.MoreVert,
                                                    contentDescription = stringResource(DsR.string.editor_more_actions),
                                                    tint = inkColor,
                                                    onClick = { showMoreMenu = true }
                                                )
                                                DropdownMenu(
                                                    expanded = showMoreMenu,
                                                    onDismissRequest = { showMoreMenu = false },
                                                    containerColor = palette.elevatedMenuSurface
                                                ) {
                                                    if (compact) {
                                                        DropdownMenuItem(
                                                            leadingIcon = { Icon(Icons.Outlined.StarBorder, null) },
                                                            text = { Text(stringResource(DsR.string.editor_favorite)) },
                                                            onClick = { showMoreMenu = false; onToggleFavorite() }
                                                        )
                                                        DropdownMenuItem(
                                                            leadingIcon = { Icon(Icons.Outlined.ChatBubbleOutline, null) },
                                                            text = { Text(stringResource(DsR.string.editor_comments)) },
                                                            onClick = { showMoreMenu = false; showCommentsSheet = true }
                                                        )
                                                        DropdownMenuItem(
                                                            leadingIcon = { Icon(Icons.Outlined.History, null) },
                                                            text = { Text(stringResource(DsR.string.editor_history)) },
                                                            onClick = { showMoreMenu = false; showHistorySheet = true }
                                                        )
                                                    }
                                                    DropdownMenuItem(
                                                        leadingIcon = { Icon(Icons.Outlined.Palette, contentDescription = null, tint = palette.inkPrimary) },
                                                        text = { Text(stringResource(DsR.string.editor_page_style_title), color = palette.inkPrimary) },
                                                        onClick = {
                                                            showMoreMenu = false
                                                            showStyleSheet = true
                                                        }
                                                    )
                                                    DropdownMenuItem(
                                                        leadingIcon = { Icon(Icons.Outlined.Image, contentDescription = null, tint = palette.inkPrimary) },
                                                        text = { Text(stringResource(DsR.string.editor_cover_picker_title), color = palette.inkPrimary) },
                                                        onClick = {
                                                            showMoreMenu = false
                                                            showCoverSheet = true
                                                        }
                                                    )
                                                    DropdownMenuItem(
                                                        leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = palette.dangerText) },
                                                        text = { Text(stringResource(DsR.string.action_delete_page), color = palette.dangerText) },
                                                        onClick = {
                                                            showMoreMenu = false
                                                            onDeletePage()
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

                        Spacer(Modifier.height(if (!showEmbeddedCover) 8.dp else 12.dp))
                        val titlePresencePeers = presenceByBlock[P2PConstants.TITLE_PRESENCE_BLOCK_ID].orEmpty()
                        val titlePeerRgb = titlePresencePeers.firstOrNull()?.let {
                            ConceptATokens.resolvePresenceColor(it.baseColorHex, effectiveSheetRgb, isDark)
                        }
                        if (titlePresencePeers.isNotEmpty()) {
                            Row(
                                modifier = Modifier.padding(bottom = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                titlePresencePeers.forEach { p ->
                                    val bg = ConceptATokens.resolvePresenceColor(p.baseColorHex, effectiveSheetRgb, isDark)
                                    val fg = AdaptiveContrastEngine.selectBestInk(bg, AdaptiveContrastEngine.TEXT_RATIO)
                                    val badgeLabel = if (p.deviceName.isNotBlank()) "${p.displayName} · ${p.deviceName}" else p.displayName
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
                        val normalizedPageTitle = if (page.title.trim().equals("Untitled", ignoreCase = true)) {
                            ""
                        } else {
                            page.title
                        }
                        var titleState by remember(page.id) { mutableStateOf(normalizedPageTitle) }
                        var lastSentTitle by remember(page.id) { mutableStateOf(normalizedPageTitle) }
                        LaunchedEffect(page.id, page.title) {
                            val external = if (page.title.trim().equals("Untitled", ignoreCase = true) && lastSentTitle.isEmpty()) {
                                ""
                            } else {
                                page.title
                            }
                            if (external != lastSentTitle && external != titleState) {
                                titleState = external
                                lastSentTitle = external
                            }
                        }
                        BasicTextField(
                            value = titleState,
                            onValueChange = {
                                if (!isReadOnly) {
                                    titleState = it
                                    lastSentTitle = it
                                    focusedBlockId = P2PConstants.TITLE_PRESENCE_BLOCK_ID
                                    onTitleChange(it)
                                    onBlockPresenceChanged(P2PConstants.TITLE_PRESENCE_BLOCK_ID, it.length)
                                }
                            },
                            readOnly = isReadOnly,
                            textStyle = TextStyle(
                                color = inkColor,
                                fontSize = if (!showEmbeddedCover) 26.sp else 30.sp,
                                lineHeight = if (!showEmbeddedCover) 31.sp else 36.sp,
                                letterSpacing = (-0.3).sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = fontFamily
                            ),
                            cursorBrush = SolidColor(pageAccentColor),
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (titlePeerRgb != null) {
                                        Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Color(titlePeerRgb.toComposeInt()).copy(alpha = 0.11f))
                                            .border(1.5.dp, Color(titlePeerRgb.toComposeInt()).copy(alpha = 0.78f), RoundedCornerShape(14.dp))
                                            .padding(horizontal = 10.dp, vertical = 4.dp)
                                    } else Modifier
                                )
                                .onFocusChanged {
                                    isEditorTextFocused = it.isFocused
                                    if (it.isFocused) {
                                        focusedBlockId = P2PConstants.TITLE_PRESENCE_BLOCK_ID
                                        onBlockPresenceChanged(P2PConstants.TITLE_PRESENCE_BLOCK_ID, titleState.length)
                                    } else if (focusedBlockId == P2PConstants.TITLE_PRESENCE_BLOCK_ID) {
                                        focusedBlockId = null
                                        onBlockPresenceChanged(null, 0)
                                    }
                                },
                            decorationBox = { inner ->
                                if (titleState.isEmpty()) {
                                    Text(
                                        text = untitledStr,
                                        fontSize = if (!showEmbeddedCover) 26.sp else 30.sp,
                                        lineHeight = if (!showEmbeddedCover) 31.sp else 36.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = secondaryInkColor.copy(alpha = 0.65f)
                                    )
                                }
                                inner()
                            }
                        )

                        // Canonical B5 metadata chips (Cover / Aura L0 / LAN P2P) — zero borders!
                        Spacer(Modifier.height(10.dp))
                        val coverLabel = remember(page.cover) {
                            ConceptACovers.resolveOrFallback(page.cover)?.slug
                                ?.replace('-', ' ')
                                ?.replaceFirstChar { it.uppercase() }
                        }
                        val auraLabel = when (auraMode) {
                            AuraMode.COVER -> stringResource(DsR.string.settings_aura_cover)
                            AuraMode.ACCENT -> stringResource(DsR.string.settings_aura_accent)
                            AuraMode.NEUTRAL -> stringResource(DsR.string.settings_aura_neutral)
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (coverLabel != null) {
                                val coverChipInt = remember { MutableInteractionSource() }
                                Box(
                                    modifier = Modifier
                                        .b5SpringPress(coverChipInt, pressedScale = 0.94f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(pageAccentColor.copy(alpha = if (isDark) 0.18f else 0.13f))
                                        .then(
                                            if (!isReadOnly) Modifier.clickable(
                                                interactionSource = coverChipInt,
                                                indication = null
                                            ) { showCoverSheet = true } else Modifier
                                        )
                                        .padding(horizontal = 9.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = coverLabel,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = pageAccentColor,
                                        maxLines = 1
                                    )
                                }
                            }
                            if (onCycleAuraMode != null) {
                                val auraChipInt = remember { MutableInteractionSource() }
                                Box(
                                    modifier = Modifier
                                        .b5SpringPress(auraChipInt, pressedScale = 0.94f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(pageElevatedCardColor)
                                        .clickable(
                                            interactionSource = auraChipInt,
                                            indication = null
                                        ) { onCycleAuraMode() }
                                        .padding(horizontal = 9.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = stringResource(DsR.string.b5_aura_chip_fmt, auraLabel),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = secondaryInkColor,
                                        maxLines = 1
                                    )
                                }
                            }
                            val p2pChipInt = remember { MutableInteractionSource() }
                            val p2pChipLabel = "• " + stringResource(DsR.string.nav_p2p)
                            Box(
                                modifier = Modifier
                                    .b5SpringPress(p2pChipInt, pressedScale = 0.94f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        if (isP2PActive) palette.successFill.copy(alpha = if (isDark) 0.18f else 0.14f)
                                        else palette.successFill.copy(alpha = if (isDark) 0.12f else 0.10f)
                                    )
                                    .clickable(
                                        interactionSource = p2pChipInt,
                                        indication = null
                                    ) { onOpenShareP2P() }
                                    .padding(horizontal = 9.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = p2pChipLabel,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.successFill,
                                    maxLines = 1
                                )
                            }
                        }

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
                        isFocused = focusedBlockId == block.id,
                        assetVersion = assetVersion,
                        sheetRgb = effectiveSheetRgb,
                        inkColor = inkColor,
                        secondaryInkColor = secondaryInkColor,
                        pageAccentColor = pageAccentColor,
                        onPageAccentColor = onPageAccentColor,
                        pageElevatedCardColor = pageElevatedCardColor,
                        pageCodeWellColor = pageCodeWellColor,
                        pageBorderColor = pageBorderColor,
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
                        onSlashTriggered = {
                            if (!isReadOnly) {
                                slashSourceBlockId = block.id
                                focusedBlockId = block.id
                                showBlockPicker = true
                            }
                        },
                        onTextChange = { newText, caretOffset ->
                            if (isReadOnly) return@BlockRowItem
                            focusedBlockId = block.id
                            onBlockTextChange(block.id, newText)
                            onBlockPresenceChanged(block.id, caretOffset)
                        },
                        onToggleTodo = { checked -> if (!isReadOnly) onBlockToggleTodo(block.id, checked) },
                        onUpdateProps = { props -> if (!isReadOnly) onUpdateBlockProps(block.id, props) },
                        onMoveUp = { if (!isReadOnly) onMoveBlock(block.id, true) },
                        onMoveDown = { if (!isReadOnly) onMoveBlock(block.id, false) },
                        onDelete = { if (!isReadOnly) onDeleteBlock(block.id) },
                        onOpenPageLink = onOpenPageLink,
                        resolveAssetFile = resolveAssetFile,
                        pagePalette = pagePalette,
                        stylusSettings = stylusSettings,
                        activeLanguageTag = activeLanguageTag,
                        languageModels = languageModels,
                        liveInkDoc = liveInkDocuments[block.id],
                        onUpdateStylusSettings = onUpdateStylusSettings,
                        onDownloadLanguageModel = onDownloadLanguageModel,
                        onUpdateInkDocument = { doc -> if (!isReadOnly) onUpdateInkDocument(block.id, doc) },
                        onExpandInkFullscreen = { liveDoc ->
                            fullscreenInkInitialDoc = liveDoc
                            fullscreenInkBlockId = block.id
                        },
                        onRecognizeInkBlock = { liveStrokes ->
                            val bcp = InkLanguageRegistry.resolveBcp47(
                                stylusSettings.recognitionLanguageTag,
                                activeLanguageTag
                            )
                            triggerInlineRecognition(block.id, liveStrokes, bcp)
                        }
                    )
                }

                if (showLiveInkStrip && !isReadOnly) {
                    item(key = "live_ink_strip") {
                        LiveInkToTextStrip(
                            pagePalette = pagePalette,
                            stylusSettings = stylusSettings,
                            activeLanguageTag = activeLanguageTag,
                            recognizer = recognizer,
                            onCommitText = { text ->
                                val lines = text.lines().filter { it.isNotBlank() }.map {
                                    RecognizedLine(text = it, words = emptyList(), suggestedBlockType = BlockType.PARAGRAPH)
                                }
                                if (lines.isNotEmpty()) {
                                    onConvertInkToTextBlocks(focusedBlockId ?: "", lines, false)
                                    lastLiveBlockId = blocks.lastOrNull()?.id
                                }
                            },
                            onUndoLastCommit = {
                                val target = blocks.lastOrNull()?.id
                                if (target != null) onDeleteBlock(target)
                                lastLiveBlockId = null
                            },
                            canUndoCommit = lastLiveBlockId != null,
                            onClose = { showLiveInkStrip = false }
                        )
                    }
                }

                if (!isReadOnly) {
                    item {
                        val addRowInt = remember { MutableInteractionSource() }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 14.dp)
                                .b5SpringPress(addRowInt, pressedScale = 0.98f)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(interactionSource = addRowInt, indication = null) {
                                    slashSourceBlockId = null
                                    showBlockPicker = true
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Outlined.Add,
                                contentDescription = null,
                                tint = secondaryInkColor.copy(alpha = 0.62f),
                                modifier = Modifier.size(17.dp)
                            )
                            Text(
                                text = stringResource(DsR.string.editor_add_block_prompt),
                                style = MaterialTheme.typography.bodyMedium,
                                color = secondaryInkColor.copy(alpha = 0.62f)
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
                        if (canUndo) {
                            FormattingBarIcon(
                                icon = Icons.AutoMirrored.Outlined.Undo,
                                contentDescription = stringResource(DsR.string.action_undo),
                                onClick = onUndo
                            )
                        }
                        if (canRedo) {
                            FormattingBarIcon(
                                icon = Icons.AutoMirrored.Outlined.Redo,
                                contentDescription = stringResource(DsR.string.action_redo),
                                onClick = onRedo
                            )
                        }
                        FormattingBarIcon(
                            icon = Icons.Outlined.AddCircleOutline,
                            contentDescription = stringResource(DsR.string.editor_insert_block),
                            onClick = {
                                slashSourceBlockId = null
                                showBlockPicker = true
                            }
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
                            contentDescription = stringResource(DsR.string.block_ink),
                            onClick = { onAddBlock(BlockType.INK, focusedBlockId) }
                        )
                    }
                }
            }
        }
    }

    // Slash / `+` Block Inserter Bottom Sheet (supports /рукопись, /рисунок, /ink, /draw & saved ink library)
    if (showBlockPicker && !isReadOnly) {
        data class SlashBlockOption(
            val type: BlockType?,
            val icon: ImageVector,
            val label: String,
            val keywords: String,
            val isInkLibrary: Boolean = false
        )
        val blockOptions = listOf(
            SlashBlockOption(BlockType.INK, Icons.Outlined.Draw, stringResource(DsR.string.block_ink), "ink draw sketch рукопись рисунок стилус перо"),
            SlashBlockOption(null, Icons.Outlined.CollectionsBookmark, stringResource(DsR.string.block_ink_insert_existing), "ink library sketch вставить рукопись набросок", isInkLibrary = true),
            SlashBlockOption(BlockType.PARAGRAPH, Icons.AutoMirrored.Outlined.Notes, stringResource(DsR.string.block_text), "text paragraph текст"),
            SlashBlockOption(BlockType.HEADING_1, Icons.Outlined.Title, stringResource(DsR.string.block_h1), "h1 heading заголовок"),
            SlashBlockOption(BlockType.HEADING_2, Icons.Outlined.Title, stringResource(DsR.string.block_h2), "h2 heading заголовок"),
            SlashBlockOption(BlockType.HEADING_3, Icons.Outlined.Title, stringResource(DsR.string.block_h3), "h3 heading заголовок"),
            SlashBlockOption(BlockType.TODO, Icons.Outlined.CheckBox, stringResource(DsR.string.block_todo), "todo checkbox чекбокс список задач"),
            SlashBlockOption(BlockType.BULLETED, Icons.AutoMirrored.Outlined.FormatListBulleted, stringResource(DsR.string.block_bulleted), "bullet list список"),
            SlashBlockOption(BlockType.NUMBERED, Icons.Outlined.FormatListNumbered, stringResource(DsR.string.block_numbered), "numbered list нумерованный"),
            SlashBlockOption(BlockType.TOGGLE, Icons.Outlined.UnfoldMore, stringResource(DsR.string.block_toggle), "toggle раскрывающийся"),
            SlashBlockOption(BlockType.CALLOUT, Icons.Outlined.Lightbulb, stringResource(DsR.string.block_callout), "callout выноска"),
            SlashBlockOption(BlockType.QUOTE, Icons.Outlined.FormatQuote, stringResource(DsR.string.block_quote), "quote цитата"),
            SlashBlockOption(BlockType.CODE, Icons.Outlined.Code, stringResource(DsR.string.block_code), "code код"),
            SlashBlockOption(BlockType.EQUATION, Icons.Outlined.Functions, stringResource(DsR.string.block_equation), "equation math формула"),
            SlashBlockOption(BlockType.DIVIDER, Icons.Outlined.HorizontalRule, stringResource(DsR.string.block_divider), "divider линия разделитель")
        )
        var slashQuery by remember { mutableStateOf("") }
        val filteredOptions = remember(slashQuery, blockOptions) {
            val q = slashQuery.trim().trimStart('/').lowercase()
            if (q.isEmpty()) blockOptions
            else blockOptions.filter {
                it.label.lowercase().contains(q) || it.keywords.contains(q)
            }
        }
        val blockPickerSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = {
                slashSourceBlockId = null
                showBlockPicker = false
            },
            sheetState = blockPickerSheetState,
            containerColor = palette.elevatedMenuSurface,
            contentColor = palette.inkPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    text = stringResource(DsR.string.editor_insert_block),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = palette.inkPrimary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                )
                OutlinedTextField(
                    value = slashQuery,
                    onValueChange = { slashQuery = it },
                    placeholder = { Text(stringResource(DsR.string.editor_slash_filter_hint)) },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = skaldaOutlinedTextFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 6.dp)
                )
                LazyColumn(
                    modifier = Modifier.heightIn(max = 420.dp),
                    contentPadding = PaddingValues(bottom = navBarsBottom + 20.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    itemsIndexed(filteredOptions) { _, opt ->
                        val slashRowRadius = concentricInnerRadius(28.dp, 12.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(RoundedCornerShape(slashRowRadius))
                                .clickable {
                                    val srcId = slashSourceBlockId
                                    slashSourceBlockId = null
                                    showBlockPicker = false
                                    if (opt.isInkLibrary) {
                                        showInkLibrarySheet = true
                                    } else if (opt.type != null) {
                                        if (srcId != null) {
                                            onConvertBlockType(srcId, opt.type)
                                        } else {
                                            onAddBlock(opt.type, focusedBlockId)
                                        }
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Icon(opt.icon, contentDescription = null, tint = palette.accentText)
                            Text(
                                text = opt.label,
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

    if (showInkLibrarySheet && !isReadOnly) {
        InkLibraryPickerSheet(
            items = savedInkLibrary,
            resolveAssetFile = resolveAssetFile,
            onInsertItem = { item, asRef ->
                onInsertExistingInkBlock(item.blockId, asRef, focusedBlockId)
            },
            onDismiss = { showInkLibrarySheet = false }
        )
    }

    if (showPageActionsSheet) {
        val actionsSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showPageActionsSheet = false },
            sheetState = actionsSheetState,
            containerColor = palette.elevatedMenuSurface,
            contentColor = palette.inkPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = stringResource(DsR.string.editor_more_actions),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = palette.inkPrimary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                )
                if (!isReadOnly && (canUndo || canRedo)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SkaldaTonalButton(
                            text = stringResource(DsR.string.action_undo),
                            icon = Icons.AutoMirrored.Outlined.Undo,
                            enabled = canUndo,
                            onClick = { showPageActionsSheet = false; onUndo() },
                            modifier = Modifier.weight(1f)
                        )
                        SkaldaTonalButton(
                            text = stringResource(DsR.string.action_redo),
                            icon = Icons.AutoMirrored.Outlined.Redo,
                            enabled = canRedo,
                            onClick = { showPageActionsSheet = false; onRedo() },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                val actionRows: List<Triple<ImageVector, String, () -> Unit>> = buildList {
                    add(Triple(Icons.Outlined.IosShare, stringResource(DsR.string.editor_share)) {
                        showPageActionsSheet = false; onOpenShareP2P()
                    })
                    if (!isReadOnly) {
                        add(Triple(Icons.Outlined.Image, stringResource(DsR.string.editor_cover_picker_title)) {
                            showPageActionsSheet = false; showCoverSheet = true
                        })
                        add(Triple(Icons.Outlined.Palette, stringResource(DsR.string.editor_page_style_title)) {
                            showPageActionsSheet = false; showStyleSheet = true
                        })
                        add(Triple(Icons.Outlined.Draw, stringResource(DsR.string.ink_live_strip_title)) {
                            showPageActionsSheet = false; showLiveInkStrip = !showLiveInkStrip
                        })
                    }
                    add(Triple(Icons.Outlined.ChatBubbleOutline, stringResource(DsR.string.editor_comments)) {
                        showPageActionsSheet = false; showCommentsSheet = true
                    })
                    add(Triple(Icons.Outlined.History, stringResource(DsR.string.editor_history)) {
                        showPageActionsSheet = false; showHistorySheet = true
                    })
                }
                OneUiSquircleIsland(
                    containerColor = palette.cardSurface,
                    contentPadding = PaddingValues(vertical = 4.dp)
                ) {
                    actionRows.forEachIndexed { i, (ic, label, act) ->
                        if (i > 0) OneUiIslandDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 50.dp)
                                .clickable(onClick = act)
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Icon(ic, contentDescription = null, tint = palette.accentText, modifier = Modifier.size(20.dp))
                            Text(label, style = MaterialTheme.typography.bodyLarge, color = palette.inkPrimary)
                        }
                    }
                    if (!isReadOnly && remoteMeta == null) {
                        OneUiIslandDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 50.dp)
                                .clickable { showPageActionsSheet = false; onDeletePage() }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = palette.dangerText, modifier = Modifier.size(20.dp))
                            Text(stringResource(DsR.string.action_delete_page), style = MaterialTheme.typography.bodyLarge, color = palette.dangerText)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }

    inlineRecognitionOutput?.let { out ->
        val targetBlockId = inlineRecognitionTargetBlockId
        InkRecognitionPreviewSheet(
            output = out,
            languageModels = languageModels,
            isRecognizing = isInlineRecognizing,
            onSelectLanguage = { bcp ->
                onUpdateStylusSettings(stylusSettings.copy(recognitionLanguageTag = bcp))
            },
            onDownloadLanguage = { tag ->
                onDownloadLanguageModel(tag)
            },
            onRetryRecognize = { langBcp ->
                if (targetBlockId != null) {
                    val liveStrokes = liveInkDocuments[targetBlockId]?.strokes?.takeIf { it.isNotEmpty() }
                        ?: inlineRecognitionStrokes
                    triggerInlineRecognition(targetBlockId, liveStrokes, langBcp)
                }
            },
            onReplaceWithBlocks = { lines ->
                if (targetBlockId != null) onConvertInkToTextBlocks(targetBlockId, lines, true)
                inlineRecognitionOutput = null
                inlineRecognitionTargetBlockId = null
                inlineRecognitionStrokes = emptyList()
            },
            onInsertBelow = { lines ->
                if (targetBlockId != null) onConvertInkToTextBlocks(targetBlockId, lines, false)
                inlineRecognitionOutput = null
                inlineRecognitionTargetBlockId = null
                inlineRecognitionStrokes = emptyList()
            },
            onDismiss = {
                inlineRecognitionOutput = null
                inlineRecognitionTargetBlockId = null
                inlineRecognitionStrokes = emptyList()
            }
        )
    }

    // Fullscreen expansion overlay for any embedded Ink Field (Mode B -> Fullscreen -> Instant Return)
    fullscreenInkBlockId?.let { targetId ->
        androidx.activity.compose.BackHandler {
            fullscreenInkBlockId = null
            fullscreenInkInitialDoc = null
        }
        val targetBlock = blocks.firstOrNull { it.id == targetId }
        if (targetBlock != null) {
            val decoded = remember(targetBlock.id, targetBlock.propsJson) {
                InkDocumentSerializer.decode(targetBlock.propsJson)
            }
            val liveFromMain = liveInkDocuments[targetId]
            val doc = listOfNotNull(fullscreenInkInitialDoc, liveFromMain, decoded)
                .maxByOrNull { it.revision } ?: decoded
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = sheetBgColor
            ) {
                InkCanvasScreen(
                    page = page,
                    inkDocument = doc,
                    stylusSettings = stylusSettings,
                    activeLanguageTag = activeLanguageTag,
                    languageModels = languageModels,
                    paperTextureEnabled = paperTextureEnabled,
                    readOnly = isReadOnly,
                    hasFloatingBottomBar = false,
                    recognizer = recognizer,
                    onTitleChange = onTitleChange,
                    onDocumentChanged = { updated ->
                        fullscreenInkInitialDoc = updated
                        onUpdateInkDocument(targetId, updated)
                    },
                    onUpdateStylusSettings = onUpdateStylusSettings,
                    onDownloadLanguageModel = onDownloadLanguageModel,
                    onDeleteLanguageModel = onDeleteLanguageModel,
                    onConvertToTextBlocks = { lines, replace ->
                        onConvertInkToTextBlocks(targetId, lines, replace)
                        if (replace) {
                            fullscreenInkBlockId = null
                            fullscreenInkInitialDoc = null
                        }
                    },
                    onOpenShareP2P = onOpenShareP2P,
                    onToggleFavorite = onToggleFavorite,
                    onCloseFullscreen = {
                        fullscreenInkBlockId = null
                        fullscreenInkInitialDoc = null
                    }
                )
            }
        }
    }

    // Page Icon & Page Background Color Picker Sheet (BUG-12)
    if (showStyleSheet && !isReadOnly) {
        val styleSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showStyleSheet = false },
            sheetState = styleSheetState,
            containerColor = palette.elevatedMenuSurface,
            contentColor = palette.inkPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = stringResource(DsR.string.editor_page_style_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = palette.inkPrimary
                )
                Text(
                    text = stringResource(DsR.string.editor_pick_icon),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.inkSecondary
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PAGE_ICON_CHOICES.chunked(6).forEach { rowIcons ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            rowIcons.forEach { emoji ->
                                val selected = page.icon == emoji
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (selected) palette.accentContainer else palette.tonalSurface)
                                        .clickable {
                                            onUpdatePageIcon(emoji)
                                            showStyleSheet = false
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(text = emoji, fontSize = 22.sp)
                                }
                            }
                        }
                    }
                }

                Text(
                    text = stringResource(DsR.string.editor_page_color),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.inkSecondary
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val normalizedBg = PageColors.normalize(page.background)
                    SkaldaSelectablePill(
                        text = stringResource(DsR.string.editor_color_default),
                        selected = normalizedBg == null,
                        cornerRadius = concentricInnerRadius(28.dp, 14.dp),
                        onClick = {
                            onUpdatePageBackground(null)
                            showStyleSheet = false
                        }
                    )
                    PageColors.Presets.forEach { preset ->
                        val adapted = PageColors.adapt(preset.key, isDark) ?: PageColors.defaultPalette(isDark)
                        val swatchRgb = adapted.background
                        val isSelected = normalizedBg.equals(preset.key, ignoreCase = true) ||
                            normalizedBg.equals(preset.seed.toHex(), ignoreCase = true)
                        val checkInk = AdaptiveContrastEngine.selectBestInk(swatchRgb)
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(Color(swatchRgb.toComposeInt()))
                                .border(
                                    width = if (isSelected) 2.5.dp else 1.dp,
                                    color = if (isSelected) palette.accentFill else Color(adapted.borderTint.toComposeInt()).copy(alpha = 0.25f),
                                    shape = CircleShape
                                )
                                .clickable {
                                    onUpdatePageBackground(preset.key)
                                    showStyleSheet = false
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (isSelected) {
                                Icon(
                                    Icons.Outlined.Check,
                                    contentDescription = null,
                                    tint = Color(checkInk.toComposeInt()),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Cover Picker Sheet: Upload Photo / Gradient / Solid Color / Remove Cover (BUG-12)
    if (showCoverSheet && !isReadOnly) {
        val coverSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showCoverSheet = false },
            sheetState = coverSheetState,
            containerColor = palette.elevatedMenuSurface,
            contentColor = palette.inkPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = stringResource(DsR.string.editor_cover_picker_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = palette.inkPrimary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SkaldaPrimaryButton(
                        text = stringResource(DsR.string.editor_cover_upload_photo),
                        icon = Icons.Outlined.PhotoLibrary,
                        onClick = {
                            showCoverSheet = false
                            onPickCoverPhoto()
                        },
                        modifier = Modifier.weight(1f)
                    )
                    if (!page.cover.isNullOrBlank()) {
                        SkaldaTonalButton(
                            text = stringResource(DsR.string.editor_cover_remove),
                            onClick = {
                                onUpdatePageCover(null)
                                showCoverSheet = false
                            }
                        )
                    }
                }
                var selectedCoverCategory by remember { mutableStateOf(ConceptACoverCategory.LANDSCAPES) }
                Text(
                    text = stringResource(DsR.string.editor_cover_art_gallery),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.inkSecondary
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val cats = listOf(
                        ConceptACoverCategory.LANDSCAPES to stringResource(DsR.string.cover_cat_landscapes),
                        ConceptACoverCategory.PAPER to stringResource(DsR.string.cover_cat_paper),
                        ConceptACoverCategory.FOREST_BERRY to stringResource(DsR.string.cover_cat_forest_berry),
                        ConceptACoverCategory.GEOMETRY to stringResource(DsR.string.cover_cat_geometry)
                    )
                    cats.forEach { (cat, label) ->
                        SkaldaSelectablePill(
                            text = label,
                            selected = selectedCoverCategory == cat,
                            cornerRadius = 14.dp,
                            onClick = { selectedCoverCategory = cat }
                        )
                    }
                }
                val categoryCovers = remember(selectedCoverCategory) {
                    ConceptACovers.byCategory(selectedCoverCategory)
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    categoryCovers.forEach { def ->
                        val isSelected = page.cover.equals(def.id, ignoreCase = true)
                        val thumbBmp = rememberConceptACoverBitmap(def, width = 176, height = 104)
                        Box(
                            modifier = Modifier
                                .size(width = 96.dp, height = 58.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            Color(def.top.toComposeInt()),
                                            Color(def.mid.toComposeInt()),
                                            Color(def.bottom.toComposeInt())
                                        )
                                    )
                                )
                                .border(
                                    width = if (isSelected) 2.5.dp else 1.dp,
                                    color = if (isSelected) palette.accentFill else palette.borderSubtle,
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .clickable {
                                    onUpdatePageCover(def.id)
                                    showCoverSheet = false
                                }
                        ) {
                            if (thumbBmp != null) {
                                Image(
                                    bitmap = thumbBmp.asImageBitmap(),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            if (isSelected) {
                                val checkInk = AdaptiveContrastEngine.selectBestInk(def.mid)
                                Icon(
                                    Icons.Outlined.Check,
                                    contentDescription = null,
                                    tint = Color(checkInk.toComposeInt()),
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .size(20.dp)
                                )
                            }
                        }
                    }
                }
                Text(
                    text = stringResource(DsR.string.editor_cover_solid_colors),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.inkSecondary
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ConceptATokens.Accents.forEach { preset ->
                        val pRgb = preset.fillForTheme(isDark)
                        val spec = "color:${pRgb.toHex()}"
                        val altSpec = "color:${preset.lightFill.toHex()}"
                        val isSelected = page.cover.equals(spec, ignoreCase = true) ||
                            page.cover.equals(altSpec, ignoreCase = true)
                        val checkInk = preset.onAccentForTheme(isDark)
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(Color(pRgb.toComposeInt()))
                                .border(
                                    width = if (isSelected) 2.5.dp else 1.dp,
                                    color = if (isSelected) palette.inkPrimary else palette.borderSubtle,
                                    shape = CircleShape
                                )
                                .clickable {
                                    onUpdatePageCover(spec)
                                    showCoverSheet = false
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (isSelected) {
                                Icon(
                                    Icons.Outlined.Check,
                                    contentDescription = null,
                                    tint = Color(checkInk.toComposeInt()),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Live Presence Sheet
    if (showPresenceSheet) {
        val presenceSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showPresenceSheet = false },
            sheetState = presenceSheetState,
            containerColor = palette.elevatedMenuSurface,
            contentColor = palette.inkPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(DsR.string.editor_participants_count_fmt, presencePeers.size),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = palette.inkPrimary
                )
                presencePeers.forEach { peer ->
                    val bg = ConceptATokens.resolvePresenceColor(peer.baseColorHex, effectiveSheetRgb, isDark)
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
        val commentsSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showCommentsSheet = false },
            sheetState = commentsSheetState,
            containerColor = palette.elevatedMenuSurface,
            contentColor = palette.inkPrimary
        ) {
            var commentInput by remember { mutableStateOf("") }
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 20.dp)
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
                if (!isReadOnly) Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = commentInput,
                        onValueChange = { commentInput = it },
                        placeholder = { Text(stringResource(DsR.string.editor_comment_placeholder)) },
                        shape = RoundedCornerShape(concentricInnerRadius(28.dp, 14.dp)),
                        colors = skaldaOutlinedTextFieldColors(),
                        modifier = Modifier.weight(1f)
                    )
                    SkaldaPrimaryButton(
                        text = stringResource(DsR.string.common_post),
                        onClick = {
                            val targetBlock = focusedBlockId?.takeUnless { it == P2PConstants.TITLE_PRESENCE_BLOCK_ID }
                                ?: blocks.firstOrNull()?.id
                                ?: page.id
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
        val historySheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showHistorySheet = false },
            sheetState = historySheetState,
            containerColor = palette.elevatedMenuSurface,
            contentColor = palette.inkPrimary
        ) {
            Column(
                modifier = Modifier
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                Text(
                    text = stringResource(DsR.string.editor_history_count_fmt, revisions.size),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = palette.inkPrimary
                )
                Spacer(Modifier.height(12.dp))
                LazyColumn(
                    modifier = Modifier.heightIn(max = 360.dp),
                    contentPadding = PaddingValues(bottom = navBarsBottom + 20.dp)
                ) {
                    itemsIndexed(revisions) { _, rev ->
                        val actionStr = when (rev.action) {
                            RevisionAction.CREATED -> stringResource(DsR.string.rev_action_created)
                            RevisionAction.UPDATED -> stringResource(DsR.string.rev_action_updated)
                            RevisionAction.MOVED -> stringResource(DsR.string.rev_action_moved)
                            RevisionAction.DELETED -> stringResource(DsR.string.rev_action_deleted)
                            RevisionAction.PROPERTY_CHANGED -> stringResource(DsR.string.rev_action_property)
                            RevisionAction.COMMENTED -> stringResource(DsR.string.rev_action_commented)
                        }
                        val canRestoreRev = !isReadOnly && (
                            rev.action == RevisionAction.UPDATED ||
                                rev.action == RevisionAction.DELETED ||
                                rev.action == RevisionAction.PROPERTY_CHANGED
                            )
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
                                if (canRestoreRev) {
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
            .size(width = 40.dp, height = 48.dp)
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
private val conceptACoverBitmapCache = java.util.concurrent.ConcurrentHashMap<String, Bitmap>()

@Composable
private fun rememberConceptACoverBitmap(def: ConceptACoverDef?, width: Int, height: Int): Bitmap? {
    val cacheKey = def?.let { "${it.slug}_${width}x${height}" }
    val cached = cacheKey?.let { conceptACoverBitmapCache[it] }
    val state by produceState<Bitmap?>(initialValue = cached, cacheKey) {
        if (def == null || cacheKey == null) {
            value = null
            return@produceState
        }
        conceptACoverBitmapCache[cacheKey]?.let {
            value = it
            return@produceState
        }
        val rendered = withContext(Dispatchers.Default) {
            val pixels = ConceptACovers.renderArgb(def, width, height)
            Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        }
        if (conceptACoverBitmapCache.size > 48) conceptACoverBitmapCache.clear()
        conceptACoverBitmapCache[cacheKey] = rendered
        value = rendered
    }
    return state
}

@Composable
private fun CoverWithSheetCap(
    cover: String?,
    coverFile: File?,
    assetVersion: Int,
    sheetColor: Color,
    themeHue: Double,
    isDark: Boolean,
    readOnly: Boolean,
    onPickCover: () -> Unit
) {
    val coverBitmap = rememberSampledBitmap(coverFile, assetVersion, reqWidth = 1440, reqHeight = 540)
    val conceptACoverDef = remember(cover) {
        if (cover?.startsWith("color:") == true || cover?.startsWith("asset:") == true) null
        else ConceptACovers.resolveOrFallback(cover)
    }
    val proceduralCoverBitmap = rememberConceptACoverBitmap(conceptACoverDef, width = 720, height = 220)

    val brush = remember(cover, conceptACoverDef, themeHue, isDark) {
        when {
            cover?.startsWith("color:") == true -> {
                val rgb = Rgb.fromHex(cover.removePrefix("color:")) ?: Rgb(59, 130, 246)
                SolidColor(Color(rgb.toComposeInt()))
            }
            conceptACoverDef != null -> {
                Brush.verticalGradient(
                    listOf(
                        Color(conceptACoverDef.top.toComposeInt()),
                        Color(conceptACoverDef.mid.toComposeInt()),
                        Color(conceptACoverDef.bottom.toComposeInt())
                    )
                )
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

    val pillBg = ConceptATokens.Dark.windowBackdrop
    val pillInk = ConceptATokens.Dark.inkPrimary
    val pillRadius = concentricInnerRadius(24.dp, 10.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(162.dp)
    ) {
        val displayBmp = coverBitmap ?: proceduralCoverBitmap
        if (displayBmp != null) {
            Image(
                bitmap = displayBmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (!readOnly) Modifier.clickable(onClick = onPickCover) else Modifier)
            )
            // Protective bottom gradient scrim on photos so action pill always clears >= 4.5:1
            if (coverBitmap != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(74.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color(pillBg.toComposeInt()).copy(alpha = 0.42f))
                            )
                        )
                )
            }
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
                shape = RoundedCornerShape(pillRadius),
                color = Color(pillBg.toComposeInt()).copy(alpha = 0.84f),
                border = BorderStroke(1.dp, Color(pillInk.toComposeInt()).copy(alpha = 0.16f)),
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
    containerColor: Color,
    borderColor: Color,
    inkColor: Color,
    accentColor: Color,
    onSaveLocalCopy: () -> Unit,
    onDisconnect: () -> Unit
) {
    val palette = LocalSkaldaPalette.current
    val bannerOuterRadius = 24.dp
    val bannerInnerRadius = concentricInnerRadius(bannerOuterRadius, 12.dp)
    val pillBg = when (meta.status) {
        RemoteSectionStatus.ONLINE -> if (meta.accessLevel == ShareAccessLevel.EDIT) palette.tokens.successFill else palette.tokens.syncedFill
        RemoteSectionStatus.RECONNECTING -> palette.tokens.warningFill
        RemoteSectionStatus.OFFLINE -> palette.tokens.offlineFill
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
            top = if (hasCoverAbove) 8.dp else 14.dp,
            bottom = 4.dp
        ),
        containerColor = containerColor,
        cornerRadius = bannerOuterRadius,
        border = BorderStroke(1.dp, borderColor),
        contentPadding = PaddingValues(12.dp)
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
                        tint = accentColor,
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
                        color = inkColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(bannerInnerRadius),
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
                    cornerRadius = bannerInnerRadius,
                    onClick = onSaveLocalCopy,
                    modifier = Modifier.weight(1f)
                )
                SkaldaTonalButton(
                    text = stringResource(DsR.string.p2p_disconnect),
                    cornerRadius = bannerInnerRadius,
                    onClick = onDisconnect
                )
            }
        }
    }
}

@Composable
private fun PresenceAvatarStack(
    peers: List<PeerPresenceState>,
    sheetRgb: Rgb,
    isDark: Boolean,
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
            val bg = ConceptATokens.resolvePresenceColor(p.baseColorHex, sheetRgb, isDark)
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
    isFocused: Boolean = false,
    assetVersion: Int,
    sheetRgb: Rgb,
    inkColor: Color,
    secondaryInkColor: Color,
    pageAccentColor: Color,
    onPageAccentColor: Color,
    pageElevatedCardColor: Color,
    pageCodeWellColor: Color,
    pageBorderColor: Color,
    fontFamily: FontFamily,
    readOnly: Boolean,
    activePeersOnBlock: List<PeerPresenceState>,
    onFocusChanged: (Boolean, Int) -> Unit,
    onCaretChanged: (Int) -> Unit,
    onSlashTriggered: () -> Unit,
    onTextChange: (String, Int) -> Unit,
    onToggleTodo: (Boolean) -> Unit,
    onUpdateProps: (String) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
    onOpenPageLink: (String) -> Unit,
    resolveAssetFile: (String) -> File? = { null },
    pagePalette: PagePalette = PageColors.defaultPalette(false),
    stylusSettings: StylusSettings = StylusSettings(),
    activeLanguageTag: String = "en-US",
    languageModels: List<InkLanguageModelInfo> = emptyList(),
    liveInkDoc: InkDocument? = null,
    onUpdateStylusSettings: (StylusSettings) -> Unit = {},
    onDownloadLanguageModel: (String) -> Unit = {},
    onUpdateInkDocument: (InkDocument) -> Unit = {},
    onExpandInkFullscreen: (InkDocument) -> Unit = {},
    onRecognizeInkBlock: (List<InkStroke>) -> Unit = {}
) {
    val palette = LocalSkaldaPalette.current
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    var tfv by remember(block.id) {
        mutableStateOf(TextFieldValue(block.plainText, TextRange(block.plainText.length)))
    }
    var lastSentText by remember(block.id) { mutableStateOf(block.plainText) }
    // Only overwrite local tfv when an external change (CRDT / Undo / Locale) updates block.plainText,
    // never when a stale snapshot echoes back during rapid local typing.
    LaunchedEffect(block.plainText) {
        if (block.plainText != lastSentText && block.plainText != tfv.text) {
            val safeSel = tfv.selection.end.coerceIn(0, block.plainText.length)
            tfv = TextFieldValue(block.plainText, TextRange(safeSel))
            lastSentText = block.plainText
        }
    }
    val handleValueChange: (TextFieldValue) -> Unit = { next ->
        if (!readOnly) {
            val prevText = tfv.text
            val prevSel = tfv.selection
            if (prevText.isEmpty() && next.text == "/") {
                // Consume "/" immediately so it never gets stuck inside the block after picking from the slash sheet
                tfv = TextFieldValue("", TextRange(0))
                lastSentText = ""
                onSlashTriggered()
            } else {
                tfv = next
                val caret = next.selection.end.coerceAtLeast(0)
                if (next.text != prevText) {
                    lastSentText = next.text
                    onTextChange(next.text, caret)
                } else if (next.selection != prevSel) {
                    onCaretChanged(caret)
                }
            }
        }
    }
    var toggleOpen by remember { mutableStateOf(false) }

    val primaryPeer = activePeersOnBlock.firstOrNull()
    val peerRgb = primaryPeer?.let { ConceptATokens.resolvePresenceColor(it.baseColorHex, sheetRgb, palette.isDark) }
    val peerColor = peerRgb?.let { Color(it.toComposeInt()) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = peerColor?.copy(alpha = 0.11f) ?: Color.Transparent,
        border = peerColor?.let { BorderStroke(1.5.dp, it.copy(alpha = 0.80f)) },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            if (peerColor != null) {
                Box(
                    modifier = Modifier
                        .width(4.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp))
                        .background(peerColor)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                if (activePeersOnBlock.isNotEmpty()) {
                    Row(
                        modifier = Modifier.padding(start = 4.dp, top = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        activePeersOnBlock.forEach { p ->
                            val bg = ConceptATokens.resolvePresenceColor(p.baseColorHex, sheetRgb, palette.isDark)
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

                var showBlockMenu by remember { mutableStateOf(false) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {

                    when (block.type) {
                        BlockType.DIVIDER -> {
                            HorizontalDivider(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = 14.dp, horizontal = 8.dp),
                                color = pageBorderColor
                            )
                        }
                        BlockType.IMAGE -> {
                            val assetHash = remember(block.propsJson, block.plainText) {
                                blockAssetHashRegex.find(block.propsJson)?.groupValues?.get(1)?.lowercase()
                                    ?: blockAssetHashRegex.find(block.plainText)?.groupValues?.get(1)?.lowercase()
                            }
                            val assetFile = remember(assetHash, assetVersion) {
                                assetHash?.let(resolveAssetFile)
                            }
                            val bmp = rememberSampledBitmap(assetFile, assetVersion, reqWidth = 1280, reqHeight = 960)
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = pageElevatedCardColor,
                                border = BorderStroke(1.dp, pageBorderColor),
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
                                            tint = pageAccentColor,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Text(
                                            text = block.plainText.ifBlank { stringResource(DsR.string.editor_change_cover) },
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = secondaryInkColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                        BlockType.INK, BlockType.SKETCH -> {
                            val parsedDoc = remember(block.id, block.propsJson) {
                                InkDocumentSerializer.decode(block.propsJson)
                            }
                            val effectiveDoc = if (liveInkDoc != null && liveInkDoc.revision >= parsedDoc.revision) {
                                liveInkDoc
                            } else {
                                parsedDoc
                            }
                            InlineInkBlockView(
                                blockId = block.id,
                                inkDocument = effectiveDoc,
                                pagePalette = pagePalette,
                                stylusSettings = stylusSettings,
                                activeLanguageTag = activeLanguageTag,
                                languageModels = languageModels,
                                readOnly = readOnly,
                                onDocumentChanged = onUpdateInkDocument,
                                onUpdateStylusSettings = onUpdateStylusSettings,
                                onDownloadLanguageModel = onDownloadLanguageModel,
                                onExpandFullscreen = onExpandInkFullscreen,
                                onRecognizeBlock = onRecognizeInkBlock,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        BlockType.CODE -> {
                            val codeOuterRadius = 18.dp
                            val codeCopyRadius = concentricInnerRadius(codeOuterRadius, 10.dp)
                            Surface(
                                shape = RoundedCornerShape(codeOuterRadius),
                                color = pageCodeWellColor,
                                border = BorderStroke(1.dp, pageBorderColor),
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = stringResource(DsR.string.block_code),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = secondaryInkColor,
                                            modifier = Modifier.padding(start = 4.dp)
                                        )
                                        Box(
                                            modifier = Modifier
                                                .size(40.dp)
                                                .clip(RoundedCornerShape(codeCopyRadius))
                                                .clickable {
                                                    context.getSystemService(ClipboardManager::class.java)
                                                        ?.setPrimaryClip(ClipData.newPlainText("code", tfv.text))
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                Icons.Outlined.ContentCopy,
                                                contentDescription = stringResource(DsR.string.editor_copy_code),
                                                tint = inkColor,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                    BasicTextField(
                                        value = tfv,
                                        onValueChange = handleValueChange,
                                        readOnly = readOnly,
                                        textStyle = TextStyle(
                                            color = inkColor,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 14.sp,
                                            lineHeight = 20.sp
                                        ),
                                        cursorBrush = SolidColor(pageAccentColor),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 4.dp, vertical = 2.dp)
                                            .onFocusChanged { onFocusChanged(it.isFocused, tfv.selection.end.coerceAtLeast(0)) }
                                    )
                                }
                            }
                        }
                        BlockType.CALLOUT -> {
                            // Canonical B5 callout: translucent accent wash over paper + 3dp left accent bar + hairline tint rim
                            val calloutShape = RoundedCornerShape(14.dp)
                            val calloutBg = pageAccentColor.copy(alpha = if (palette.isDark) 0.11f else 0.09f)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = 5.dp)
                                    .clip(calloutShape)
                                    .background(calloutBg)
                                    .border(0.75.dp, pageAccentColor.copy(alpha = if (palette.isDark) 0.16f else 0.12f), calloutShape)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(IntrinsicSize.Min),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(3.dp)
                                            .fillMaxHeight()
                                            .background(pageAccentColor)
                                    )
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(horizontal = 12.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.Top,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Lightbulb,
                                            contentDescription = null,
                                            tint = pageAccentColor,
                                            modifier = Modifier
                                                .padding(top = 2.dp)
                                                .size(17.dp)
                                        )
                                        BasicTextField(
                                            value = tfv,
                                            onValueChange = handleValueChange,
                                            readOnly = readOnly,
                                            textStyle = TextStyle(
                                                color = inkColor,
                                                fontFamily = fontFamily,
                                                fontSize = 13.5.sp,
                                                lineHeight = 20.sp
                                            ),
                                            cursorBrush = SolidColor(pageAccentColor),
                                            modifier = Modifier
                                                .weight(1f)
                                                .onFocusChanged { onFocusChanged(it.isFocused, tfv.selection.end.coerceAtLeast(0)) }
                                        )
                                    }
                                }
                            }
                        }
                        BlockType.TODO -> {
                            val checked = block.propsJson.contains("\"checked\":true")
                            val checkInt = remember(block.id) { MutableInteractionSource() }
                            val boxFill by animateColorAsState(
                                targetValue = if (checked) pageAccentColor else pageElevatedCardColor,
                                animationSpec = tween(180),
                                label = "todoFill"
                            )
                            val boxBorder by animateColorAsState(
                                targetValue = if (checked) pageAccentColor else inkColor.copy(alpha = 0.26f),
                                animationSpec = tween(180),
                                label = "todoBorder"
                            )
                            val checkScale by animateFloatAsState(
                                targetValue = if (checked) 1.04f else 0.96f,
                                animationSpec = spring(dampingRatio = 0.55f, stiffness = 500f),
                                label = "todoScale"
                            )
                            val textInk by animateColorAsState(
                                targetValue = if (checked) secondaryInkColor else inkColor,
                                animationSpec = tween(180),
                                label = "todoInk"
                            )
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .padding(top = 1.dp)
                                        .size(19.dp)
                                        .graphicsLayer {
                                            scaleX = checkScale
                                            scaleY = checkScale
                                        }
                                        .b5SpringPress(checkInt, pressedScale = 0.85f)
                                        .then(
                                            if (checked) Modifier.skaldaColoredGlow(
                                                glowColor = pageAccentColor,
                                                cornerRadius = 6.dp,
                                                offsetY = 3.dp,
                                                blurRadius = 8.dp,
                                                alpha = 0.36f
                                            ) else Modifier
                                        )
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(boxFill)
                                        .border(1.4.dp, boxBorder, RoundedCornerShape(6.dp))
                                        .clickable(
                                            enabled = !readOnly,
                                            interactionSource = checkInt,
                                            indication = null
                                        ) {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onToggleTodo(!checked)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (checked) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = null,
                                            tint = onPageAccentColor,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                }
                                BasicTextField(
                                    value = tfv,
                                    onValueChange = handleValueChange,
                                    readOnly = readOnly,
                                    textStyle = TextStyle(
                                        color = textInk,
                                        textDecoration = if (checked) TextDecoration.LineThrough else TextDecoration.None,
                                        fontFamily = fontFamily,
                                        fontSize = 14.sp,
                                        lineHeight = 20.sp
                                    ),
                                    cursorBrush = SolidColor(pageAccentColor),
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
                                        cursorBrush = SolidColor(pageAccentColor),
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
                        BlockType.QUOTE -> {
                            val slashHint = stringResource(DsR.string.editor_type_slash_hint)
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(IntrinsicSize.Min)
                                    .padding(vertical = 6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(3.5.dp)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(pageAccentColor)
                                )
                                Spacer(Modifier.width(12.dp))
                                BasicTextField(
                                    value = tfv,
                                    onValueChange = handleValueChange,
                                    readOnly = readOnly,
                                    textStyle = TextStyle(
                                        color = inkColor,
                                        fontSize = 16.sp,
                                        lineHeight = 24.sp,
                                        fontStyle = FontStyle.Italic,
                                        fontFamily = fontFamily
                                    ),
                                    cursorBrush = SolidColor(pageAccentColor),
                                    modifier = Modifier
                                        .weight(1f)
                                        .onFocusChanged { onFocusChanged(it.isFocused, tfv.selection.end.coerceAtLeast(0)) },
                                    decorationBox = { inner ->
                                        if (tfv.text.isEmpty() && !readOnly) {
                                            Text(
                                                text = slashHint,
                                                color = secondaryInkColor.copy(alpha = 0.72f),
                                                fontSize = 16.sp,
                                                fontStyle = FontStyle.Italic
                                            )
                                        }
                                        inner()
                                    }
                                )
                            }
                        }
                        else -> {
                            val prefix = when (block.type) {
                                BlockType.BULLETED -> "• "
                                BlockType.NUMBERED -> "${index + 1}. "
                                else -> ""
                            }
                            val fontSize = when (block.type) {
                                BlockType.HEADING_1 -> 22.sp
                                BlockType.HEADING_2 -> 17.sp
                                BlockType.HEADING_3 -> 15.5.sp
                                else -> 14.5.sp
                            }
                            val weight = when (block.type) {
                                BlockType.HEADING_1, BlockType.HEADING_2, BlockType.HEADING_3 -> FontWeight.Bold
                                else -> FontWeight.Normal
                            }
                            val topPad = when (block.type) {
                                BlockType.HEADING_1, BlockType.HEADING_2 -> 10.dp
                                else -> 4.dp
                            }
                            val slashHint = stringResource(DsR.string.editor_type_slash_hint)
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(top = topPad, bottom = 4.dp)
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
                                        lineHeight = (fontSize.value * 1.46f).sp,
                                        fontWeight = weight,
                                        fontFamily = fontFamily
                                    ),
                                    cursorBrush = SolidColor(pageAccentColor),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onFocusChanged { onFocusChanged(it.isFocused, tfv.selection.end.coerceAtLeast(0)) },
                                    decorationBox = { inner ->
                                        if (tfv.text.isEmpty() && !readOnly) {
                                            Text(
                                                text = slashHint,
                                                color = secondaryInkColor.copy(alpha = 0.65f),
                                                fontSize = fontSize
                                            )
                                        }
                                        inner()
                                    }
                                )
                            }
                        }
                    }

                    // Show sleek trailing block action handle ONLY when focused (zero clutter at rest!)
                    AnimatedVisibility(visible = !readOnly && isFocused) {
                        Box {
                            IconButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    showBlockMenu = true
                                },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.DragIndicator,
                                    contentDescription = stringResource(DsR.string.editor_block_options),
                                    tint = secondaryInkColor.copy(alpha = 0.78f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            DropdownMenu(
                                expanded = showBlockMenu,
                                onDismissRequest = { showBlockMenu = false },
                                containerColor = palette.elevatedMenuSurface
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(DsR.string.editor_move_up), color = palette.inkPrimary) },
                                    onClick = { showBlockMenu = false; onMoveUp() }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(DsR.string.editor_move_down), color = palette.inkPrimary) },
                                    onClick = { showBlockMenu = false; onMoveDown() }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(DsR.string.common_delete), color = palette.dangerText) },
                                    onClick = { showBlockMenu = false; onDelete() }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
