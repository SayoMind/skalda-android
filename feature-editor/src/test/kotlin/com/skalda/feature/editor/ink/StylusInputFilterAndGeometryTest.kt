package com.skalda.feature.editor.ink

import com.skalda.core.model.InkPoint
import com.skalda.core.model.InkStroke
import com.skalda.core.model.InkTool
import com.skalda.core.model.StylusButtonAction
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class StylusInputFilterAndGeometryTest {

    @Test
    fun stylusOnlyMode_strictlyRejectsFingerAndUnknown_andAllowsStylusAndHardwareEraser() {
        // 1. Finger MUST be rejected from ink (passed through to scroll/zoom)
        val fingerDecision = StylusInputFilter.evaluate(
            PointerFilterInput(
                toolKind = PointerToolKind.FINGER,
                pointerCount = 1,
                primaryStylusButtonPressed = false,
                stylusOnlyMode = true,
                activeMode = ActiveInkCanvasMode.DRAW,
                primaryButtonAction = StylusButtonAction.ERASER
            )
        )
        assertEquals(StylusInputDecision.PASS_THROUGH_SCROLL_OR_UI, fingerDecision)

        // 2. Unknown (palm/edge) MUST be rejected from ink
        val palmDecision = StylusInputFilter.evaluate(
            PointerFilterInput(
                toolKind = PointerToolKind.UNKNOWN,
                pointerCount = 1,
                primaryStylusButtonPressed = false,
                stylusOnlyMode = true,
                activeMode = ActiveInkCanvasMode.DRAW,
                primaryButtonAction = StylusButtonAction.ERASER
            )
        )
        assertEquals(StylusInputDecision.PASS_THROUGH_SCROLL_OR_UI, palmDecision)

        // 3. Stylus draws cleanly
        val stylusDraw = StylusInputFilter.evaluate(
            PointerFilterInput(
                toolKind = PointerToolKind.STYLUS,
                pointerCount = 1,
                primaryStylusButtonPressed = false,
                stylusOnlyMode = true,
                activeMode = ActiveInkCanvasMode.DRAW,
                primaryButtonAction = StylusButtonAction.ERASER
            )
        )
        assertEquals(StylusInputDecision.DRAW, stylusDraw)

        // 4. Hardware stylus tail (TOOL_TYPE_ERASER) always erases
        val hardwareEraser = StylusInputFilter.evaluate(
            PointerFilterInput(
                toolKind = PointerToolKind.ERASER,
                pointerCount = 1,
                primaryStylusButtonPressed = false,
                stylusOnlyMode = true,
                activeMode = ActiveInkCanvasMode.DRAW,
                primaryButtonAction = StylusButtonAction.LASSO
            )
        )
        assertEquals(StylusInputDecision.ERASE, hardwareEraser)

        // 5. BUTTON_STYLUS_PRIMARY temporarily activates configured Eraser or Lasso
        val sideBtnErase = StylusInputFilter.evaluate(
            PointerFilterInput(
                toolKind = PointerToolKind.STYLUS,
                pointerCount = 1,
                primaryStylusButtonPressed = true,
                stylusOnlyMode = true,
                activeMode = ActiveInkCanvasMode.DRAW,
                primaryButtonAction = StylusButtonAction.ERASER
            )
        )
        assertEquals(StylusInputDecision.ERASE, sideBtnErase)

        val sideBtnLasso = StylusInputFilter.evaluate(
            PointerFilterInput(
                toolKind = PointerToolKind.STYLUS,
                pointerCount = 1,
                primaryStylusButtonPressed = true,
                stylusOnlyMode = true,
                activeMode = ActiveInkCanvasMode.DRAW,
                primaryButtonAction = StylusButtonAction.LASSO
            )
        )
        assertEquals(StylusInputDecision.LASSO, sideBtnLasso)
    }

    @Test
    fun stylusOnlyOff_allowsSingleFingerDraw_andTwoFingerPassThrough() {
        val singleFinger = StylusInputFilter.evaluate(
            PointerFilterInput(
                toolKind = PointerToolKind.FINGER,
                pointerCount = 1,
                primaryStylusButtonPressed = false,
                stylusOnlyMode = false,
                activeMode = ActiveInkCanvasMode.DRAW,
                primaryButtonAction = StylusButtonAction.ERASER
            )
        )
        assertEquals(StylusInputDecision.DRAW, singleFinger)

        val twoFingers = StylusInputFilter.evaluate(
            PointerFilterInput(
                toolKind = PointerToolKind.FINGER,
                pointerCount = 2,
                primaryStylusButtonPressed = false,
                stylusOnlyMode = false,
                activeMode = ActiveInkCanvasMode.DRAW,
                primaryButtonAction = StylusButtonAction.ERASER
            )
        )
        assertEquals(StylusInputDecision.PASS_THROUGH_SCROLL_OR_UI, twoFingers)
    }

    @Test
    fun strokeAndPointErasers_andLassoSelection_workAccurately() {
        val s1 = InkStroke(
            id = "s1",
            points = (0..10).map { i -> InkPoint(x = i * 20f, y = 100f, timestampMs = i * 10L) }
        )
        val s2 = InkStroke(
            id = "s2",
            points = (0..5).map { i -> InkPoint(x = 300f + i * 10f, y = 300f, timestampMs = i * 10L) }
        )

        // Stroke eraser deletes s1 completely
        val afterStrokeErase = InkGeometryEngine.eraseByStroke(listOf(s1, s2), cx = 100f, cy = 100f, radius = 15f)
        assertEquals(listOf("s2"), afterStrokeErase.map { it.id })

        // Point eraser splits s1 in the middle into 2 segments
        var nextId = 0
        val afterPointErase = InkGeometryEngine.eraseByPoint(listOf(s1), cx = 100f, cy = 100f, radius = 22f) {
            "split_${nextId++}"
        }
        assertEquals(2, afterPointErase.size)

        // Lasso polygon enclosing s1 selects only s1
        val poly = listOf(
            InkPoint(-10f, 50f),
            InkPoint(220f, 50f),
            InkPoint(220f, 150f),
            InkPoint(-10f, 150f)
        )
        val selected = InkGeometryEngine.selectStrokesInLasso(listOf(s1, s2), poly)
        assertEquals(setOf("s1"), selected)
    }

    @Test
    fun holdToSnap_recognizesStraightLineAndCircle() {
        val straightLine = (0..12).map { i ->
            InkPoint(x = 40f + i * 20f, y = 120f + (if (i % 2 == 0) 1.5f else -1.5f), timestampMs = i * 15L)
        }
        val snappedLine = InkGeometryEngine.trySnapShape(straightLine)
        assertNotNull(snappedLine)
        assertEquals(SnappedShapeKind.LINE, snappedLine!!.kind)

        val circlePts = (0..36).map { i ->
            val a = 2.0 * PI * i / 36.0
            InkPoint(
                x = 200f + 80f * cos(a).toFloat(),
                y = 200f + 80f * sin(a).toFloat(),
                timestampMs = i * 12L
            )
        }
        val snappedCircle = InkGeometryEngine.trySnapShape(circlePts)
        assertNotNull(snappedCircle)
        assertEquals(SnappedShapeKind.ELLIPSE, snappedCircle!!.kind)
    }

    @Test
    fun scratchOutGesture_disabledByDefault_andOnlyTriggersOnIntentionalDenseCrossingOverOlderStroke() {
        // 1. Default StylusSettings MUST have scratchOutEnabled = false for Russian cursive safety
        assertFalse(
            "scratchOutEnabled MUST be disabled by default",
            com.skalda.core.model.StylusSettings().scratchOutEnabled
        )

        val wordStroke = InkStroke(
            id = "word_1",
            tool = InkTool.FOUNTAIN_PEN,
            points = listOf(
                InkPoint(100f, 100f, timestampMs = 1000L),
                InkPoint(140f, 82f, timestampMs = 1040L),
                InkPoint(180f, 112f, timestampMs = 1080L),
                InkPoint(220f, 92f, timestampMs = 1120L)
            )
        )

        // 2. Normal Russian cursive stroke (3-4 tight loops like 'ш/е/и') right next to/touching wordStroke MUST NOT erase!
        val cursivePoints = (0..18).map { i ->
            InkPoint(
                x = 120f + i * 5f + (if (i % 3 == 0) -10f else 10f),
                y = 95f + (if (i % 2 == 0) -8f else 8f),
                timestampMs = 3000L + i * 15L
            )
        }
        val cursiveStroke = InkStroke(id = "cursive_word", tool = InkTool.FOUNTAIN_PEN, points = cursivePoints)
        assertTrue(
            "Normal Russian cursive loops must NEVER trigger scratch-out",
            InkGeometryEngine.detectScratchOutTargets(cursiveStroke, listOf(wordStroke)).isEmpty()
        )

        // 3. Intentional dense 6+ wide overlapping zigzag crossing word_1 >= 3 times (after 1200ms guard) DOES detect it
        val zigzagPoints = mutableListOf<InkPoint>()
        val xs = listOf(80f, 240f, 82f, 238f, 85f, 236f, 84f, 242f, 86f, 238f)
        val ys = listOf(78f, 118f, 80f, 116f, 82f, 115f, 84f, 118f, 80f, 116f)
        xs.forEachIndexed { idx, x ->
            val prevX = if (idx == 0) x else xs[idx - 1]
            val prevY = if (idx == 0) ys[0] else ys[idx - 1]
            val y = ys[idx]
            for (s in 0..3) {
                val t = s / 3f
                zigzagPoints.add(
                    InkPoint(
                        x = prevX + (x - prevX) * t,
                        y = prevY + (y - prevY) * t,
                        timestampMs = 3500L + (idx * 4 + s) * 12L
                    )
                )
            }
        }
        val scratchStroke = InkStroke(id = "scratch", tool = InkTool.FOUNTAIN_PEN, points = zigzagPoints)
        val targets = InkGeometryEngine.detectScratchOutTargets(scratchStroke, listOf(wordStroke))
        assertEquals(setOf("word_1"), targets)

        // 4. Fresh-stroke protection: even a heavy zigzag drawn within 1200ms of word_1 must NOT erase freshly written ink
        val freshScratch = scratchStroke.copy(
            points = zigzagPoints.mapIndexed { i, p -> p.copy(timestampMs = 1500L + i * 10L) }
        )
        assertTrue(
            "Freshly written strokes (<1200ms old) must be protected from accidental scratch-out",
            InkGeometryEngine.detectScratchOutTargets(freshScratch, listOf(wordStroke)).isEmpty()
        )
    }

    @Test
    fun inkDocumentStateGuard_preservesAll20RussianCursiveStrokesAgainstStaleDbSnapshots() {
        val guard = InkDocumentStateGuard(com.skalda.core.model.InkDocument())
        val emittedSnapshots = mutableListOf<com.skalda.core.model.InkDocument>()

        for (i in 1..20) {
            val cursiveStroke = InkStroke(
                id = "ru_stroke_$i",
                tool = InkTool.FOUNTAIN_PEN,
                points = (0..14).map { p ->
                    InkPoint(
                        x = 40f + i * 18f + (if (p % 2 == 0) -12f else 14f),
                        y = 100f + (if (p % 3 == 0) -14f else 14f),
                        pressure = 0.6f,
                        timestampMs = i * 500L + p * 16L
                    )
                }
            )
            // Verify scratch-out doesn't eat previous cursive strokes even if enabled
            val accidentalScratch = InkGeometryEngine.detectScratchOutTargets(cursiveStroke, guard.current.strokes)
            assertTrue("Cursive stroke #$i must not erase existing strokes", accidentalScratch.isEmpty())

            val updated = guard.applyLocalChange { doc -> doc.copy(strokes = doc.strokes + cursiveStroke) }
            emittedSnapshots.add(updated)

            // Simulate stale asynchronous SQLite / Compose Flow emissions of older snapshots (rev 0, rev i-2, rev i-1)
            assertFalse(guard.tryApplyExternalSnapshot(com.skalda.core.model.InkDocument(revision = 0L)))
            if (emittedSnapshots.size >= 2) {
                assertFalse(guard.tryApplyExternalSnapshot(emittedSnapshots[emittedSnapshots.size - 2]))
            }
            assertEquals("All $i strokes must survive stale snapshot emissions", i, guard.current.strokes.size)
        }

        assertEquals(20, guard.current.strokes.size)
        assertEquals(20L, guard.localRevision)

        // Genuinely newer external P2P revision (rev 25 > 20) IS accepted
        val remoteDoc = guard.current.copy(revision = 25L, recognizedText = "Привет мир")
        assertTrue(guard.tryApplyExternalSnapshot(remoteDoc))
        assertEquals(25L, guard.localRevision)
        assertEquals("Привет мир", guard.current.recognizedText)
    }

    @Test
    fun multiFingerTapDetector_triggersTwoFingerUndoAndThreeFingerRedo_andRejectsPinchOrStylus() {
        val detector = MultiFingerTapDetector(maxDurationMs = 340L, maxSlopPx = 40f)

        // 1. Crisp 2-finger tap -> TWO_FINGER_UNDO
        val f1 = MultiFingerPointerSnapshot(1, PointerToolKind.FINGER, 200f, 300f)
        val f2 = MultiFingerPointerSnapshot(2, PointerToolKind.FINGER, 320f, 310f)
        assertEquals(MultiFingerTapAction.NONE, detector.onDown(1000L, listOf(f1)))
        assertEquals(MultiFingerTapAction.NONE, detector.onPointerDown(1020L, listOf(f1, f2)))
        assertTrue(detector.isMultiTouchCandidate)
        assertEquals(MultiFingerTapAction.NONE, detector.onMove(1050L, listOf(f1.copy(x = 205f), f2.copy(y = 314f))))
        assertEquals(MultiFingerTapAction.NONE, detector.onUp(1110L, allFingersLifted = false))
        assertEquals(MultiFingerTapAction.TWO_FINGER_UNDO, detector.onUp(1125L, allFingersLifted = true))

        // 2. Crisp 3-finger tap -> THREE_FINGER_REDO
        val f3 = MultiFingerPointerSnapshot(3, PointerToolKind.FINGER, 420f, 305f)
        assertEquals(MultiFingerTapAction.NONE, detector.onDown(2000L, listOf(f1)))
        assertEquals(MultiFingerTapAction.NONE, detector.onPointerDown(2015L, listOf(f1, f2)))
        assertEquals(MultiFingerTapAction.NONE, detector.onPointerDown(2030L, listOf(f1, f2, f3)))
        assertEquals(MultiFingerTapAction.NONE, detector.onUp(2120L, allFingersLifted = false))
        assertEquals(MultiFingerTapAction.NONE, detector.onUp(2130L, allFingersLifted = false))
        assertEquals(MultiFingerTapAction.THREE_FINGER_REDO, detector.onUp(2145L, allFingersLifted = true))

        // 3. 2-finger pinch/drag moving > 40px MUST NOT trigger Undo
        assertEquals(MultiFingerTapAction.NONE, detector.onDown(3000L, listOf(f1)))
        assertEquals(MultiFingerTapAction.NONE, detector.onPointerDown(3015L, listOf(f1, f2)))
        assertEquals(MultiFingerTapAction.NONE, detector.onMove(3080L, listOf(f1.copy(x = 120f), f2.copy(x = 420f))))
        assertEquals(MultiFingerTapAction.NONE, detector.onUp(3150L, allFingersLifted = true))

        // 4. Long press (> 340ms) MUST NOT trigger Undo
        assertEquals(MultiFingerTapAction.NONE, detector.onDown(4000L, listOf(f1)))
        assertEquals(MultiFingerTapAction.NONE, detector.onPointerDown(4020L, listOf(f1, f2)))
        assertEquals(MultiFingerTapAction.NONE, detector.onUp(4500L, allFingersLifted = true))

        // 5. Stylus pointer MUST NOT trigger finger tap gesture
        val stylus = MultiFingerPointerSnapshot(1, PointerToolKind.STYLUS, 200f, 300f)
        assertEquals(MultiFingerTapAction.NONE, detector.onDown(5000L, listOf(stylus)))
        assertEquals(MultiFingerTapAction.NONE, detector.onPointerDown(5015L, listOf(stylus, f2)))
        assertEquals(MultiFingerTapAction.NONE, detector.onUp(5100L, allFingersLifted = true))
    }

    @Test
    fun restoredInkRejectsOlderSnapshotsEvenBeforeFirstLocalStroke() {
        val saved = com.skalda.core.model.InkDocument(revision = 8L)
        val guard = InkDocumentStateGuard(saved)
        assertFalse(guard.tryApplyExternalSnapshot(saved.copy(revision = 7L)))
        assertEquals(saved, guard.current)
    }
}
