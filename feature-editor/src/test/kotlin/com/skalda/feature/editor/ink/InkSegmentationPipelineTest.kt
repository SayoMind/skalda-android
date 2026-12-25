package com.skalda.feature.editor.ink

import com.skalda.core.model.BlockType
import com.skalda.core.model.InkPoint
import com.skalda.core.model.InkStroke
import com.skalda.core.model.InkTool
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class InkSegmentationPipelineTest {

    private fun wordStroke(
        id: String,
        x0: Float,
        x1: Float,
        yTop: Float,
        yBot: Float,
        tsStart: Long,
        tool: InkTool = InkTool.FOUNTAIN_PEN
    ): InkStroke = InkStroke(
        id = id,
        tool = tool,
        points = listOf(
            InkPoint(x0, yBot, 0.5f, 0f, tsStart),
            InkPoint((x0 + x1) * 0.5f, yTop, 0.6f, 0f, tsStart + 20),
            InkPoint(x1, yBot, 0.5f, 0f, tsStart + 40)
        )
    )

    @Test
    fun segmentLines_clustersMultilineText_excludesHighlighter_andAttachesDelayedYoDiacritics() {
        // Line 1: two Russian words written at t=100..250
        val w1 = wordStroke("line1_w1", x0 = 40f, x1 = 150f, yTop = 100f, yBot = 140f, tsStart = 100L)
        val w2 = wordStroke("line1_w2", x0 = 185f, x1 = 300f, yTop = 102f, yBot = 142f, tsStart = 200L)
        // Line 2: another Russian word written at t=400..500
        val w3 = wordStroke("line2_w1", x0 = 42f, x1 = 190f, yTop = 210f, yBot = 250f, tsStart = 400L)
        // Delayed dots over "ё" on Line 1 written MUCH later at t=2500ms!
        val yoDot1 = InkStroke(
            id = "yo_dot_1",
            points = listOf(InkPoint(92f, 90f, 0.5f, 0f, 2500L), InkPoint(95f, 92f, 0.5f, 0f, 2510L))
        )
        val yoDot2 = InkStroke(
            id = "yo_dot_2",
            points = listOf(InkPoint(104f, 90f, 0.5f, 0f, 2550L), InkPoint(107f, 92f, 0.5f, 0f, 2560L))
        )
        // Highlighter sweep across Line 1 (MUST be excluded from text recognition!)
        val highlighter = wordStroke("hl_1", x0 = 30f, x1 = 320f, yTop = 110f, yBot = 135f, tsStart = 3000L, tool = InkTool.HIGHLIGHTER)

        val pipeline = InkSegmentationPipeline(FakeBackend())
        val lines = pipeline.segmentLines(listOf(w1, w2, w3, yoDot1, yoDot2, highlighter))

        assertEquals("Expected exactly 2 text lines (diacritics attached, highlighter ignored)", 2, lines.size)
        val line1Ids = lines[0].strokes.map { it.id }.toSet()
        val line2Ids = lines[1].strokes.map { it.id }.toSet()

        assertTrue("Delayed 'ё' dot 1 must attach to Line 1", "yo_dot_1" in line1Ids)
        assertTrue("Delayed 'ё' dot 2 must attach to Line 1", "yo_dot_2" in line1Ids)
        assertFalse("Highlighter stroke must never enter text recognition", "hl_1" in line1Ids || "hl_1" in line2Ids)
        assertEquals(setOf("line2_w1"), line2Ids)
    }

    @Test
    fun segmentLines_deskewsSlantedLineUpTo12Degrees() {
        // 4 words rising gently at ~8 degrees (tan 8° ≈ 0.14)
        val strokes = (0..3).map { idx ->
            val x = 50f + idx * 100f
            val y = 200f - idx * 14f
            wordStroke("s_$idx", x, x + 70f, y - 22f, y + 18f, idx * 100L)
        }
        val pipeline = InkSegmentationPipeline(FakeBackend())
        val lines = pipeline.segmentLines(strokes)

        assertEquals("Slanted Russian cursive line should remain unified as 1 line", 1, lines.size)
        assertTrue(
            "Deskew angle should capture the slant (got ${lines[0].deskewAngleDeg}°)",
            abs(lines[0].deskewAngleDeg) in 4.0f..12.0f
        )
    }

    @Test
    fun segmentLines_detectsCheckboxAndBulletMarkers() {
        // Line 1: Drawn square □ followed by a word -> BlockType.TODO (unchecked)
        val boxStroke = InkStroke(
            id = "box",
            points = listOf(
                InkPoint(40f, 100f, 0.5f, 0f, 10L),
                InkPoint(70f, 100f, 0.5f, 0f, 20L),
                InkPoint(70f, 130f, 0.5f, 0f, 30L),
                InkPoint(40f, 130f, 0.5f, 0f, 40L),
                InkPoint(41f, 101f, 0.5f, 0f, 50L)
            )
        )
        val todoWord = wordStroke("todo_word", x0 = 100f, x1 = 240f, yTop = 98f, yBot = 134f, tsStart = 100L)

        // Line 2: Leading dash `-` followed by a word -> BlockType.BULLETED
        val dashStroke = InkStroke(
            id = "dash",
            points = listOf(InkPoint(42f, 220f, 0.5f, 0f, 300L), InkPoint(66f, 221f, 0.5f, 0f, 320L))
        )
        val bulletWord = wordStroke("bullet_word", x0 = 96f, x1 = 230f, yTop = 202f, yBot = 238f, tsStart = 350L)

        val pipeline = InkSegmentationPipeline(FakeBackend())
        val lines = pipeline.segmentLines(listOf(boxStroke, todoWord, dashStroke, bulletWord))

        assertEquals(2, lines.size)
        assertEquals(BlockType.TODO, lines[0].suggestedBlockType)
        assertEquals(false, lines[0].checkboxChecked)
        assertEquals(listOf("todo_word"), lines[0].strokes.map { it.id })

        assertEquals(BlockType.BULLETED, lines[1].suggestedBlockType)
        assertEquals(listOf("bullet_word"), lines[1].strokes.map { it.id })
    }

    @Test
    fun recognize_passesRollingPreContext_cleansPunctuation_andBuildsTop3WordChips() = runTest {
        val capturedPreContexts = mutableListOf<String>()
        val backend = object : RawInkBackend {
            var callIdx = 0
            override suspend fun isModelDownloaded(bcp47Tag: String): Boolean = true
            override suspend fun recognizeSegment(
                strokes: List<InkStroke>,
                bcp47Tag: String,
                writingAreaWidth: Float,
                writingAreaHeight: Float,
                preContext: String
            ): List<RecognitionCandidate> {
                capturedPreContexts.add(preContext)
                return when (callIdx++) {
                    0 -> listOf(
                        RecognitionCandidate("Привет , мир !", 0.3f),
                        RecognitionCandidate("Привет , миг !", 0.7f),
                        RecognitionCandidate("Привет , мяч !", 1.1f)
                    )
                    else -> listOf(
                        RecognitionCandidate("Вторая строка", 0.2f),
                        RecognitionCandidate("Вторая строчка", 0.8f)
                    )
                }
            }
        }

        val line1 = wordStroke("l1", 40f, 200f, 100f, 140f, 100L)
        val line2 = wordStroke("l2", 40f, 200f, 175f, 215f, 300L) // normal line gap -> carries preContext

        val pipeline = InkSegmentationPipeline(backend)
        val output = pipeline.recognize(listOf(line1, line2), primaryBcp47 = "ru")

        assertEquals(2, output.lines.size)
        assertEquals("Привет, мир!", output.lines[0].text)
        assertEquals("Вторая строка", output.lines[1].text)
        assertEquals("", capturedPreContexts[0])
        assertTrue(
            "Line 2 must receive rolling preContext from Line 1, got '${capturedPreContexts[1]}'",
            capturedPreContexts[1].contains("Привет, мир!")
        )

        val secondWord = output.lines[0].words[1]
        assertEquals("мир!", secondWord.text)
        assertEquals(listOf("миг!", "мяч!"), secondWord.alternatives)
    }

    private class FakeBackend : RawInkBackend {
        override suspend fun isModelDownloaded(bcp47Tag: String): Boolean = true
        override suspend fun recognizeSegment(
            strokes: List<InkStroke>,
            bcp47Tag: String,
            writingAreaWidth: Float,
            writingAreaHeight: Float,
            preContext: String
        ): List<RecognitionCandidate> = emptyList()
    }
}
