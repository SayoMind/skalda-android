package com.skalda.feature.editor.ink

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.skalda.core.designsystem.*
import com.skalda.core.designsystem.R as DsR
import com.skalda.core.model.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Mode A — Fullscreen Ink Canvas Page ("Рукописная страница"):
 * - Infinite / auto-expanding vertical paper with 2-finger pinch-to-zoom (`0.5x–3.0x`) & pan
 * - Concept A paper templates (`BLANK`, `RULED`, `DOT_GRID`, `SQUARED_GRID`, `CORNELL`)
 * - Floating collapsible Stylus Capsule with 1-tap Stylus-Only toggle, tools, colors, and `Аа` recognition
 * - Lasso action bar (Move, Recolor, Duplicate, Delete, Convert to Text)
 */
@Composable
fun InkCanvasScreen(
    page: PageMeta,
    inkDocument: InkDocument,
    stylusSettings: StylusSettings,
    activeLanguageTag: String,
    languageModels: List<InkLanguageModelInfo>,
    paperTextureEnabled: Boolean,
    readOnly: Boolean,
    hasFloatingBottomBar: Boolean,
    recognizer: HandwritingRecognizer?,
    onTitleChange: (String) -> Unit,
    onDocumentChanged: (InkDocument) -> Unit,
    onUpdateStylusSettings: (StylusSettings) -> Unit,
    onDownloadLanguageModel: (String) -> Unit,
    onDeleteLanguageModel: (String) -> Unit,
    onConvertToTextBlocks: (lines: List<RecognizedLine>, replaceInk: Boolean) -> Unit,
    onOpenShareP2P: () -> Unit,
    onToggleFavorite: () -> Unit,
    onCloseFullscreen: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    val scope = rememberCoroutineScope()
    val isDark = palette.isDark
    val pagePalette = remember(page.background, isDark) {
        PageColors.adapt(page.background, isDark) ?: PageColors.defaultPalette(isDark)
    }
    val sheetBg = Color(pagePalette.background.toComposeInt())
    val inkColor = Color(pagePalette.text.toComposeInt())
    val secondaryInk = Color(pagePalette.secondaryText.toComposeInt())
    val cardBg = Color(pagePalette.elevatedCard.toComposeInt())
    val borderColor = Color(pagePalette.borderTint.toComposeInt()).copy(alpha = 0.14f)

    var docState by remember(page.id) { mutableStateOf(inkDocument) }
    LaunchedEffect(inkDocument) {
        if (inkDocument.strokes != docState.strokes || inkDocument.paperTemplate != docState.paperTemplate) {
            docState = inkDocument
        }
    }

    val undoHistory = remember(page.id) { mutableStateListOf<List<InkStroke>>() }
    val redoHistory = remember(page.id) { mutableStateListOf<List<InkStroke>>() }

    var activeMode by remember { mutableStateOf(ActiveInkCanvasMode.DRAW) }
    var activeTool by remember { mutableStateOf(InkTool.FOUNTAIN_PEN) }
    var activeColor by remember { mutableStateOf(InkColorRole.INK_PRIMARY) }
    var strokeWidth by remember { mutableFloatStateOf(4.2f) }
    var toolbarCollapsed by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var isRecognizing by remember { mutableStateOf(false) }
    var recognitionOutput by remember { mutableStateOf<RecognitionOutput?>(null) }
    var showLanguagePicker by remember { mutableStateOf(false) }
    var inkViewRef by remember { mutableStateOf<LowLatencyInkView?>(null) }

    val activeBcp47 = remember(stylusSettings.recognitionLanguageTag, activeLanguageTag) {
        InkLanguageRegistry.resolveBcp47(stylusSettings.recognitionLanguageTag, activeLanguageTag)
    }
    val activeLangInfo = remember(activeBcp47) { InkLanguageRegistry.infoFor(activeBcp47) }

    val commitStrokes: (List<InkStroke>) -> Unit = { nextStrokes ->
        if (nextStrokes != docState.strokes) {
            undoHistory.add(docState.strokes)
            if (undoHistory.size > 40) undoHistory.removeAt(0)
            redoHistory.clear()
            val updated = docState.copy(strokes = nextStrokes)
            docState = updated
            onDocumentChanged(updated)
        }
    }

    val runRecognition: (List<InkStroke>) -> Unit = { targetStrokes ->
        if (recognizer != null && targetStrokes.isNotEmpty() && !isRecognizing) {
            isRecognizing = true
            scope.launch {
                val res = recognizer.recognize(
                    strokes = targetStrokes,
                    primaryLanguageTag = activeBcp47,
                    secondaryLanguageTag = stylusSettings.secondaryLanguageTag
                )
                isRecognizing = false
                recognitionOutput = res
            }
        }
    }

    val navBarsBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val toolbarBottomPad = if (hasFloatingBottomBar) 88.dp + navBarsBottom else 18.dp + navBarsBottom

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(sheetBg)
    ) {
        PaperTextureOverlay(enabled = paperTextureEnabled, isDark = isDark)

        Column(modifier = Modifier.fillMaxSize()) {
            // Compact Concept A header for Ink Canvas Page
            Surface(
                color = cardBg.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, borderColor),
                shape = RoundedCornerShape(bottomStart = 22.dp, bottomEnd = 22.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (onCloseFullscreen != null) {
                        OneUiTonalIconButton(
                            icon = Icons.Outlined.CloseFullscreen,
                            contentDescription = stringResource(DsR.string.common_done),
                            onClick = onCloseFullscreen
                        )
                    } else {
                        Text(page.icon ?: "🖋️", fontSize = 22.sp, modifier = Modifier.padding(start = 4.dp))
                    }

                    val untitledStr = stringResource(DsR.string.ink_page_untitled)
                    var titleVal by remember(page.id) { mutableStateOf(page.title) }
                    LaunchedEffect(page.id, page.title) {
                        if (page.title != titleVal) titleVal = page.title
                    }
                    BasicTextField(
                        value = titleVal,
                        onValueChange = {
                            if (!readOnly) {
                                titleVal = it
                                onTitleChange(it)
                            }
                        },
                        readOnly = readOnly,
                        singleLine = true,
                        textStyle = TextStyle(
                            color = inkColor,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        cursorBrush = SolidColor(palette.accentFill),
                        modifier = Modifier.weight(1f),
                        decorationBox = { inner ->
                            if (titleVal.isEmpty()) {
                                Text(
                                    text = untitledStr,
                                    color = secondaryInk.copy(alpha = 0.65f),
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            inner()
                        }
                    )

                    // Reset zoom pill
                    IconButton(
                        onClick = { inkViewRef?.resetViewport() },
                        modifier = Modifier.size(44.dp)
                    ) {
                        Icon(
                            Icons.Outlined.CenterFocusWeak,
                            contentDescription = stringResource(DsR.string.ink_reset_zoom),
                            tint = inkColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    if (onCloseFullscreen == null) {
                        IconButton(onClick = onToggleFavorite, modifier = Modifier.size(44.dp)) {
                            Icon(
                                if (page.favoriteKey != null) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                                contentDescription = stringResource(DsR.string.editor_favorite),
                                tint = if (page.favoriteKey != null) palette.accentText else inkColor,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(onClick = onOpenShareP2P, modifier = Modifier.size(44.dp)) {
                            Icon(
                                Icons.Outlined.IosShare,
                                contentDescription = stringResource(DsR.string.editor_share),
                                tint = palette.accentText,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            // Fullscreen Low-Latency Stylus Canvas
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(
                    factory = { ctx ->
                        LowLatencyInkView(ctx).apply {
                            allowZoomAndPan = true
                            inkViewRef = this
                        }
                    },
                    update = { view ->
                        view.readOnly = readOnly
                        view.allowZoomAndPan = true
                        view.stylusOnlyMode = stylusSettings.stylusOnlyMode
                        view.activeCanvasMode = activeMode
                        view.activeTool = activeTool
                        view.activeColorRole = activeColor
                        view.baseWidthPx = strokeWidth
                        view.eraserMode = stylusSettings.eraserMode
                        view.primaryButtonAction = stylusSettings.primaryButtonAction
                        view.holdToSnapEnabled = stylusSettings.holdToSnapEnabled
                        view.scratchOutEnabled = stylusSettings.scratchOutEnabled
                        view.hoverCursorEnabled = stylusSettings.hoverCursorEnabled
                        view.paperTemplate = docState.paperTemplate
                        view.isDarkTheme = isDark
                        view.pagePalette = pagePalette
                        view.canvasVirtualHeight = docState.canvasHeight.coerceAtLeast(1600f)
                        view.setDocumentStrokes(docState.strokes)
                        view.setSelectedStrokes(selectedIds)
                        view.onStrokesCommitted = commitStrokes
                        view.onSelectionChanged = { selectedIds = it }
                        view.onAutoExpandHeight = { newH ->
                            val updated = docState.copy(canvasHeight = newH)
                            docState = updated
                            onDocumentChanged(updated)
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // Lasso Selection Contextual Action Bar (Move by drag, Recolor, Duplicate, Delete, Convert to Text!)
                androidx.compose.animation.AnimatedVisibility(
                    visible = selectedIds.isNotEmpty() && !readOnly,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = palette.elevatedMenuSurface,
                        border = BorderStroke(1.dp, palette.borderSubtle),
                        modifier = Modifier.skaldaAmbientShadow(isDark = isDark, cornerRadius = 24.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SkaldaPrimaryButton(
                                text = stringResource(DsR.string.ink_lasso_to_text),
                                icon = Icons.Outlined.TextFields,
                                cornerRadius = 14.dp,
                                onClick = {
                                    val chosen = docState.strokes.filter { it.id in selectedIds }
                                    runRecognition(chosen)
                                }
                            )
                            SkaldaTonalButton(
                                text = stringResource(DsR.string.ink_lasso_recolor),
                                cornerRadius = 14.dp,
                                onClick = {
                                    val roles = InkColorPalette.Swatches.map { it.role }
                                    val curRole = docState.strokes.firstOrNull { it.id in selectedIds }
                                        ?.let { InkColorRole.fromWire(it.colorRole) } ?: InkColorRole.INK_PRIMARY
                                    val nextRole = roles[(roles.indexOf(curRole) + 1) % roles.size]
                                    commitStrokes(docState.strokes.map { s ->
                                        if (s.id in selectedIds) s.copy(colorRole = nextRole.wireName) else s
                                    })
                                }
                            )
                            SkaldaTonalButton(
                                text = stringResource(DsR.string.action_duplicate),
                                cornerRadius = 14.dp,
                                onClick = {
                                    val copies = docState.strokes.filter { it.id in selectedIds }.map { s ->
                                        s.copy(
                                            id = UUID.randomUUID().toString().replace("-", ""),
                                            points = s.points.map { p -> p.copy(x = p.x + 28f, y = p.y + 28f) }
                                        )
                                    }
                                    selectedIds = copies.map { it.id }.toSet()
                                    commitStrokes(docState.strokes + copies)
                                }
                            )
                            OneUiTonalIconButton(
                                icon = Icons.Outlined.DeleteOutline,
                                contentDescription = stringResource(DsR.string.common_delete),
                                onClick = {
                                    commitStrokes(docState.strokes.filterNot { it.id in selectedIds })
                                    selectedIds = emptySet()
                                }
                            )
                        }
                    }
                }

                // Floating Concept A Stylus Capsule Toolbar
                if (!readOnly) {
                    StylusFloatingToolbar(
                        activeMode = activeMode,
                        activeTool = activeTool,
                        activeColorRole = activeColor,
                        strokeWidth = strokeWidth,
                        eraserMode = stylusSettings.eraserMode,
                        paperTemplate = docState.paperTemplate,
                        stylusOnlyMode = stylusSettings.stylusOnlyMode,
                        activeLanguageShortCode = activeLangInfo.shortCode,
                        canUndo = undoHistory.isNotEmpty(),
                        canRedo = redoHistory.isNotEmpty(),
                        isRecognizing = isRecognizing,
                        hasStrokes = docState.strokes.isNotEmpty(),
                        collapsed = toolbarCollapsed,
                        onToggleCollapsed = { toolbarCollapsed = !toolbarCollapsed },
                        onSelectTool = {
                            activeTool = it
                            activeMode = ActiveInkCanvasMode.DRAW
                        },
                        onSelectEraser = { activeMode = ActiveInkCanvasMode.ERASE },
                        onToggleEraserMode = {
                            val next = if (stylusSettings.eraserMode == InkEraserMode.STROKE) {
                                InkEraserMode.POINT
                            } else InkEraserMode.STROKE
                            onUpdateStylusSettings(stylusSettings.copy(eraserMode = next))
                        },
                        onSelectLasso = { activeMode = ActiveInkCanvasMode.LASSO },
                        onSelectColor = { activeColor = it },
                        onWidthChange = { strokeWidth = it },
                        onSelectTemplate = { tpl ->
                            val updated = docState.copy(paperTemplate = tpl)
                            docState = updated
                            onDocumentChanged(updated)
                        },
                        onToggleStylusOnly = {
                            onUpdateStylusSettings(stylusSettings.copy(stylusOnlyMode = !stylusSettings.stylusOnlyMode))
                        },
                        onRecognize = {
                            val target = if (selectedIds.isNotEmpty()) {
                                docState.strokes.filter { it.id in selectedIds }
                            } else docState.strokes
                            runRecognition(target)
                        },
                        onOpenLanguagePicker = { showLanguagePicker = true },
                        onUndo = {
                            if (undoHistory.isNotEmpty()) {
                                val prev = undoHistory.removeAt(undoHistory.lastIndex)
                                redoHistory.add(docState.strokes)
                                val updated = docState.copy(strokes = prev)
                                docState = updated
                                onDocumentChanged(updated)
                            }
                        },
                        onRedo = {
                            if (redoHistory.isNotEmpty()) {
                                val next = redoHistory.removeAt(redoHistory.lastIndex)
                                undoHistory.add(docState.strokes)
                                val updated = docState.copy(strokes = next)
                                docState = updated
                                onDocumentChanged(updated)
                            }
                        },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = toolbarBottomPad)
                    )
                }
            }
        }
    }

    recognitionOutput?.let { out ->
        InkRecognitionPreviewSheet(
            output = out,
            onDownloadLanguage = { tag ->
                onDownloadLanguageModel(tag)
                recognitionOutput = null
            },
            onReplaceWithBlocks = { lines ->
                onConvertToTextBlocks(lines, true)
                recognitionOutput = null
                selectedIds = emptySet()
            },
            onInsertBelow = { lines ->
                onConvertToTextBlocks(lines, false)
                recognitionOutput = null
                selectedIds = emptySet()
            },
            onDismiss = { recognitionOutput = null }
        )
    }

    if (showLanguagePicker) {
        InkLanguagePickerSheet(
            models = languageModels,
            activeBcp47Tag = activeBcp47,
            onSelectLanguage = { bcp ->
                onUpdateStylusSettings(stylusSettings.copy(recognitionLanguageTag = bcp))
            },
            onDownloadModel = onDownloadLanguageModel,
            onDeleteModel = onDeleteLanguageModel,
            onDismiss = { showLanguagePicker = false }
        )
    }
}

/**
 * Mode B — Embedded Ink Field inside normal Skalda pages & database row pages (`BlockType.INK` / `SKETCH`):
 * - Resizable height via bottom tactile drag handle + auto-grow when writing near the bottom edge
 * - Smart Stylus Start: touching empty area with S Pen starts writing immediately with zero extra clicks
 * - 1-tap "Expand Fullscreen", "Stylus Only" toggle, Pen/Eraser, and "Recognize Aa"
 */
@Composable
fun InlineInkBlockView(
    blockId: String,
    inkDocument: InkDocument,
    pagePalette: PagePalette,
    stylusSettings: StylusSettings,
    activeLanguageTag: String,
    readOnly: Boolean,
    onDocumentChanged: (InkDocument) -> Unit,
    onUpdateStylusSettings: (StylusSettings) -> Unit,
    onExpandFullscreen: () -> Unit,
    onRecognizeBlock: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    val density = LocalDensity.current
    val isDark = palette.isDark
    val cardBg = Color(pagePalette.elevatedCard.toComposeInt())
    val borderColor = Color(pagePalette.borderTint.toComposeInt()).copy(alpha = 0.16f)

    var localDoc by remember(blockId) { mutableStateOf(inkDocument) }
    LaunchedEffect(inkDocument) {
        if (inkDocument.strokes != localDoc.strokes || inkDocument.paperTemplate != localDoc.paperTemplate) {
            localDoc = inkDocument
        }
    }

    var heightDp by remember(blockId) {
        mutableFloatStateOf((localDoc.canvasHeight / density.density).coerceIn(190f, 640f))
    }
    var inlineEraserActive by remember(blockId) { mutableStateOf(false) }

    val outerRadius = 22.dp
    Surface(
        shape = RoundedCornerShape(outerRadius),
        color = Color(pagePalette.background.toComposeInt()),
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Compact inline header bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(cardBg.copy(alpha = 0.85f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (!readOnly) {
                    StylusOnlyStatusBadge(
                        stylusOnlyMode = stylusSettings.stylusOnlyMode,
                        onClick = {
                            onUpdateStylusSettings(stylusSettings.copy(stylusOnlyMode = !stylusSettings.stylusOnlyMode))
                        }
                    )
                    IconButton(
                        onClick = { inlineEraserActive = !inlineEraserActive },
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(if (inlineEraserActive) palette.accentContainer else Color.Transparent)
                    ) {
                        Icon(
                            if (inlineEraserActive) Icons.Outlined.AutoFixNormal else Icons.Outlined.HistoryEdu,
                            contentDescription = stringResource(
                                if (inlineEraserActive) DsR.string.ink_tool_eraser else DsR.string.ink_tool_fountain
                            ),
                            tint = if (inlineEraserActive) palette.onAccentContainer else palette.inkPrimary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                if (localDoc.strokes.isNotEmpty() && !readOnly) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.accentFill,
                        modifier = Modifier
                            .height(36.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClick = onRecognizeBlock)
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(DsR.string.ink_recognize_short_badge),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = palette.onAccentFill
                            )
                        }
                    }
                }
                IconButton(
                    onClick = onExpandFullscreen,
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        Icons.Outlined.OpenInFull,
                        contentDescription = stringResource(DsR.string.ink_expand_fullscreen),
                        tint = palette.inkPrimary,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            // Embedded Low-Latency Canvas (finger scrolls parent LazyColumn when Stylus-Only is ON!)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(heightDp.dp)
            ) {
                AndroidView(
                    factory = { ctx ->
                        LowLatencyInkView(ctx).apply {
                            allowZoomAndPan = false
                        }
                    },
                    update = { view ->
                        view.readOnly = readOnly
                        view.allowZoomAndPan = false
                        view.stylusOnlyMode = stylusSettings.stylusOnlyMode
                        view.activeCanvasMode = if (inlineEraserActive) ActiveInkCanvasMode.ERASE else ActiveInkCanvasMode.DRAW
                        view.activeTool = InkTool.FOUNTAIN_PEN
                        view.activeColorRole = InkColorRole.INK_PRIMARY
                        view.baseWidthPx = 4.0f
                        view.eraserMode = stylusSettings.eraserMode
                        view.primaryButtonAction = stylusSettings.primaryButtonAction
                        view.holdToSnapEnabled = stylusSettings.holdToSnapEnabled
                        view.scratchOutEnabled = stylusSettings.scratchOutEnabled
                        view.hoverCursorEnabled = stylusSettings.hoverCursorEnabled
                        view.paperTemplate = localDoc.paperTemplate
                        view.isDarkTheme = isDark
                        view.pagePalette = pagePalette
                        view.canvasVirtualHeight = with(density) { heightDp.dp.toPx() }
                        view.setDocumentStrokes(localDoc.strokes)
                        view.onStrokesCommitted = { next ->
                            val updated = localDoc.copy(
                                strokes = next,
                                canvasHeight = with(density) { heightDp.dp.toPx() }
                            )
                            localDoc = updated
                            onDocumentChanged(updated)
                        }
                        view.onAutoExpandHeight = { newPx ->
                            val nextDp = (newPx / density.density).coerceIn(220f, 760f)
                            if (nextDp > heightDp + 8f) {
                                heightDp = nextDp
                                val updated = localDoc.copy(canvasHeight = newPx)
                                localDoc = updated
                                onDocumentChanged(updated)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                if (localDoc.strokes.isEmpty() && !readOnly) {
                    Text(
                        text = if (stylusSettings.stylusOnlyMode) {
                            stringResource(DsR.string.ink_inline_hint_stylus_only)
                        } else {
                            stringResource(DsR.string.ink_inline_hint_touch)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(pagePalette.secondaryText.toComposeInt()).copy(alpha = 0.65f),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 16.dp)
                    )
                }
            }

            // Bottom drag handle to resize embedded Ink Field height
            if (!readOnly) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(22.dp)
                        .background(cardBg.copy(alpha = 0.65f))
                        .pointerInput(blockId) {
                            detectVerticalDragGestures(
                                onVerticalDrag = { _, dragAmount ->
                                    heightDp = (heightDp + dragAmount / density.density).coerceIn(160f, 760f)
                                },
                                onDragEnd = {
                                    val updated = localDoc.copy(canvasHeight = heightDp * density.density)
                                    localDoc = updated
                                    onDocumentChanged(updated)
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(42.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(Color(pagePalette.secondaryText.toComposeInt()).copy(alpha = 0.35f))
                    )
                }
            }
        }
    }
}

/**
 * Live "Pen -> Text" writing strip embedded directly inside normal pages:
 * Write with stylus -> after ~800 ms pause following pen lift, automatically converts to printed
 * Skalda text with 1-tap Undo and Top-3 interactive candidate chips.
 */
@Composable
fun LiveInkToTextStrip(
    pagePalette: PagePalette,
    stylusSettings: StylusSettings,
    activeLanguageTag: String,
    recognizer: HandwritingRecognizer?,
    onCommitText: (String) -> Unit,
    onUndoLastCommit: () -> Unit,
    canUndoCommit: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    val scope = rememberCoroutineScope()
    val activeBcp47 = remember(stylusSettings.recognitionLanguageTag, activeLanguageTag) {
        InkLanguageRegistry.resolveBcp47(stylusSettings.recognitionLanguageTag, activeLanguageTag)
    }

    var liveStrokes by remember { mutableStateOf<List<InkStroke>>(emptyList()) }
    var lastCandidateWords by remember { mutableStateOf<List<RecognizedWord>>(emptyList()) }
    var missingModelWarning by remember { mutableStateOf(false) }
    var debounceJob by remember { mutableStateOf<Job?>(null) }

    OneUiSquircleIsland(
        containerColor = Color(pagePalette.elevatedCard.toComposeInt()),
        cornerRadius = 22.dp,
        border = BorderStroke(1.dp, palette.accentFill.copy(alpha = 0.35f)),
        contentPadding = PaddingValues(10.dp),
        modifier = modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Outlined.Draw, contentDescription = null, tint = palette.accentText, modifier = Modifier.size(18.dp))
            Text(
                text = stringResource(DsR.string.ink_live_strip_title),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = palette.inkPrimary,
                modifier = Modifier.weight(1f)
            )
            if (canUndoCommit) {
                TextButton(onClick = onUndoLastCommit) {
                    Text(stringResource(DsR.string.action_undo), color = palette.accentText)
                }
            }
            IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Outlined.Close, contentDescription = stringResource(DsR.string.common_close), tint = palette.inkSecondary)
            }
        }

        if (missingModelWarning) {
            Text(
                text = stringResource(
                    DsR.string.ink_model_missing_prompt_fmt,
                    InkLanguageRegistry.infoFor(activeBcp47).nativeName
                ),
                style = MaterialTheme.typography.bodySmall,
                color = palette.dangerText,
                modifier = Modifier.padding(vertical = 4.dp)
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(112.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(pagePalette.background.toComposeInt()))
        ) {
            AndroidView(
                factory = { ctx -> LowLatencyInkView(ctx).apply { allowZoomAndPan = false } },
                update = { view ->
                    view.stylusOnlyMode = stylusSettings.stylusOnlyMode
                    view.paperTemplate = InkPaperTemplate.RULED
                    view.isDarkTheme = palette.isDark
                    view.pagePalette = pagePalette
                    view.setDocumentStrokes(liveStrokes)
                    view.onStrokesCommitted = { next ->
                        liveStrokes = next
                    }
                    view.onStrokeLiftForLiveRecognition = { snapshot ->
                        debounceJob?.cancel()
                        debounceJob = scope.launch {
                            delay(800L)
                            if (recognizer == null || snapshot.isEmpty()) return@launch
                            val out = recognizer.recognize(
                                strokes = snapshot,
                                primaryLanguageTag = activeBcp47,
                                secondaryLanguageTag = stylusSettings.secondaryLanguageTag
                            )
                            if (out.modelMissing) {
                                missingModelWarning = true
                            } else if (out.fullText.isNotBlank()) {
                                missingModelWarning = false
                                lastCandidateWords = out.lines.flatMap { it.words }
                                onCommitText(out.fullText)
                                liveStrokes = emptyList()
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        val alts = lastCandidateWords.flatMap { it.alternatives }.distinct().take(3)
        if (alts.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                alts.forEach { alt ->
                    SkaldaSelectablePill(
                        text = alt,
                        selected = false,
                        cornerRadius = 12.dp,
                        onClick = {
                            onUndoLastCommit()
                            onCommitText(alt)
                            lastCandidateWords = emptyList()
                        }
                    )
                }
            }
        }
    }
}
