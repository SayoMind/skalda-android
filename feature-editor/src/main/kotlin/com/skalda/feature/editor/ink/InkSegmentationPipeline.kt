package com.skalda.feature.editor.ink

import com.skalda.core.model.BlockType
import com.skalda.core.model.InkPoint
import com.skalda.core.model.InkStroke
import com.skalda.core.model.InkTool
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

data class SegmentedInkLine(
    val strokes: List<InkStroke>,
    val deskewedStrokes: List<InkStroke>,
    val deskewAngleDeg: Float,
    val writingAreaWidth: Float,
    val writingAreaHeight: Float,
    val suggestedBlockType: BlockType,
    val checkboxChecked: Boolean? = null,
    val startsNewParagraph: Boolean = false
)

/**
 * High-accuracy preprocessing, segmentation & postprocessing pipeline specifically engineered
 * to eliminate common handwriting recognition failures in Russian cursive and mixed RU/EN notes:
 *
 * 1. Filters out HIGHLIGHTER strokes, long horizontal underlines, and enclosing frame boxes.
 * 2. Estimates local baseline skew angle (up to ±12°) and rotates strokes into level line bands.
 * 3. Attaches delayed diacritics & late corrections (dots over `ё`, breve over `й`, `t`-bars, `i`-dots)
 *    to their spatially nearest line/word rather than spawning orphan lines.
 * 4. Orders words left-to-right while preserving authentic `timestampMs` stroke sequence inside each word
 *    (critical for distinguishing Russian cursive `ш` vs `и` vs `т`).
 * 5. Detects leading structural markers (`□`/`☑` -> TODO, `-`/`•` -> BULLETED, large title -> H2).
 * 6. Feeds each line with exact `WritingArea` + rolling `preContext` into the recognizer backend,
 *    with optional secondary-language assist for mixed RU+EN/numeric lines and Top-3 interactive word chips.
 */
class InkSegmentationPipeline(
    private val backend: RawInkBackend,
    private val logger: InkDiagnosticsLogger = InkDiagnosticsLogger.NOOP
) {
    companion object {
        private const val MAX_DESKEW_DEG = 12.0f
        private val LATIN_OR_DIGIT_HINT = Regex("""[A-Za-z0-9@#/$%+=_-]{2,}""")
        private val PUNCT_BEFORE_SPACE = Regex("""\s+([,.!?:;»)\]])""")
        private val PUNCT_AFTER_OPEN = Regex("""([«(\[])\s+""")
        private val MULTI_SPACE = Regex("""\s{2,}""")
    }

    /**
     * Pure preprocessing stage: filters junk, clusters into deskewed lines, attaches delayed
     * diacritics by spatial proximity, and detects leading Skalda structural markers.
     */
    fun segmentLines(rawStrokes: List<InkStroke>): List<SegmentedInkLine> {
        val nonEmpty = sanitizeNonHighlighterStrokes(rawStrokes)
        if (nonEmpty.isEmpty()) return emptyList()

        val boundsMap = nonEmpty.associate { it.id to InkGeometryEngine.boundsOf(it.points) }
        val nonTinyHeights = nonEmpty
            .map { boundsMap.getValue(it.id).height }
            .filter { it >= 8f }
            .sorted()
        val medianHeight = if (nonTinyHeights.isNotEmpty()) {
            nonTinyHeights[nonTinyHeights.size / 2].coerceIn(14f, 120f)
        } else {
            28f
        }

        // Step 1: Filter out long underlines and enclosing frames/borders;
        // NEVER discard all strokes if the heuristic over-filters!
        val filtered = filterOutUnderlinesAndFrames(nonEmpty, boundsMap, medianHeight)
        val textStrokes = if (filtered.isNotEmpty()) filtered else {
            logger.w("Underline/frame filter removed all ${nonEmpty.size} strokes; falling back to all ink strokes")
            nonEmpty
        }

        // Step 2: Separate primary body strokes from small diacritic/punctuation marks
        // (so late-written dots on `ё`, breve on `й`, or `t`-crossbars don't skew line clustering!)
        val bodyStrokes = mutableListOf<InkStroke>()
        val smallMarks = mutableListOf<InkStroke>()
        for (s in textStrokes) {
            val b = boundsMap.getValue(s.id)
            val isSmallDiacritic = b.height < medianHeight * 0.62f &&
                b.width < medianHeight * 0.95f &&
                b.height < 24f
            if (isSmallDiacritic) smallMarks.add(s) else bodyStrokes.add(s)
        }

        // If everything is small (e.g. tiny isolated symbols), treat all as body
        if (bodyStrokes.isEmpty()) {
            bodyStrokes.addAll(smallMarks)
            smallMarks.clear()
        }

        // Step 3: Estimate global/local skew angle (clamped to ±12°) from spatially adjacent body strokes
        val globalSkewRad = estimateLineSkewRadians(bodyStrokes, boundsMap, medianHeight)
        val anchorOrigin = InkGeometryEngine.boundsOfStrokes(bodyStrokes)

        // Rotate all strokes into roughly level space for line band clustering
        val rotatedBounds = textStrokes.associate { s ->
            s.id to InkGeometryEngine.boundsOf(rotatePoints(s.points, anchorOrigin.centerX, anchorOrigin.centerY, -globalSkewRad))
        }

        // Step 4: Cluster body strokes into horizontal line bands
        val sortedBody = bodyStrokes.sortedBy { rotatedBounds.getValue(it.id).centerY }
        val clusters = mutableListOf<MutableList<InkStroke>>()
        for (s in sortedBody) {
            val sb = rotatedBounds.getValue(s.id)
            var bestClusterIdx = -1
            var bestScore = Float.POSITIVE_INFINITY
            for (cIdx in clusters.indices) {
                val cb = unionBounds(clusters[cIdx].map { rotatedBounds.getValue(it.id) })
                val vOverlap = min(sb.maxY, cb.maxY) - max(sb.minY, cb.minY)
                val centerDist = abs(sb.centerY - cb.centerY)
                val sameLine = vOverlap > -medianHeight * 0.15f || centerDist < medianHeight * 0.72f
                if (sameLine && centerDist < bestScore) {
                    bestScore = centerDist
                    bestClusterIdx = cIdx
                }
            }
            if (bestClusterIdx >= 0) {
                clusters[bestClusterIdx].add(s)
            } else {
                clusters.add(mutableListOf(s))
            }
        }

        // Step 5: Attach delayed diacritics (`ё`, `й`, `i`, `t`, punctuation) to spatially nearest cluster!
        for (mark in smallMarks) {
            val mb = rotatedBounds.getValue(mark.id)
            var bestIdx = 0
            var bestDist = Float.POSITIVE_INFINITY
            for (cIdx in clusters.indices) {
                for (member in clusters[cIdx]) {
                    val tb = rotatedBounds.getValue(member.id)
                    // Favor marks directly above (`ё`, `й`) or adjacent horizontally to a word stroke
                    val dx = when {
                        mb.centerX < tb.minX -> tb.minX - mb.centerX
                        mb.centerX > tb.maxX -> mb.centerX - tb.maxX
                        else -> 0f
                    }
                    val dy = when {
                        mb.maxY < tb.minY -> (tb.minY - mb.maxY) * 0.65f // Diacritic above letter!
                        mb.minY > tb.maxY -> mb.minY - tb.maxY
                        else -> 0f
                    }
                    val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                    if (dist < bestDist) {
                        bestDist = dist
                        bestIdx = cIdx
                    }
                }
            }
            if (bestDist <= medianHeight * 2.2f) {
                clusters[bestIdx].add(mark)
            } else {
                clusters.add(mutableListOf(mark))
            }
        }

        // Sort line clusters top-to-bottom
        val orderedClusters = clusters.sortedBy { c ->
            unionBounds(c.map { rotatedBounds.getValue(it.id) }).centerY
        }

        val lineHeights = orderedClusters.map { c ->
            unionBounds(c.map { rotatedBounds.getValue(it.id) }).height
        }
        val medianLineHeight = lineHeights.sorted().let { sorted ->
            if (sorted.isEmpty()) medianHeight else sorted[sorted.size / 2].coerceAtLeast(medianHeight)
        }

        val result = mutableListOf<SegmentedInkLine>()
        var prevLineBottom = Float.NEGATIVE_INFINITY

        for (cluster in orderedClusters) {
            // Re-estimate per-line skew (up to ±12°) for curved/drifting Russian cursive lines
            val lineSkewRad = estimateLineSkewRadians(cluster, boundsMap, medianHeight)
                .takeIf { abs(it) > 0.005f } ?: globalSkewRad
            val lineBoundsRaw = InkGeometryEngine.boundsOfStrokes(cluster)
            val deskewedAll = cluster.map { s ->
                s.copy(points = rotatePoints(s.points, lineBoundsRaw.centerX, lineBoundsRaw.centerY, -lineSkewRad))
            }

            // Order strokes into spatial left-to-right word groups, preserving timestampMs order INSIDE each word!
            val orderedDeskewed = orderWordsLeftToRightPreservingIntraWordTimestamps(deskewedAll, medianHeight)
            val orderedRawMap = cluster.associateBy { it.id }
            val orderedRaw = orderedDeskewed.mapNotNull { orderedRawMap[it.id] }

            // Step 6: Detect leading structural markers (`□`/`☑`, `-`/`•`, or large heading)
            val (markerBlockType, checkboxChecked, strippedDeskewed, strippedRaw) =
                detectLeadingStructuralMarker(orderedDeskewed, orderedRaw, medianLineHeight, orderedClusters.size)

            val finalDeskewed = if (strippedDeskewed.isNotEmpty()) strippedDeskewed else orderedDeskewed
            val finalRaw = if (strippedRaw.isNotEmpty()) strippedRaw else orderedRaw
            val finalBounds = InkGeometryEngine.boundsOfStrokes(finalDeskewed)

            val verticalGap = if (prevLineBottom.isFinite()) finalBounds.minY - prevLineBottom else 0f
            val startsNewParagraph = prevLineBottom.isFinite() && verticalGap > medianLineHeight * 1.45f
            prevLineBottom = finalBounds.maxY

            // Normalize deskewed coordinates to positive (0, 0) origin with margin for ML Kit WritingArea
            val margin = 16f
            val normalizedDeskewed = finalDeskewed.map { s ->
                s.copy(
                    points = s.points.map { p ->
                        p.copy(
                            x = p.x - finalBounds.minX + margin,
                            y = p.y - finalBounds.minY + margin
                        )
                    }
                )
            }

            result.add(
                SegmentedInkLine(
                    strokes = finalRaw,
                    deskewedStrokes = enforceMonotonicTimestamps(normalizedDeskewed),
                    deskewAngleDeg = (lineSkewRad * 180.0 / PI).toFloat(),
                    writingAreaWidth = (finalBounds.width + margin * 2f).coerceAtLeast(64f),
                    writingAreaHeight = (finalBounds.height + margin * 2f).coerceAtLeast(36f),
                    suggestedBlockType = markerBlockType,
                    checkboxChecked = checkboxChecked,
                    startsNewParagraph = startsNewParagraph
                )
            )
        }

        return result.ifEmpty {
            logger.w("Line segmentation produced 0 lines for ${nonEmpty.size} strokes; using whole-canvas fallback")
            listOf(buildWholeCanvasFallbackSegment(nonEmpty))
        }
    }

    /**
     * Builds a safe fallback single-line segment containing all non-highlighter strokes
     * normalized to positive `(16f, 16f)` coordinates with monotonic timestamps.
     */
    internal fun buildWholeCanvasFallbackSegment(nonEmptyStrokes: List<InkStroke>): SegmentedInkLine {
        val margin = 16f
        val bounds = InkGeometryEngine.boundsOfStrokes(nonEmptyStrokes)
        val normalized = nonEmptyStrokes.map { s ->
            s.copy(
                points = s.points.map { p ->
                    p.copy(
                        x = p.x - bounds.minX + margin,
                        y = p.y - bounds.minY + margin
                    )
                }
            )
        }
        return SegmentedInkLine(
            strokes = nonEmptyStrokes,
            deskewedStrokes = enforceMonotonicTimestamps(normalized),
            deskewAngleDeg = 0f,
            writingAreaWidth = (bounds.width + margin * 2f).coerceAtLeast(64f),
            writingAreaHeight = (bounds.height + margin * 2f).coerceAtLeast(36f),
            suggestedBlockType = BlockType.PARAGRAPH,
            checkboxChecked = null,
            startsNewParagraph = false
        )
    }

    private fun sanitizeNonHighlighterStrokes(rawStrokes: List<InkStroke>): List<InkStroke> =
        rawStrokes.mapNotNull { stroke ->
            if (stroke.tool == InkTool.HIGHLIGHTER) return@mapNotNull null
            val cleanPts = stroke.points.filter { it.x.isFinite() && it.y.isFinite() }
            if (cleanPts.isEmpty()) null else stroke.copy(points = cleanPts)
        }

    /**
     * Guarantees strictly positive, monotonically non-decreasing `timestampMs` across all points
     * and strokes sent to ML Kit Digital Ink (synthesizing `+16 ms` steps if timestamps are zero
     * or inverted, which would otherwise cause ML Kit to reject or misrecognize cursive strokes).
     */
    internal fun enforceMonotonicTimestamps(strokes: List<InkStroke>): List<InkStroke> {
        var cursorTs = 1_000L
        return strokes.mapIndexed { sIdx, stroke ->
            val firstRaw = stroke.points.firstOrNull()?.timestampMs ?: 0L
            val useRawBase = firstRaw > 0L && firstRaw >= cursorTs
            if (useRawBase) {
                cursorTs = firstRaw
            } else if (sIdx > 0) {
                cursorTs += 40L
            }
            var prevRawTs = firstRaw
            val fixedPts = stroke.points.mapIndexed { pIdx, pt ->
                val nextTs = when {
                    pIdx == 0 -> cursorTs
                    pt.timestampMs > prevRawTs && prevRawTs > 0L -> {
                        val delta = (pt.timestampMs - prevRawTs).coerceIn(1L, 5_000L)
                        cursorTs + delta
                    }
                    else -> cursorTs + 16L
                }
                prevRawTs = pt.timestampMs
                cursorTs = nextTs
                pt.copy(timestampMs = nextTs)
            }
            stroke.copy(points = fixedPts)
        }
    }

    /**
     * Full end-to-end recognition with `WritingArea`, rolling `preContext`, mixed-language assist,
     * punctuation cleanup, transparent error reporting, and Top-3 interactive word chips.
     */
    suspend fun recognize(
        rawStrokes: List<InkStroke>,
        primaryBcp47: String,
        secondaryBcp47: String? = null
    ): RecognitionOutput {
        val nonEmpty = sanitizeNonHighlighterStrokes(rawStrokes)
        logger.d("recognize() called: rawStrokes=${rawStrokes.size}, usableStrokes=${nonEmpty.size}, lang=$primaryBcp47")

        if (nonEmpty.isEmpty()) {
            logger.d("recognize() -> EMPTY_CANVAS (0 usable strokes)")
            return RecognitionOutput(
                fullText = "",
                lines = emptyList(),
                languageTag = primaryBcp47,
                status = RecognitionStatus.EMPTY_CANVAS,
                inputStrokeCount = 0,
                modelMissing = false
            )
        }

        val primaryDownloaded = try {
            backend.isModelDownloaded(primaryBcp47)
        } catch (exc: Throwable) {
            logger.e("Failed to query model status for '$primaryBcp47'", exc)
            return RecognitionOutput(
                fullText = "",
                lines = emptyList(),
                languageTag = primaryBcp47,
                status = RecognitionStatus.RECOGNITION_ERROR,
                inputStrokeCount = nonEmpty.size,
                modelMissing = false,
                errorMessage = exc.message ?: exc::class.java.simpleName
            )
        }

        logger.d("Model '$primaryBcp47' downloaded=$primaryDownloaded")
        if (!primaryDownloaded) {
            return RecognitionOutput(
                fullText = "",
                lines = emptyList(),
                languageTag = primaryBcp47,
                status = RecognitionStatus.MODEL_NOT_DOWNLOADED,
                inputStrokeCount = nonEmpty.size,
                modelMissing = true
            )
        }

        val segmented = segmentLines(nonEmpty).ifEmpty {
            listOf(buildWholeCanvasFallbackSegment(nonEmpty))
        }
        logger.d("Segmented into ${segmented.size} line(s); strokes per line=${segmented.map { it.deskewedStrokes.size }}")

        val secondaryReady = !secondaryBcp47.isNullOrBlank() &&
            !secondaryBcp47.equals(primaryBcp47, ignoreCase = true) &&
            runCatching { backend.isModelDownloaded(secondaryBcp47) }.getOrDefault(false)

        val recognizedLines = mutableListOf<RecognizedLine>()
        val preContextBuffer = StringBuilder()
        var lastError: Throwable? = null

        for ((segIdx, seg) in segmented.withIndex()) {
            val preContext = if (seg.startsNewParagraph) {
                ""
            } else {
                preContextBuffer.toString().takeLast(28)
            }

            val primaryCandidates = try {
                backend.recognizeSegment(
                    strokes = seg.deskewedStrokes,
                    bcp47Tag = primaryBcp47,
                    writingAreaWidth = seg.writingAreaWidth,
                    writingAreaHeight = seg.writingAreaHeight,
                    preContext = preContext
                )
            } catch (exc: Throwable) {
                logger.e("Segment #$segIdx recognition error ($primaryBcp47)", exc)
                lastError = exc
                emptyList()
            }
            logger.d("Segment #$segIdx ($primaryBcp47) candidates=${primaryCandidates.take(3).map { it.text }}")

            val topPrimary = cleanText(primaryCandidates.firstOrNull()?.text.orEmpty())
            val primaryScore = primaryCandidates.firstOrNull()?.score

            // Mixed RU + EN / numeric assist when primary score is weak or Latin/digit tokens appear
            val secondaryCandidates = if (secondaryReady && shouldConsultSecondaryLanguage(topPrimary, primaryScore)) {
                try {
                    backend.recognizeSegment(
                        strokes = seg.deskewedStrokes,
                        bcp47Tag = secondaryBcp47!!,
                        writingAreaWidth = seg.writingAreaWidth,
                        writingAreaHeight = seg.writingAreaHeight,
                        preContext = ""
                    )
                } catch (exc: Throwable) {
                    logger.w("Secondary recognition error ($secondaryBcp47)", exc)
                    emptyList()
                }
            } else {
                emptyList()
            }

            val combinedCandidates = buildList {
                primaryCandidates.take(3).forEach { c ->
                    val cleaned = cleanText(c.text)
                    if (cleaned.isNotBlank()) add(c.copy(text = cleaned))
                }
                secondaryCandidates.take(2).forEach { c ->
                    val cleaned = cleanText(c.text)
                    if (cleaned.isNotBlank() && none { it.text.equals(cleaned, ignoreCase = true) }) {
                        add(c.copy(text = cleaned))
                    }
                }
            }

            val bestText = combinedCandidates.firstOrNull()?.text.orEmpty()
            if (bestText.isBlank()) continue

            val words = buildWordChips(combinedCandidates)
            recognizedLines.add(
                RecognizedLine(
                    text = bestText,
                    words = words,
                    suggestedBlockType = seg.suggestedBlockType,
                    checked = seg.checkboxChecked,
                    strokeIds = seg.strokes.map { it.id }
                )
            )

            if (preContextBuffer.isNotEmpty()) preContextBuffer.append(' ')
            preContextBuffer.append(bestText)
        }

        // Whole-canvas fallback if multi-line segmentation yielded blank candidates despite non-empty strokes
        if (recognizedLines.isEmpty() && lastError == null && (segmented.size > 1 || segmented.first().deskewedStrokes.size < nonEmpty.size)) {
            logger.w("Segmented recognition returned empty; retrying whole-canvas fallback with all ${nonEmpty.size} strokes")
            val fallbackSeg = buildWholeCanvasFallbackSegment(nonEmpty)
            val fallbackCandidates = try {
                backend.recognizeSegment(
                    strokes = fallbackSeg.deskewedStrokes,
                    bcp47Tag = primaryBcp47,
                    writingAreaWidth = fallbackSeg.writingAreaWidth,
                    writingAreaHeight = fallbackSeg.writingAreaHeight,
                    preContext = ""
                )
            } catch (exc: Throwable) {
                logger.e("Whole-canvas fallback recognition error ($primaryBcp47)", exc)
                lastError = exc
                emptyList()
            }
            val cleanedFallback = fallbackCandidates.take(3).mapNotNull { c ->
                val cleaned = cleanText(c.text)
                if (cleaned.isNotBlank()) c.copy(text = cleaned) else null
            }
            val best = cleanedFallback.firstOrNull()?.text.orEmpty()
            if (best.isNotBlank()) {
                recognizedLines.add(
                    RecognizedLine(
                        text = best,
                        words = buildWordChips(cleanedFallback),
                        suggestedBlockType = BlockType.PARAGRAPH,
                        checked = null,
                        strokeIds = nonEmpty.map { it.id }
                    )
                )
            }
        }

        if (recognizedLines.isEmpty()) {
            if (lastError != null) {
                return RecognitionOutput(
                    fullText = "",
                    lines = emptyList(),
                    languageTag = primaryBcp47,
                    status = RecognitionStatus.RECOGNITION_ERROR,
                    inputStrokeCount = nonEmpty.size,
                    modelMissing = false,
                    errorMessage = lastError.message ?: lastError::class.java.simpleName
                )
            }
            return RecognitionOutput(
                fullText = "",
                lines = emptyList(),
                languageTag = primaryBcp47,
                status = RecognitionStatus.NO_TEXT_RECOGNIZED,
                inputStrokeCount = nonEmpty.size,
                modelMissing = false
            )
        }

        val fullText = recognizedLines.joinToString("\n") { line ->
            when (line.suggestedBlockType) {
                BlockType.TODO -> if (line.checked == true) "[x] ${line.text}" else "[ ] ${line.text}"
                BlockType.BULLETED -> "• ${line.text}"
                else -> line.text
            }
        }

        logger.d("recognize() -> SUCCESS: lines=${recognizedLines.size}, text='$fullText'")
        return RecognitionOutput(
            fullText = fullText,
            lines = recognizedLines,
            languageTag = primaryBcp47,
            status = RecognitionStatus.SUCCESS,
            inputStrokeCount = nonEmpty.size,
            modelMissing = false
        )
    }

    internal fun cleanText(raw: String): String {
        if (raw.isBlank()) return ""
        var s = raw.trim()
        s = PUNCT_BEFORE_SPACE.replace(s, "$1")
        s = PUNCT_AFTER_OPEN.replace(s, "$1")
        s = MULTI_SPACE.replace(s, " ")
        return s.trim()
    }

    private fun shouldConsultSecondaryLanguage(topText: String, primaryScore: Float?): Boolean {
        if (topText.isBlank()) return true
        // ML Kit scores are log-probabilities or distances (higher magnitude / negative indicates lower confidence)
        if (primaryScore != null && primaryScore > 1.8f) return true
        if (LATIN_OR_DIGIT_HINT.containsMatchIn(topText)) return true
        return false
    }

    private fun buildWordChips(candidates: List<RecognitionCandidate>): List<RecognizedWord> {
        val topTokens = candidates.firstOrNull()?.text?.split(' ')?.filter { it.isNotBlank() }.orEmpty()
        if (topTokens.isEmpty()) return emptyList()
        val otherTokenLists = candidates.drop(1).map { it.text.split(' ').filter { t -> t.isNotBlank() } }

        return topTokens.mapIndexed { idx, word ->
            val alts = LinkedHashSet<String>()
            for (otherTokens in otherTokenLists) {
                val aligned = otherTokens.getOrNull(idx)
                if (!aligned.isNullOrBlank() && !aligned.equals(word, ignoreCase = false)) {
                    alts.add(aligned)
                }
                if (alts.size >= 2) break
            }
            RecognizedWord(
                text = word,
                alternatives = alts.toList(),
                confidence = if (alts.isEmpty()) 0.96f else 0.78f
            )
        }
    }

    private fun filterOutUnderlinesAndFrames(
        strokes: List<InkStroke>,
        boundsMap: Map<String, InkBounds>,
        medianHeight: Float
    ): List<InkStroke> {
        return strokes.filter { s ->
            val b = boundsMap.getValue(s.id)
            // Long thin horizontal underline beneath text
            val isLongUnderline = b.width > medianHeight * 4.5f &&
                b.height < medianHeight * 0.42f &&
                (b.width / b.height.coerceAtLeast(1f)) > 6.5f

            // Large enclosing frame/box wrapping multiple other strokes
            val isEnclosingFrame = if (b.width > medianHeight * 3.5f && b.height > medianHeight * 2.2f) {
                val enclosedCount = strokes.count { other ->
                    if (other.id == s.id) false
                    else {
                        val ob = boundsMap.getValue(other.id)
                        ob.minX > b.minX + 6f && ob.maxX < b.maxX - 6f &&
                            ob.minY > b.minY + 6f && ob.maxY < b.maxY - 6f
                    }
                }
                enclosedCount >= 3
            } else false

            !isLongUnderline && !isEnclosingFrame
        }
    }

    private fun estimateLineSkewRadians(
        strokes: List<InkStroke>,
        boundsMap: Map<String, InkBounds>,
        medianHeight: Float
    ): Float {
        if (strokes.size < 2) return 0f
        val sortedByX = strokes.sortedBy { boundsMap.getValue(it.id).centerX }
        val angles = mutableListOf<Float>()
        for (i in 0 until sortedByX.size - 1) {
            val a = boundsMap.getValue(sortedByX[i].id)
            val b = boundsMap.getValue(sortedByX[i + 1].id)
            val dx = b.centerX - a.centerX
            val dy = b.centerY - a.centerY
            if (dx > medianHeight * 0.4f && dx < medianHeight * 5.0f && abs(dy) < medianHeight * 1.1f) {
                val ang = atan2(dy.toDouble(), dx.toDouble()).toFloat()
                val maxRad = (MAX_DESKEW_DEG * PI / 180.0).toFloat()
                if (abs(ang) <= maxRad * 1.25f) {
                    angles.add(ang)
                }
            }
        }
        if (angles.isEmpty()) return 0f
        angles.sort()
        val medianAng = angles[angles.size / 2]
        val maxRad = (MAX_DESKEW_DEG * PI / 180.0).toFloat()
        return medianAng.coerceIn(-maxRad, maxRad)
    }

    /**
     * Groups strokes within a line into horizontal words, sorts words strictly left-to-right,
     * and preserves authentic `timestampMs` stroke sequence INSIDE each word so cursive letters
     * (`ш`, `и`, `т`, `ж`, `ё`) keep their exact temporal stroke dynamics.
     */
    private fun orderWordsLeftToRightPreservingIntraWordTimestamps(
        deskewedStrokes: List<InkStroke>,
        medianHeight: Float
    ): List<InkStroke> {
        if (deskewedStrokes.size <= 1) return deskewedStrokes
        val bMap = deskewedStrokes.associate { it.id to InkGeometryEngine.boundsOf(it.points) }
        val byX = deskewedStrokes.sortedBy { bMap.getValue(it.id).minX }
        val wordGapThreshold = (medianHeight * 0.52f).coerceIn(12f, 48f)

        val words = mutableListOf<MutableList<InkStroke>>()
        var curMaxX = Float.NEGATIVE_INFINITY
        for (s in byX) {
            val b = bMap.getValue(s.id)
            if (words.isEmpty() || b.minX - curMaxX > wordGapThreshold) {
                words.add(mutableListOf(s))
                curMaxX = b.maxX
            } else {
                words.last().add(s)
                curMaxX = max(curMaxX, b.maxX)
            }
        }

        // Preserve timestampMs order inside each word; normalize monotonically across words if edited out of order
        val ordered = mutableListOf<InkStroke>()
        var runningTs = 0L
        for (word in words) {
            val sortedInside = word.sortedBy { it.points.firstOrNull()?.timestampMs ?: 0L }
            for (stroke in sortedInside) {
                val baseTs = stroke.points.firstOrNull()?.timestampMs ?: runningTs
                val shifted = if (baseTs < runningTs) {
                    val delta = (runningTs + 40L) - baseTs
                    stroke.copy(points = stroke.points.map { p -> p.copy(timestampMs = p.timestampMs + delta) })
                } else stroke
                runningTs = max(runningTs, shifted.points.lastOrNull()?.timestampMs ?: runningTs) + 10L
                ordered.add(shifted)
            }
        }
        return ordered
    }

    private data class MarkerResult(
        val blockType: BlockType,
        val checked: Boolean?,
        val remainingDeskewed: List<InkStroke>,
        val remainingRaw: List<InkStroke>
    )

    private fun detectLeadingStructuralMarker(
        deskewed: List<InkStroke>,
        raw: List<InkStroke>,
        medianLineHeight: Float,
        totalLines: Int
    ): MarkerResult {
        if (deskewed.size < 2) {
            val onlyBounds = InkGeometryEngine.boundsOfStrokes(deskewed)
            val isHeading = totalLines > 1 && onlyBounds.height > medianLineHeight * 1.48f
            return MarkerResult(
                if (isHeading) BlockType.HEADING_2 else BlockType.PARAGRAPH,
                null,
                deskewed,
                raw
            )
        }

        val first = deskewed.first()
        val firstB = InkGeometryEngine.boundsOf(first.points)
        val secondB = InkGeometryEngine.boundsOf(deskewed[1].points)
        val gapAfterFirst = secondB.minX - firstB.maxX
        val lineBounds = InkGeometryEngine.boundsOfStrokes(deskewed)

        // 1. Drawn checkbox square `□` (closed roughly square stroke separated from the text)
        val isSquareish = firstB.width in (medianLineHeight * 0.35f)..(medianLineHeight * 1.35f) &&
            firstB.height in (medianLineHeight * 0.35f)..(medianLineHeight * 1.35f) &&
            (max(firstB.width, firstB.height) / min(firstB.width, firstB.height).coerceAtLeast(1f)) <= 1.55f
        val firstClosed = first.points.size >= 4 &&
            hypot(
                (first.points.last().x - first.points.first().x).toDouble(),
                (first.points.last().y - first.points.first().y).toDouble()
            ).toFloat() <= max(firstB.width, firstB.height) * 0.45f

        if (isSquareish && firstClosed) {
            // Check if the 2nd stroke is a checkmark inside the square (`☑`)
            val secondInsideBox = deskewed.size >= 3 &&
                secondB.minX >= firstB.minX - 6f && secondB.maxX <= firstB.maxX + 10f &&
                secondB.minY >= firstB.minY - 8f && secondB.maxY <= firstB.maxY + 8f
            if (secondInsideBox) {
                val thirdB = InkGeometryEngine.boundsOf(deskewed[2].points)
                if (thirdB.minX - firstB.maxX >= medianLineHeight * 0.18f) {
                    return MarkerResult(BlockType.TODO, true, deskewed.drop(2), raw.drop(2))
                }
            } else if (gapAfterFirst >= medianLineHeight * 0.18f) {
                return MarkerResult(BlockType.TODO, false, deskewed.drop(1), raw.drop(1))
            }
        }

        // 2. Leading dash `-` or bullet dot `•` separated from the following word
        val isDash = firstB.width in (medianLineHeight * 0.25f)..(medianLineHeight * 1.1f) &&
            firstB.height < medianLineHeight * 0.32f &&
            (firstB.width / firstB.height.coerceAtLeast(1f)) >= 2.2f
        val isBulletDot = firstB.width < medianLineHeight * 0.36f &&
            firstB.height < medianLineHeight * 0.36f &&
            abs(firstB.centerY - lineBounds.centerY) < medianLineHeight * 0.35f

        if ((isDash || isBulletDot) && gapAfterFirst >= medianLineHeight * 0.22f) {
            return MarkerResult(BlockType.BULLETED, null, deskewed.drop(1), raw.drop(1))
        }

        // 3. Large emphasized heading line -> H2
        if (totalLines > 1 && lineBounds.height > medianLineHeight * 1.48f) {
            return MarkerResult(BlockType.HEADING_2, null, deskewed, raw)
        }

        return MarkerResult(BlockType.PARAGRAPH, null, deskewed, raw)
    }

    private fun rotatePoints(pts: List<InkPoint>, cx: Float, cy: Float, angleRad: Float): List<InkPoint> {
        if (abs(angleRad) < 1e-4f) return pts
        val c = cos(angleRad.toDouble()).toFloat()
        val s = sin(angleRad.toDouble()).toFloat()
        return pts.map { p ->
            val dx = p.x - cx
            val dy = p.y - cy
            p.copy(
                x = cx + dx * c - dy * s,
                y = cy + dx * s + dy * c
            )
        }
    }

    private fun unionBounds(list: List<InkBounds>): InkBounds {
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (b in list) {
            if (b.minX < minX) minX = b.minX
            if (b.minY < minY) minY = b.minY
            if (b.maxX > maxX) maxX = b.maxX
            if (b.maxY > maxY) maxY = b.maxY
        }
        return InkBounds(minX, minY, maxX, maxY)
    }
}
