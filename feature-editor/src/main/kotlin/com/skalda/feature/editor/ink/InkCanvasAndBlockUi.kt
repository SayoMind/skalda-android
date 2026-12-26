package com.skalda.feature.editor.ink

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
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

    val docGuard = remember(page.id) { InkDocumentStateGuard(inkDocument) }
    var docState by remember(page.id) { mutableStateOf(docGuard.current) }
    LaunchedEffect(inkDocument) {
        if (docGuard.tryApplyExternalSnapshot(inkDocument)) {
            docState = docGuard.current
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
    var recognitionTargetStrokes by remember { mutableStateOf<List<InkStroke>>(emptyList()) }
    var showLanguagePicker by remember { mutableStateOf(false) }
    var inkViewRef by remember { mutableStateOf<LowLatencyInkView?>(null) }

    val activeBcp47 = remember(stylusSettings.recognitionLanguageTag, activeLanguageTag) {
        InkLanguageRegistry.resolveBcp47(stylusSettings.recognitionLanguageTag, activeLanguageTag)
    }
    val activeLangInfo = remember(activeBcp47) { InkLanguageRegistry.infoFor(activeBcp47) }

    val commitDocumentMutation: ((InkDocument) -> InkDocument) -> Unit = { transform ->
        val updated = docGuard.applyLocalChange(transform)
        docState = updated
        onDocumentChanged(updated)
    }

    val commitStrokes: (List<InkStroke>) -> Unit = { nextStrokes ->
        if (nextStrokes != docState.strokes) {
            undoHistory.add(docState.strokes)
            if (undoHistory.size > 40) undoHistory.removeAt(0)
            redoHistory.clear()
            commitDocumentMutation { it.copy(strokes = nextStrokes) }
        }
    }

    val runRecognition: (List<InkStroke>, String) -> Unit = { targetStrokes, langBcp ->
        if (recognizer != null && !isRecognizing) {
            recognitionTargetStrokes = targetStrokes
            isRecognizing = true
            scope.launch {
                val res = recognizer.recognize(
                    strokes = targetStrokes,
                    primaryLanguageTag = langBcp,
                    secondaryLanguageTag = stylusSettings.secondaryLanguageTag
                )
                isRecognizing = false
                recognitionOutput = res
            }
        }
    }

    val undoAction: () -> Unit = {
        if (undoHistory.isNotEmpty()) {
            val prev = undoHistory.removeAt(undoHistory.lastIndex)
            redoHistory.add(docState.strokes)
            commitDocumentMutation { it.copy(strokes = prev) }
        }
    }
    val redoAction: () -> Unit = {
        if (redoHistory.isNotEmpty()) {
            val next = redoHistory.removeAt(redoHistory.lastIndex)
            undoHistory.add(docState.strokes)
            commitDocumentMutation { it.copy(strokes = next) }
        }
    }
    var modelBannerDismissed by remember(page.id, activeBcp47) { mutableStateOf(false) }
    val activeModelInfo = remember(languageModels, activeBcp47) {
        languageModels.firstOrNull { it.bcp47Tag.equals(activeBcp47, ignoreCase = true) }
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
            // Compact Concept A header for Ink Canvas Page (borderless top junction for monolithic Tab 0 spine)
            Surface(
                color = sheetBg,
                shape = RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp)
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

            // Quiet dismissible ML Kit offline language model banner on first open
            if (!readOnly && !modelBannerDismissed && activeModelInfo != null &&
                (activeModelInfo.state == LanguageModelState.NOT_DOWNLOADED || activeModelInfo.state == LanguageModelState.DOWNLOADING)
            ) {
                InkModelQuietDownloadBanner(
                    model = activeModelInfo,
                    containerColor = cardBg,
                    borderColor = borderColor,
                    onDownload = { onDownloadLanguageModel(activeModelInfo.bcp47Tag) },
                    onDismiss = { modelBannerDismissed = true },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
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
                        view.fingerTapUndoRedoEnabled = stylusSettings.fingerTapUndoRedoEnabled
                        view.paperTemplate = docState.paperTemplate
                        view.isDarkTheme = isDark
                        view.pagePalette = pagePalette
                        view.canvasVirtualHeight = docState.canvasHeight.coerceAtLeast(1600f)
                        view.setDocumentStrokes(docState.strokes, docState.revision, page.id)
                        view.setSelectedStrokes(selectedIds)
                        view.onStrokesCommitted = commitStrokes
                        view.onSelectionChanged = { selectedIds = it }
                        view.onTwoFingerTapUndo = undoAction
                        view.onThreeFingerTapRedo = redoAction
                        view.onAutoExpandHeight = { newH ->
                            commitDocumentMutation { it.copy(canvasHeight = newH) }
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
                                    runRecognition(chosen, activeBcp47)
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
                            commitDocumentMutation { it.copy(paperTemplate = tpl) }
                        },
                        onToggleStylusOnly = {
                            onUpdateStylusSettings(stylusSettings.copy(stylusOnlyMode = !stylusSettings.stylusOnlyMode))
                        },
                        onRecognize = {
                            val target = if (selectedIds.isNotEmpty()) {
                                docState.strokes.filter { it.id in selectedIds }
                            } else docState.strokes
                            runRecognition(target, activeBcp47)
                        },
                        onOpenLanguagePicker = { showLanguagePicker = true },
                        onUndo = undoAction,
                        onRedo = redoAction,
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
            languageModels = languageModels,
            isRecognizing = isRecognizing,
            onSelectLanguage = { bcp ->
                onUpdateStylusSettings(stylusSettings.copy(recognitionLanguageTag = bcp))
            },
            onDownloadLanguage = { tag ->
                onDownloadLanguageModel(tag)
            },
            onRetryRecognize = { langBcp ->
                val target = recognitionTargetStrokes.ifEmpty { docState.strokes }
                runRecognition(target, langBcp)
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
 * - Smart Stylus Start: touching empty area with a stylus starts writing immediately with zero extra clicks
 * - Responsive toolbar preventing color circle clipping on narrow phones
 * - 2-finger tap Undo / 3-finger tap Redo + quiet dismissible ML Kit model download banner
 */
@Composable
fun InlineInkBlockView(
    blockId: String,
    inkDocument: InkDocument,
    pagePalette: PagePalette,
    stylusSettings: StylusSettings,
    activeLanguageTag: String,
    languageModels: List<InkLanguageModelInfo> = emptyList(),
    readOnly: Boolean,
    onDocumentChanged: (InkDocument) -> Unit,
    onUpdateStylusSettings: (StylusSettings) -> Unit,
    onDownloadLanguageModel: (String) -> Unit = {},
    onExpandFullscreen: (InkDocument) -> Unit,
    onRecognizeBlock: (List<InkStroke>) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    val density = LocalDensity.current
    val isDark = palette.isDark
    val cardBg = Color(pagePalette.elevatedCard.toComposeInt())
    val borderColor = Color(pagePalette.borderTint.toComposeInt()).copy(alpha = 0.16f)

    // Single-source-of-truth revision guard: NEVER overwrite local strokes with stale SQLite snapshots!
    val docGuard = remember(blockId) { InkDocumentStateGuard(inkDocument) }
    var localDoc by remember(blockId) { mutableStateOf(docGuard.current) }
    LaunchedEffect(inkDocument) {
        if (docGuard.tryApplyExternalSnapshot(inkDocument)) {
            localDoc = docGuard.current
        }
    }

    val undoHistory = remember(blockId) { mutableStateListOf<List<InkStroke>>() }
    val redoHistory = remember(blockId) { mutableStateListOf<List<InkStroke>>() }

    var heightDp by remember(blockId) {
        mutableFloatStateOf((localDoc.canvasHeight / density.density).coerceIn(190f, 640f))
    }
    var inlineEraserActive by remember(blockId) { mutableStateOf(false) }
    var inlineColorRole by remember(blockId) { mutableStateOf(InkColorRole.INK_PRIMARY) }
    var inlineStrokeWidth by remember(blockId) { mutableFloatStateOf(4.0f) }
    var showColorWidthPanel by remember(blockId) { mutableStateOf(false) }

    val commitLocalDoc: ((InkDocument) -> InkDocument) -> Unit = { transform ->
        val updated = docGuard.applyLocalChange(transform)
        localDoc = updated
        onDocumentChanged(updated)
    }

    val undoInline: () -> Unit = {
        if (undoHistory.isNotEmpty()) {
            val prev = undoHistory.removeAt(undoHistory.lastIndex)
            redoHistory.add(localDoc.strokes)
            commitLocalDoc { it.copy(strokes = prev) }
        }
    }
    val redoInline: () -> Unit = {
        if (redoHistory.isNotEmpty()) {
            val next = redoHistory.removeAt(redoHistory.lastIndex)
            undoHistory.add(localDoc.strokes)
            commitLocalDoc { it.copy(strokes = next) }
        }
    }

    val activeBcp47 = remember(stylusSettings.recognitionLanguageTag, activeLanguageTag) {
        InkLanguageRegistry.resolveBcp47(stylusSettings.recognitionLanguageTag, activeLanguageTag)
    }
    val activeModelInfo = remember(languageModels, activeBcp47) {
        languageModels.firstOrNull { it.bcp47Tag.equals(activeBcp47, ignoreCase = true) }
    }
    var modelBannerDismissed by remember(blockId, activeBcp47) { mutableStateOf(false) }

    val outerRadius = 22.dp
    val headerBtnRadius = concentricInnerRadius(outerRadius, 8.dp)

    Surface(
        shape = RoundedCornerShape(outerRadius),
        color = Color(pagePalette.background.toComposeInt()),
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Adaptive concentric Concept A inline ink toolbar (measures ACTUAL block width via onSizeChanged
            // so phones, narrow tablet split-panes, and wide landscapes NEVER clip the color circle)
            var toolbarWidthDp by remember(blockId) { mutableFloatStateOf(320f) }
            val isUltraNarrowToolbar = toolbarWidthDp < 300f
            val isCompactToolbar = toolbarWidthDp < 420f
            val toolBtnSize = if (isCompactToolbar) 32.dp else 40.dp
            val toolIconSize = if (isCompactToolbar) 17.dp else 19.dp
            val activeInkRgb = InkColorPalette.resolveStrokeRgb(
                colorRole = inlineColorRole.wireName,
                customColorHex = null,
                isDark = isDark
            )
            val canUndoInline = undoHistory.isNotEmpty()
            val canRedoInline = redoHistory.isNotEmpty()
            val hasInlineStrokes = localDoc.strokes.isNotEmpty()

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { size ->
                        if (size.width > 0) {
                            toolbarWidthDp = size.width / density.density
                        }
                    }
                    .background(cardBg.copy(alpha = 0.90f))
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (isCompactToolbar) 2.dp else 4.dp)
                ) {
                    if (!readOnly) {
                        StylusOnlyStatusBadge(
                            stylusOnlyMode = stylusSettings.stylusOnlyMode,
                            compact = isCompactToolbar,
                            onClick = {
                                onUpdateStylusSettings(stylusSettings.copy(stylusOnlyMode = !stylusSettings.stylusOnlyMode))
                            }
                        )

                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(if (isCompactToolbar) 1.dp else 2.dp)
                        ) {
                            // Pen button
                            Box(
                                modifier = Modifier
                                    .size(toolBtnSize)
                                    .clip(RoundedCornerShape(headerBtnRadius))
                                    .background(if (!inlineEraserActive) palette.accentContainer else Color.Transparent)
                                    .clickable { inlineEraserActive = false },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Outlined.HistoryEdu,
                                    contentDescription = stringResource(DsR.string.ink_tool_fountain),
                                    tint = if (!inlineEraserActive) palette.onAccentContainer else palette.inkPrimary,
                                    modifier = Modifier.size(toolIconSize)
                                )
                            }

                            // Eraser button
                            Box(
                                modifier = Modifier
                                    .size(toolBtnSize)
                                    .clip(RoundedCornerShape(headerBtnRadius))
                                    .background(if (inlineEraserActive) palette.accentContainer else Color.Transparent)
                                    .clickable { inlineEraserActive = true },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Outlined.AutoFixNormal,
                                    contentDescription = stringResource(DsR.string.ink_tool_eraser),
                                    tint = if (inlineEraserActive) palette.onAccentContainer else palette.inkPrimary,
                                    modifier = Modifier.size(toolIconSize)
                                )
                            }

                            // Color & Width popover toggle (fully unclipped at every viewport width!)
                            Box(
                                modifier = Modifier
                                    .size(toolBtnSize)
                                    .clip(RoundedCornerShape(headerBtnRadius))
                                    .background(if (showColorWidthPanel) palette.accentContainer else Color.Transparent)
                                    .clickable { showColorWidthPanel = !showColorWidthPanel },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clip(CircleShape)
                                        .background(Color(activeInkRgb.toComposeInt()))
                                        .border(2.dp, palette.inkPrimary.copy(alpha = 0.65f), CircleShape)
                                )
                            }

                            if (!isUltraNarrowToolbar) {
                                // Undo
                                Box(
                                    modifier = Modifier
                                        .size(toolBtnSize)
                                        .clip(RoundedCornerShape(headerBtnRadius))
                                        .clickable(enabled = canUndoInline, onClick = undoInline),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Outlined.Undo,
                                        contentDescription = stringResource(DsR.string.action_undo),
                                        tint = if (canUndoInline) palette.inkPrimary else palette.inkTertiary.copy(alpha = 0.45f),
                                        modifier = Modifier.size(toolIconSize)
                                    )
                                }

                                // Redo
                                Box(
                                    modifier = Modifier
                                        .size(toolBtnSize)
                                        .clip(RoundedCornerShape(headerBtnRadius))
                                        .clickable(enabled = canRedoInline, onClick = redoInline),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Outlined.Redo,
                                        contentDescription = stringResource(DsR.string.action_redo),
                                        tint = if (canRedoInline) palette.inkPrimary else palette.inkTertiary.copy(alpha = 0.45f),
                                        modifier = Modifier.size(toolIconSize)
                                    )
                                }
                            }
                        }

                        if (!isUltraNarrowToolbar) {
                            // Right pinned: Recognize "Аа" (always passes LIVE strokes directly from localDoc!)
                            Surface(
                                shape = RoundedCornerShape(headerBtnRadius),
                                color = if (hasInlineStrokes) palette.accentFill else palette.tonalSurface,
                                modifier = Modifier
                                    .height(if (isCompactToolbar) 34.dp else 38.dp)
                                    .clip(RoundedCornerShape(headerBtnRadius))
                                    .clickable { onRecognizeBlock(localDoc.strokes) }
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = if (isCompactToolbar) 8.dp else 11.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = stringResource(DsR.string.ink_recognize_short_badge),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = if (hasInlineStrokes) palette.onAccentFill else palette.inkSecondary
                                    )
                                }
                            }
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }

                    // Expand Fullscreen
                    Box(
                        modifier = Modifier
                            .size(toolBtnSize)
                            .clip(RoundedCornerShape(headerBtnRadius))
                            .clickable { onExpandFullscreen(localDoc) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Outlined.OpenInFull,
                            contentDescription = stringResource(DsR.string.ink_expand_fullscreen),
                            tint = palette.inkPrimary,
                            modifier = Modifier.size(toolIconSize)
                        )
                    }
                }

                // Second compact row ONLY on ultra-narrow split panes (<300dp) so Undo/Redo/Aa & Color Circle NEVER clip
                if (!readOnly && isUltraNarrowToolbar) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(toolBtnSize)
                                .clip(RoundedCornerShape(headerBtnRadius))
                                .clickable(enabled = canUndoInline, onClick = undoInline),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.AutoMirrored.Outlined.Undo,
                                contentDescription = stringResource(DsR.string.action_undo),
                                tint = if (canUndoInline) palette.inkPrimary else palette.inkTertiary.copy(alpha = 0.45f),
                                modifier = Modifier.size(toolIconSize)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(toolBtnSize)
                                .clip(RoundedCornerShape(headerBtnRadius))
                                .clickable(enabled = canRedoInline, onClick = redoInline),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.AutoMirrored.Outlined.Redo,
                                contentDescription = stringResource(DsR.string.action_redo),
                                tint = if (canRedoInline) palette.inkPrimary else palette.inkTertiary.copy(alpha = 0.45f),
                                modifier = Modifier.size(toolIconSize)
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Surface(
                            shape = RoundedCornerShape(headerBtnRadius),
                            color = if (hasInlineStrokes) palette.accentFill else palette.tonalSurface,
                            modifier = Modifier
                                .height(32.dp)
                                .clip(RoundedCornerShape(headerBtnRadius))
                                .clickable { onRecognizeBlock(localDoc.strokes) }
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = stringResource(DsR.string.ink_recognize_short_badge),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = if (hasInlineStrokes) palette.onAccentFill else palette.inkSecondary
                                )
                            }
                        }
                    }
                }
            }

            // Quiet dismissible ML Kit model download banner on first open of handwriting block
            if (!readOnly && !modelBannerDismissed && activeModelInfo != null &&
                (activeModelInfo.state == LanguageModelState.NOT_DOWNLOADED || activeModelInfo.state == LanguageModelState.DOWNLOADING)
            ) {
                InkModelQuietDownloadBanner(
                    model = activeModelInfo,
                    containerColor = cardBg.copy(alpha = 0.72f),
                    borderColor = borderColor,
                    onDownload = { onDownloadLanguageModel(activeModelInfo.bcp47Tag) },
                    onDismiss = { modelBannerDismissed = true },
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            // Expandable Concept A ink color & stroke width sub-bar
            AnimatedVisibility(visible = !readOnly && showColorWidthPanel) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(cardBg.copy(alpha = 0.72f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        InkColorPalette.Swatches.forEach { swatch ->
                            val rgb = swatch.forTheme(isDark)
                            val selected = inlineColorRole == swatch.role
                            val checkInk = AdaptiveContrastEngine.selectBestInk(rgb)
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(Color(rgb.toComposeInt()))
                                    .border(
                                        width = if (selected) 2.5.dp else 1.dp,
                                        color = if (selected) palette.accentFill else palette.borderSubtle,
                                        shape = CircleShape
                                    )
                                    .clickable {
                                        inlineColorRole = swatch.role
                                        inlineEraserActive = false
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                if (selected) {
                                    Icon(
                                        Icons.Outlined.Check,
                                        contentDescription = null,
                                        tint = Color(checkInk.toComposeInt()),
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = stringResource(DsR.string.ink_width_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.inkSecondary
                        )
                        SkaldaSlider(
                            value = inlineStrokeWidth,
                            onValueChange = { inlineStrokeWidth = it },
                            valueRange = 2.0f..12.0f,
                            modifier = Modifier.weight(1f)
                        )
                    }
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
                        view.activeColorRole = inlineColorRole
                        view.baseWidthPx = inlineStrokeWidth
                        view.eraserMode = stylusSettings.eraserMode
                        view.primaryButtonAction = stylusSettings.primaryButtonAction
                        view.holdToSnapEnabled = stylusSettings.holdToSnapEnabled
                        view.scratchOutEnabled = stylusSettings.scratchOutEnabled
                        view.hoverCursorEnabled = stylusSettings.hoverCursorEnabled
                        view.fingerTapUndoRedoEnabled = stylusSettings.fingerTapUndoRedoEnabled
                        view.paperTemplate = localDoc.paperTemplate
                        view.isDarkTheme = isDark
                        view.pagePalette = pagePalette
                        view.canvasVirtualHeight = with(density) { heightDp.dp.toPx() }
                        view.setDocumentStrokes(localDoc.strokes, localDoc.revision, blockId)
                        view.onTwoFingerTapUndo = undoInline
                        view.onThreeFingerTapRedo = redoInline
                        view.onStrokesCommitted = { next ->
                            if (next != localDoc.strokes) {
                                undoHistory.add(localDoc.strokes)
                                if (undoHistory.size > 40) undoHistory.removeAt(0)
                                redoHistory.clear()
                                commitLocalDoc { cur ->
                                    cur.copy(
                                        strokes = next,
                                        canvasHeight = with(density) { heightDp.dp.toPx() }
                                    )
                                }
                            }
                        }
                        view.onAutoExpandHeight = { newPx ->
                            val nextDp = (newPx / density.density).coerceIn(220f, 760f)
                            if (nextDp > heightDp + 8f) {
                                heightDp = nextDp
                                commitLocalDoc { cur -> cur.copy(canvasHeight = newPx) }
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
                                    commitLocalDoc { cur -> cur.copy(canvasHeight = heightDp * density.density) }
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
 * Calm, unobtrusive dismissible banner offering 1-tap offline ML Kit model download when
 * opening a handwriting block/canvas whose active language model is not yet cached locally.
 */
@Composable
private fun InkModelQuietDownloadBanner(
    model: InkLanguageModelInfo,
    containerColor: Color,
    borderColor: Color,
    onDownload: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    val isDownloading = model.state == LanguageModelState.DOWNLOADING
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                Icons.Outlined.DownloadForOffline,
                contentDescription = null,
                tint = palette.accentText,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = if (isDownloading) {
                    stringResource(DsR.string.ink_model_status_downloading)
                } else {
                    stringResource(DsR.string.ink_model_banner_prompt_fmt, model.nativeName, model.approxSizeMb)
                },
                style = MaterialTheme.typography.labelSmall,
                color = palette.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (isDownloading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = palette.accentFill
                )
            } else {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = palette.accentContainer,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onDownload)
                ) {
                    Text(
                        text = stringResource(DsR.string.ink_model_download_btn),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.onAccentContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Outlined.Close,
                    contentDescription = stringResource(DsR.string.common_close),
                    tint = palette.inkTertiary,
                    modifier = Modifier.size(15.dp)
                )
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
                            if (out.status == RecognitionStatus.MODEL_NOT_DOWNLOADED || out.modelMissing) {
                                missingModelWarning = true
                            } else if (out.status == RecognitionStatus.SUCCESS && out.fullText.isNotBlank()) {
                                missingModelWarning = false
                                lastCandidateWords = out.lines.flatMap { it.words }
                                onCommitText(out.fullText)
                                val consumedIds = snapshot.map { it.id }.toSet()
                                liveStrokes = liveStrokes.filterNot { it.id in consumedIds }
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
