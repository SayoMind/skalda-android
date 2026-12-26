package com.skalda.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

enum class InkTool(val wireName: String) {
    FOUNTAIN_PEN("fountain_pen"),
    BALLPOINT("ballpoint"),
    PENCIL("pencil"),
    HIGHLIGHTER("highlighter");

    companion object {
        fun fromWire(value: String?): InkTool =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) } ?: FOUNTAIN_PEN
    }
}

enum class InkPaperTemplate(val wireName: String) {
    BLANK("blank"),
    RULED("ruled"),
    DOT_GRID("dot_grid"),
    SQUARED_GRID("squared_grid"),
    CORNELL("cornell");

    companion object {
        fun fromWire(value: String?): InkPaperTemplate =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) } ?: BLANK
    }
}

enum class InkColorRole(val wireName: String) {
    INK_PRIMARY("ink_primary"),
    CRANBERRY("cranberry"),
    OCHRE("ochre"),
    MOSS("moss"),
    SLATE("slate"),
    PLUM("plum"),
    CUSTOM("custom");

    companion object {
        fun fromWire(value: String?): InkColorRole =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) } ?: INK_PRIMARY
    }
}

enum class InkEraserMode(val wireName: String) {
    STROKE("stroke"),
    POINT("point");

    companion object {
        fun fromWire(value: String?): InkEraserMode =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) } ?: STROKE
    }
}

enum class StylusButtonAction(val wireName: String) {
    ERASER("eraser"),
    LASSO("lasso");

    companion object {
        fun fromWire(value: String?): StylusButtonAction =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) } ?: ERASER
    }
}

@Serializable
data class StylusSettings(
    val stylusOnlyMode: Boolean = true,
    val primaryButtonAction: StylusButtonAction = StylusButtonAction.ERASER,
    val eraserMode: InkEraserMode = InkEraserMode.STROKE,
    val holdToSnapEnabled: Boolean = true,
    val scratchOutEnabled: Boolean = false,
    val hoverCursorEnabled: Boolean = true,
    val liveInkToTextEnabled: Boolean = false,
    val fingerTapUndoRedoEnabled: Boolean = true,
    val defaultPaperTemplate: InkPaperTemplate = InkPaperTemplate.RULED,
    val recognitionLanguageTag: String = "auto",
    val secondaryLanguageTag: String = "en"
)

@Serializable
data class InkPoint(
    val x: Float,
    val y: Float,
    val pressure: Float = 0.5f,
    val tilt: Float = 0f,
    val timestampMs: Long = 0L
)

@Serializable
data class InkStroke(
    val id: String,
    val tool: InkTool = InkTool.FOUNTAIN_PEN,
    val colorRole: String = InkColorRole.INK_PRIMARY.wireName,
    val customColorHex: String? = null,
    val baseWidth: Float = 3.8f,
    val points: List<InkPoint> = emptyList()
)

/**
 * Full-fidelity handwritten ink document stored inside a Skalda `ink` (or legacy `sketch`) block's `propsJson`.
 * Includes `previewAsset` (`asset:<sha256>`) and `hash` (`<sha256>`) so P2P chunk sync and Skalda Windows
 * automatically transfer and display a crisp transparent PNG preview without breaking block schema v4.
 */
@Serializable
data class InkDocument(
    val version: Int = 1,
    val paperTemplate: InkPaperTemplate = InkPaperTemplate.BLANK,
    val canvasWidth: Float = 1200f,
    val canvasHeight: Float = 420f,
    val strokes: List<InkStroke> = emptyList(),
    @SerialName("previewAsset")
    val previewAsset: String? = null,
    @SerialName("hash")
    val previewHash: String? = null,
    val recognizedText: String = "",
    val languageTag: String? = null,
    val sourceRefBlockId: String? = null,
    val revision: Long = 0L
)

@Serializable
data class SavedInkLibraryItem(
    val blockId: String,
    val pageId: String,
    val pageTitle: String,
    val pageIcon: String?,
    val isInkPage: Boolean,
    val strokeCount: Int,
    val previewAssetHash: String?,
    val recognizedText: String,
    val updatedAt: Long
)

object InkDocumentSerializer {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    const val PAGE_KIND_INK = "ink"

    fun encode(doc: InkDocument): String {
        val normalizedHash = doc.previewHash?.lowercase()
            ?: doc.previewAsset?.removePrefix("asset:")?.takeIf { it.length == 64 }?.lowercase()
        val normalizedAsset = normalizedHash?.let { "asset:$it" } ?: doc.previewAsset
        return json.encodeToString(
            InkDocument.serializer(),
            doc.copy(previewAsset = normalizedAsset, previewHash = normalizedHash)
        )
    }

    fun decode(propsJson: String?): InkDocument {
        val raw = propsJson?.trim().orEmpty()
        if (raw.isEmpty() || raw == "{}") return InkDocument()
        // First try modern InkDocument format
        runCatching {
            val obj = json.parseToJsonElement(raw).jsonObject
            val strokesEl = obj["strokes"]
            val isLegacyNestedArray = strokesEl != null &&
                strokesEl.jsonArray.firstOrNull()?.let { it !is JsonObject } == true
            if (!isLegacyNestedArray) {
                return json.decodeFromString(InkDocument.serializer(), raw)
            }
        }
        // Fallback: parse legacy BlockType.SKETCH `{"strokes":[[[x,y],...]]}` format cleanly
        return decodeLegacySketch(raw)
    }

    private fun decodeLegacySketch(propsJson: String): InkDocument {
        val strokes = mutableListOf<InkStroke>()
        runCatching {
            val obj = json.parseToJsonElement(propsJson).jsonObject
            val arr = obj["strokes"]?.jsonArray ?: return InkDocument()
            arr.forEachIndexed { idx, strokeEl ->
                val pts = strokeEl.jsonArray.mapNotNull { ptEl ->
                    val pair = ptEl.jsonArray
                    val x = pair.getOrNull(0)?.jsonPrimitive?.content?.toFloatOrNull() ?: return@mapNotNull null
                    val y = pair.getOrNull(1)?.jsonPrimitive?.content?.toFloatOrNull() ?: return@mapNotNull null
                    InkPoint(x = x, y = y, pressure = 0.5f, tilt = 0f, timestampMs = idx * 100L)
                }
                if (pts.size >= 2) {
                    strokes.add(
                        InkStroke(
                            id = "legacy_$idx",
                            tool = InkTool.FOUNTAIN_PEN,
                            colorRole = InkColorRole.INK_PRIMARY.wireName,
                            baseWidth = 3.8f,
                            points = pts
                        )
                    )
                }
            }
        }
        return InkDocument(strokes = strokes)
    }

    fun extractRecognizedText(propsJson: String?): String {
        val raw = propsJson?.trim().orEmpty()
        if (raw.isEmpty() || !raw.contains("recognizedText")) return ""
        return runCatching {
            val obj = json.parseToJsonElement(raw).jsonObject
            (obj["recognizedText"] as? JsonPrimitive)?.content.orEmpty()
        }.getOrDefault("")
    }

    fun buildInkPageProps(template: InkPaperTemplate): String =
        buildJsonObject {
            put("pageKind", PAGE_KIND_INK)
            put("paperTemplate", template.wireName)
        }.toString()

    fun isInkPageProps(propsJson: String?): Boolean {
        val raw = propsJson?.trim().orEmpty()
        if (raw.isEmpty() || !raw.contains("pageKind")) return false
        return runCatching {
            val obj = json.parseToJsonElement(raw).jsonObject
            (obj["pageKind"] as? JsonPrimitive)?.content == PAGE_KIND_INK
        }.getOrDefault(false)
    }
}
