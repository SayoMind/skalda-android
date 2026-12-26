package com.skalda.feature.editor.ink

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import androidx.input.motionprediction.MotionEventPredictor
import com.skalda.core.designsystem.ConceptATokens
import com.skalda.core.designsystem.InkColorPalette
import com.skalda.core.designsystem.PageColors
import com.skalda.core.designsystem.PagePalette
import com.skalda.core.model.InkColorRole
import com.skalda.core.model.InkEraserMode
import com.skalda.core.model.InkPaperTemplate
import com.skalda.core.model.InkPoint
import com.skalda.core.model.InkStroke
import com.skalda.core.model.InkTool
import com.skalda.core.model.StylusButtonAction
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * Hardware-accelerated low-latency stylus View powered by:
 * - Full `MotionEvent` history extraction (`getHistoricalX/Y/Pressure/Tilt/EventTime`)
 * - `androidx.input:input-motionprediction` (`MotionEventPredictor`) for zero-lag predicted tip rendering
 * - Ironclad `StylusInputFilter`: strictly blocks finger/palm ink when `stylusOnlyMode = true`
 * - Hardware `TOOL_TYPE_ERASER`, `BUTTON_STYLUS_PRIMARY`, and `ACTION_HOVER_MOVE` cursor ring
 * - Hold-to-Snap (~350 ms) geometric shapes, Scratch-out erase, Stroke/Point erasers, and Lasso selection
 * - Optional 2-finger pinch-to-zoom (`0.5x–3.0x`) + pan for Fullscreen Ink Canvas pages
 */
class LowLatencyInkView(context: Context) : View(context) {

    var readOnly: Boolean = false
    var allowZoomAndPan: Boolean = false
    var stylusOnlyMode: Boolean = true
    var activeCanvasMode: ActiveInkCanvasMode = ActiveInkCanvasMode.DRAW
    var activeTool: InkTool = InkTool.FOUNTAIN_PEN
    var activeColorRole: InkColorRole = InkColorRole.INK_PRIMARY
    var customColorHex: String? = null
    var baseWidthPx: Float = 4.2f
    var eraserMode: InkEraserMode = InkEraserMode.STROKE
    var primaryButtonAction: StylusButtonAction = StylusButtonAction.ERASER
    var holdToSnapEnabled: Boolean = true
    var scratchOutEnabled: Boolean = false
    var hoverCursorEnabled: Boolean = true
    var fingerTapUndoRedoEnabled: Boolean = true
    var paperTemplate: InkPaperTemplate = InkPaperTemplate.RULED
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var isDarkTheme: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var pagePalette: PagePalette = PageColors.defaultPalette(false)
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var canvasVirtualHeight: Float = 1600f
        set(value) {
            if (abs(field - value) > 1f) {
                field = value
                invalidate()
            }
        }

    var onStrokesCommitted: ((List<InkStroke>) -> Unit)? = null
    var onSelectionChanged: ((Set<String>) -> Unit)? = null
    var onAutoExpandHeight: ((Float) -> Unit)? = null
    var onStrokeLiftForLiveRecognition: ((List<InkStroke>) -> Unit)? = null
    var onSmartStylusStart: (() -> Unit)? = null
    var onTwoFingerTapUndo: (() -> Unit)? = null
    var onThreeFingerTapRedo: (() -> Unit)? = null

    private val multiFingerTapDetector = MultiFingerTapDetector(
        maxDurationMs = 340L,
        maxSlopPx = (28f * resources.displayMetrics.density).coerceAtLeast(36f)
    )

    private val strokes = mutableListOf<InkStroke>()
    private val selectedStrokeIds = LinkedHashSet<String>()

    private var activeStroke: InkStroke? = null
    private var activePoints = mutableListOf<InkPoint>()
    private var predictedPoints = mutableListOf<InkPoint>()
    private var activeDecision: StylusInputDecision = StylusInputDecision.IGNORE
    private var activePointerId: Int = MotionEvent.INVALID_POINTER_ID
    private var activeToolKind: PointerToolKind = PointerToolKind.UNKNOWN
    private var appliedDocumentRevision: Long = -1L
    private var appliedDocumentKey: String? = null

    private var lassoPathPoints = mutableListOf<InkPoint>()
    private var draggingSelection = false
    private var lastSelectionDragX = 0f
    private var lastSelectionDragY = 0f

    // Pan / Zoom state for fullscreen Mode A
    private var zoomScale = 1.0f
    private var panX = 0f
    private var panY = 0f
    private var panningPointerId = MotionEvent.INVALID_POINTER_ID
    private var lastPanRawX = 0f
    private var lastPanRawY = 0f

    // Hover state
    private var hoverX = -1f
    private var hoverY = -1f
    private var isHovering = false
    private var hoverToolIsEraser = false

    // Hold-to-snap timer
    private val uiHandler = Handler(Looper.getMainLooper())
    private var holdAnchorX = 0f
    private var holdAnchorY = 0f
    private var holdSnapped = false
    private val holdToSnapRunnable = Runnable {
        val cur = activeStroke ?: return@Runnable
        if (!holdToSnapEnabled || holdSnapped || cur.tool == InkTool.HIGHLIGHTER) return@Runnable
        val snapped = InkGeometryEngine.trySnapShape(activePoints)
        if (snapped != null) {
            activePoints = snapped.points.toMutableList()
            predictedPoints.clear()
            holdSnapped = true
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            invalidate()
        }
    }

    private val motionPredictor: MotionEventPredictor? = runCatching {
        MotionEventPredictor.newInstance(this)
    }.getOrNull()

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (!allowZoomAndPan) return false
                val oldScale = zoomScale
                val newScale = (zoomScale * detector.scaleFactor).coerceIn(0.5f, 3.0f)
                val factor = newScale / oldScale
                panX = detector.focusX - (detector.focusX - panX) * factor
                panY = detector.focusY - (detector.focusY - panY) * factor
                zoomScale = newScale
                clampPan()
                invalidate()
                return true
            }
        }
    )

    private val templatePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cornellMarginPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lassoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
    }
    private val selectionBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }
    private val hoverPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f
    }

    fun setDocumentStrokes(
        newStrokes: List<InkStroke>,
        documentRevision: Long = Long.MAX_VALUE,
        documentKey: String? = null
    ) {
        val keyChanged = documentKey != null && documentKey != appliedDocumentKey
        if (keyChanged) {
            appliedDocumentKey = documentKey
            appliedDocumentRevision = -1L
            cancelActiveGesture()
        }
        if (activeStroke != null) return
        if (!keyChanged && documentRevision != Long.MAX_VALUE && documentRevision < appliedDocumentRevision) {
            return
        }
        if (documentRevision != Long.MAX_VALUE) {
            appliedDocumentRevision = documentRevision
        }
        if (strokes == newStrokes) return
        strokes.clear()
        strokes.addAll(newStrokes)
        selectedStrokeIds.retainAll(strokes.map { it.id }.toSet())
        invalidate()
    }

    fun setSelectedStrokes(ids: Set<String>) {
        if (selectedStrokeIds == ids) return
        selectedStrokeIds.clear()
        selectedStrokeIds.addAll(ids)
        invalidate()
    }

    fun resetViewport() {
        zoomScale = 1.0f
        panX = 0f
        panY = 0f
        invalidate()
    }

    fun currentZoom(): Float = zoomScale

    private fun screenToCanvasX(sx: Float): Float = (sx - panX) / zoomScale
    private fun screenToCanvasY(sy: Float): Float = (sy - panY) / zoomScale

    private fun clampPan() {
        val maxPanX = max(0f, width * (zoomScale - 1f) + 120f)
        val minPanX = -maxPanX
        panX = panX.coerceIn(minPanX, 120f)
        val maxScrollDown = max(0f, canvasVirtualHeight * zoomScale - height * 0.5f)
        panY = panY.coerceIn(-maxScrollDown, 80f)
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (!hoverCursorEnabled || readOnly) return super.onHoverEvent(event)
        val tool = PointerToolKind.fromMotionEventToolType(event.getToolType(0))
        if (tool != PointerToolKind.STYLUS && tool != PointerToolKind.ERASER) {
            if (isHovering) {
                isHovering = false
                invalidate()
            }
            return super.onHoverEvent(event)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                hoverX = event.x
                hoverY = event.y
                isHovering = true
                hoverToolIsEraser = tool == PointerToolKind.ERASER ||
                    activeCanvasMode == ActiveInkCanvasMode.ERASE ||
                    (StylusInputFilter.isPrimaryStylusButtonPressed(event) && primaryButtonAction == StylusButtonAction.ERASER)
                invalidate()
                return true
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                isHovering = false
                invalidate()
                return true
            }
        }
        return super.onHoverEvent(event)
    }

    private fun findStylusPointerIndex(event: MotionEvent): Int {
        for (i in 0 until event.pointerCount) {
            val kind = PointerToolKind.fromMotionEventToolType(event.getToolType(i))
            if (kind == PointerToolKind.STYLUS || kind == PointerToolKind.ERASER) {
                return i
            }
        }
        return -1
    }

    private fun snapshotPointers(event: MotionEvent): List<MultiFingerPointerSnapshot> {
        val count = event.pointerCount
        val list = ArrayList<MultiFingerPointerSnapshot>(count)
        for (i in 0 until count) {
            list.add(
                MultiFingerPointerSnapshot(
                    pointerId = event.getPointerId(i),
                    toolKind = PointerToolKind.fromMotionEventToolType(event.getToolType(i)),
                    x = event.getX(i),
                    y = event.getY(i)
                )
            )
        }
        return list
    }

    private fun processMultiFingerTapEvent(event: MotionEvent): MultiFingerTapAction {
        if (!fingerTapUndoRedoEnabled || readOnly) {
            multiFingerTapDetector.reset()
            return MultiFingerTapAction.NONE
        }
        val ts = event.eventTime
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> multiFingerTapDetector.onDown(ts, snapshotPointers(event))
            MotionEvent.ACTION_POINTER_DOWN -> multiFingerTapDetector.onPointerDown(ts, snapshotPointers(event))
            MotionEvent.ACTION_MOVE -> multiFingerTapDetector.onMove(ts, snapshotPointers(event))
            MotionEvent.ACTION_POINTER_UP -> multiFingerTapDetector.onUp(ts, allFingersLifted = false)
            MotionEvent.ACTION_UP -> multiFingerTapDetector.onUp(ts, allFingersLifted = true)
            MotionEvent.ACTION_CANCEL -> {
                multiFingerTapDetector.onCancel()
                MultiFingerTapAction.NONE
            }
            else -> MultiFingerTapAction.NONE
        }
    }

    private fun dispatchMultiFingerTapAction(action: MultiFingerTapAction): Boolean {
        return when (action) {
            MultiFingerTapAction.TWO_FINGER_UNDO -> {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onTwoFingerTapUndo?.invoke()
                true
            }
            MultiFingerTapAction.THREE_FINGER_REDO -> {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onThreeFingerTapRedo?.invoke()
                true
            }
            MultiFingerTapAction.NONE -> false
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (readOnly) {
            if (allowZoomAndPan) {
                scaleDetector.onTouchEvent(event)
                return handlePanOnlyEvent(event)
            }
            return false
        }

        val action = event.actionMasked
        val tapAction = processMultiFingerTapEvent(event)
        if (tapAction != MultiFingerTapAction.NONE) {
            cancelActiveGesture()
            dispatchMultiFingerTapAction(tapAction)
            return true
        }

        // If we already have an active stroke/erase/lasso pointer, keep tracking THAT exact pointerId
        // so resting a palm or secondary finger on the tablet NEVER drops or breaks the stylus stroke!
        if (activePointerId != MotionEvent.INVALID_POINTER_ID && activeDecision != StylusInputDecision.IGNORE) {
            val activeIdx = event.findPointerIndex(activePointerId)
            when (action) {
                MotionEvent.ACTION_POINTER_DOWN -> {
                    val newIdx = event.actionIndex
                    val newKind = PointerToolKind.fromMotionEventToolType(event.getToolType(newIdx))
                    // If currently drawing with a FINGER (Stylus-Only OFF) and a 2nd finger lands ->
                    // cancel tentative dot immediately so 2/3-finger tap Undo/Redo or zoom NEVER leaves marks!
                    if (!stylusOnlyMode && activeToolKind == PointerToolKind.FINGER && newKind == PointerToolKind.FINGER) {
                        cancelActiveGesture()
                        if (allowZoomAndPan) {
                            parent?.requestDisallowInterceptTouchEvent(true)
                            scaleDetector.onTouchEvent(event)
                            return handlePanOnlyEvent(event)
                        }
                        if (multiFingerTapDetector.isMultiTouchCandidate) {
                            parent?.requestDisallowInterceptTouchEvent(true)
                            return true
                        }
                        parent?.requestDisallowInterceptTouchEvent(false)
                        return false
                    }
                    // Otherwise (stylus is drawing and palm landed): keep stylus locked & ignore palm!
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (activeIdx < 0) return true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    motionPredictor?.record(event)
                    isHovering = false
                    consumeMoveForPointer(event, activeIdx)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    val liftedId = event.getPointerId(event.actionIndex)
                    if (liftedId == activePointerId) {
                        commitActiveGesture()
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    commitActiveGesture()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    // Never silently discard accumulated stylus/pen strokes when a parent steals the gesture!
                    val isMultiTouchFingerZoom = !stylusOnlyMode && activeToolKind == PointerToolKind.FINGER && event.pointerCount >= 2
                    if (!isMultiTouchFingerZoom && activeDecision == StylusInputDecision.DRAW && activePoints.size >= 2) {
                        commitActiveGesture()
                    } else {
                        cancelActiveGesture()
                    }
                    return true
                }
            }
        }

        // No active ink pointer yet: prioritize any stylus/eraser pointer even if palm touched first!
        val stylusIdx = findStylusPointerIndex(event)
        val candidateIdx = when {
            stylusIdx >= 0 -> stylusIdx
            action == MotionEvent.ACTION_POINTER_DOWN -> event.actionIndex
            else -> 0
        }.coerceIn(0, (event.pointerCount - 1).coerceAtLeast(0))

        val toolKind = PointerToolKind.fromMotionEventToolType(event.getToolType(candidateIdx))
        val decision = StylusInputFilter.evaluate(
            PointerFilterInput(
                toolKind = toolKind,
                pointerCount = event.pointerCount,
                primaryStylusButtonPressed = StylusInputFilter.isPrimaryStylusButtonPressed(event),
                stylusOnlyMode = stylusOnlyMode,
                activeMode = activeCanvasMode,
                primaryButtonAction = primaryButtonAction
            )
        )

        // When Stylus-Only rejects a finger (or 2+ fingers pinch/scroll):
        // - In embedded Mode B (`!allowZoomAndPan`): allow 2/3-finger tap Undo/Redo while NEVER blocking
        //   1-finger vertical LazyColumn scrolling (do NOT call requestDisallowInterceptTouchEvent on 1-finger down!)
        // - In fullscreen Mode A (`allowZoomAndPan`): run smooth pinch-zoom & pan, ZERO ink strokes created!
        if (decision == StylusInputDecision.PASS_THROUGH_SCROLL_OR_UI || decision == StylusInputDecision.IGNORE) {
            if (allowZoomAndPan && decision == StylusInputDecision.PASS_THROUGH_SCROLL_OR_UI) {
                parent?.requestDisallowInterceptTouchEvent(true)
                scaleDetector.onTouchEvent(event)
                return handlePanOnlyEvent(event)
            }
            if (fingerTapUndoRedoEnabled && decision == StylusInputDecision.PASS_THROUGH_SCROLL_OR_UI && toolKind == PointerToolKind.FINGER) {
                if (multiFingerTapDetector.isMultiTouchCandidate) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                if (action == MotionEvent.ACTION_DOWN) {
                    // Observe potential 2nd/3rd finger landing without blocking parent scroll intercept
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
            }
            parent?.requestDisallowInterceptTouchEvent(false)
            return false
        }

        // Valid ink/erase/lasso input accepted -> claim touch stream cleanly before parent LazyColumn can intercept!
        parent?.requestDisallowInterceptTouchEvent(true)
        motionPredictor?.record(event)
        isHovering = false

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (toolKind == PointerToolKind.STYLUS && strokes.isEmpty()) {
                    onSmartStylusStart?.invoke()
                }
                activePointerId = event.getPointerId(candidateIdx)
                activeToolKind = toolKind
                activeDecision = decision
                val cx = screenToCanvasX(event.getX(candidateIdx))
                val cy = screenToCanvasY(event.getY(candidateIdx))
                val pt = buildPoint(
                    cx,
                    cy,
                    event.getPressure(candidateIdx),
                    event.getAxisValue(MotionEvent.AXIS_TILT, candidateIdx),
                    event.eventTime
                )

                when (decision) {
                    StylusInputDecision.DRAW -> {
                        if (selectedStrokeIds.isNotEmpty()) {
                            selectedStrokeIds.clear()
                            onSelectionChanged?.invoke(emptySet())
                        }
                        activePoints = mutableListOf(pt)
                        predictedPoints.clear()
                        holdSnapped = false
                        holdAnchorX = cx
                        holdAnchorY = cy
                        activeStroke = InkStroke(
                            id = UUID.randomUUID().toString().replace("-", ""),
                            tool = activeTool,
                            colorRole = activeColorRole.wireName,
                            customColorHex = customColorHex,
                            baseWidth = baseWidthPx,
                            points = activePoints
                        )
                        scheduleHoldToSnap()
                        invalidate()
                    }
                    StylusInputDecision.ERASE -> {
                        eraseAt(cx, cy)
                    }
                    StylusInputDecision.LASSO -> {
                        val selBounds = if (selectedStrokeIds.isNotEmpty()) {
                            InkGeometryEngine.boundsOfStrokes(strokes.filter { it.id in selectedStrokeIds }).expand(18f)
                        } else null
                        if (selBounds != null && selBounds.contains(cx, cy)) {
                            draggingSelection = true
                            lastSelectionDragX = cx
                            lastSelectionDragY = cy
                        } else {
                            draggingSelection = false
                            selectedStrokeIds.clear()
                            onSelectionChanged?.invoke(emptySet())
                            lassoPathPoints = mutableListOf(pt)
                            invalidate()
                        }
                    }
                    else -> {
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                        activeToolKind = PointerToolKind.UNKNOWN
                        return false
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                cancelActiveGesture()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun consumeMoveForPointer(event: MotionEvent, pointerIndex: Int) {
        val histCount = event.historySize
        for (h in 0 until histCount) {
            val hx = screenToCanvasX(event.getHistoricalX(pointerIndex, h))
            val hy = screenToCanvasY(event.getHistoricalY(pointerIndex, h))
            val hp = event.getHistoricalPressure(pointerIndex, h)
            val ht = event.getHistoricalAxisValue(MotionEvent.AXIS_TILT, pointerIndex, h)
            val hts = event.getHistoricalEventTime(h)
            processMoveSample(buildPoint(hx, hy, hp, ht, hts))
        }
        val cx = screenToCanvasX(event.getX(pointerIndex))
        val cy = screenToCanvasY(event.getY(pointerIndex))
        processMoveSample(
            buildPoint(
                cx,
                cy,
                event.getPressure(pointerIndex),
                event.getAxisValue(MotionEvent.AXIS_TILT, pointerIndex),
                event.eventTime
            )
        )

        if (activeDecision == StylusInputDecision.DRAW && !holdSnapped && pointerIndex == 0) {
            predictedPoints.clear()
            val pred = motionPredictor?.predict()
            if (pred != null) {
                try {
                    val pIdx = pred.findPointerIndex(activePointerId).takeIf { it >= 0 } ?: 0
                    if (pIdx < pred.pointerCount) {
                        for (i in 0 until pred.historySize) {
                            predictedPoints.add(
                                buildPoint(
                                    screenToCanvasX(pred.getHistoricalX(pIdx, i)),
                                    screenToCanvasY(pred.getHistoricalY(pIdx, i)),
                                    pred.getHistoricalPressure(pIdx, i),
                                    pred.getHistoricalAxisValue(MotionEvent.AXIS_TILT, pIdx, i),
                                    pred.getHistoricalEventTime(i)
                                )
                            )
                        }
                        predictedPoints.add(
                            buildPoint(
                                screenToCanvasX(pred.getX(pIdx)),
                                screenToCanvasY(pred.getY(pIdx)),
                                pred.getPressure(pIdx),
                                pred.getAxisValue(MotionEvent.AXIS_TILT, pIdx),
                                pred.eventTime
                            )
                        )
                    }
                } finally {
                    pred.recycle()
                }
            }
        }
    }

    private fun commitActiveGesture() {
        uiHandler.removeCallbacks(holdToSnapRunnable)
        predictedPoints.clear()
        when (activeDecision) {
            StylusInputDecision.DRAW -> {
                val finished = activeStroke?.copy(points = activePoints.toList())
                activeStroke = null
                activePoints = mutableListOf()
                if (finished != null && finished.points.isNotEmpty()) {
                    val scratchTargets = if (scratchOutEnabled && !holdSnapped && finished.tool != InkTool.HIGHLIGHTER) {
                        InkGeometryEngine.detectScratchOutTargets(finished, strokes)
                    } else emptySet()

                    if (scratchTargets.isNotEmpty()) {
                        strokes.removeAll { it.id in scratchTargets }
                        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    } else {
                        strokes.add(finished)
                        checkAutoExpand(finished)
                    }
                    val snapshot = strokes.toList()
                    onStrokesCommitted?.invoke(snapshot)
                    onStrokeLiftForLiveRecognition?.invoke(snapshot)
                }
            }
            StylusInputDecision.ERASE -> {
                onStrokesCommitted?.invoke(strokes.toList())
            }
            StylusInputDecision.LASSO -> {
                if (draggingSelection) {
                    draggingSelection = false
                    onStrokesCommitted?.invoke(strokes.toList())
                } else if (lassoPathPoints.size >= 3) {
                    val hits = InkGeometryEngine.selectStrokesInLasso(strokes, lassoPathPoints)
                    selectedStrokeIds.clear()
                    selectedStrokeIds.addAll(hits)
                    lassoPathPoints.clear()
                    onSelectionChanged?.invoke(selectedStrokeIds.toSet())
                } else {
                    lassoPathPoints.clear()
                }
            }
            else -> Unit
        }
        activeDecision = StylusInputDecision.IGNORE
        activePointerId = MotionEvent.INVALID_POINTER_ID
        activeToolKind = PointerToolKind.UNKNOWN
        invalidate()
    }

    private fun handlePanOnlyEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                panningPointerId = event.getPointerId(0)
                lastPanRawX = event.x
                lastPanRawY = event.y
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress) {
                    val idx = event.findPointerIndex(panningPointerId)
                    if (idx >= 0) {
                        val dx = event.getX(idx) - lastPanRawX
                        val dy = event.getY(idx) - lastPanRawY
                        panX += dx
                        panY += dy
                        clampPan()
                        lastPanRawX = event.getX(idx)
                        lastPanRawY = event.getY(idx)
                        invalidate()
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                panningPointerId = MotionEvent.INVALID_POINTER_ID
                return true
            }
        }
        return true
    }

    private fun processMoveSample(pt: InkPoint) {
        when (activeDecision) {
            StylusInputDecision.DRAW -> {
                if (holdSnapped) {
                    // Allow slight endpoint adjustment after snap if dragged far away
                    val dist = hypot((pt.x - holdAnchorX).toDouble(), (pt.y - holdAnchorY).toDouble()).toFloat()
                    if (dist > 36f) {
                        holdSnapped = false
                    } else {
                        return
                    }
                }
                val last = activePoints.lastOrNull()
                if (last == null || hypot((pt.x - last.x).toDouble(), (pt.y - last.y).toDouble()) >= 1.2) {
                    activePoints.add(pt)
                }
                val drift = hypot((pt.x - holdAnchorX).toDouble(), (pt.y - holdAnchorY).toDouble()).toFloat()
                if (drift > 14f) {
                    holdAnchorX = pt.x
                    holdAnchorY = pt.y
                    scheduleHoldToSnap()
                }
            }
            StylusInputDecision.ERASE -> {
                eraseAt(pt.x, pt.y)
            }
            StylusInputDecision.LASSO -> {
                if (draggingSelection) {
                    val dx = pt.x - lastSelectionDragX
                    val dy = pt.y - lastSelectionDragY
                    lastSelectionDragX = pt.x
                    lastSelectionDragY = pt.y
                    val moved = InkGeometryEngine.translateStrokes(strokes, selectedStrokeIds, dx, dy)
                    strokes.clear()
                    strokes.addAll(moved)
                } else {
                    lassoPathPoints.add(pt)
                }
            }
            else -> Unit
        }
    }

    private fun eraseAt(cx: Float, cy: Float) {
        val radius = max(18f, baseWidthPx * 3.6f)
        val next = when (eraserMode) {
            InkEraserMode.STROKE -> InkGeometryEngine.eraseByStroke(strokes, cx, cy, radius)
            InkEraserMode.POINT -> InkGeometryEngine.eraseByPoint(strokes, cx, cy, radius) {
                UUID.randomUUID().toString().replace("-", "")
            }
        }
        if (next.size != strokes.size || next != strokes) {
            strokes.clear()
            strokes.addAll(next)
            invalidate()
        }
    }

    private fun scheduleHoldToSnap() {
        uiHandler.removeCallbacks(holdToSnapRunnable)
        if (holdToSnapEnabled && activeTool != InkTool.HIGHLIGHTER) {
            uiHandler.postDelayed(holdToSnapRunnable, 360L)
        }
    }

    private fun cancelActiveGesture() {
        uiHandler.removeCallbacks(holdToSnapRunnable)
        activeStroke = null
        activePoints.clear()
        predictedPoints.clear()
        lassoPathPoints.clear()
        draggingSelection = false
        activeDecision = StylusInputDecision.IGNORE
        activePointerId = MotionEvent.INVALID_POINTER_ID
        activeToolKind = PointerToolKind.UNKNOWN
        invalidate()
    }

    private fun checkAutoExpand(stroke: InkStroke) {
        val maxY = stroke.points.maxOfOrNull { it.y } ?: return
        val effectiveHeight = max(canvasVirtualHeight, height.toFloat() / zoomScale)
        if (maxY > effectiveHeight - 140f) {
            val nextH = maxY + 320f
            canvasVirtualHeight = nextH
            onAutoExpandHeight?.invoke(nextH)
        }
    }

    private fun buildPoint(x: Float, y: Float, pressure: Float, tilt: Float, ts: Long): InkPoint =
        InkPoint(
            x = x,
            y = y,
            pressure = if (pressure > 0f) pressure.coerceIn(0.05f, 1.0f) else 0.5f,
            tilt = tilt.coerceIn(0f, 1.57f),
            timestampMs = ts
        )

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.save()
        canvas.translate(panX, panY)
        canvas.scale(zoomScale, zoomScale)

        // 1. Concept A delicate paper template
        drawPaperTemplate(canvas)

        // 2. Highlighters rendered strictly UNDERNEATH ink strokes
        for (s in strokes) {
            if (s.tool == InkTool.HIGHLIGHTER) {
                InkPreviewRenderer.drawStrokeOnAndroidCanvas(canvas, s, isDarkTheme)
            }
        }
        val cur = activeStroke
        if (cur != null && cur.tool == InkTool.HIGHLIGHTER) {
            InkPreviewRenderer.drawStrokeOnAndroidCanvas(canvas, cur.copy(points = activePoints + predictedPoints), isDarkTheme)
        }

        // 3. Main ink strokes (Fountain, Ballpoint, Pencil)
        for (s in strokes) {
            if (s.tool != InkTool.HIGHLIGHTER) {
                InkPreviewRenderer.drawStrokeOnAndroidCanvas(canvas, s, isDarkTheme)
            }
        }
        if (cur != null && cur.tool != InkTool.HIGHLIGHTER) {
            InkPreviewRenderer.drawStrokeOnAndroidCanvas(canvas, cur.copy(points = activePoints + predictedPoints), isDarkTheme)
        }

        // 4. Lasso polygon & selected strokes bounding frame
        val accentColor = ConceptATokens.DefaultAccent.fillForTheme(isDarkTheme).toComposeInt()
        if (lassoPathPoints.size >= 2) {
            lassoPaint.color = accentColor
            val path = Path().apply {
                moveTo(lassoPathPoints[0].x, lassoPathPoints[0].y)
                for (i in 1 until lassoPathPoints.size) lineTo(lassoPathPoints[i].x, lassoPathPoints[i].y)
            }
            canvas.drawPath(path, lassoPaint)
        }
        if (selectedStrokeIds.isNotEmpty()) {
            val selStrokes = strokes.filter { it.id in selectedStrokeIds }
            if (selStrokes.isNotEmpty()) {
                val sb = InkGeometryEngine.boundsOfStrokes(selStrokes).expand(12f)
                selectionBoxPaint.color = accentColor
                canvas.drawRoundRect(sb.minX, sb.minY, sb.maxX, sb.maxY, 16f, 16f, selectionBoxPaint)
            }
        }

        canvas.restore()

        // 5. Hover cursor ring (screen coordinates)
        if (isHovering && hoverCursorEnabled) {
            val cursorColor = if (hoverToolIsEraser) {
                ConceptATokens.semanticForTheme(isDarkTheme).error.toComposeInt()
            } else {
                ConceptATokens.forTheme(isDarkTheme).inkSecondary.toComposeInt()
            }
            hoverPaint.color = cursorColor
            val radius = if (hoverToolIsEraser) {
                max(14f, baseWidthPx * 2.6f) * zoomScale
            } else {
                max(5f, baseWidthPx * 0.75f) * zoomScale
            }
            canvas.drawCircle(hoverX, hoverY, radius, hoverPaint)
        }
    }

    private fun drawPaperTemplate(canvas: Canvas) {
        if (paperTemplate == InkPaperTemplate.BLANK) return
        val (lineRgb, lineAlpha) = InkColorPalette.rulingLineColor(pagePalette, paperTemplate, isDarkTheme)
        templatePaint.color = lineRgb.toComposeInt()
        templatePaint.alpha = (lineAlpha * 255).toInt().coerceIn(10, 95)
        templatePaint.strokeWidth = 1.4f / zoomScale

        val drawW = max(width.toFloat() / zoomScale, 1400f)
        val drawH = max(canvasVirtualHeight, height.toFloat() / zoomScale)
        val spacing = 56f

        when (paperTemplate) {
            InkPaperTemplate.RULED -> {
                var y = spacing
                while (y < drawH) {
                    canvas.drawLine(0f, y, drawW, y, templatePaint)
                    y += spacing
                }
            }
            InkPaperTemplate.SQUARED_GRID -> {
                var x = spacing
                while (x < drawW) {
                    canvas.drawLine(x, 0f, x, drawH, templatePaint)
                    x += spacing
                }
                var y = spacing
                while (y < drawH) {
                    canvas.drawLine(0f, y, drawW, y, templatePaint)
                    y += spacing
                }
            }
            InkPaperTemplate.DOT_GRID -> {
                templatePaint.style = Paint.Style.FILL
                val dotRadius = (2.1f / zoomScale).coerceIn(1.2f, 3.2f)
                var y = spacing
                while (y < drawH) {
                    var x = spacing
                    while (x < drawW) {
                        canvas.drawCircle(x, y, dotRadius, templatePaint)
                        x += spacing
                    }
                    y += spacing
                }
                templatePaint.style = Paint.Style.STROKE
            }
            InkPaperTemplate.CORNELL -> {
                val cueX = (drawW * 0.27f).coerceIn(160f, 320f)
                val headerY = 128f
                var y = headerY
                while (y < drawH) {
                    canvas.drawLine(0f, y, drawW, y, templatePaint)
                    y += spacing
                }
                val (marginRgb, marginAlpha) = InkColorPalette.cornellMarginColor(isDarkTheme)
                cornellMarginPaint.color = marginRgb.toComposeInt()
                cornellMarginPaint.alpha = (marginAlpha * 255).toInt()
                cornellMarginPaint.strokeWidth = 2.2f / zoomScale
                canvas.drawLine(cueX, headerY, cueX, drawH, cornellMarginPaint)
                canvas.drawLine(0f, headerY, drawW, headerY, cornellMarginPaint)
            }
            InkPaperTemplate.BLANK -> Unit
        }
    }
}
