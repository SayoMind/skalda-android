package com.skalda.feature.editor.ink

import android.view.MotionEvent
import com.skalda.core.model.StylusButtonAction

enum class PointerToolKind {
    STYLUS,
    ERASER,
    FINGER,
    MOUSE,
    UNKNOWN;

    companion object {
        fun fromMotionEventToolType(toolType: Int): PointerToolKind = when (toolType) {
            MotionEvent.TOOL_TYPE_STYLUS -> STYLUS
            MotionEvent.TOOL_TYPE_ERASER -> ERASER
            MotionEvent.TOOL_TYPE_FINGER -> FINGER
            MotionEvent.TOOL_TYPE_MOUSE -> MOUSE
            else -> UNKNOWN
        }
    }
}

enum class ActiveInkCanvasMode {
    DRAW,
    ERASE,
    LASSO
}

enum class StylusInputDecision {
    DRAW,
    ERASE,
    LASSO,
    PASS_THROUGH_SCROLL_OR_UI,
    IGNORE
}

data class PointerFilterInput(
    val toolKind: PointerToolKind,
    val pointerCount: Int,
    val primaryStylusButtonPressed: Boolean,
    val stylusOnlyMode: Boolean,
    val activeMode: ActiveInkCanvasMode,
    val primaryButtonAction: StylusButtonAction
)

/**
 * Ironclad hardware-aware input router for Skalda's ink engine:
 * - When `stylusOnlyMode == true`: ONLY `STYLUS` and `ERASER` may draw, erase, or lasso.
 *   `FINGER` and `UNKNOWN` (palm/thumb) are strictly rejected from ink and passed through
 *   to smooth scrolling, 2-finger pinch-to-zoom, and UI controls (0 stray marks).
 * - Hardware `TOOL_TYPE_ERASER` (stylus tail) ALWAYS erases.
 * - Holding `BUTTON_STYLUS_PRIMARY` temporarily activates the configured action (`ERASER` or `LASSO`).
 * - When `stylusOnlyMode == false`: 1 finger draws/erases/lassos; 2+ fingers scroll/zoom; stylus always works.
 */
object StylusInputFilter {
    fun evaluate(input: PointerFilterInput): StylusInputDecision {
        // Tail end of stylus always erases regardless of active tool or stylusOnlyMode
        if (input.toolKind == PointerToolKind.ERASER) {
            return StylusInputDecision.ERASE
        }

        // Stylus tip (active stylus / USI / MPP)
        if (input.toolKind == PointerToolKind.STYLUS) {
            if (input.primaryStylusButtonPressed) {
                return when (input.primaryButtonAction) {
                    StylusButtonAction.ERASER -> StylusInputDecision.ERASE
                    StylusButtonAction.LASSO -> StylusInputDecision.LASSO
                }
            }
            return when (input.activeMode) {
                ActiveInkCanvasMode.DRAW -> StylusInputDecision.DRAW
                ActiveInkCanvasMode.ERASE -> StylusInputDecision.ERASE
                ActiveInkCanvasMode.LASSO -> StylusInputDecision.LASSO
            }
        }

        // Strict Stylus-Only Law: categorically reject FINGER and UNKNOWN from ink engine!
        if (input.stylusOnlyMode) {
            return when (input.toolKind) {
                PointerToolKind.FINGER, PointerToolKind.UNKNOWN -> StylusInputDecision.PASS_THROUGH_SCROLL_OR_UI
                PointerToolKind.MOUSE -> {
                    // Mouse allowed for desktop/DeX pointer interaction when stylus-only isn't blocking touch
                    StylusInputDecision.PASS_THROUGH_SCROLL_OR_UI
                }
                else -> StylusInputDecision.IGNORE
            }
        }

        // Stylus-Only OFF: 2+ fingers always scroll/pinch-zoom; 1 finger or mouse draws
        if (input.pointerCount >= 2) {
            return StylusInputDecision.PASS_THROUGH_SCROLL_OR_UI
        }

        return when (input.toolKind) {
            PointerToolKind.FINGER, PointerToolKind.MOUSE -> when (input.activeMode) {
                ActiveInkCanvasMode.DRAW -> StylusInputDecision.DRAW
                ActiveInkCanvasMode.ERASE -> StylusInputDecision.ERASE
                ActiveInkCanvasMode.LASSO -> StylusInputDecision.LASSO
            }
            PointerToolKind.UNKNOWN -> StylusInputDecision.IGNORE
            else -> StylusInputDecision.IGNORE
        }
    }

    fun isStylusTool(toolType: Int): Boolean =
        toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER

    fun isPrimaryStylusButtonPressed(event: MotionEvent): Boolean =
        (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
}

enum class MultiFingerTapAction {
    NONE,
    TWO_FINGER_UNDO,
    THREE_FINGER_REDO
}

data class MultiFingerPointerSnapshot(
    val pointerId: Int,
    val toolKind: PointerToolKind,
    val x: Float,
    val y: Float
)

/**
 * Pure state machine recognizing crisp simultaneous 2-finger tap (Undo) and 3-finger tap (Redo)
 * on handwriting canvases:
 * - Works identically when `stylusOnlyMode == true` without leaving any ink dots
 * - Rejects stylus/eraser pointers, 4+ fingers, gestures lasting longer than [maxDurationMs],
 *   and drags/pinches moving further than [maxSlopPx]
 */
class MultiFingerTapDetector(
    private val maxDurationMs: Long = 340L,
    private val maxSlopPx: Float = 48f
) {
    private var tracking = false
    private var invalidated = false
    private var downTimestampMs = 0L
    private var maxFingerCount = 0
    private val downPositions = HashMap<Int, Pair<Float, Float>>()

    val isMultiTouchCandidate: Boolean
        get() = tracking && !invalidated && maxFingerCount >= 2

    fun reset() {
        tracking = false
        invalidated = false
        downTimestampMs = 0L
        maxFingerCount = 0
        downPositions.clear()
    }

    fun onDown(timestampMs: Long, pointers: List<MultiFingerPointerSnapshot>): MultiFingerTapAction {
        reset()
        if (pointers.any { it.toolKind != PointerToolKind.FINGER }) {
            invalidated = true
            return MultiFingerTapAction.NONE
        }
        tracking = true
        downTimestampMs = timestampMs
        maxFingerCount = pointers.size
        pointers.forEach { downPositions[it.pointerId] = it.x to it.y }
        return MultiFingerTapAction.NONE
    }

    fun onPointerDown(timestampMs: Long, pointers: List<MultiFingerPointerSnapshot>): MultiFingerTapAction {
        if (!tracking || invalidated) return MultiFingerTapAction.NONE
        if (timestampMs - downTimestampMs > maxDurationMs || pointers.size > 3 || pointers.any { it.toolKind != PointerToolKind.FINGER }) {
            invalidated = true
            return MultiFingerTapAction.NONE
        }
        if (pointers.size > maxFingerCount) {
            maxFingerCount = pointers.size
        }
        for (p in pointers) {
            if (!downPositions.containsKey(p.pointerId)) {
                downPositions[p.pointerId] = p.x to p.y
            }
        }
        return MultiFingerTapAction.NONE
    }

    fun onMove(timestampMs: Long, pointers: List<MultiFingerPointerSnapshot>): MultiFingerTapAction {
        if (!tracking || invalidated) return MultiFingerTapAction.NONE
        if (timestampMs - downTimestampMs > maxDurationMs) {
            invalidated = true
            return MultiFingerTapAction.NONE
        }
        val slopSq = maxSlopPx * maxSlopPx
        for (p in pointers) {
            val origin = downPositions[p.pointerId] ?: continue
            val dx = p.x - origin.first
            val dy = p.y - origin.second
            if (dx * dx + dy * dy > slopSq) {
                invalidated = true
                return MultiFingerTapAction.NONE
            }
        }
        return MultiFingerTapAction.NONE
    }

    fun onUp(timestampMs: Long, allFingersLifted: Boolean): MultiFingerTapAction {
        if (!tracking) return MultiFingerTapAction.NONE
        if (!allFingersLifted) return MultiFingerTapAction.NONE
        val elapsed = timestampMs - downTimestampMs
        val action = if (!invalidated && elapsed in 0L..maxDurationMs) {
            when (maxFingerCount) {
                2 -> MultiFingerTapAction.TWO_FINGER_UNDO
                3 -> MultiFingerTapAction.THREE_FINGER_REDO
                else -> MultiFingerTapAction.NONE
            }
        } else {
            MultiFingerTapAction.NONE
        }
        reset()
        return action
    }

    fun onCancel() {
        reset()
    }
}
