package com.skalda.feature.editor.ink

import com.skalda.core.model.BlockType
import com.skalda.core.model.InkStroke
import kotlinx.coroutines.flow.StateFlow

data class RecognitionCandidate(
    val text: String,
    val score: Float? = null
)

data class RecognizedWord(
    val text: String,
    val alternatives: List<String> = emptyList(),
    val confidence: Float = 1.0f
)

data class RecognizedLine(
    val text: String,
    val words: List<RecognizedWord>,
    val suggestedBlockType: BlockType = BlockType.PARAGRAPH,
    val checked: Boolean? = null,
    val strokeIds: List<String> = emptyList()
)

enum class RecognitionStatus {
    SUCCESS,
    EMPTY_CANVAS,
    MODEL_NOT_DOWNLOADED,
    MODEL_DOWNLOAD_FAILED,
    NO_TEXT_RECOGNIZED,
    RECOGNITION_ERROR
}

data class RecognitionOutput(
    val fullText: String,
    val lines: List<RecognizedLine>,
    val languageTag: String,
    val status: RecognitionStatus = when {
        fullText.isNotBlank() -> RecognitionStatus.SUCCESS
        else -> RecognitionStatus.NO_TEXT_RECOGNIZED
    },
    val inputStrokeCount: Int = 0,
    val modelMissing: Boolean = status == RecognitionStatus.MODEL_NOT_DOWNLOADED,
    val errorMessage: String? = null
)

interface InkDiagnosticsLogger {
    fun d(message: String) {}
    fun w(message: String, throwable: Throwable? = null) {}
    fun e(message: String, throwable: Throwable? = null) {}

    companion object {
        val NOOP: InkDiagnosticsLogger = object : InkDiagnosticsLogger {}
    }
}

enum class LanguageModelState {
    NOT_DOWNLOADED,
    DOWNLOADING,
    DOWNLOADED,
    UNSUPPORTED,
    ERROR
}

data class InkLanguageModelInfo(
    val appLocaleTag: String,
    val bcp47Tag: String,
    val shortCode: String,
    val nativeName: String,
    val approxSizeMb: Int,
    val state: LanguageModelState,
    val errorMessage: String? = null
)

/**
 * Low-level on-device handwriting recognizer backend decoupled from ML Kit SDK
 * so [InkSegmentationPipeline] is 100% deterministic and unit-testable on the JVM.
 */
interface RawInkBackend {
    suspend fun isModelDownloaded(bcp47Tag: String): Boolean
    suspend fun recognizeSegment(
        strokes: List<InkStroke>,
        bcp47Tag: String,
        writingAreaWidth: Float,
        writingAreaHeight: Float,
        preContext: String
    ): List<RecognitionCandidate>
}

/**
 * Clean business-logic interface for on-device offline handwriting recognition & model management.
 */
interface HandwritingRecognizer {
    val modelsState: StateFlow<List<InkLanguageModelInfo>>

    suspend fun refreshModelStatuses()
    suspend fun downloadModel(bcp47Tag: String): Result<Unit>
    suspend fun deleteModel(bcp47Tag: String): Result<Unit>
    suspend fun isModelDownloaded(bcp47Tag: String): Boolean

    suspend fun recognize(
        strokes: List<InkStroke>,
        primaryLanguageTag: String,
        secondaryLanguageTag: String? = null
    ): RecognitionOutput
}

/**
 * Maps all 12 Skalda application locales cleanly to verified ML Kit Digital Ink BCP-47 model tags.
 */
object InkLanguageRegistry {
    data class SupportedInkLanguage(
        val appLocaleTag: String,
        val bcp47Tag: String,
        val shortCode: String,
        val nativeName: String,
        val approxSizeMb: Int
    )

    val ALL: List<SupportedInkLanguage> = listOf(
        SupportedInkLanguage("ru-RU", "ru", "RU", "Русский", 19),
        SupportedInkLanguage("en-US", "en", "EN", "English", 18),
        SupportedInkLanguage("de-DE", "de", "DE", "Deutsch", 18),
        SupportedInkLanguage("es-ES", "es", "ES", "Español", 18),
        SupportedInkLanguage("fr-FR", "fr", "FR", "Français", 18),
        SupportedInkLanguage("it-IT", "it", "IT", "Italiano", 18),
        SupportedInkLanguage("pt-BR", "pt-BR", "PT", "Português (Brasil)", 18),
        SupportedInkLanguage("tr-TR", "tr", "TR", "Türkçe", 17),
        SupportedInkLanguage("ar-SA", "ar", "AR", "العربية", 19),
        SupportedInkLanguage("ja-JP", "ja", "JA", "日本語", 22),
        SupportedInkLanguage("ko-KR", "ko", "KO", "한국어", 20),
        SupportedInkLanguage("zh-CN", "zh-Hani-CN", "ZH", "简体中文", 24)
    )

    fun resolveBcp47(preferredSettingTag: String, activeAppLocaleTag: String): String {
        val raw = if (preferredSettingTag.isBlank() || preferredSettingTag.equals("auto", ignoreCase = true)) {
            activeAppLocaleTag
        } else {
            preferredSettingTag
        }
        return mapToBcp47(raw)
    }

    fun mapToBcp47(tag: String): String {
        val normalized = tag.trim().replace('_', '-')
        ALL.firstOrNull {
            it.bcp47Tag.equals(normalized, ignoreCase = true) ||
                it.appLocaleTag.equals(normalized, ignoreCase = true) ||
                it.shortCode.equals(normalized, ignoreCase = true)
        }?.let { return it.bcp47Tag }

        val langPrefix = normalized.substringBefore('-').lowercase()
        ALL.firstOrNull {
            it.appLocaleTag.substringBefore('-').equals(langPrefix, ignoreCase = true) ||
                it.bcp47Tag.substringBefore('-').equals(langPrefix, ignoreCase = true)
        }?.let { return it.bcp47Tag }

        return "en"
    }

    fun infoFor(bcp47Tag: String): SupportedInkLanguage =
        ALL.firstOrNull { it.bcp47Tag.equals(bcp47Tag, ignoreCase = true) }
            ?: ALL.firstOrNull { it.bcp47Tag == mapToBcp47(bcp47Tag) }
            ?: ALL[1]
}
