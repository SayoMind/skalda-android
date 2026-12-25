package com.skalda.feature.editor.ink

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.skalda.core.designsystem.*
import com.skalda.core.designsystem.R as DsR
import com.skalda.core.model.BlockType
import com.skalda.core.model.SavedInkLibraryItem
import java.io.File

/**
 * Concept A Modal Bottom Sheet showing offline handwriting recognition results with:
 * - Interactive Top-3 word candidate chips (tap any word to pick alternative #2/#3)
 * - Direct inline text editing
 * - Three conversion actions: "Replace with text blocks", "Insert text below (keep drawing)", "Copy"
 * - Graceful prompt to download the offline model if missing (with calm offline notice when no internet).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InkRecognitionPreviewSheet(
    output: RecognitionOutput,
    languageModels: List<InkLanguageModelInfo> = emptyList(),
    isRecognizing: Boolean = false,
    onSelectLanguage: (String) -> Unit = {},
    onDownloadLanguage: (String) -> Unit,
    onRetryRecognize: (String) -> Unit = {},
    onReplaceWithBlocks: (List<RecognizedLine>) -> Unit,
    onInsertBelow: (List<RecognizedLine>) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalSkaldaPalette.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var selectedLangTag by remember(output.languageTag) { mutableStateOf(output.languageTag) }
    var showAllLanguages by remember { mutableStateOf(false) }
    var editableLines by remember(output) { mutableStateOf(output.lines) }
    var editedText by remember(output) { mutableStateOf(output.fullText) }
    var selectedWordForAlternatives by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    val selectedLangInfo = remember(selectedLangTag) { InkLanguageRegistry.infoFor(selectedLangTag) }
    val selectedModelInfo = remember(languageModels, selectedLangTag) {
        languageModels.firstOrNull { it.bcp47Tag.equals(selectedLangTag, ignoreCase = true) }
    }

    // Automatically re-run recognition as soon as the requested offline model finishes downloading!
    var prevModelState by remember(selectedLangTag) { mutableStateOf(selectedModelInfo?.state) }
    LaunchedEffect(selectedLangTag, selectedModelInfo?.state) {
        val curState = selectedModelInfo?.state
        if (prevModelState == LanguageModelState.DOWNLOADING && curState == LanguageModelState.DOWNLOADED) {
            onRetryRecognize(selectedLangTag)
        }
        prevModelState = curState
    }

    val rebuildLinesFromText: (String) -> List<RecognizedLine> = { text ->
        val rawLines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        rawLines.mapIndexed { idx, ln ->
            val orig = editableLines.getOrNull(idx)
            when {
                ln.startsWith("[x] ", ignoreCase = true) -> RecognizedLine(
                    text = ln.drop(4),
                    words = orig?.words.orEmpty(),
                    suggestedBlockType = BlockType.TODO,
                    checked = true
                )
                ln.startsWith("[ ] ") -> RecognizedLine(
                    text = ln.drop(4),
                    words = orig?.words.orEmpty(),
                    suggestedBlockType = BlockType.TODO,
                    checked = false
                )
                ln.startsWith("• ") || ln.startsWith("- ") -> RecognizedLine(
                    text = ln.drop(2),
                    words = orig?.words.orEmpty(),
                    suggestedBlockType = BlockType.BULLETED
                )
                else -> RecognizedLine(
                    text = ln,
                    words = orig?.words.orEmpty(),
                    suggestedBlockType = orig?.suggestedBlockType ?: BlockType.PARAGRAPH,
                    checked = orig?.checked
                )
            }
        }
    }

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
                .imePadding()
                .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(DsR.string.ink_recognition_preview_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = palette.inkPrimary,
                    modifier = Modifier.weight(1f)
                )
                val modelReady = selectedModelInfo?.state == LanguageModelState.DOWNLOADED ||
                    (!output.modelMissing && output.status == RecognitionStatus.SUCCESS)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (modelReady) palette.accentContainer else palette.tonalSurface,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { showAllLanguages = !showAllLanguages }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            text = selectedLangInfo.nativeName,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (modelReady) palette.onAccentContainer else palette.inkPrimary
                        )
                        Icon(
                            if (showAllLanguages) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            contentDescription = stringResource(DsR.string.ink_recognition_language),
                            tint = if (modelReady) palette.onAccentContainer else palette.inkSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            // Quick language switcher (RU / EN + offline model status badge)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val quickLangs = remember(selectedLangTag) {
                    val base = mutableListOf("ru", "en")
                    if (base.none { it.equals(selectedLangTag, ignoreCase = true) }) {
                        base.add(selectedLangTag)
                    }
                    base
                }
                quickLangs.forEach { bcp ->
                    val info = InkLanguageRegistry.infoFor(bcp)
                    val mInfo = languageModels.firstOrNull { it.bcp47Tag.equals(bcp, ignoreCase = true) }
                    val isSel = selectedLangTag.equals(bcp, ignoreCase = true)
                    val readyMark = if (mInfo?.state == LanguageModelState.DOWNLOADED) " ✓" else ""
                    SkaldaSelectablePill(
                        text = "${info.nativeName}$readyMark",
                        selected = isSel,
                        cornerRadius = 14.dp,
                        onClick = {
                            if (!isSel) {
                                selectedLangTag = bcp
                                onSelectLanguage(bcp)
                                onRetryRecognize(bcp)
                            }
                        }
                    )
                }
            }

            if (showAllLanguages && languageModels.isNotEmpty()) {
                OneUiSquircleIsland(containerColor = palette.cardSurface, contentPadding = PaddingValues(10.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        languageModels.forEach { m ->
                            val isSel = m.bcp47Tag.equals(selectedLangTag, ignoreCase = true)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (isSel) palette.accentContainer else Color.Transparent)
                                    .clickable {
                                        selectedLangTag = m.bcp47Tag
                                        showAllLanguages = false
                                        onSelectLanguage(m.bcp47Tag)
                                        onRetryRecognize(m.bcp47Tag)
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = m.nativeName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSel) palette.onAccentContainer else palette.inkPrimary
                                )
                                Text(
                                    text = when (m.state) {
                                        LanguageModelState.DOWNLOADED -> stringResource(DsR.string.ink_model_ready_badge)
                                        LanguageModelState.DOWNLOADING -> stringResource(DsR.string.ink_model_status_downloading)
                                        else -> stringResource(DsR.string.ink_model_download_btn)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (m.state == LanguageModelState.DOWNLOADED) palette.accentText else palette.inkSecondary
                                )
                            }
                        }
                    }
                }
            }

            val isDownloadingModel = selectedModelInfo?.state == LanguageModelState.DOWNLOADING
            val isModelDownloadFailed = selectedModelInfo?.state == LanguageModelState.ERROR ||
                output.status == RecognitionStatus.MODEL_DOWNLOAD_FAILED
            val isModelMissing = output.status == RecognitionStatus.MODEL_NOT_DOWNLOADED ||
                output.modelMissing ||
                (selectedModelInfo != null && selectedModelInfo.state == LanguageModelState.NOT_DOWNLOADED && output.status != RecognitionStatus.EMPTY_CANVAS)

            when {
                isRecognizing -> {
                    OneUiSquircleIsland(containerColor = palette.cardSurface, contentPadding = PaddingValues(18.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.5.dp,
                                color = palette.accentFill
                            )
                            Text(
                                text = stringResource(DsR.string.ink_recognizing_progress),
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.inkPrimary
                            )
                        }
                    }
                }

                output.status == RecognitionStatus.EMPTY_CANVAS -> {
                    OneUiSquircleIsland(containerColor = palette.cardSurface, contentPadding = PaddingValues(16.dp)) {
                        Text(
                            text = stringResource(DsR.string.ink_recognition_empty_canvas),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.inkSecondary
                        )
                    }
                }

                isDownloadingModel -> {
                    OneUiSquircleIsland(containerColor = palette.cardSurface, contentPadding = PaddingValues(16.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.5.dp,
                                color = palette.accentFill
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(DsR.string.ink_model_status_downloading),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.inkPrimary
                                )
                                Text(
                                    text = "${selectedLangInfo.nativeName} (~${selectedLangInfo.approxSizeMb} MB)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.inkSecondary
                                )
                            }
                        }
                    }
                }

                isModelDownloadFailed -> {
                    OneUiSquircleIsland(containerColor = palette.cardSurface, contentPadding = PaddingValues(16.dp)) {
                        val reason = when {
                            selectedModelInfo?.errorMessage == "offline" -> stringResource(DsR.string.ink_model_offline_notice)
                            !selectedModelInfo?.errorMessage.isNullOrBlank() -> selectedModelInfo!!.errorMessage!!
                            !output.errorMessage.isNullOrBlank() -> output.errorMessage!!
                            else -> stringResource(DsR.string.ink_model_status_error)
                        }
                        Text(
                            text = reason,
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.dangerText
                        )
                        Spacer(Modifier.height(10.dp))
                        SkaldaPrimaryButton(
                            text = stringResource(DsR.string.ink_action_retry),
                            icon = Icons.Outlined.Refresh,
                            onClick = { onDownloadLanguage(selectedLangTag) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                isModelMissing -> {
                    OneUiSquircleIsland(containerColor = palette.cardSurface, contentPadding = PaddingValues(16.dp)) {
                        Text(
                            text = stringResource(
                                DsR.string.ink_model_missing_prompt_fmt,
                                selectedLangInfo.nativeName
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.inkPrimary
                        )
                        Spacer(Modifier.height(10.dp))
                        SkaldaPrimaryButton(
                            text = stringResource(
                                DsR.string.ink_model_download_lang_fmt,
                                selectedLangInfo.nativeName,
                                selectedLangInfo.approxSizeMb
                            ),
                            icon = Icons.Outlined.Download,
                            onClick = { onDownloadLanguage(selectedLangTag) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                output.status == RecognitionStatus.RECOGNITION_ERROR -> {
                    OneUiSquircleIsland(containerColor = palette.cardSurface, contentPadding = PaddingValues(16.dp)) {
                        Text(
                            text = stringResource(
                                DsR.string.ink_recognition_error_fmt,
                                output.errorMessage ?: stringResource(DsR.string.ink_model_status_error)
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.dangerText
                        )
                        Spacer(Modifier.height(10.dp))
                        SkaldaTonalButton(
                            text = stringResource(DsR.string.ink_action_retry),
                            icon = Icons.Outlined.Refresh,
                            onClick = { onRetryRecognize(selectedLangTag) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                editableLines.isEmpty() && editedText.isBlank() -> {
                    OneUiSquircleIsland(containerColor = palette.cardSurface, contentPadding = PaddingValues(16.dp)) {
                        Text(
                            text = stringResource(DsR.string.ink_recognition_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.inkSecondary
                        )
                        Spacer(Modifier.height(10.dp))
                        SkaldaTonalButton(
                            text = stringResource(DsR.string.ink_action_retry),
                            icon = Icons.Outlined.Refresh,
                            onClick = { onRetryRecognize(selectedLangTag) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                else -> {
                    // Interactive Top-3 Word Candidate Chips
                    val hasAlternatives = editableLines.any { line -> line.words.any { it.alternatives.isNotEmpty() } }
                    if (hasAlternatives) {
                        Text(
                            text = stringResource(DsR.string.ink_candidates_hint),
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.inkSecondary
                        )
                        OneUiSquircleIsland(containerColor = palette.cardSurface, contentPadding = PaddingValues(12.dp)) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                editableLines.forEachIndexed { lineIdx, line ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        line.words.forEachIndexed { wordIdx, word ->
                                            val isSelected = selectedWordForAlternatives == (lineIdx to wordIdx)
                                            val hasAlt = word.alternatives.isNotEmpty()
                                            Surface(
                                                shape = RoundedCornerShape(12.dp),
                                                color = when {
                                                    isSelected -> palette.accentFill
                                                    hasAlt -> palette.accentContainer
                                                    else -> palette.tonalSurface
                                                },
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .clickable(enabled = hasAlt) {
                                                        selectedWordForAlternatives = if (isSelected) null else (lineIdx to wordIdx)
                                                    }
                                            ) {
                                                Text(
                                                    text = word.text,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = if (hasAlt) FontWeight.SemiBold else FontWeight.Normal,
                                                    color = when {
                                                        isSelected -> palette.onAccentFill
                                                        hasAlt -> palette.onAccentContainer
                                                        else -> palette.inkPrimary
                                                    },
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                selectedWordForAlternatives?.let { (lIdx, wIdx) ->
                                    val targetWord = editableLines.getOrNull(lIdx)?.words?.getOrNull(wIdx)
                                    if (targetWord != null && targetWord.alternatives.isNotEmpty()) {
                                        HorizontalDivider(color = palette.divider)
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            targetWord.alternatives.forEach { alt ->
                                                SkaldaSelectablePill(
                                                    text = alt,
                                                    selected = false,
                                                    cornerRadius = 12.dp,
                                                    onClick = {
                                                        val nextLines = editableLines.mapIndexed { idx, ln ->
                                                            if (idx != lIdx) ln
                                                            else {
                                                                val nextWords = ln.words.mapIndexed { wi, w ->
                                                                    if (wi != wIdx) w
                                                                    else w.copy(
                                                                        text = alt,
                                                                        alternatives = (listOf(w.text) + w.alternatives.filter { it != alt }).take(2)
                                                                    )
                                                                }
                                                                ln.copy(
                                                                    text = nextWords.joinToString(" ") { it.text },
                                                                    words = nextWords
                                                                )
                                                            }
                                                        }
                                                        editableLines = nextLines
                                                        editedText = nextLines.joinToString("\n") { l ->
                                                            when (l.suggestedBlockType) {
                                                                BlockType.TODO -> if (l.checked == true) "[x] ${l.text}" else "[ ] ${l.text}"
                                                                BlockType.BULLETED -> "• ${l.text}"
                                                                else -> l.text
                                                            }
                                                        }
                                                        selectedWordForAlternatives = null
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Editable result box
                    OutlinedTextField(
                        value = editedText,
                        onValueChange = { editedText = it },
                        shape = RoundedCornerShape(18.dp),
                        colors = skaldaOutlinedTextFieldColors(),
                        minLines = 3,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth()
                    )

                    // Three crisp Concept A action buttons
                    SkaldaPrimaryButton(
                        text = stringResource(DsR.string.ink_action_replace_blocks),
                        icon = Icons.Outlined.AutoAwesome,
                        onClick = { onReplaceWithBlocks(rebuildLinesFromText(editedText)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    SkaldaTonalButton(
                        text = stringResource(DsR.string.ink_action_insert_below),
                        icon = Icons.Outlined.PostAdd,
                        onClick = { onInsertBelow(rebuildLinesFromText(editedText)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    SkaldaTonalButton(
                        text = stringResource(DsR.string.ink_action_copy_text),
                        icon = Icons.Outlined.ContentCopy,
                        onClick = {
                            context.getSystemService(ClipboardManager::class.java)
                                ?.setPrimaryClip(ClipData.newPlainText("handwriting", editedText))
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

/**
 * Offline Language Model Picker & Quick RU <-> EN switcher bottom sheet directly reachable from the Ink Toolbar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InkLanguagePickerSheet(
    models: List<InkLanguageModelInfo>,
    activeBcp47Tag: String,
    onSelectLanguage: (String) -> Unit,
    onDownloadModel: (String) -> Unit,
    onDeleteModel: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalSkaldaPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val navBarsBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.elevatedMenuSurface,
        contentColor = palette.inkPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(DsR.string.ink_recognition_language),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = palette.inkPrimary
            )
            // 1-tap RU <-> EN fast switch row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SkaldaSelectablePill(
                    text = "Русский (RU)",
                    selected = activeBcp47Tag.equals("ru", ignoreCase = true),
                    onClick = { onSelectLanguage("ru"); onDismiss() },
                    modifier = Modifier.weight(1f)
                )
                SkaldaSelectablePill(
                    text = "English (EN)",
                    selected = activeBcp47Tag.equals("en", ignoreCase = true),
                    onClick = { onSelectLanguage("en"); onDismiss() },
                    modifier = Modifier.weight(1f)
                )
            }

            LazyColumn(
                modifier = Modifier.heightIn(max = 380.dp),
                contentPadding = PaddingValues(bottom = navBarsBottom + 20.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(models, key = { it.bcp47Tag }) { model ->
                    val isSelected = model.bcp47Tag.equals(activeBcp47Tag, ignoreCase = true)
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = if (isSelected) palette.accentContainer else palette.cardSurface,
                        border = BorderStroke(1.dp, if (isSelected) palette.accentFill else palette.borderSubtle),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .clickable {
                                onSelectLanguage(model.bcp47Tag)
                                onDismiss()
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = model.nativeName,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) palette.onAccentContainer else palette.inkPrimary
                                )
                                val statusText = when (model.state) {
                                    LanguageModelState.DOWNLOADED -> stringResource(DsR.string.ink_model_status_downloaded)
                                    LanguageModelState.DOWNLOADING -> stringResource(DsR.string.ink_model_status_downloading)
                                    LanguageModelState.ERROR -> if (model.errorMessage == "offline") {
                                        stringResource(DsR.string.ink_model_offline_notice)
                                    } else {
                                        stringResource(DsR.string.ink_model_status_error)
                                    }
                                    LanguageModelState.UNSUPPORTED -> stringResource(DsR.string.ink_model_status_error)
                                    LanguageModelState.NOT_DOWNLOADED -> stringResource(
                                        DsR.string.ink_model_download_size_fmt,
                                        model.approxSizeMb
                                    )
                                }
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (model.state == LanguageModelState.ERROR) {
                                        palette.dangerText
                                    } else if (isSelected) {
                                        palette.onAccentContainer.copy(alpha = 0.85f)
                                    } else {
                                        palette.inkSecondary
                                    }
                                )
                            }
                            when (model.state) {
                                LanguageModelState.DOWNLOADING -> {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(22.dp),
                                        strokeWidth = 2.5.dp,
                                        color = palette.accentFill
                                    )
                                }
                                LanguageModelState.DOWNLOADED -> {
                                    IconButton(onClick = { onDeleteModel(model.bcp47Tag) }) {
                                        Icon(
                                            Icons.Outlined.DeleteOutline,
                                            contentDescription = stringResource(DsR.string.common_delete),
                                            tint = if (isSelected) palette.onAccentContainer else palette.inkSecondary
                                        )
                                    }
                                }
                                else -> {
                                    SkaldaTonalButton(
                                        text = stringResource(DsR.string.ink_model_download_btn),
                                        onClick = { onDownloadModel(model.bcp47Tag) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Reusable Ink Library Picker: allows inserting an already saved Ink block or Ink page
 * into the current page either as a standalone Copy or as a Linked Reference.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InkLibraryPickerSheet(
    items: List<SavedInkLibraryItem>,
    resolveAssetFile: (String) -> File?,
    onInsertItem: (item: SavedInkLibraryItem, asReference: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalSkaldaPalette.current
    val untitledStr = stringResource(DsR.string.untitled)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val navBarsBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.elevatedMenuSurface,
        contentColor = palette.inkPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(DsR.string.ink_library_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = palette.inkPrimary
            )
            if (items.isEmpty()) {
                OneUiSquircleIsland(containerColor = palette.cardSurface, contentPadding = PaddingValues(18.dp)) {
                    Text(
                        text = stringResource(DsR.string.ink_library_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.inkSecondary
                    )
                }
                Spacer(Modifier.height(navBarsBottom + 16.dp))
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 420.dp),
                    contentPadding = PaddingValues(bottom = navBarsBottom + 20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(items, key = { it.blockId }) { entry ->
                        val previewBmp = remember(entry.previewAssetHash) {
                            entry.previewAssetHash?.let { h ->
                                resolveAssetFile(h)?.takeIf { it.exists() }?.let { f ->
                                    runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull()
                                }
                            }
                        }
                        OneUiSquircleIsland(
                            containerColor = palette.cardSurface,
                            cornerRadius = 22.dp,
                            contentPadding = PaddingValues(14.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(entry.pageIcon ?: "🖋️")
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = SkaldaLocaleManager.resolveDisplayTitle(entry.pageTitle, untitledStr),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = palette.inkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = entry.recognizedText.ifBlank {
                                                stringResource(DsR.string.ink_strokes_count_fmt, entry.strokeCount)
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.inkSecondary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (previewBmp != null) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(72.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(Color(ConceptATokens.Light.sheet.toComposeInt()))
                                    ) {
                                        Image(
                                            bitmap = previewBmp.asImageBitmap(),
                                            contentDescription = null,
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier.fillMaxSize().padding(6.dp)
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    SkaldaPrimaryButton(
                                        text = stringResource(DsR.string.ink_insert_copy),
                                        onClick = { onInsertItem(entry, false); onDismiss() },
                                        modifier = Modifier.weight(1f)
                                    )
                                    SkaldaTonalButton(
                                        text = stringResource(DsR.string.ink_insert_reference),
                                        onClick = { onInsertItem(entry, true); onDismiss() },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
