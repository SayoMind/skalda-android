package com.skalda.feature.editor.ink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import com.skalda.core.database.WorkspaceDatabase
import com.skalda.core.designsystem.ConceptATokens
import com.skalda.core.designsystem.InkColorPalette
import com.skalda.core.model.InkDocument
import com.skalda.core.model.InkStroke
import com.skalda.core.model.InkTool
import com.skalda.core.storage.AssetStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.ceil
import kotlin.math.max

/**
 * Renders an [InkDocument] into a crisp transparent-background PNG and stores it in [AssetStore]
 * (`asset:<sha256>`) + SQLite `assets` table so P2P chunk sync and Skalda Windows display
 * handwritten blocks/pages natively without breaking block schema v4.
 */
object InkPreviewRenderer {

    fun renderTransparentPngBytes(
        document: InkDocument,
        maxDimensionPx: Int = 1440,
        paddingPx: Float = 24f
    ): ByteArray? {
        if (document.strokes.isEmpty()) return null
        val bounds = InkGeometryEngine.boundsOfStrokes(document.strokes)
        val contentW = max(bounds.width + paddingPx * 2f, 120f)
        val contentH = max(bounds.height + paddingPx * 2f, 80f)

        val scale = minOf(
            1.0f,
            maxDimensionPx.toFloat() / max(contentW, contentH)
        ).coerceAtLeast(0.25f)

        val bmpW = ceil(contentW * scale).toInt().coerceIn(64, maxDimensionPx)
        val bmpH = ceil(contentH * scale).toInt().coerceIn(64, maxDimensionPx)

        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(scale, scale)
        canvas.translate(-bounds.minX + paddingPx, -bounds.minY + paddingPx)

        // Draw highlighters first underneath main ink strokes (Concept A light ink for crisp universal PNG preview)
        val highlighters = document.strokes.filter { it.tool == InkTool.HIGHLIGHTER }
        val mainStrokes = document.strokes.filter { it.tool != InkTool.HIGHLIGHTER }

        for (stroke in highlighters) {
            drawStrokeOnAndroidCanvas(canvas, stroke, isDark = false)
        }
        for (stroke in mainStrokes) {
            drawStrokeOnAndroidCanvas(canvas, stroke, isDark = false)
        }

        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 95, baos)
        bitmap.recycle()
        return baos.toByteArray()
    }

    fun renderAndStorePreviewAsset(
        document: InkDocument,
        assetStore: AssetStore,
        db: WorkspaceDatabase
    ): Pair<String, String>? {
        val pngBytes = renderTransparentPngBytes(document) ?: return null
        val meta = assetStore.storeStream(
            input = ByteArrayInputStream(pngBytes),
            originalName = "ink-preview.png",
            mime = "image/png"
        )
        db.upsertAssetMeta(meta)
        return "asset:${meta.hash}" to meta.hash
    }

    internal fun drawStrokeOnAndroidCanvas(
        canvas: Canvas,
        stroke: InkStroke,
        isDark: Boolean
    ) {
        val rawPts = stroke.points
        if (rawPts.isEmpty()) return
        val rgb = InkColorPalette.resolveStrokeRgb(
            colorRole = stroke.colorRole,
            customColorHex = stroke.customColorHex,
            isDark = isDark,
            sheetRgb = ConceptATokens.forTheme(isDark).sheet,
            isHighlighter = stroke.tool == InkTool.HIGHLIGHTER
        )
        val baseArgb = rgb.toComposeInt()

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = if (stroke.tool == InkTool.HIGHLIGHTER) Paint.Cap.SQUARE else Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = baseArgb
        }

        if (rawPts.size == 1) {
            val pt = rawPts.first()
            paint.style = Paint.Style.FILL
            paint.alpha = (InkGeometryEngine.computeSegmentAlpha(stroke.tool, pt.pressure, pt.tilt) * 255).toInt()
            canvas.drawCircle(pt.x, pt.y, stroke.baseWidth * 0.5f, paint)
            return
        }

        val pts = if (stroke.tool == InkTool.FOUNTAIN_PEN && rawPts.size >= 4) {
            InkGeometryEngine.smoothCatmullRom(rawPts, segmentsPerSpan = 2)
        } else {
            rawPts
        }

        if (stroke.tool == InkTool.HIGHLIGHTER || stroke.tool == InkTool.BALLPOINT) {
            val p0 = pts.first()
            val p1 = pts.last()
            paint.strokeWidth = InkGeometryEngine.computeSegmentWidth(stroke.tool, stroke.baseWidth, p0, p1)
            paint.alpha = (InkGeometryEngine.computeSegmentAlpha(stroke.tool, p0.pressure, p0.tilt) * 255).toInt()
            val path = Path().apply {
                moveTo(pts[0].x, pts[0].y)
                for (i in 1 until pts.size - 1) {
                    val midX = (pts[i].x + pts[i + 1].x) * 0.5f
                    val midY = (pts[i].y + pts[i + 1].y) * 0.5f
                    quadTo(pts[i].x, pts[i].y, midX, midY)
                }
                lineTo(pts.last().x, pts.last().y)
            }
            canvas.drawPath(path, paint)
            return
        }

        // Variable-width Fountain Pen & Tilt/Pressure Pencil
        for (i in 0 until pts.size - 1) {
            val a = pts[i]
            val b = pts[i + 1]
            paint.strokeWidth = InkGeometryEngine.computeSegmentWidth(stroke.tool, stroke.baseWidth, a, b)
            val alpha = InkGeometryEngine.computeSegmentAlpha(
                stroke.tool,
                (a.pressure + b.pressure) * 0.5f,
                (a.tilt + b.tilt) * 0.5f
            )
            paint.alpha = (alpha * 255).toInt().coerceIn(28, 255)
            canvas.drawLine(a.x, a.y, b.x, b.y, paint)
        }
    }
}
