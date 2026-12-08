package com.skalda.core.designsystem

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skalda.core.model.ThemeMode
import kotlin.random.Random

object SkaldaMotion {
    fun <T> springSpec() = spring<T>(
        dampingRatio = 0.82f,
        stiffness = Spring.StiffnessMediumLow
    )
}

@Immutable
data class SkaldaComposePalette(
    val tokens: SkaldaThemeTokens,
    val isDark: Boolean,
    val disableTransparency: Boolean,
    val canvasBg: Color,
    val cardSurface: Color,
    val sheetSurface: Color,
    val elevatedMenuSurface: Color,
    val inputSurface: Color,
    val tonalSurface: Color,
    val glassyPlateColor: Color,
    val inkPrimary: Color,
    val inkSecondary: Color,
    val inkOnSheet: Color,
    val inkSecondaryOnSheet: Color,
    val accentFill: Color,
    val onAccentFill: Color,
    val accentContainer: Color,
    val onAccentContainer: Color,
    val accentText: Color,
    val borderSubtle: Color,
    val dangerFill: Color,
    val onDangerFill: Color,
    val dangerText: Color,
    val successFill: Color,
    val onSuccessFill: Color,
    val warningFill: Color,
    val onWarningFill: Color
) {
    companion object {
        fun fromTokens(t: SkaldaThemeTokens): SkaldaComposePalette = SkaldaComposePalette(
            tokens = t,
            isDark = t.isDark,
            disableTransparency = t.disableTransparency,
            canvasBg = Color(t.canvasBg.toComposeInt()),
            cardSurface = Color(t.cardSurface.toComposeInt()),
            sheetSurface = Color(t.sheetSurface.toComposeInt()),
            elevatedMenuSurface = Color(t.elevatedMenuSurface.toComposeInt()),
            inputSurface = Color(t.inputSurface.toComposeInt()),
            tonalSurface = Color(t.tonalSurface.toComposeInt()),
            glassyPlateColor = Color(t.glassyPlateSurface.toComposeInt()).copy(alpha = t.glassyPlateAlpha),
            inkPrimary = Color(t.inkPrimary.toComposeInt()),
            inkSecondary = Color(t.inkSecondary.toComposeInt()),
            inkOnSheet = Color(t.inkOnSheet.toComposeInt()),
            inkSecondaryOnSheet = Color(t.inkSecondaryOnSheet.toComposeInt()),
            accentFill = Color(t.accentFill.toComposeInt()),
            onAccentFill = Color(t.onAccentFill.toComposeInt()),
            accentContainer = Color(t.accentContainer.toComposeInt()),
            onAccentContainer = Color(t.onAccentContainer.toComposeInt()),
            accentText = Color(t.accentText.toComposeInt()),
            borderSubtle = Color(t.borderSubtleRgb.toComposeInt()).copy(alpha = t.borderSubtleAlpha),
            dangerFill = Color(t.dangerFill.toComposeInt()),
            onDangerFill = Color(t.onDangerFill.toComposeInt()),
            dangerText = Color(t.dangerText.toComposeInt()),
            successFill = Color(t.successFill.toComposeInt()),
            onSuccessFill = Color(t.onSuccessFill.toComposeInt()),
            warningFill = Color(t.warningFill.toComposeInt()),
            onWarningFill = Color(t.onWarningFill.toComposeInt())
        )
    }
}

val LocalSkaldaPalette = staticCompositionLocalOf {
    SkaldaComposePalette.fromTokens(
        AdaptiveContrastEngine.buildThemeTokens("#4F8CFF", isDark = false, disableTransparency = false)
    )
}

@Composable
fun SkaldaTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    useDynamicColor: Boolean = true,
    disableTransparency: Boolean = false,
    accentHex: String = "#4F8CFF",
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val darkTheme = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> systemDark
    }

    val ctx = LocalContext.current
    val effectiveSeedHex = remember(useDynamicColor, darkTheme, accentHex, ctx) {
        if (useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val dyn = if (darkTheme) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
            val argb = dyn.primary.toArgb()
            Rgb((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF).toHex()
        } else {
            accentHex
        }
    }

    val palette = remember(effectiveSeedHex, darkTheme, disableTransparency) {
        SkaldaComposePalette.fromTokens(
            AdaptiveContrastEngine.buildThemeTokens(
                accentHex = effectiveSeedHex,
                isDark = darkTheme,
                disableTransparency = disableTransparency
            )
        )
    }

    val colorScheme = remember(palette) {
        val borderOpaque = Color(
            ColorSpace.compositeOver(
                palette.tokens.borderSubtleRgb,
                (palette.tokens.borderSubtleAlpha * 2.4).coerceAtMost(0.35),
                palette.tokens.cardSurface
            ).toComposeInt()
        )
        if (palette.isDark) {
            darkColorScheme(
                primary = palette.accentFill,
                onPrimary = palette.onAccentFill,
                primaryContainer = palette.accentContainer,
                onPrimaryContainer = palette.onAccentContainer,
                secondary = palette.accentText,
                onSecondary = palette.canvasBg,
                secondaryContainer = palette.tonalSurface,
                onSecondaryContainer = palette.inkPrimary,
                tertiary = palette.accentText,
                onTertiary = palette.canvasBg,
                tertiaryContainer = palette.tonalSurface,
                onTertiaryContainer = palette.inkPrimary,
                background = palette.canvasBg,
                onBackground = palette.inkPrimary,
                surface = palette.cardSurface,
                onSurface = palette.inkPrimary,
                surfaceVariant = palette.tonalSurface,
                onSurfaceVariant = palette.inkSecondary,
                surfaceContainerLowest = palette.canvasBg,
                surfaceContainerLow = palette.sheetSurface,
                surfaceContainer = palette.cardSurface,
                surfaceContainerHigh = palette.elevatedMenuSurface,
                surfaceContainerHighest = palette.tonalSurface,
                outline = palette.inkSecondary,
                outlineVariant = borderOpaque,
                error = palette.dangerText,
                onError = palette.onDangerFill,
                errorContainer = palette.dangerFill,
                onErrorContainer = palette.onDangerFill
            )
        } else {
            lightColorScheme(
                primary = palette.accentFill,
                onPrimary = palette.onAccentFill,
                primaryContainer = palette.accentContainer,
                onPrimaryContainer = palette.onAccentContainer,
                secondary = palette.accentText,
                onSecondary = palette.cardSurface,
                secondaryContainer = palette.tonalSurface,
                onSecondaryContainer = palette.inkPrimary,
                tertiary = palette.accentText,
                onTertiary = palette.cardSurface,
                tertiaryContainer = palette.tonalSurface,
                onTertiaryContainer = palette.inkPrimary,
                background = palette.canvasBg,
                onBackground = palette.inkPrimary,
                surface = palette.cardSurface,
                onSurface = palette.inkPrimary,
                surfaceVariant = palette.tonalSurface,
                onSurfaceVariant = palette.inkSecondary,
                surfaceContainerLowest = palette.cardSurface,
                surfaceContainerLow = palette.canvasBg,
                surfaceContainer = palette.cardSurface,
                surfaceContainerHigh = palette.elevatedMenuSurface,
                surfaceContainerHighest = palette.tonalSurface,
                outline = palette.inkSecondary,
                outlineVariant = borderOpaque,
                error = palette.dangerText,
                onError = palette.onDangerFill,
                errorContainer = palette.dangerFill,
                onErrorContainer = palette.onDangerFill
            )
        }
    }

    CompositionLocalProvider(LocalSkaldaPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}

/**
 * One UI 9 squircle grouped island card (24dp rounded corners, clear canvas separation & hairline stroke).
 */
@Composable
fun OneUiSquircleIsland(
    modifier: Modifier = Modifier,
    containerColor: Color = LocalSkaldaPalette.current.cardSurface,
    contentPadding: PaddingValues = PaddingValues(vertical = 8.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalSkaldaPalette.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = containerColor,
        border = BorderStroke(1.dp, palette.borderSubtle),
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            content = content
        )
    }
}

/**
 * One UI 9 Collapsible Expanded Header (occupies upper viewing area, smoothly collapses on scroll).
 */
@Composable
fun OneUiCollapsibleHeader(
    title: String,
    subtitle: String? = null,
    collapsedFraction: Float = 0f,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val palette = LocalSkaldaPalette.current
    val t = collapsedFraction.coerceIn(0f, 1f)
    val topPad = (44 - 30 * t).dp
    val bottomPad = (18 - 8 * t).dp
    val titleSize = (32f - 10f * t).sp

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(top = topPad, bottom = bottomPad)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = title,
                    fontSize = titleSize,
                    lineHeight = (titleSize.value * 1.18f).sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.inkPrimary,
                    maxLines = if (t > 0.65f) 1 else 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank() && t < 0.65f) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.inkSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = actions
            )
        }
    }
}

/**
 * One UI 9 section title above a squircle island.
 */
@Composable
fun OneUiSectionHeader(
    title: String,
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = palette.accentText,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 6.dp)
    )
}

/**
 * One UI 9 circular 48dp tonal icon button with guaranteed contrast.
 */
@Composable
fun OneUiTonalIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    active: Boolean = false,
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    val bg = when {
        active -> palette.accentContainer
        else -> palette.tonalSurface
    }
    val fg = when {
        !enabled -> palette.inkSecondary.copy(alpha = 0.45f)
        active -> palette.onAccentContainer
        else -> palette.inkPrimary
    }
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, palette.borderSubtle, CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = fg,
            modifier = Modifier.size(21.dp)
        )
    }
}

/**
 * Single-line 48dp Primary Action Button with guaranteed contrast & zero word breaks.
 */
@Composable
fun SkaldaPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    isDanger: Boolean = false
) {
    val palette = LocalSkaldaPalette.current
    val container = if (isDanger) palette.dangerFill else palette.accentFill
    val contentColor = if (isDanger) palette.onDangerFill else palette.onAccentFill
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(18.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = contentColor,
            disabledContainerColor = palette.tonalSurface,
            disabledContentColor = palette.inkSecondary.copy(alpha = 0.55f)
        ),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        modifier = modifier.defaultMinSize(minHeight = 48.dp)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = text,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Single-line 48dp Tonal Secondary Button with guaranteed contrast in Dark & Light modes & zero word breaks.
 */
@Composable
fun SkaldaTonalButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    isDangerText: Boolean = false
) {
    val palette = LocalSkaldaPalette.current
    val fg = if (isDangerText) palette.dangerText else palette.inkPrimary
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(18.dp),
        color = palette.tonalSurface,
        contentColor = if (enabled) fg else palette.inkSecondary.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, palette.borderSubtle),
        modifier = modifier.defaultMinSize(minHeight = 48.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Single-line 48dp Selectable Pill / Mode Chip with WCAG AA >= 4.5:1 contrast in both Selected & Unselected states.
 */
@Composable
fun SkaldaSelectablePill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true
) {
    val palette = LocalSkaldaPalette.current
    val bg = if (selected) palette.accentContainer else palette.tonalSurface
    val fg = if (selected) palette.onAccentContainer else palette.inkPrimary
    val stroke = if (selected) palette.accentText.copy(alpha = 0.45f) else palette.borderSubtle

    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(20.dp),
        color = bg,
        contentColor = if (enabled) fg else palette.inkSecondary.copy(alpha = 0.5f),
        border = BorderStroke(1.dp, stroke),
        modifier = modifier.defaultMinSize(minHeight = 48.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Subtle horizontal divider inside One UI 9 squircle islands.
 */
@Composable
fun OneUiIslandDivider(startIndent: Dp = 16.dp) {
    val palette = LocalSkaldaPalette.current
    HorizontalDivider(
        modifier = Modifier.padding(start = startIndent, end = 16.dp),
        thickness = 0.8.dp,
        color = palette.borderSubtle
    )
}

/**
 * One UI 9 Glassy Bottom Navigation Capsule Bar with safe `navigationBarsPadding()` + `12.dp` clearance.
 */
@Composable
fun OneUiGlassyBottomBar(
    disableTransparency: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit
) {
    val palette = LocalSkaldaPalette.current
    val shape = RoundedCornerShape(30.dp)
    val bgColor = if (disableTransparency) {
        palette.tonalSurface
    } else {
        palette.glassyPlateColor
    }
    Box(
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 12.dp)
            .clip(shape)
            .border(1.dp, palette.borderSubtle, shape)
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .then(
                    if (!disableTransparency && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Modifier.graphicsLayer {
                            renderEffect = RenderEffect.createBlurEffect(28f, 28f, Shader.TileMode.CLAMP)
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
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
    }
}

/**
 * Procedural paper grain overlay across page surface (uses theme-adaptive ink, zero hardcoded White/Black).
 */
@Composable
fun PaperTextureOverlay(
    enabled: Boolean,
    isDark: Boolean,
    intensity: Float = 0.04f,
    modifier: Modifier = Modifier
) {
    if (!enabled) return
    val palette = LocalSkaldaPalette.current
    val dotColor = palette.inkPrimary.copy(alpha = if (isDark) intensity * 0.85f else intensity)
    Canvas(modifier = modifier.fillMaxSize()) {
        val rng = Random(42)
        val step = 20f
        var y = 0f
        while (y < size.height) {
            var x = 0f
            while (x < size.width) {
                if (rng.nextFloat() > 0.58f) {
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
