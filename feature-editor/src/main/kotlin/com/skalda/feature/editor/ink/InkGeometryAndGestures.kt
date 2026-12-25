package com.skalda.feature.editor.ink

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
import kotlin.math.sqrt

data class InkBounds(
    val minX: Float,
    val minY: Float,
    val maxX: Float,
    val maxY: Float
) {
    val width: Float get() = (maxX - minX).coerceAtLeast(0f)
    val height: Float get() = (maxY - minY).coerceAtLeast(0f)
    val centerX: Float get() = (minX + maxX) * 0.5f
    val centerY: Float get() = (minY + maxY) * 0.5f

    fun expand(pad: Float): InkBounds = InkBounds(minX - pad, minY - pad, maxX + pad, maxY + pad)

    fun intersects(other: InkBounds): Boolean =
        maxX >= other.minX && minX <= other.maxX && maxY >= other.minY && minY <= other.maxY

    fun contains(x: Float, y: Float): Boolean = x in minX..maxX && y in minY..maxY
}

enum class SnappedShapeKind { LINE, ARROW, RECTANGLE, ELLIPSE }

data class SnappedShapeResult(
    val kind: SnappedShapeKind,
    val points: List<InkPoint>
)

/**
 * Pure-Kotlin ink physics, smoothing, erasing, lasso selection, Hold-to-Snap shape geometry,
 * and Scratch-out gesture detection.
 */
object InkGeometryEngine {

    fun boundsOf(points: List<InkPoint>): InkBounds {
        if (points.isEmpty()) return InkBounds(0f, 0f, 0f, 0f)
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (p in points) {
            if (p.x < minX) minX = p.x
            if (p.y < minY) minY = p.y
            if (p.x > maxX) maxX = p.x
            if (p.y > maxY) maxY = p.y
        }
        return InkBounds(minX, minY, maxX, maxY)
    }

    fun boundsOfStrokes(strokes: List<InkStroke>): InkBounds {
        val allPts = strokes.flatMap { it.points }
        return boundsOf(allPts)
    }

    /**
     * Computes instantaneous stroke width modulated by pen physics:
     * - FOUNTAIN_PEN: expressive pressure + inverse-velocity taper
     * - BALLPOINT (Fine Liner): crisp, steady technical line
     * - PENCIL: soft pressure & tilt widening (shading on tilted stylus)
     * - HIGHLIGHTER: broad translucent marker band
     */
    fun computeSegmentWidth(
        tool: InkTool,
        baseWidth: Float,
        p0: InkPoint,
        p1: InkPoint
    ): Float {
        val pAvg = ((p0.pressure + p1.pressure) * 0.5f).coerceIn(0.05f, 1.0f)
        val tAvg = ((p0.tilt + p1.tilt) * 0.5f).coerceIn(0f, 1.4f)
        val dist = hypot((p1.x - p0.x).toDouble(), (p1.y - p0.y).toDouble()).toFloat()
        val dt = (p1.timestampMs - p0.timestampMs).coerceAtLeast(1L).toFloat()
        val velocity = (dist / dt).coerceIn(0f, 4.0f) // px/ms

        return when (tool) {
            InkTool.FOUNTAIN_PEN -> {
                val pressureFactor = 0.42f + 1.18f * pAvg
                val velocityFactor = (1.10f - velocity * 0.14f).coerceIn(0.68f, 1.12f)
                (baseWidth * pressureFactor * velocityFactor).coerceIn(baseWidth * 0.35f, baseWidth * 2.1f)
            }
            InkTool.BALLPOINT -> {
                val subtlePressure = 0.88f + 0.24f * pAvg
                (baseWidth * subtlePressure).coerceIn(baseWidth * 0.8f, baseWidth * 1.15f)
            }
            InkTool.PENCIL -> {
                val tiltFactor = 1.0f + (tAvg / 1.1f).coerceIn(0f, 1.3f) * 1.15f
                val pressureFactor = 0.65f + 0.55f * pAvg
                (baseWidth * tiltFactor * pressureFactor).coerceIn(baseWidth * 0.55f, baseWidth * 2.8f)
            }
            InkTool.HIGHLIGHTER -> {
                (baseWidth * 4.4f).coerceAtLeast(18f)
            }
        }
    }

    /**
     * Computes stroke alpha (Pencil responds to pressure/tilt; Highlighter stays translucent).
     */
    fun computeSegmentAlpha(tool: InkTool, pressure: Float, tilt: Float): Float = when (tool) {
        InkTool.FOUNTAIN_PEN -> 1.0f
        InkTool.BALLPOINT -> 0.96f
        InkTool.PENCIL -> (0.34f + pressure.coerceIn(0.05f, 1f) * 0.52f - (tilt.coerceIn(0f, 1.2f) * 0.12f))
            .coerceIn(0.24f, 0.88f)
        InkTool.HIGHLIGHTER -> 0.30f
    }

    /**
     * Catmull-Rom spline subdivision for butter-smooth fountain pen curves while preserving timestamps.
     */
    fun smoothCatmullRom(points: List<InkPoint>, segmentsPerSpan: Int = 3): List<InkPoint> {
        if (points.size < 3 || segmentsPerSpan <= 1) return points
        val out = ArrayList<InkPoint>(points.size * segmentsPerSpan)
        out.add(points.first())
        for (i in 0 until points.size - 1) {
            val p0 = points[max(0, i - 1)]
            val p1 = points[i]
            val p2 = points[i + 1]
            val p3 = points[min(points.size - 1, i + 2)]
            for (step in 1..segmentsPerSpan) {
                val t = step.toFloat() / segmentsPerSpan.toFloat()
                val t2 = t * t
                val t3 = t2 * t
                val x = 0.5f * ((2f * p1.x) +
                    (-p0.x + p2.x) * t +
                    (2f * p0.x - 5f * p1.x + 4f * p2.x - p3.x) * t2 +
                    (-p0.x + 3f * p1.x - 3f * p2.x + p3.x) * t3)
                val y = 0.5f * ((2f * p1.y) +
                    (-p0.y + p2.y) * t +
                    (2f * p0.y - 5f * p1.y + 4f * p2.y - p3.y) * t2 +
                    (-p0.y + 3f * p1.y - 3f * p2.y + p3.y) * t3)
                val pressure = p1.pressure + (p2.pressure - p1.pressure) * t
                val tilt = p1.tilt + (p2.tilt - p1.tilt) * t
                val ts = p1.timestampMs + ((p2.timestampMs - p1.timestampMs) * t).toLong()
                out.add(InkPoint(x, y, pressure, tilt, ts))
            }
        }
        return out
    }

    // --- Erasing ---

    fun distancePointToSegment(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 1e-6f) return hypot((px - ax).toDouble(), (py - ay).toDouble()).toFloat()
        val t = (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0f, 1f)
        val projX = ax + t * dx
        val projY = ay + t * dy
        return hypot((px - projX).toDouble(), (py - projY).toDouble()).toFloat()
    }

    fun strokeIntersectsCircle(stroke: InkStroke, cx: Float, cy: Float, radius: Float): Boolean {
        val pts = stroke.points
        if (pts.isEmpty()) return false
        val effRadius = radius + stroke.baseWidth * 0.5f
        val b = boundsOf(pts).expand(effRadius)
        if (!b.contains(cx, cy)) return false
        if (pts.size == 1) {
            return hypot((pts[0].x - cx).toDouble(), (pts[0].y - cy).toDouble()).toFloat() <= effRadius
        }
        for (i in 0 until pts.size - 1) {
            if (distancePointToSegment(cx, cy, pts[i].x, pts[i].y, pts[i + 1].x, pts[i + 1].y) <= effRadius) {
                return true
            }
        }
        return false
    }

    /** Stroke-mode eraser: deletes any stroke touched by the eraser circle. */
    fun eraseByStroke(strokes: List<InkStroke>, cx: Float, cy: Float, radius: Float): List<InkStroke> =
        strokes.filterNot { strokeIntersectsCircle(it, cx, cy, radius) }

    /** Point-mode eraser: splits touched strokes by removing points inside the eraser circle. */
    fun eraseByPoint(
        strokes: List<InkStroke>,
        cx: Float,
        cy: Float,
        radius: Float,
        idFactory: () -> String
    ): List<InkStroke> {
        val out = mutableListOf<InkStroke>()
        for (stroke in strokes) {
            if (!strokeIntersectsCircle(stroke, cx, cy, radius)) {
                out.add(stroke)
                continue
            }
            val effRadius = radius + stroke.baseWidth * 0.4f
            var currentRun = mutableListOf<InkPoint>()
            var splitIndex = 0
            for (pt in stroke.points) {
                val dist = hypot((pt.x - cx).toDouble(), (pt.y - cy).toDouble()).toFloat()
                if (dist <= effRadius) {
                    if (currentRun.size >= 2) {
                        out.add(stroke.copy(id = if (splitIndex++ == 0) stroke.id else idFactory(), points = currentRun))
                    }
                    currentRun = mutableListOf()
                } else {
                    currentRun.add(pt)
                }
            }
            if (currentRun.size >= 2) {
                out.add(stroke.copy(id = if (splitIndex == 0) stroke.id else idFactory(), points = currentRun))
            }
        }
        return out
    }

    // --- Lasso Selection ---

    fun pointInPolygon(x: Float, y: Float, polygon: List<InkPoint>): Boolean {
        if (polygon.size < 3) return false
        var inside = false
        var j = polygon.size - 1
        for (i in polygon.indices) {
            val xi = polygon[i].x
            val yi = polygon[i].y
            val xj = polygon[j].x
            val yj = polygon[j].y
            val intersect = ((yi > y) != (yj > y)) &&
                (x < (xj - xi) * (y - yi) / ((yj - yi).takeIf { abs(it) > 1e-6f } ?: 1e-6f) + xi)
            if (intersect) inside = !inside
            j = i
        }
        return inside
    }

    fun selectStrokesInLasso(strokes: List<InkStroke>, lassoPolygon: List<InkPoint>): Set<String> {
        if (lassoPolygon.size < 3) return emptySet()
        val polyBounds = boundsOf(lassoPolygon)
        val selected = LinkedHashSet<String>()
        for (stroke in strokes) {
            if (stroke.points.isEmpty()) continue
            val sb = boundsOf(stroke.points)
            if (!sb.intersects(polyBounds)) continue
            var insideCount = 0
            for (pt in stroke.points) {
                if (pointInPolygon(pt.x, pt.y, lassoPolygon)) insideCount++
            }
            if (insideCount * 2 >= stroke.points.size) {
                selected.add(stroke.id)
            }
        }
        return selected
    }

    fun translateStrokes(strokes: List<InkStroke>, selectedIds: Set<String>, dx: Float, dy: Float): List<InkStroke> =
        strokes.map { s ->
            if (s.id in selectedIds) {
                s.copy(points = s.points.map { p -> p.copy(x = p.x + dx, y = p.y + dy) })
            } else s
        }

    // --- Hold-to-Snap Shape Recognition ---

    /**
     * Attempts to snap a freehand stroke held stationary at the end (~350 ms) into a crisp
     * geometric Line, Arrow, Rectangle, or Circle/Ellipse. Returns null if the stroke looks like handwriting.
     */
    fun trySnapShape(rawPoints: List<InkPoint>): SnappedShapeResult? {
        if (rawPoints.size < 6) return null
        val b = boundsOf(rawPoints)
        val diag = hypot(b.width.toDouble(), b.height.toDouble()).toFloat()
        if (diag < 36f) return null

        val first = rawPoints.first()
        val last = rawPoints.last()
        val endGap = hypot((last.x - first.x).toDouble(), (last.y - first.y).toDouble()).toFloat()
        val pathLen = polylineLength(rawPoints)
        if (pathLen < 36f) return null
        val isClosed = endGap <= max(28f, diag * 0.28f) && pathLen >= diag * 1.9f

        // 1. Straight line check
        if (!isClosed && endGap > diag * 0.72f) {
            var maxDev = 0f
            for (pt in rawPoints) {
                val d = distancePointToSegment(pt.x, pt.y, first.x, first.y, last.x, last.y)
                if (d > maxDev) maxDev = d
            }
            if (maxDev <= max(10f, endGap * 0.085f)) {
                val snapped = interpolateLine(first, last, 24)
                return SnappedShapeResult(SnappedShapeKind.LINE, snapped)
            }
        }

        // 2. Arrow check (straight shaft + small hook/barb near end)
        if (!isClosed && rawPoints.size >= 10) {
            val shaftEndIdx = (rawPoints.size * 0.75f).toInt().coerceIn(4, rawPoints.size - 3)
            val shaftTip = rawPoints[shaftEndIdx]
            val shaftLen = hypot((shaftTip.x - first.x).toDouble(), (shaftTip.y - first.y).toDouble()).toFloat()
            val barbLen = hypot((last.x - shaftTip.x).toDouble(), (last.y - shaftTip.y).toDouble()).toFloat()
            if (shaftLen > 50f && barbLen in (shaftLen * 0.10f)..(shaftLen * 0.45f)) {
                var maxShaftDev = 0f
                for (i in 0..shaftEndIdx) {
                    val d = distancePointToSegment(rawPoints[i].x, rawPoints[i].y, first.x, first.y, shaftTip.x, shaftTip.y)
                    if (d > maxShaftDev) maxShaftDev = d
                }
                if (maxShaftDev <= max(12f, shaftLen * 0.10f)) {
                    val angle = atan2((shaftTip.y - first.y).toDouble(), (shaftTip.x - first.x).toDouble())
                    val headLen = (shaftLen * 0.18f).coerceIn(18f, 44f)
                    val leftX = shaftTip.x - headLen * cos(angle - 0.48).toFloat()
                    val leftY = shaftTip.y - headLen * sin(angle - 0.48).toFloat()
                    val rightX = shaftTip.x - headLen * cos(angle + 0.48).toFloat()
                    val rightY = shaftTip.y - headLen * sin(angle + 0.48).toFloat()
                    val ts = last.timestampMs
                    val arrowPts = buildList {
                        addAll(interpolateLine(first, shaftTip, 20))
                        add(InkPoint(leftX, leftY, shaftTip.pressure, shaftTip.tilt, ts))
                        add(shaftTip.copy(timestampMs = ts))
                        add(InkPoint(rightX, rightY, shaftTip.pressure, shaftTip.tilt, ts))
                    }
                    return SnappedShapeResult(SnappedShapeKind.ARROW, arrowPts)
                }
            }
        }

        if (isClosed) {
            val rx = b.width * 0.5f
            val ry = b.height * 0.5f
            if (rx < 12f || ry < 12f) return null

            // 3. Ellipse / Circle radial error vs Rectangle perimeter error
            val cx = b.centerX
            val cy = b.centerY
            var ellipseErrSum = 0f
            var rectErrSum = 0f
            for (pt in rawPoints) {
                val nx = (pt.x - cx) / rx
                val ny = (pt.y - cy) / ry
                val rad = sqrt(nx * nx + ny * ny)
                ellipseErrSum += abs(rad - 1f)

                val distLeft = abs(pt.x - b.minX)
                val distRight = abs(pt.x - b.maxX)
                val distTop = abs(pt.y - b.minY)
                val distBottom = abs(pt.y - b.maxY)
                val minSideDist = min(min(distLeft, distRight), min(distTop, distBottom))
                rectErrSum += minSideDist / max(1f, min(rx, ry))
            }
            val meanEllipseErr = ellipseErrSum / rawPoints.size
            val meanRectErr = rectErrSum / rawPoints.size

            if (meanRectErr < meanEllipseErr && meanRectErr <= 0.24f) {
                val p = rawPoints.first().pressure
                val t = rawPoints.first().tilt
                val ts = rawPoints.last().timestampMs
                val corners = listOf(
                    InkPoint(b.minX, b.minY, p, t, ts),
                    InkPoint(b.maxX, b.minY, p, t, ts),
                    InkPoint(b.maxX, b.maxY, p, t, ts),
                    InkPoint(b.minX, b.maxY, p, t, ts),
                    InkPoint(b.minX, b.minY, p, t, ts)
                )
                val rectPts = buildList {
                    for (i in 0 until corners.size - 1) {
                        addAll(interpolateLine(corners[i], corners[i + 1], 8))
                    }
                }
                return SnappedShapeResult(SnappedShapeKind.RECTANGLE, rectPts)
            }

            if (meanEllipseErr <= 0.24f) {
                // Snap near-circles to true circles
                val aspect = max(rx, ry) / min(rx, ry)
                val effRx = if (aspect <= 1.22f) (rx + ry) * 0.5f else rx
                val effRy = if (aspect <= 1.22f) (rx + ry) * 0.5f else ry
                val p = rawPoints.first().pressure
                val t = rawPoints.first().tilt
                val ts = rawPoints.last().timestampMs
                val steps = 48
                val circlePts = (0..steps).map { i ->
                    val a = (2.0 * PI * i) / steps
                    InkPoint(
                        x = cx + effRx * cos(a).toFloat(),
                        y = cy + effRy * sin(a).toFloat(),
                        pressure = p,
                        tilt = t,
                        timestampMs = ts
                    )
                }
                return SnappedShapeResult(SnappedShapeKind.ELLIPSE, circlePts)
            }
        }
        return null
    }

    // --- Scratch-Out Gesture Detection ---

    /**
     * Detects a rapid horizontal zigzag scratch-out gesture over existing handwriting and
     * returns the IDs of underlying strokes that should be erased (or emptySet if it's normal writing).
     */
    fun detectScratchOutTargets(candidate: InkStroke, existingStrokes: List<InkStroke>): Set<String> {
        val pts = candidate.points
        if (pts.size < 12 || existingStrokes.isEmpty()) return emptySet()
        val b = boundsOf(pts)
        if (b.width < 48f || b.height < 6f) return emptySet()
        // Scratch-out is predominantly horizontal with high density of reversals
        if (b.width / b.height.coerceAtLeast(1f) < 1.15f) return emptySet()

        var reversals = 0
        var lastDir = 0
        var lastAnchorX = pts.first().x
        for (i in 1 until pts.size) {
            val dx = pts[i].x - lastAnchorX
            if (abs(dx) >= 14f) {
                val dir = if (dx > 0f) 1 else -1
                if (lastDir != 0 && dir != lastDir) {
                    reversals++
                }
                lastDir = dir
                lastAnchorX = pts[i].x
            }
        }
        if (reversals < 3) return emptySet()

        val pathLen = polylineLength(pts)
        if (pathLen < b.width * 2.5f) return emptySet()

        // Must overlap at least one existing stroke significantly
        val padded = b.expand(8f)
        val targets = existingStrokes
            .filter { s ->
                s.id != candidate.id &&
                    s.tool != InkTool.HIGHLIGHTER &&
                    boundsOf(s.points).intersects(padded)
            }
            .map { it.id }
            .toSet()
        return targets
    }

    private fun polylineLength(pts: List<InkPoint>): Float {
        var total = 0f
        for (i in 1 until pts.size) {
            total += hypot((pts[i].x - pts[i - 1].x).toDouble(), (pts[i].y - pts[i - 1].y).toDouble()).toFloat()
        }
        return total
    }

    private fun interpolateLine(a: InkPoint, b: InkPoint, steps: Int): List<InkPoint> =
        (0..steps).map { i ->
            val t = i.toFloat() / steps.toFloat()
            InkPoint(
                x = a.x + (b.x - a.x) * t,
                y = a.y + (b.y - a.y) * t,
                pressure = a.pressure + (b.pressure - a.pressure) * t,
                tilt = a.tilt + (b.tilt - a.tilt) * t,
                timestampMs = a.timestampMs + ((b.timestampMs - a.timestampMs) * t).toLong()
            )
        }
}
