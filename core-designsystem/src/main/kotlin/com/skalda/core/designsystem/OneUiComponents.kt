package com.skalda.core.designsystem

import android.graphics.BlurMaskFilter
import android.graphics.Paint as AndroidPaint
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.composed
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.skalda.core.model.ThemeMode
import kotlin.random.Random

object SkaldaMotion {
    fun <T> springSpec() = spring<T>(
        dampingRatio = 0.80f,
        stiffness = Spring.StiffnessMediumLow
    )

    fun <T> tactileSpring() = spring<T>(
        dampingRatio = 0.62f,
        stiffness = 480f
    )
}

/**
 * Tactile One UI 9.5 spring press bounce (`1.0f -> pressedScale`) driven by [interactionSource].
 */
fun Modifier.b5SpringPress(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.93f
): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = SkaldaMotion.tactileSpring(),
        label = "b5SpringPress"
    )
    this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

@Immutable
data class SkaldaComposePalette(
    val tokens: SkaldaThemeTokens,
    val isDark: Boolean,
    val disableTransparency: Boolean,
    val shellBackdrop: Color,
    val canvasBg: Color,
    val inactiveTabSpine: Color,
    val inactiveTabHover: Color,
    val cardSurface: Color,
    val sheetSurface: Color,
    val elevatedMenuSurface: Color,
    val recessedWell: Color,
    val inputSurface: Color,
    val tonalSurface: Color,
    val glassyPlateColor: Color,
    val inkPrimary: Color,
    val inkSecondary: Color,
    val inkTertiary: Color,
    val inkOnSheet: Color,
    val inkSecondaryOnSheet: Color,
    val accentFill: Color,
    val onAccentFill: Color,
    val accentContainer: Color,
    val onAccentContainer: Color,
    val accentText: Color,
    val borderSubtle: Color,
    val divider: Color,
    val hoverOverlay: Color,
    val pressedOverlay: Color,
    val dangerFill: Color,
    val onDangerFill: Color,
    val dangerText: Color,
    val successFill: Color,
    val onSuccessFill: Color,
    val warningFill: Color,
    val onWarningFill: Color,
    val offlineFill: Color,
    val onOfflineFill: Color,
    val syncedFill: Color,
    val onSyncedFill: Color
) {
    companion object {
        fun fromTokens(t: SkaldaThemeTokens): SkaldaComposePalette = SkaldaComposePalette(
            tokens = t,
            isDark = t.isDark,
            disableTransparency = t.disableTransparency,
            shellBackdrop = Color(t.shellBackdrop.toComposeInt()),
            canvasBg = Color(t.canvasBg.toComposeInt()),
            inactiveTabSpine = Color(t.inactiveTabSpine.toComposeInt()),
            inactiveTabHover = Color(t.inactiveTabHover.toComposeInt()),
            cardSurface = Color(t.cardSurface.toComposeInt()),
            sheetSurface = Color(t.sheetSurface.toComposeInt()),
            elevatedMenuSurface = Color(t.elevatedMenuSurface.toComposeInt()),
            recessedWell = Color(t.recessedWell.toComposeInt()),
            inputSurface = Color(t.inputSurface.toComposeInt()),
            tonalSurface = Color(t.tonalSurface.toComposeInt()),
            glassyPlateColor = Color(t.glassyPlateSurface.toComposeInt()).copy(alpha = t.glassyPlateAlpha),
            inkPrimary = Color(t.inkPrimary.toComposeInt()),
            inkSecondary = Color(t.inkSecondary.toComposeInt()),
            inkTertiary = Color(t.inkTertiary.toComposeInt()),
            inkOnSheet = Color(t.inkOnSheet.toComposeInt()),
            inkSecondaryOnSheet = Color(t.inkSecondaryOnSheet.toComposeInt()),
            accentFill = Color(t.accentFill.toComposeInt()),
            onAccentFill = Color(t.onAccentFill.toComposeInt()),
            accentContainer = Color(t.accentContainer.toComposeInt()),
            onAccentContainer = Color(t.onAccentContainer.toComposeInt()),
            accentText = Color(t.accentText.toComposeInt()),
            borderSubtle = Color(t.borderSubtleRgb.toComposeInt()).copy(alpha = t.borderSubtleAlpha),
            divider = Color(t.borderSubtleRgb.toComposeInt()).copy(alpha = t.dividerAlpha),
            hoverOverlay = Color(t.hoverOverlayRgb.toComposeInt()).copy(alpha = t.hoverAlpha),
            pressedOverlay = Color(t.hoverOverlayRgb.toComposeInt()).copy(alpha = t.pressedAlpha),
            dangerFill = Color(t.dangerFill.toComposeInt()),
            onDangerFill = Color(t.onDangerFill.toComposeInt()),
            dangerText = Color(t.dangerText.toComposeInt()),
            successFill = Color(t.successFill.toComposeInt()),
            onSuccessFill = Color(t.onSuccessFill.toComposeInt()),
            warningFill = Color(t.warningFill.toComposeInt()),
            onWarningFill = Color(t.onWarningFill.toComposeInt()),
            offlineFill = Color(t.offlineFill.toComposeInt()),
            onOfflineFill = Color(t.onOfflineFill.toComposeInt()),
            syncedFill = Color(t.syncedFill.toComposeInt()),
            onSyncedFill = Color(t.onSyncedFill.toComposeInt())
        )
    }
}

val LocalSkaldaPalette = staticCompositionLocalOf {
    SkaldaComposePalette.fromTokens(
        AdaptiveContrastEngine.buildThemeTokens(
            accentHex = ConceptATokens.DefaultAccent.lightFill.toHex(),
            isDark = false,
            disableTransparency = false
        )
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkaldaTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    useDynamicColor: Boolean = false,
    disableTransparency: Boolean = false,
    accentHex: String = ConceptATokens.DefaultAccent.lightFill.toHex(),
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
                (palette.tokens.borderSubtleAlpha * 2.2).coerceAtMost(0.35),
                palette.tokens.cardSurface
            ).toComposeInt()
        )
        val scrimColor = Color(ConceptATokens.Dark.windowBackdrop.toComposeInt()).copy(alpha = 0.56f)
        if (palette.isDark) {
            darkColorScheme(
                primary = palette.accentFill,
                onPrimary = palette.onAccentFill,
                primaryContainer = palette.accentContainer,
                onPrimaryContainer = palette.onAccentContainer,
                inversePrimary = ConceptATokens.findAccentPreset(effectiveSeedHex)?.lightFill
                    ?.let { Color(it.toComposeInt()) } ?: palette.accentFill,
                secondary = palette.accentText,
                onSecondary = palette.onAccentFill,
                secondaryContainer = palette.tonalSurface,
                onSecondaryContainer = palette.inkPrimary,
                tertiary = palette.accentText,
                onTertiary = palette.onAccentFill,
                tertiaryContainer = palette.tonalSurface,
                onTertiaryContainer = palette.inkPrimary,
                background = palette.canvasBg,
                onBackground = palette.inkPrimary,
                surface = palette.cardSurface,
                onSurface = palette.inkPrimary,
                surfaceVariant = palette.recessedWell,
                onSurfaceVariant = palette.inkSecondary,
                surfaceTint = Color.Transparent,
                inverseSurface = Color(ConceptATokens.Light.sheet.toComposeInt()),
                inverseOnSurface = Color(ConceptATokens.Light.inkPrimary.toComposeInt()),
                surfaceContainerLowest = palette.canvasBg,
                surfaceContainerLow = palette.sheetSurface,
                surfaceContainer = palette.cardSurface,
                surfaceContainerHigh = palette.elevatedMenuSurface,
                surfaceContainerHighest = palette.tonalSurface,
                outline = palette.inkTertiary,
                outlineVariant = borderOpaque,
                scrim = scrimColor,
                error = palette.dangerFill,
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
                inversePrimary = ConceptATokens.findAccentPreset(effectiveSeedHex)?.darkFill
                    ?.let { Color(it.toComposeInt()) } ?: palette.accentFill,
                secondary = palette.accentText,
                onSecondary = palette.onAccentFill,
                secondaryContainer = palette.tonalSurface,
                onSecondaryContainer = palette.inkPrimary,
                tertiary = palette.accentText,
                onTertiary = palette.onAccentFill,
                tertiaryContainer = palette.tonalSurface,
                onTertiaryContainer = palette.inkPrimary,
                background = palette.canvasBg,
                onBackground = palette.inkPrimary,
                surface = palette.cardSurface,
                onSurface = palette.inkPrimary,
                surfaceVariant = palette.recessedWell,
                onSurfaceVariant = palette.inkSecondary,
                surfaceTint = Color.Transparent,
                inverseSurface = Color(ConceptATokens.Dark.sheet.toComposeInt()),
                inverseOnSurface = Color(ConceptATokens.Dark.inkPrimary.toComposeInt()),
                surfaceContainerLowest = palette.sheetSurface,
                surfaceContainerLow = palette.canvasBg,
                surfaceContainer = palette.cardSurface,
                surfaceContainerHigh = palette.elevatedMenuSurface,
                surfaceContainerHighest = palette.tonalSurface,
                outline = palette.inkTertiary,
                outlineVariant = borderOpaque,
                scrim = scrimColor,
                error = palette.dangerFill,
                onError = palette.onDangerFill,
                errorContainer = palette.dangerFill,
                onErrorContainer = palette.onDangerFill
            )
        }
    }

    val textSelectionColors = remember(palette) {
        TextSelectionColors(
            handleColor = palette.accentFill,
            backgroundColor = palette.accentFill.copy(alpha = if (palette.isDark) 0.30f else 0.22f)
        )
    }

    val rippleConfig = remember(palette) {
        RippleConfiguration(color = palette.accentFill)
    }

    CompositionLocalProvider(
        LocalSkaldaPalette provides palette,
        LocalTextSelectionColors provides textSelectionColors,
        LocalRippleConfiguration provides rippleConfig
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}

/**
 * Concept A calibrated Material 3 Switch (zero default Material purple/blue bleed).
 */
@Composable
fun SkaldaSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val palette = LocalSkaldaPalette.current
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier = modifier,
        colors = SwitchDefaults.colors(
            checkedThumbColor = palette.onAccentFill,
            checkedTrackColor = palette.accentFill,
            checkedBorderColor = Color.Transparent,
            uncheckedThumbColor = palette.inkSecondary,
            uncheckedTrackColor = palette.recessedWell,
            uncheckedBorderColor = palette.inkTertiary.copy(alpha = 0.55f),
            disabledCheckedThumbColor = palette.onAccentFill.copy(alpha = 0.5f),
            disabledCheckedTrackColor = palette.accentFill.copy(alpha = 0.4f),
            disabledUncheckedThumbColor = palette.inkTertiary.copy(alpha = 0.45f),
            disabledUncheckedTrackColor = palette.recessedWell.copy(alpha = 0.5f)
        )
    )
}

/**
 * Concept A calibrated Material 3 Checkbox (supports page-harmonized accents on colored papers).
 */
@Composable
fun SkaldaCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accentColor: Color = LocalSkaldaPalette.current.accentFill,
    checkmarkColor: Color = LocalSkaldaPalette.current.onAccentFill,
    uncheckedColor: Color = LocalSkaldaPalette.current.inkSecondary
) {
    Checkbox(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier = modifier,
        colors = CheckboxDefaults.colors(
            checkedColor = accentColor,
            checkmarkColor = checkmarkColor,
            uncheckedColor = uncheckedColor,
            disabledCheckedColor = accentColor.copy(alpha = 0.45f),
            disabledUncheckedColor = uncheckedColor.copy(alpha = 0.45f)
        )
    )
}

/**
 * Concept A calibrated Material 3 RadioButton.
 */
@Composable
fun SkaldaRadioButton(
    selected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val palette = LocalSkaldaPalette.current
    RadioButton(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        colors = RadioButtonDefaults.colors(
            selectedColor = palette.accentFill,
            unselectedColor = palette.inkSecondary,
            disabledSelectedColor = palette.accentFill.copy(alpha = 0.45f),
            disabledUnselectedColor = palette.inkTertiary.copy(alpha = 0.45f)
        )
    )
}

/**
 * Concept A calibrated Material 3 Slider.
 */
@Composable
fun SkaldaSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f
) {
    val palette = LocalSkaldaPalette.current
    Slider(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        valueRange = valueRange,
        modifier = modifier,
        colors = SliderDefaults.colors(
            thumbColor = palette.accentFill,
            activeTrackColor = palette.accentFill,
            inactiveTrackColor = palette.recessedWell,
            activeTickColor = palette.onAccentFill,
            inactiveTickColor = palette.inkTertiary
        )
    )
}

/**
 * Concept A calibrated Material 3 OutlinedTextField colors (warm recessed well + active accent focus ring).
 */
@Composable
fun skaldaOutlinedTextFieldColors(): TextFieldColors {
    val palette = LocalSkaldaPalette.current
    return OutlinedTextFieldDefaults.colors(
        focusedTextColor = palette.inkPrimary,
        unfocusedTextColor = palette.inkPrimary,
        disabledTextColor = palette.inkTertiary,
        cursorColor = palette.accentFill,
        errorCursorColor = palette.dangerFill,
        focusedBorderColor = palette.accentFill,
        unfocusedBorderColor = palette.borderSubtle,
        errorBorderColor = palette.dangerFill,
        focusedLabelColor = palette.accentText,
        unfocusedLabelColor = palette.inkSecondary,
        errorLabelColor = palette.dangerText,
        focusedPlaceholderColor = palette.inkTertiary,
        unfocusedPlaceholderColor = palette.inkTertiary,
        focusedLeadingIconColor = palette.accentText,
        unfocusedLeadingIconColor = palette.inkSecondary,
        focusedTrailingIconColor = palette.accentText,
        unfocusedTrailingIconColor = palette.inkSecondary,
        focusedContainerColor = palette.recessedWell,
        unfocusedContainerColor = palette.recessedWell,
        errorContainerColor = palette.recessedWell
    )
}

/**
 * One UI 9.5 squircle grouped island card (26dp soft squircle corners; clean matte border when
 * `DisableTransparency` is enabled for crisp layer separation).
 */
@Composable
fun OneUiSquircleIsland(
    modifier: Modifier = Modifier,
    containerColor: Color = LocalSkaldaPalette.current.cardSurface,
    cornerRadius: Dp = 26.dp,
    border: BorderStroke? = null,
    contentPadding: PaddingValues = PaddingValues(vertical = 8.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalSkaldaPalette.current
    val resolvedBorder = border ?: if (palette.disableTransparency) {
        BorderStroke(1.dp, palette.borderSubtle)
    } else {
        null
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(cornerRadius),
        color = containerColor,
        border = resolvedBorder,
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            content = content
        )
    }
}

/**
 * One UI 9.5 Collapsible Expanded Header (occupies upper viewing area, smoothly collapses on scroll).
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
 * One UI 9.5 section title above a squircle island.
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
 * One UI 9.5 48dp tonal icon button with concentric corner option and guaranteed contrast.
 */
@Composable
fun OneUiTonalIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    active: Boolean = false,
    cornerRadius: Dp? = null,
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    val shape = if (cornerRadius != null) RoundedCornerShape(cornerRadius) else CircleShape
    val bg = when {
        active -> palette.accentContainer
        else -> palette.tonalSurface
    }
    val fg = when {
        !enabled -> palette.inkTertiary.copy(alpha = 0.55f)
        active -> palette.onAccentContainer
        else -> palette.inkPrimary
    }
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(shape)
            .background(bg)
            .then(
                if (palette.disableTransparency) Modifier.border(1.dp, palette.borderSubtle, shape)
                else Modifier
            )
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
    isDanger: Boolean = false,
    cornerRadius: Dp = 14.dp
) {
    val palette = LocalSkaldaPalette.current
    val container = if (isDanger) palette.dangerFill else palette.accentFill
    val contentColor = if (isDanger) palette.onDangerFill else palette.onAccentFill
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(cornerRadius),
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = contentColor,
            disabledContainerColor = palette.tonalSurface,
            disabledContentColor = palette.inkTertiary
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
    isDangerText: Boolean = false,
    containerColor: Color = LocalSkaldaPalette.current.tonalSurface,
    cornerRadius: Dp = 14.dp
) {
    val palette = LocalSkaldaPalette.current
    val fg = if (isDangerText) palette.dangerText else palette.inkPrimary
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(cornerRadius),
        color = containerColor,
        contentColor = if (enabled) fg else palette.inkTertiary,
        border = if (palette.disableTransparency) BorderStroke(1.dp, palette.borderSubtle) else null,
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
 * Borderless accent-tinted glass veil in glass mode (canonical B5 / 4A); 1dp outline only when transparency is disabled.
 */
@Composable
fun SkaldaSelectablePill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    cornerRadius: Dp = 14.dp
) {
    val palette = LocalSkaldaPalette.current
    val interaction = remember { MutableInteractionSource() }
    val targetBg = if (selected) {
        if (palette.disableTransparency) palette.accentContainer
        else palette.accentFill.copy(alpha = if (palette.isDark) 0.22f else 0.16f)
    } else {
        palette.tonalSurface
    }
    val targetFg = if (selected) {
        if (palette.disableTransparency) palette.onAccentContainer else palette.accentText
    } else {
        palette.inkPrimary
    }
    val bg by animateColorAsState(targetBg, tween(180), label = "pillBg")
    val fg by animateColorAsState(targetFg, tween(180), label = "pillFg")
    val stroke = if (selected) palette.accentFill.copy(alpha = 0.55f) else palette.borderSubtle

    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        shape = RoundedCornerShape(cornerRadius),
        color = bg,
        contentColor = if (enabled) fg else palette.inkTertiary,
        border = if (palette.disableTransparency) BorderStroke(1.dp, stroke) else null,
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .b5SpringPress(interaction, pressedScale = 0.96f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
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
 * Subtle horizontal divider inside One UI 9.5 squircle islands.
 */
@Composable
fun OneUiIslandDivider(startIndent: Dp = 16.dp) {
    val palette = LocalSkaldaPalette.current
    HorizontalDivider(
        modifier = Modifier.padding(start = startIndent, end = 16.dp),
        thickness = 0.8.dp,
        color = palette.divider
    )
}

/**
 * One UI 9.5 Glassy Bottom Navigation Capsule Bar with Concept A warm rail plate (`#E1D8CB` 84% Light /
 * `#2A241F` 84% Dark, 100% opaque matte `#DFD6C9` / `#241F1B` when `DisableTransparency` is active),
 * 1dp tonal rim, concentric inner spacing, and safe `navigationBarsPadding()` + `12.dp` clearance.
 */
@Composable
fun OneUiGlassyBottomBar(
    disableTransparency: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit
) {
    val palette = LocalSkaldaPalette.current
    val outerRadius = 26.dp
    val shape = RoundedCornerShape(outerRadius)
    val bgColor = if (palette.isDark) {
        palette.elevatedMenuSurface.copy(alpha = if (disableTransparency) 1.0f else 0.86f)
    } else {
        palette.glassyPlateColor
    }
    val topSheenColor = Color(0xFFFAF6F0).copy(alpha = if (palette.isDark) 0.20f else 0.90f)
    val rimColor = Color(0xFFFAF6F0).copy(alpha = if (palette.isDark) 0.08f else 0.45f)
    Box(
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .skaldaAmbientShadow(
                isDark = palette.isDark,
                cornerRadius = outerRadius,
                offsetY = 10.dp,
                blurRadius = 26.dp,
                horizontalInset = 2.dp
            )
            .clip(shape)
            .then(
                if (disableTransparency) {
                    Modifier.border(1.dp, palette.borderSubtle.copy(alpha = 0.22f), shape)
                } else {
                    Modifier
                        .border(0.75.dp, rimColor, shape)
                        .drawWithContent {
                            drawContent()
                            drawLine(
                                brush = Brush.horizontalGradient(
                                    0f to Color.Transparent,
                                    0.14f to topSheenColor,
                                    0.86f to topSheenColor,
                                    1f to Color.Transparent
                                ),
                                start = Offset(0f, 1f),
                                end = Offset(size.width, 1f),
                                strokeWidth = 1.dp.toPx()
                            )
                        }
                }
            )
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
                .height(56.dp)
                .padding(horizontal = 5.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
    }
}

/**
 * Colored ambient glow drop shadow (canonical B5 `+` pill and checked checkbox glow).
 */
fun Modifier.skaldaColoredGlow(
    glowColor: Color,
    cornerRadius: Dp,
    offsetY: Dp = 6.dp,
    blurRadius: Dp = 16.dp,
    alpha: Float = 0.38f
): Modifier = this.drawBehind {
    val blurPx = blurRadius.toPx().coerceAtLeast(1f)
    val dy = offsetY.toPx()
    val cPx = cornerRadius.toPx()
    val argb = glowColor.copy(alpha = alpha).toArgb()
    drawIntoCanvas { canvas ->
        val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            style = AndroidPaint.Style.FILL
            color = argb
            maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
        }
        val rect = RectF(
            2.dp.toPx(),
            dy,
            (size.width - 2.dp.toPx()).coerceAtLeast(3f),
            size.height + dy
        )
        canvas.nativeCanvas.drawRoundRect(rect, cPx, cPx, paint)
    }
}

/**
 * Casts a deep upward shadow (`0 -16px 34px`) from the L3 Cotton Sheet onto the recessed L1 Cover,
 * plus an ambient downward shadow and crisp 0.75dp perimeter + 1dp top specular sheen.
 */
fun Modifier.skaldaSheetLevitation(
    isDark: Boolean,
    cornerRadius: Dp
): Modifier = this
    .drawBehind {
        val blurUpPx = 22.dp.toPx().coerceAtLeast(1f)
        val upAlpha = if (isDark) 0.72f else 0.24f
        val downAlpha = if (isDark) 0.62f else 0.18f
        val cornerPx = cornerRadius.toPx()
        drawIntoCanvas { canvas ->
            // Deep upward shadow cast onto the recessed cover
            val upPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                style = AndroidPaint.Style.FILL
                color = android.graphics.Color.argb((upAlpha * 255f).toInt().coerceIn(0, 255), 0, 0, 0)
                maskFilter = BlurMaskFilter(blurUpPx, BlurMaskFilter.Blur.NORMAL)
            }
            val upRect = RectF(
                1.dp.toPx(),
                -7.dp.toPx(),
                (size.width - 1.dp.toPx()).coerceAtLeast(2f),
                48.dp.toPx().coerceAtMost(size.height)
            )
            canvas.nativeCanvas.drawRoundRect(upRect, cornerPx, cornerPx, upPaint)

            // Ambient downward drop shadow over L0 aura
            val downPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                style = AndroidPaint.Style.FILL
                color = android.graphics.Color.argb((downAlpha * 255f).toInt().coerceIn(0, 255), 0, 0, 0)
                maskFilter = BlurMaskFilter(24.dp.toPx(), BlurMaskFilter.Blur.NORMAL)
            }
            val downRect = RectF(
                2.dp.toPx(),
                8.dp.toPx(),
                (size.width - 2.dp.toPx()).coerceAtLeast(3f),
                size.height + 8.dp.toPx()
            )
            canvas.nativeCanvas.drawRoundRect(downRect, cornerPx, cornerPx, downPaint)
        }
    }
    .drawWithContent {
        drawContent()
        val topRim = Color(0xFFFAF6F0).copy(alpha = if (isDark) 0.16f else 0.92f)
        val cPx = cornerRadius.toPx()
        drawLine(
            brush = Brush.horizontalGradient(
                0f to Color.Transparent,
                0.06f to topRim,
                0.94f to topRim,
                1f to Color.Transparent
            ),
            start = Offset(cPx * 0.4f, 0.8f),
            end = Offset((size.width - cPx * 0.4f).coerceAtLeast(cPx), 0.8f),
            strokeWidth = 1.dp.toPx()
        )
    }

/**
 * Draws a soft downward ambient levitation shadow (`offsetY = 7.dp`, `blur = 24.dp`,
 * `horizontalInset = 4.dp`) behind a borderless floating `ContentSheet` without bleeding onto
 * an adjacent left sidebar or adding any bright perimeter stroke.
 */
fun Modifier.skaldaAmbientShadow(
    isDark: Boolean,
    cornerRadius: Dp,
    offsetY: Dp = TabletIndexCardGeometry.shadowOffsetY,
    blurRadius: Dp = TabletIndexCardGeometry.shadowBlurRadius,
    horizontalInset: Dp = TabletIndexCardGeometry.shadowHorizontalInset,
    topStartCornerRadius: Dp = cornerRadius
): Modifier = this.drawBehind {
    val alpha = if (isDark) {
        TabletIndexCardGeometry.SHADOW_ALPHA_DARK
    } else {
        TabletIndexCardGeometry.SHADOW_ALPHA_LIGHT
    }
    val blurPx = blurRadius.toPx().coerceAtLeast(1f)
    val dy = offsetY.toPx()
    val insetPx = horizontalInset.toPx()
    val cornerPx = cornerRadius.toPx()
    val topStartPx = topStartCornerRadius.toPx()

    drawIntoCanvas { canvas ->
        val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            style = AndroidPaint.Style.FILL
            color = android.graphics.Color.argb((alpha * 255f).toInt().coerceIn(0, 255), 0, 0, 0)
            maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
        }
        val rect = RectF(
            insetPx,
            dy + 2f,
            (size.width - insetPx).coerceAtLeast(insetPx + 1f),
            size.height + dy
        )
        if (topStartPx == cornerPx) {
            canvas.nativeCanvas.drawRoundRect(rect, cornerPx, cornerPx, paint)
        } else {
            val path = android.graphics.Path().apply {
                addRoundRect(
                    rect,
                    floatArrayOf(topStartPx, topStartPx, cornerPx, cornerPx, cornerPx, cornerPx, cornerPx, cornerPx),
                    android.graphics.Path.Direction.CW
                )
            }
            canvas.nativeCanvas.drawPath(path, paint)
        }
    }
}

/**
 * Compact 8dp Concept A semantic Live status dot overlaid on P2P / Nearby icons whenever a live session is active.
 */
@Composable
fun BoxScope.P2PActiveStatusDot(
    cutoutColor: Color,
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    Box(
        modifier = modifier
            .align(Alignment.TopEnd)
            .padding(top = 9.dp, end = 9.dp)
            .size(10.dp)
            .clip(CircleShape)
            .background(cutoutColor)
            .padding(1.5.dp)
            .clip(CircleShape)
            .background(palette.successFill)
    )
}

@Immutable
data class TabletIndexTabModel(
    val pageId: String,
    val title: String,
    val emojiIcon: String?,
    val leadingVectorIcon: ImageVector? = null,
    val isRemote: Boolean = false,
    val isSelected: Boolean,
    val spineColor: Color,
    val hoverSpineColor: Color = spineColor,
    val inkColor: Color,
    val secondaryInkColor: Color
)

/**
 * Concept A + One UI 9.5 Index Card Stack («Картотека») for Tablet / Fold / Samsung DeX:
 * - Invariant 1: Shared X-bounds (`ΔX = 0.dp`) with `ContentSheet` inside `WorkArea`; Tab 0 flush when active.
 * - Invariant 2: Active coverless spine is byte-identical to `ContentSheet` with zero bottom line/shadow/border.
 * - Invariant 3: Isolated single-tab hover/press using per-tab `hoverSpineColor` (`#F6F1E9`/`#241E1A` or tinted
 *   paper hover) and dedicated `MutableInteractionSource` on `×` close button with concentric inner pill radius.
 * - Adjacent inactive spines separate via soft lateral overlap shadow (`0.09` Light / `0.26` Dark) and
 *   bottom contact occlusion shadow (`0.12` Light / `0.24` Dark), zero flat `1dp` dividers.
 */
@Composable
fun TabletIndexCardStrip(
    tabs: List<TabletIndexTabModel>,
    canCloseTabs: Boolean,
    closeContentDescription: String,
    newTabContentDescription: String,
    scrollState: ScrollState = rememberScrollState(),
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onNewTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    val spineShape = remember { TabletIndexCardGeometry.spineShape() }
    val closeBtnRadius = remember { concentricInnerRadius(TabletIndexCardGeometry.spineTopCornerRadius, 5.dp) }
    val newTabBtnRadius = remember { concentricInnerRadius(TabletIndexCardGeometry.spineTopCornerRadius, 4.dp) }
    val selectedIdx = remember(tabs) { tabs.indexOfFirst { it.isSelected } }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(TabletIndexCardGeometry.totalSpineHeight)
            .clipToBounds()
    ) {
        // When scrolled horizontally past X=0, keep a leading spine pocket fill so topStart=20.dp never shows backdrop
        if (scrollState.value > 0 && tabs.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .width(TabletIndexCardGeometry.tabletSheetCornerRadius + 8.dp)
                    .height(TabletIndexCardGeometry.totalSpineHeight)
                    .align(Alignment.TopStart)
                    .clip(spineShape)
                    .background(palette.inactiveTabSpine)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(TabletIndexCardGeometry.totalSpineHeight)
                .horizontalScroll(scrollState),
            horizontalArrangement = Arrangement.spacedBy((-6).dp),
            verticalAlignment = Alignment.Top
        ) {
            tabs.forEachIndexed { idx, tab ->
                val tabInteraction = remember(tab.pageId) { MutableInteractionSource() }
                val isTabHovered by tabInteraction.collectIsHoveredAsState()
                val isTabPressed by tabInteraction.collectIsPressedAsState()

                val isRightNeighborOfActive = selectedIdx >= 0 && idx == selectedIdx + 1
                val isLeftNeighborOfActive = selectedIdx > 0 && idx == selectedIdx - 1
                val isInactiveOverlap = !tab.isSelected && !isRightNeighborOfActive && idx > 0 && !isTabHovered && !isTabPressed

                val zOrder = when {
                    tab.isSelected -> 200f
                    isTabHovered || isTabPressed -> 150f
                    else -> (tabs.size - idx).toFloat()
                }
                val effectiveSpineBg = when {
                    tab.isSelected -> tab.spineColor
                    isTabHovered || isTabPressed -> tab.hoverSpineColor
                    else -> tab.spineColor
                }

                val drawLeftEdgeShadow = isRightNeighborOfActive || isInactiveOverlap
                val baseSideAlpha = if (palette.isDark) {
                    TabletIndexCardGeometry.OVERLAP_SIDE_ALPHA_DARK
                } else {
                    TabletIndexCardGeometry.OVERLAP_SIDE_ALPHA_LIGHT
                }
                val leftEdgeAlpha = if (isRightNeighborOfActive) (baseSideAlpha * 1.2f).coerceAtMost(0.32f) else baseSideAlpha
                val rightEdgeAlpha = (baseSideAlpha * 1.15f).coerceAtMost(0.30f)
                val bottomContactAlpha = if (palette.isDark) {
                    TabletIndexCardGeometry.OVERLAP_BOTTOM_CONTACT_DARK
                } else {
                    TabletIndexCardGeometry.OVERLAP_BOTTOM_CONTACT_LIGHT
                }

                Box(
                    modifier = Modifier
                        .zIndex(zOrder)
                        .height(TabletIndexCardGeometry.totalSpineHeight)
                        .clip(spineShape)
                        .background(effectiveSpineBg)
                        .drawWithContent {
                            drawContent()
                            val shadowColor = Color(0xFF000000)
                            val tuckPx = 6.dp.toPx()
                            val lateralWidthPx = 11.dp.toPx()

                            // Unoccluded left-edge lateral overlap shadow starting right past the 6dp hidden tuck
                            if (drawLeftEdgeShadow) {
                                val startX = tuckPx
                                drawRect(
                                    brush = Brush.horizontalGradient(
                                        0.0f to shadowColor.copy(alpha = leftEdgeAlpha),
                                        0.45f to shadowColor.copy(alpha = leftEdgeAlpha * 0.35f),
                                        1.0f to Color.Transparent,
                                        startX = startX,
                                        endX = startX + lateralWidthPx
                                    ),
                                    topLeft = Offset(startX, 0f),
                                    size = Size(lateralWidthPx, size.height)
                                )
                            }

                            // Symmetric right-edge overlap shadow on the inactive tab immediately to the left of the active tab
                            if (isLeftNeighborOfActive) {
                                val endX = (size.width - tuckPx).coerceAtLeast(0f)
                                val startX = (endX - lateralWidthPx).coerceAtLeast(0f)
                                drawRect(
                                    brush = Brush.horizontalGradient(
                                        0.0f to Color.Transparent,
                                        0.55f to shadowColor.copy(alpha = rightEdgeAlpha * 0.35f),
                                        1.0f to shadowColor.copy(alpha = rightEdgeAlpha),
                                        startX = startX,
                                        endX = endX
                                    ),
                                    topLeft = Offset(startX, 0f),
                                    size = Size((endX - startX).coerceAtLeast(0f), size.height)
                                )
                            }

                            // Full-width bottom contact occlusion shadow ONLY on inactive spines (zero seam on active spine!)
                            if (!tab.isSelected) {
                                val shadowHeightPx = 8.dp.toPx()
                                val bottomY = TabletIndexCardGeometry.visibleTabHeight.toPx()
                                val topY = (bottomY - shadowHeightPx).coerceAtLeast(0f)
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colors = listOf(Color.Transparent, shadowColor.copy(alpha = bottomContactAlpha)),
                                        startY = topY,
                                        endY = bottomY
                                    ),
                                    topLeft = Offset(0f, topY),
                                    size = Size(size.width, shadowHeightPx)
                                )
                            }
                        }
                ) {
                    // Visible interactive header strictly inside the top 42.dp zone
                    Row(
                        modifier = Modifier
                            .widthIn(min = 136.dp, max = 228.dp)
                            .height(TabletIndexCardGeometry.visibleTabHeight)
                            .clickable(
                                interactionSource = tabInteraction,
                                indication = null
                            ) { onSelectTab(tab.pageId) }
                            .padding(start = 14.dp, end = if (canCloseTabs) 6.dp else 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f, fill = false),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (!tab.emojiIcon.isNullOrBlank()) {
                                Text(
                                    text = tab.emojiIcon,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                            if (tab.leadingVectorIcon != null) {
                                Box(
                                    modifier = Modifier.size(16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = tab.leadingVectorIcon,
                                        contentDescription = null,
                                        tint = if (tab.isRemote && !tab.isSelected) palette.accentText else tab.inkColor,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                            Text(
                                text = tab.title,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (tab.isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = tab.inkColor,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 1.dp, end = 4.dp)
                            )
                        }
                        if (canCloseTabs) {
                            val closeInteraction = remember(tab.pageId) { MutableInteractionSource() }
                            val isCloseHovered by closeInteraction.collectIsHoveredAsState()
                            val isClosePressed by closeInteraction.collectIsPressedAsState()
                            val closeBg = when {
                                isClosePressed -> tab.inkColor.copy(alpha = 0.20f)
                                isCloseHovered -> tab.inkColor.copy(alpha = 0.12f)
                                else -> Color.Transparent
                            }
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(closeBtnRadius))
                                    .background(closeBg)
                                    .clickable(
                                        interactionSource = closeInteraction,
                                        indication = null
                                    ) { onCloseTab(tab.pageId) },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = closeContentDescription,
                                    tint = if (isCloseHovered || isClosePressed) tab.inkColor else tab.secondaryInkColor,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Concentric One UI 9.5 tonal `+` button inside the upper 42.dp strip
            Box(
                modifier = Modifier
                    .height(TabletIndexCardGeometry.visibleTabHeight)
                    .padding(start = 10.dp, end = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                val addShape = RoundedCornerShape(newTabBtnRadius)
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(addShape)
                        .background(palette.tonalSurface)
                        .then(
                            if (palette.disableTransparency) Modifier.border(1.dp, palette.borderSubtle, addShape)
                            else Modifier
                        )
                        .clickable(onClick = onNewTab),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = newTabContentDescription,
                        tint = palette.inkPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

/**
 * Procedural paper grain overlay across page surface (Concept A default off; capped at 2.2% Light / 1.8% Dark).
 */
@Composable
fun PaperTextureOverlay(
    enabled: Boolean,
    isDark: Boolean,
    intensity: Float = LocalSkaldaPalette.current.tokens.paperGrainOpacity,
    modifier: Modifier = Modifier
) {
    if (!enabled) return
    val palette = LocalSkaldaPalette.current
    val dotColor = palette.inkPrimary.copy(alpha = intensity.coerceIn(0.008f, 0.030f))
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
