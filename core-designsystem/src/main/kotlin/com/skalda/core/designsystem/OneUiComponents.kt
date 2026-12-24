package com.skalda.core.designsystem

import android.graphics.BlurMaskFilter
import android.graphics.Paint as AndroidPaint
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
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
        dampingRatio = 0.82f,
        stiffness = Spring.StiffnessMediumLow
    )
}

@Immutable
data class SkaldaComposePalette(
    val tokens: SkaldaThemeTokens,
    val isDark: Boolean,
    val disableTransparency: Boolean,
    val shellBackdrop: Color,
    val canvasBg: Color,
    val inactiveTabSpine: Color,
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
            shellBackdrop = Color(t.shellBackdrop.toComposeInt()),
            canvasBg = Color(t.canvasBg.toComposeInt()),
            inactiveTabSpine = Color(t.inactiveTabSpine.toComposeInt()),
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
 * One UI 9.5 squircle grouped island card (26dp soft squircle corners, pure tonal layer separation
 * with zero harsh 1dp perimeter border).
 */
@Composable
fun OneUiSquircleIsland(
    modifier: Modifier = Modifier,
    containerColor: Color = LocalSkaldaPalette.current.cardSurface,
    contentPadding: PaddingValues = PaddingValues(vertical = 8.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        color = containerColor,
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
        shape = RoundedCornerShape(20.dp),
        color = palette.tonalSurface,
        contentColor = if (enabled) fg else palette.inkSecondary.copy(alpha = 0.55f),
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
        shape = RoundedCornerShape(22.dp),
        color = bg,
        contentColor = if (enabled) fg else palette.inkSecondary.copy(alpha = 0.5f),
        border = if (selected) BorderStroke(1.2.dp, stroke) else null,
        modifier = modifier.defaultMinSize(minHeight = 48.dp)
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
            .skaldaAmbientShadow(isDark = palette.isDark, cornerRadius = 30.dp, offsetY = 5.dp, blurRadius = 18.dp)
            .clip(shape)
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
 * Draws a soft downward ambient levitation shadow (`offsetY = 7.dp`, `blur = 24.dp`,
 * `horizontalInset = 4.dp`) behind a borderless floating `ContentSheet` without bleeding onto
 * an adjacent left sidebar or adding any bright perimeter stroke.
 */
fun Modifier.skaldaAmbientShadow(
    isDark: Boolean,
    cornerRadius: Dp,
    offsetY: Dp = TabletIndexCardGeometry.shadowOffsetY,
    blurRadius: Dp = TabletIndexCardGeometry.shadowBlurRadius,
    horizontalInset: Dp = TabletIndexCardGeometry.shadowHorizontalInset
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
        canvas.nativeCanvas.drawRoundRect(rect, cornerPx, cornerPx, paint)
    }
}

/**
 * Compact 8dp green status dot overlaid on P2P / Nearby icons whenever a live session or shared section is active.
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
    val inkColor: Color,
    val secondaryInkColor: Color
)

/**
 * One UI 9.5 + Skalda Desktop Index Card Stack («Картотека») for Tablet / Fold / Samsung DeX,
 * incorporating Windows commit `5776b3e` refinements:
 * - Shared X-bounds (`ΔX = 0.dp`) with `ContentSheet` inside `WorkArea`
 * - Overlapping card stack (`-6.dp` horizontal overlap) with soft lateral overlap shadows between adjacent
 *   uncolored inactive spines and a downward contact occlusion shadow above `ContentSheet`
 * - Cleanly scaled `14.dp` remote network badge alongside the emoji without clipping or squeezing
 * - Close button (`×`) uses its own dedicated `MutableInteractionSource` so hovering/pressing the tab spine
 *   never highlights the `×` button unless the user interacts directly with `×`.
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
                    isTabHovered || isTabPressed -> palette.cardSurface
                    else -> tab.spineColor
                }

                val drawLeftEdgeShadow = isRightNeighborOfActive || isInactiveOverlap
                val leftEdgeAlpha = when {
                    isRightNeighborOfActive -> if (palette.isDark) 0.30f else 0.14f
                    else -> if (palette.isDark) 0.18f else 0.09f
                }
                val rightEdgeAlpha = if (palette.isDark) 0.28f else 0.13f
                val bottomContactAlpha = if (palette.isDark) 0.28f else 0.12f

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

                            // Full-width bottom contact occlusion shadow where `ContentSheet` sits over inactive spines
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
                                    .clip(CircleShape)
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

            // Compact One UI 9.5 tonal `+` button inside the upper 42.dp strip (40dp target inside 42dp strip)
            Box(
                modifier = Modifier
                    .height(TabletIndexCardGeometry.visibleTabHeight)
                    .padding(start = 10.dp, end = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(palette.tonalSurface)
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
