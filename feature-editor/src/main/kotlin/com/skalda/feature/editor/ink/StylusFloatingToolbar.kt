package com.skalda.feature.editor.ink

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.skalda.core.designsystem.*
import com.skalda.core.designsystem.R as DsR
import com.skalda.core.model.InkColorRole
import com.skalda.core.model.InkEraserMode
import com.skalda.core.model.InkPaperTemplate
import com.skalda.core.model.InkTool

/**
 * Concept A + One UI 9.5 floating collapsible Stylus Capsule Toolbar:
 * - Concentric outer/inner corner radii (`28.dp` capsule -> `concentricInnerRadius(28.dp, 6.dp)`)
 * - 1-tap access to Fountain Pen, Fine Liner, Pencil, Highlighter, Eraser (Stroke/Point), Lasso,
 *   Undo/Redo, Ironclad "Stylus Only" toggle, "Recognize Aa", Language switcher, Ink Colors, Width, and Paper Template.
 * - Collapses cleanly into a compact floating pill on phones to maximize writing paper.
 */
@Composable
fun StylusFloatingToolbar(
    activeMode: ActiveInkCanvasMode,
    activeTool: InkTool,
    activeColorRole: InkColorRole,
    strokeWidth: Float,
    eraserMode: InkEraserMode,
    paperTemplate: InkPaperTemplate,
    stylusOnlyMode: Boolean,
    activeLanguageShortCode: String,
    canUndo: Boolean,
    canRedo: Boolean,
    isRecognizing: Boolean,
    hasStrokes: Boolean,
    collapsed: Boolean,
    onToggleCollapsed: () -> Unit,
    onSelectTool: (InkTool) -> Unit,
    onSelectEraser: () -> Unit,
    onToggleEraserMode: () -> Unit,
    onSelectLasso: () -> Unit,
    onSelectColor: (InkColorRole) -> Unit,
    onWidthChange: (Float) -> Unit,
    onSelectTemplate: (InkPaperTemplate) -> Unit,
    onToggleStylusOnly: () -> Unit,
    onRecognize: () -> Unit,
    onOpenLanguagePicker: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    val outerRadius = 28.dp
    val innerRadius = concentricInnerRadius(outerRadius, 6.dp)
    val capsuleBg = if (palette.disableTransparency) {
        palette.tonalSurface
    } else {
        palette.elevatedMenuSurface.copy(alpha = 0.94f)
    }

    var showStyleDrawer by remember { mutableStateOf(false) }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Secondary expandable sub-panel for Ink Color swatches, Width slider, Eraser mode & Paper Template
        AnimatedVisibility(visible = !collapsed && showStyleDrawer) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = capsuleBg,
                border = BorderStroke(1.dp, palette.borderSubtle),
                modifier = Modifier
                    .widthIn(max = 560.dp)
                    .padding(horizontal = 12.dp)
                    .skaldaAmbientShadow(isDark = palette.isDark, cornerRadius = 24.dp, offsetY = 4.dp, blurRadius = 16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Concept A adaptive ink swatches + stroke width
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            InkColorPalette.Swatches.forEach { swatch ->
                                val rgb = swatch.forTheme(palette.isDark)
                                val selected = activeColorRole == swatch.role
                                val checkInk = AdaptiveContrastEngine.selectBestInk(rgb)
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(Color(rgb.toComposeInt()))
                                        .border(
                                            width = if (selected) 2.5.dp else 1.dp,
                                            color = if (selected) palette.accentFill else palette.borderSubtle,
                                            shape = CircleShape
                                        )
                                        .clickable { onSelectColor(swatch.role) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (selected) {
                                        Icon(
                                            Icons.Outlined.Check,
                                            contentDescription = null,
                                            tint = Color(checkInk.toComposeInt()),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        if (activeMode == ActiveInkCanvasMode.ERASE) {
                            SkaldaSelectablePill(
                                text = if (eraserMode == InkEraserMode.STROKE) {
                                    stringResource(DsR.string.ink_eraser_stroke)
                                } else {
                                    stringResource(DsR.string.ink_eraser_point)
                                },
                                selected = true,
                                cornerRadius = concentricInnerRadius(24.dp, 10.dp),
                                onClick = onToggleEraserMode
                            )
                        }
                    }

                    // Stroke Width slider
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = stringResource(DsR.string.ink_width_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.inkSecondary
                        )
                        SkaldaSlider(
                            value = strokeWidth,
                            onValueChange = onWidthChange,
                            valueRange = 2.0f..14.0f,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Paper template selector
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val templates = listOf(
                            InkPaperTemplate.BLANK to stringResource(DsR.string.ink_template_blank),
                            InkPaperTemplate.RULED to stringResource(DsR.string.ink_template_ruled),
                            InkPaperTemplate.DOT_GRID to stringResource(DsR.string.ink_template_dots),
                            InkPaperTemplate.SQUARED_GRID to stringResource(DsR.string.ink_template_grid),
                            InkPaperTemplate.CORNELL to stringResource(DsR.string.ink_template_cornell)
                        )
                        templates.forEach { (tpl, label) ->
                            SkaldaSelectablePill(
                                text = label,
                                selected = paperTemplate == tpl,
                                cornerRadius = concentricInnerRadius(24.dp, 12.dp),
                                onClick = { onSelectTemplate(tpl) }
                            )
                        }
                    }
                }
            }
        }

        // Primary Floating Stylus Capsule (or collapsed pill on phones)
        if (collapsed) {
            Surface(
                shape = RoundedCornerShape(outerRadius),
                color = capsuleBg,
                border = BorderStroke(1.dp, palette.borderSubtle),
                modifier = Modifier
                    .skaldaAmbientShadow(isDark = palette.isDark, cornerRadius = outerRadius, offsetY = 4.dp, blurRadius = 16.dp)
                    .clickable(onClick = onToggleCollapsed)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Outlined.Draw,
                        contentDescription = stringResource(DsR.string.ink_expand_toolbar),
                        tint = palette.accentText,
                        modifier = Modifier.size(20.dp)
                    )
                    StylusOnlyStatusBadge(
                        stylusOnlyMode = stylusOnlyMode,
                        onClick = onToggleStylusOnly
                    )
                    Icon(
                        Icons.Outlined.ExpandLess,
                        contentDescription = stringResource(DsR.string.ink_expand_toolbar),
                        tint = palette.inkSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        } else {
            Surface(
                shape = RoundedCornerShape(outerRadius),
                color = capsuleBg,
                border = BorderStroke(1.dp, palette.borderSubtle),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp)
                    .padding(horizontal = 10.dp)
                    .skaldaAmbientShadow(isDark = palette.isDark, cornerRadius = outerRadius, offsetY = 5.dp, blurRadius = 18.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // Left pinned: Ironclad Stylus-Only 1-tap toggle (always visible!)
                    StylusOnlyStatusBadge(
                        stylusOnlyMode = stylusOnlyMode,
                        onClick = onToggleStylusOnly
                    )

                    // Center scrollable: Pen Tools, Color/Template drawer, Undo/Redo
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        ToolbarToolButton(
                            icon = Icons.Outlined.HistoryEdu,
                            contentDescription = stringResource(DsR.string.ink_tool_fountain),
                            selected = activeMode == ActiveInkCanvasMode.DRAW && activeTool == InkTool.FOUNTAIN_PEN,
                            cornerRadius = innerRadius,
                            onClick = { onSelectTool(InkTool.FOUNTAIN_PEN) }
                        )
                        ToolbarToolButton(
                            icon = Icons.Outlined.Edit,
                            contentDescription = stringResource(DsR.string.ink_tool_ballpoint),
                            selected = activeMode == ActiveInkCanvasMode.DRAW && activeTool == InkTool.BALLPOINT,
                            cornerRadius = innerRadius,
                            onClick = { onSelectTool(InkTool.BALLPOINT) }
                        )
                        ToolbarToolButton(
                            icon = Icons.Outlined.Create,
                            contentDescription = stringResource(DsR.string.ink_tool_pencil),
                            selected = activeMode == ActiveInkCanvasMode.DRAW && activeTool == InkTool.PENCIL,
                            cornerRadius = innerRadius,
                            onClick = { onSelectTool(InkTool.PENCIL) }
                        )
                        ToolbarToolButton(
                            icon = Icons.Outlined.BorderColor,
                            contentDescription = stringResource(DsR.string.ink_tool_highlighter),
                            selected = activeMode == ActiveInkCanvasMode.DRAW && activeTool == InkTool.HIGHLIGHTER,
                            cornerRadius = innerRadius,
                            onClick = { onSelectTool(InkTool.HIGHLIGHTER) }
                        )
                        ToolbarToolButton(
                            icon = Icons.Outlined.AutoFixNormal,
                            contentDescription = stringResource(DsR.string.ink_tool_eraser),
                            selected = activeMode == ActiveInkCanvasMode.ERASE,
                            cornerRadius = innerRadius,
                            onClick = onSelectEraser
                        )
                        ToolbarToolButton(
                            icon = Icons.Outlined.SelectAll,
                            contentDescription = stringResource(DsR.string.ink_tool_lasso),
                            selected = activeMode == ActiveInkCanvasMode.LASSO,
                            cornerRadius = innerRadius,
                            onClick = onSelectLasso
                        )

                        // Color / Width / Paper Template drawer toggle
                        val activeRgb = InkColorPalette.resolveStrokeRgb(
                            activeColorRole.wireName,
                            null,
                            palette.isDark,
                            isHighlighter = activeTool == InkTool.HIGHLIGHTER
                        )
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(innerRadius))
                                .background(if (showStyleDrawer) palette.accentContainer else Color.Transparent)
                                .clickable { showStyleDrawer = !showStyleDrawer },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(Color(activeRgb.toComposeInt()))
                                    .border(2.dp, palette.inkPrimary.copy(alpha = 0.65f), CircleShape)
                            )
                        }

                        ToolbarToolButton(
                            icon = Icons.AutoMirrored.Outlined.Undo,
                            contentDescription = stringResource(DsR.string.action_undo),
                            selected = false,
                            enabled = canUndo,
                            cornerRadius = innerRadius,
                            onClick = onUndo
                        )
                        ToolbarToolButton(
                            icon = Icons.AutoMirrored.Outlined.Redo,
                            contentDescription = stringResource(DsR.string.action_redo),
                            selected = false,
                            enabled = canRedo,
                            cornerRadius = innerRadius,
                            onClick = onRedo
                        )
                    }

                    // Right pinned: Recognize "Аа", Language pill, and Collapse (always 1-tap reachable!)
                    val recDesc = stringResource(DsR.string.ink_recognize_action)
                    Surface(
                        shape = RoundedCornerShape(innerRadius),
                        color = if (hasStrokes) palette.accentFill else palette.tonalSurface,
                        modifier = Modifier
                            .height(42.dp)
                            .clip(RoundedCornerShape(innerRadius))
                            .clickable(enabled = hasStrokes && !isRecognizing, onClick = onRecognize)
                            .semantics { contentDescription = recDesc }
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isRecognizing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = palette.onAccentFill
                                )
                            } else {
                                Text(
                                    text = stringResource(DsR.string.ink_recognize_short_badge),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = if (hasStrokes) palette.onAccentFill else palette.inkTertiary
                                )
                            }
                        }
                    }

                    val langDesc = stringResource(DsR.string.ink_recognition_language)
                    Surface(
                        shape = RoundedCornerShape(innerRadius),
                        color = palette.tonalSurface,
                        border = BorderStroke(1.dp, palette.borderSubtle),
                        modifier = Modifier
                            .height(42.dp)
                            .clip(RoundedCornerShape(innerRadius))
                            .clickable(onClick = onOpenLanguagePicker)
                            .semantics { contentDescription = langDesc }
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = activeLanguageShortCode,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = palette.inkPrimary
                            )
                        }
                    }

                    ToolbarToolButton(
                        icon = Icons.Outlined.ExpandMore,
                        contentDescription = stringResource(DsR.string.ink_collapse_toolbar),
                        selected = false,
                        cornerRadius = innerRadius,
                        onClick = onToggleCollapsed
                    )
                }
            }
        }
    }
}

@Composable
fun StylusOnlyStatusBadge(
    stylusOnlyMode: Boolean,
    onClick: () -> Unit,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    val desc = if (stylusOnlyMode) {
        stringResource(DsR.string.ink_stylus_only_on)
    } else {
        stringResource(DsR.string.ink_stylus_only_off)
    }
    val shape = RoundedCornerShape(if (compact) 14.dp else 18.dp)
    Surface(
        shape = shape,
        color = if (stylusOnlyMode) palette.accentContainer else palette.tonalSurface,
        border = BorderStroke(
            width = if (stylusOnlyMode) 1.5.dp else 1.dp,
            color = if (stylusOnlyMode) palette.accentFill else palette.borderSubtle
        ),
        modifier = modifier
            .height(if (compact) 38.dp else 44.dp)
            .then(if (compact) Modifier.width(38.dp) else Modifier)
            .clip(shape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = desc }
    ) {
        if (compact) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (stylusOnlyMode) Icons.Outlined.DoNotTouch else Icons.Outlined.TouchApp,
                    contentDescription = null,
                    tint = if (stylusOnlyMode) palette.onAccentContainer else palette.inkSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
        } else {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = if (stylusOnlyMode) Icons.Outlined.DoNotTouch else Icons.Outlined.TouchApp,
                    contentDescription = null,
                    tint = if (stylusOnlyMode) palette.onAccentContainer else palette.inkSecondary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = if (stylusOnlyMode) {
                        stringResource(DsR.string.ink_stylus_only_pill_short)
                    } else {
                        stringResource(DsR.string.ink_finger_allowed_pill_short)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (stylusOnlyMode) palette.onAccentContainer else palette.inkSecondary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun ToolbarToolButton(
    icon: ImageVector,
    contentDescription: String,
    selected: Boolean,
    cornerRadius: androidx.compose.ui.unit.Dp,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val palette = LocalSkaldaPalette.current
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(cornerRadius))
            .background(if (selected) palette.accentContainer else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = when {
                !enabled -> palette.inkTertiary.copy(alpha = 0.45f)
                selected -> palette.onAccentContainer
                else -> palette.inkPrimary
            },
            modifier = Modifier.size(20.dp)
        )
    }
}
