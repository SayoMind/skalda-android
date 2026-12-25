package com.skalda.core.designsystem

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * Six calibrated K2B ("Clean Two-Tier Deck") application icon skins matching the Concept A palette.
 */
enum class SkaldaAppIconSkin(
    val key: String,
    @StringRes val fullNameRes: Int,
    @StringRes val shortNameRes: Int,
    val topTray: Color,
    val accent: Color,
    val surfaceTop: Color,
    val surfaceBot: Color,
    val onSurface: Color,
    val onSurfaceMutedAlpha: Float
) {
    PAPER(
        key = "paper",
        fullNameRes = R.string.app_icon_paper,
        shortNameRes = R.string.app_icon_paper_short,
        topTray = Color(0xFF26201C),
        accent = Color(0xFFB3434E),
        surfaceTop = Color(0xFFFAF7F1),
        surfaceBot = Color(0xFFECE4D7),
        onSurface = Color(0xFF241E1A),
        onSurfaceMutedAlpha = 0.24f
    ),
    WALNUT(
        key = "walnut",
        fullNameRes = R.string.app_icon_walnut,
        shortNameRes = R.string.app_icon_walnut_short,
        topTray = Color(0xFF3F362F),
        accent = Color(0xFFDB7177),
        surfaceTop = Color(0xFF2B2520),
        surfaceBot = Color(0xFF16120F),
        onSurface = Color(0xFFFAF7F1),
        onSurfaceMutedAlpha = 0.30f
    ),
    CRANBERRY(
        key = "cranberry",
        fullNameRes = R.string.app_icon_cranberry,
        shortNameRes = R.string.app_icon_cranberry_short,
        topTray = Color(0xFF6E1E26),
        accent = Color(0xFFE9BE72),
        surfaceTop = Color(0xFFBA4853),
        surfaceBot = Color(0xFF8B2B34),
        onSurface = Color(0xFFFAF7F1),
        onSurfaceMutedAlpha = 0.34f
    ),
    OCHRE(
        key = "ochre",
        fullNameRes = R.string.app_icon_ochre,
        shortNameRes = R.string.app_icon_ochre_short,
        topTray = Color(0xFF7A5018),
        accent = Color(0xFF9F333E),
        surfaceTop = Color(0xFFD8A65C),
        surfaceBot = Color(0xFFA9762C),
        onSurface = Color(0xFF241E1A),
        onSurfaceMutedAlpha = 0.28f
    ),
    MOSS(
        key = "moss",
        fullNameRes = R.string.app_icon_moss,
        shortNameRes = R.string.app_icon_moss_short,
        topTray = Color(0xFF193E27),
        accent = Color(0xFFE5B869),
        surfaceTop = Color(0xFF36754D),
        surfaceBot = Color(0xFF225033),
        onSurface = Color(0xFFFAF7F1),
        onSurfaceMutedAlpha = 0.32f
    ),
    SLATE(
        key = "slate",
        fullNameRes = R.string.app_icon_slate,
        shortNameRes = R.string.app_icon_slate_short,
        topTray = Color(0xFF1D2935),
        accent = Color(0xFFDB7177),
        surfaceTop = Color(0xFF43566A),
        surfaceBot = Color(0xFF293744),
        onSurface = Color(0xFFFAF7F1),
        onSurfaceMutedAlpha = 0.32f
    );

    companion object {
        val Default: SkaldaAppIconSkin = PAPER

        fun fromKey(key: String?): SkaldaAppIconSkin {
            val clean = key?.trim().orEmpty()
            return entries.firstOrNull { it.key.equals(clean, ignoreCase = true) } ?: Default
        }
    }
}

/**
 * Samsung One UI 9.5 Squircle mask matching the Android launcher icon geometry.
 */
object SkaldaSquircleShape : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(0.5f * w, 0f)
            cubicTo(0.91f * w, 0f, w, 0.09f * h, w, 0.5f * h)
            cubicTo(w, 0.91f * h, 0.91f * w, h, 0.5f * w, h)
            cubicTo(0.09f * w, h, 0f, 0.91f * h, 0f, 0.5f * h)
            cubicTo(0f, 0.09f * h, 0.09f * w, 0f, 0.5f * w, 0f)
            close()
        }
        return Outline.Generic(path)
    }
}

/**
 * Live Compose preview of the K2B ("Clean Two-Tier Deck") Android Adaptive Icon masked to One UI Squircle.
 * Maps the visible 72/108 adaptive viewport (`[21.333..106.667]` in 128-unit design coordinates)
 * so the in-app icon matches the launcher icon with 1:1 geometric fidelity.
 */
@Composable
fun SkaldaAppIcon(
    skin: SkaldaAppIconSkin,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    borderColor: Color? = LocalSkaldaPalette.current.borderSubtle
) {
    Canvas(
        modifier = modifier
            .size(size)
            .clip(SkaldaSquircleShape)
            .then(
                if (borderColor != null) Modifier.border(1.dp, borderColor, SkaldaSquircleShape)
                else Modifier
            )
    ) {
        // Map visible 72dp launcher window ([21.3333..106.6667] in 128-unit coordinates) onto canvas.
        val vpMin = 128f / 6f // 21.3333f
        val vpSpan = 128f * (2f / 3f) // 85.3333f
        val scale = this.size.width / vpSpan
        fun px(v: Float): Float = (v - vpMin) * scale
        fun ps(v: Float): Float = v * scale

        // 1. Full-bleed top tray background
        drawRect(color = skin.topTray, size = this.size)

        // 2. Back right-aligned accent tab
        val backTab = Path().apply {
            moveTo(px(64f), px(36f))
            cubicTo(px(64f), px(31f), px(68f), px(27f), px(73f), px(27f))
            lineTo(px(99f), px(27f))
            cubicTo(px(104f), px(27f), px(108f), px(31f), px(108f), px(36f))
            lineTo(px(108f), px(54f))
            lineTo(px(64f), px(54f))
            close()
        }
        drawPath(path = backTab, color = skin.accent)

        // 3. Front seamless full-bleed skin card with flush Tab 0
        val frontCard = Path().apply {
            moveTo(px(0f), px(32f))
            lineTo(px(56f), px(32f))
            cubicTo(px(61.5f), px(32f), px(66f), px(36.5f), px(66f), px(42f))
            lineTo(px(66f), px(49f))
            lineTo(px(128f), px(49f))
            lineTo(px(128f), px(128f))
            lineTo(px(0f), px(128f))
            close()
        }
        val surfaceBrush = Brush.linearGradient(
            colors = listOf(skin.surfaceTop, skin.surfaceBot),
            start = Offset(px(12f), px(6f)),
            end = Offset(px(116f), px(122f))
        )
        drawPath(path = frontCard, brush = surfaceBrush)

        // 4. Foreground marker dot + two horizontal bars (strictly inside 66% safe zone)
        drawCircle(
            color = skin.accent,
            radius = ps(6f),
            center = Offset(px(44f), px(70f))
        )
        drawRoundRect(
            color = skin.onSurface,
            topLeft = Offset(px(56f), px(65.5f)),
            size = Size(ps(33f), ps(9f)),
            cornerRadius = CornerRadius(ps(4.5f), ps(4.5f))
        )
        drawRoundRect(
            color = skin.onSurface.copy(alpha = skin.onSurfaceMutedAlpha),
            topLeft = Offset(px(38f), px(81f)),
            size = Size(ps(44f), ps(7f)),
            cornerRadius = CornerRadius(ps(3.5f), ps(3.5f))
        )
    }
}
