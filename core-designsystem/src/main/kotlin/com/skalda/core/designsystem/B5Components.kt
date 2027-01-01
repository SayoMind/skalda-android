package com.skalda.core.designsystem

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.skalda.core.model.AuraMode
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

@Immutable
data class B5CoverCardModel(
    val pageId: String,
    val title: String,
    val subtitle: String,
    val emoji: String,
    val topColor: Color,
    val bottomColor: Color,
    val dotColor: Color,
    val isActive: Boolean,
    val isLightSurface: Boolean = false
)

/**
 * Controllable 3-stop L0 Ambient Aura backdrop matching the canonical B5 Android spec.
 * - [AuraMode.COVER]: gently tracks the active page cover palette
 * - [AuraMode.ACCENT]: follows the selected OKLCH / dynamic accent
 * - [AuraMode.NEUTRAL]: pure warm stone (Light) or deep obsidian (Dark) with zero color cast
 */
@Composable
fun AmbientAuraBackdrop(
    auraMode: AuraMode,
    auraA: Color,
    auraB: Color,
    auraC: Color,
    isDark: Boolean,
    disableTransparency: Boolean,
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    val animSpec = tween<Color>(durationMillis = 360)
    val cA by animateColorAsState(auraA, animSpec, label = "auraA")
    val cB by animateColorAsState(auraB, animSpec, label = "auraB")
    val cC by animateColorAsState(auraC, animSpec, label = "auraC")

    Box(modifier = modifier.background(palette.shellBackdrop)) {
        if (auraMode != AuraMode.NEUTRAL && !disableTransparency) {
            val alphaA = if (isDark) 0.30f else 0.34f
            val alphaB = if (isDark) 0.24f else 0.28f
            val alphaC = if (isDark) 0.20f else 0.24f
            Canvas(modifier = Modifier.fillMaxSize()) {
                val maxDim = max(size.width, size.height)
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(cA.copy(alpha = alphaA), Color.Transparent),
                        center = Offset(size.width * 0.14f, size.height * 0.10f),
                        radius = maxDim * 0.72f
                    )
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(cB.copy(alpha = alphaB), Color.Transparent),
                        center = Offset(size.width * 0.88f, size.height * 0.20f),
                        radius = maxDim * 0.66f
                    )
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(cC.copy(alpha = alphaC), Color.Transparent),
                        center = Offset(size.width * 0.22f, size.height * 0.92f),
                        radius = maxDim * 0.68f
                    )
                )
            }
        }
    }
}

/**
 * Canonical B5 "Shutter Cover Deck" ("Шторка-Картотека") for compact phone screens (`< 600 dp`).
 *
 * Geometry invariants:
 * - Outer phone frame padding: `4.dp` horizontally
 * - L3 content sheet fills 100% of stage width
 * - Active cover handle AND every revealed tab cover card are inset by EXACTLY `5.dp` left & right
 *   so every cover edge aligns on ONE vertical axis (`0 px` delta)
 * - Quiet 2-layer peek hint above the active cover signals that additional pages sit behind it
 * - Pulling down smoothly glides the active sheet down while revealing all open tab covers
 * - Bottom floating capsule tucks away automatically while the deck is open
 */
@Composable
fun B5PullDownCoverDeck(
    tabs: List<B5CoverCardModel>,
    activeCoverTop: Color,
    activeCoverBottom: Color,
    deckOpen: Boolean,
    onDeckOpenChange: (Boolean) -> Unit,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onNewTab: () -> Unit,
    canCloseTabs: Boolean,
    bottomCapsule: @Composable (pullFraction: Float) -> Unit,
    content: @Composable (onHeaderDragDelta: (Float) -> Unit, onHeaderDragEnd: () -> Unit) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val pull = remember { Animatable(if (deckOpen) 1f else 0f) }

    val openOffsetDp: Dp = remember(tabs.size) {
        val count = tabs.size.coerceIn(1, 4)
        (132 + (count - 1) * 76).dp
    }
    val openOffsetPx = with(density) { openOffsetDp.toPx() }
    val dragRangePx = with(density) { 190.dp.toPx() }
    val springSpec = spring<Float>(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow)

    LaunchedEffect(deckOpen) {
        pull.animateTo(if (deckOpen) 1f else 0f, animationSpec = springSpec)
    }

    val p = pull.value.coerceIn(0f, 1.06f)
    val coverInset = TabletIndexCardGeometry.coverInset
    val outerGap = TabletIndexCardGeometry.phoneOuterHorizontalGap
    val sheetShape = TabletIndexCardGeometry.phoneSheetCorners().toShape()

    val next1 = remember(tabs) {
        val idx = tabs.indexOfFirst { it.isActive }.coerceAtLeast(0)
        if (tabs.size > 1) tabs[(idx + 1) % tabs.size] else null
    }
    val next2 = remember(tabs) {
        val idx = tabs.indexOfFirst { it.isActive }.coerceAtLeast(0)
        if (tabs.size > 2) tabs[(idx + 2) % tabs.size] else null
    }

    val handleDragDelta: (Float) -> Unit = { dy ->
        val next = (pull.value + dy / dragRangePx).coerceIn(0f, 1.06f)
        scope.launch { pull.snapTo(next) }
    }
    val handleDragEnd: () -> Unit = {
        val shouldOpen = if (deckOpen) pull.value > 0.70f else pull.value > 0.25f
        onDeckOpenChange(shouldOpen)
        scope.launch { pull.animateTo(if (shouldOpen) 1f else 0f, animationSpec = springSpec) }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = outerGap)
    ) {
        // Layer 1: Quiet 2-layer peek hint (fades out cleanly as deck pulls open)
        if (tabs.size > 1 && p < 0.92f) {
            Column(
                modifier = Modifier
                    .zIndex(1f)
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(top = 2.dp)
                    .graphicsLayer {
                        alpha = (1f - p * 1.45f).coerceIn(0f, 1f)
                        translationY = p * with(density) { 10.dp.toPx() }
                    }
                    .clickable { onDeckOpenChange(true) }
                    .pointerInput(deckOpen) {
                        detectVerticalDragGestures(
                            onVerticalDrag = { _, dragAmount -> handleDragDelta(dragAmount) },
                            onDragEnd = { handleDragEnd() },
                            onDragCancel = { handleDragEnd() }
                        )
                    },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (next2 != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = coverInset + 22.dp)
                            .height(8.dp)
                            .offset(y = 3.dp)
                            .alpha(0.72f)
                            .clip(RoundedCornerShape(topStart = 9.dp, topEnd = 9.dp))
                            .background(
                                Brush.verticalGradient(
                                    listOf(next2.topColor.copy(alpha = 0.85f), next2.bottomColor)
                                )
                            )
                    )
                }
                if (next1 != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = coverInset + 10.dp)
                            .height(10.dp)
                            .offset(y = 2.dp)
                            .alpha(0.94f)
                            .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                            .background(
                                Brush.verticalGradient(
                                    listOf(next1.topColor, next1.bottomColor)
                                )
                            )
                    )
                }
            }
        }

        // Layer 2: Revealed Pull-Down Cover Deck (every card aligned to EXACT 5dp coverInset!)
        if (p > 0.02f) {
            Column(
                modifier = Modifier
                    .zIndex(2f)
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(top = 4.dp)
                    .graphicsLayer {
                        alpha = min(1f, p * 1.45f)
                        translationY = (1f - min(1f, p)) * with(density) { -18.dp.toPx() }
                    }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = coverInset, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.nav_tabs_fmt, tabs.size),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.inkSecondary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Surface(
                            onClick = {
                                onDeckOpenChange(false)
                                onNewTab()
                            },
                            shape = CircleShape,
                            color = palette.accentFill,
                            contentColor = palette.onAccentFill
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(14.dp))
                                Text(
                                    text = stringResource(R.string.nav_new_tab),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }
                        Surface(
                            onClick = { onDeckOpenChange(false) },
                            shape = CircleShape,
                            color = palette.elevatedMenuSurface.copy(alpha = 0.88f),
                            contentColor = palette.inkPrimary
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.common_close),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                                Icon(
                                    Icons.Outlined.KeyboardArrowUp,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = openOffsetDp - 44.dp),
                    verticalArrangement = Arrangement.spacedBy((-14).dp),
                    contentPadding = PaddingValues(bottom = 18.dp)
                ) {
                    itemsIndexed(tabs, key = { _, item -> item.pageId }) { idx, card ->
                        val textInk = if (card.isLightSurface) palette.inkPrimary else Color(0xFFFAF6F0)
                        val subInk = textInk.copy(alpha = 0.84f)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = coverInset)
                                .height(88.dp)
                                .zIndex(idx.toFloat())
                                .graphicsLayer {
                                    val collapse = (idx * 48f + 12f) * (1f - min(1f, p))
                                    translationY = -collapse
                                }
                                .clip(RoundedCornerShape(18.dp))
                                .background(
                                    Brush.verticalGradient(listOf(card.topColor, card.bottomColor))
                                )
                                .clickable {
                                    onSelectTab(card.pageId)
                                    onDeckOpenChange(false)
                                }
                        ) {
                            // Soft bottom scrim for crisp legibility on covers
                            if (!card.isLightSurface) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            Brush.verticalGradient(
                                                listOf(
                                                    Color(0xFF000000).copy(alpha = 0.12f),
                                                    Color(0xFF000000).copy(alpha = 0.56f)
                                                )
                                            )
                                        )
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 13.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(card.emoji, fontSize = 14.sp)
                                        Text(
                                            text = card.title,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = textInk,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.5.dp)
                                                .clip(CircleShape)
                                                .background(card.dotColor)
                                        )
                                        Text(
                                            text = card.subtitle,
                                            fontSize = 11.sp,
                                            color = subInk,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (card.isActive) {
                                        Box(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(
                                                    if (card.isLightSurface) palette.accentContainer
                                                    else Color(0xFFFAF6F0).copy(alpha = 0.22f)
                                                )
                                                .padding(horizontal = 8.dp, vertical = 3.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.b5_tab_active),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (card.isLightSurface) palette.onAccentContainer else textInk
                                            )
                                        }
                                    }
                                    if (canCloseTabs) {
                                        Box(
                                            modifier = Modifier
                                                .size(24.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    if (card.isLightSurface) palette.hoverOverlay
                                                    else Color(0xFF000000).copy(alpha = 0.28f)
                                                )
                                                .clickable { onCloseTab(card.pageId) },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                Icons.Outlined.Close,
                                                contentDescription = stringResource(R.string.nav_close_tab),
                                                tint = textInk,
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Layer 3: Front Active Assembly (recessed 5dp pull-tab cap + full-width L3 sheet)
        Box(
            modifier = Modifier
                .zIndex(3f)
                .fillMaxSize()
                .padding(top = if (tabs.size > 1) 12.dp else 4.dp, bottom = 5.dp)
                .graphicsLayer {
                    translationY = p * openOffsetPx
                }
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Quiet recessed 5dp pull cap above the active L3 sheet
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = coverInset)
                        .height(22.dp)
                        .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                        .background(Brush.verticalGradient(listOf(activeCoverTop, activeCoverBottom)))
                        .pointerInput(deckOpen) {
                            detectVerticalDragGestures(
                                onVerticalDrag = { _, dragAmount -> handleDragDelta(dragAmount) },
                                onDragEnd = { handleDragEnd() },
                                onDragCancel = { handleDragEnd() }
                            )
                        }
                        .clickable {
                            if (tabs.size > 1) onDeckOpenChange(!deckOpen)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(32.dp)
                            .height(3.5.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFFAF6F0).copy(alpha = 0.56f))
                    )
                }

                // Elevated L3 Cotton Paper Sheet (overhangs cap by EXACT 5dp on left & right!)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .offset(y = (-8).dp)
                        .skaldaAmbientShadow(
                            isDark = palette.isDark,
                            cornerRadius = TabletIndexCardGeometry.phoneSheetCornerRadius
                        )
                        .clip(sheetShape)
                        .background(palette.sheetSurface)
                ) {
                    content(handleDragDelta, handleDragEnd)

                    if (deckOpen) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable { onDeckOpenChange(false) }
                        )
                    }
                }
            }
        }

        // Layer 4: Soft bottom vignette fading the pushed-down anchor sheet while deck is open
        if (p > 0.02f) {
            Box(
                modifier = Modifier
                    .zIndex(4f)
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(112.dp)
                    .alpha((p * 0.96f).coerceIn(0f, 1f))
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Transparent,
                                palette.shellBackdrop.copy(alpha = 0.88f),
                                palette.shellBackdrop
                            )
                        )
                    )
            )
        }

        // Layer 5: Floating bottom capsule (smoothly tucks away while deck is open)
        Box(
            modifier = Modifier
                .zIndex(5f)
                .align(Alignment.BottomCenter)
                .graphicsLayer {
                    translationY = p * with(density) { 90.dp.toPx() }
                    alpha = (1f - p * 1.45f).coerceIn(0f, 1f)
                    val s = 1f - p * 0.05f
                    scaleX = s
                    scaleY = s
                }
        ) {
            bottomCapsule(p)
        }
    }
}
