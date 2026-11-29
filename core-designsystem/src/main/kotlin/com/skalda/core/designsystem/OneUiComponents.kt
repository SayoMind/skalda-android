package com.skalda.core.designsystem

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.skalda.core.model.ThemeMode
import kotlin.random.Random

object SkaldaMotion {
    fun <T> springSpec() = spring<T>(
        dampingRatio = 0.82f,
        stiffness = Spring.StiffnessMediumLow
    )
}

@Composable
fun SkaldaTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    useDynamicColor: Boolean = true,
    accentHex: String = "#60A5FA",
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val accentRgb = Rgb.fromHex(accentHex) ?: Rgb(96, 165, 250)
    val adaptedAccent = AdaptiveContrastEngine.adaptAccentForContrast(
        accentRgb,
        if (darkTheme) Rgb(10, 10, 12) else Rgb(247, 248, 250),
        AdaptiveContrastEngine.UI_RATIO
    )

    val colorScheme = if (useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        if (darkTheme) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
    } else if (darkTheme) {
        darkColorScheme(
            primary = Color(adaptedAccent.toComposeInt()),
            background = Color(0xFF000000),
            surface = Color(0xFF141418),
            surfaceVariant = Color(0xFF1E1E24),
            onBackground = Color(0xFFF4F4F6),
            onSurface = Color(0xFFF4F4F6)
        )
    } else {
        lightColorScheme(
            primary = Color(adaptedAccent.toComposeInt()),
            background = Color(0xFFF6F7FA),
            surface = Color(0xFFFFFFFF),
            surfaceVariant = Color(0xFFECEDF2),
            onBackground = Color(0xFF18181B),
            onSurface = Color(0xFF18181B)
        )
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}

/**
 * One UI 9 squircle grouped island card (26dp rounded corners, clear canvas separation).
 */
@Composable
fun OneUiSquircleIsland(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        color = containerColor,
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp),
            content = content
        )
    }
}

/**
 * One UI 9 Collapsible Expanded Header (occupies upper viewing area, collapses on scroll).
 */
@Composable
fun OneUiCollapsibleHeader(
    title: String,
    subtitle: String? = null,
    collapsedFraction: Float = 0f,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val t = collapsedFraction.coerceIn(0f, 1f)
    val verticalPad = (36 - 24 * t).dp
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(top = verticalPad, bottom = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = if (t < 0.5f) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                if (!subtitle.isNullOrBlank() && t < 0.6f) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Row(content = actions)
        }
    }
}

/**
 * One UI 9 Glassy Bottom Capsule Bar with Android 12+ RenderEffect blur and solid fallback.
 */
@Composable
fun OneUiGlassyBottomBar(
    disableTransparency: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit
) {
    val shape = RoundedCornerShape(28.dp)
    val bgColor = if (disableTransparency) {
        MaterialTheme.colorScheme.surfaceVariant
    } else {
        MaterialTheme.colorScheme.surface.copy(alpha = 0.84f)
    }
    Box(
        modifier = modifier
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .navigationBarsPadding()
            .clip(shape)
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .then(
                    if (!disableTransparency && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Modifier.graphicsLayer {
                            renderEffect = RenderEffect.createBlurEffect(24f, 24f, Shader.TileMode.CLAMP)
                                .asComposeRenderEffect()
                        }
                    } else {
                        Modifier
                    }
                )
                .background(bgColor)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            content = content
        )
    }
}

/**
 * Procedural paper grain overlay across full page scroll height.
 */
@Composable
fun PaperTextureOverlay(
    enabled: Boolean,
    isDark: Boolean,
    intensity: Float = 0.045f,
    modifier: Modifier = Modifier
) {
    if (!enabled) return
    val dotColor = if (isDark) Color.White.copy(alpha = intensity) else Color.Black.copy(alpha = intensity)
    Canvas(modifier = modifier.fillMaxSize()) {
        val rng = Random(42)
        val step = 18f
        var y = 0f
        while (y < size.height) {
            var x = 0f
            while (x < size.width) {
                if (rng.nextFloat() > 0.55f) {
                    drawCircle(
                        color = dotColor,
                        radius = 0.9f,
                        center = Offset(x + rng.nextFloat() * 8f, y + rng.nextFloat() * 8f)
                    )
                }
                x += step
            }
            y += step
        }
    }
}
