package com.skalda.core.designsystem

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.lerp
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.skalda.core.model.AuraMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min

private val sharedConceptACoverCache = ConcurrentHashMap<String, Bitmap>()

@Composable
fun rememberConceptACoverBitmap(def: ConceptACoverDef?, width: Int, height: Int): Bitmap? {
    val cacheKey = def?.let { "${it.slug}_${width}x${height}" }
    val cached = cacheKey?.let { sharedConceptACoverCache[it] }
    val state by produceState<Bitmap?>(initialValue = cached, cacheKey) {
        if (def == null || cacheKey == null) {
            value = null
            return@produceState
        }
        sharedConceptACoverCache[cacheKey]?.let {
            value = it
            return@produceState
        }
        val rendered = withContext(Dispatchers.Default) {
            val pixels = ConceptACovers.renderArgb(def, width, height)
            Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        }
        if (sharedConceptACoverCache.size > 64) sharedConceptACoverCache.clear()
        sharedConceptACoverCache[cacheKey] = rendered
        value = rendered
    }
    return state
}

@Composable
private fun rememberCoverPhotoBitmap(file: File?, reqWidth: Int, reqHeight: Int): Bitmap? {
    val path = file?.takeIf { it.exists() && it.length() > 0L }?.absolutePath
    val state by produceState<Bitmap?>(initialValue = null, path) {
        value = if (path == null) null else withContext(Dispatchers.IO) {
            runCatching {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, opts)
                if (opts.outWidth <= 0 || opts.outHeight <= 0) return@runCatching null
                var sample = 1
                while ((opts.outHeight / sample) > reqHeight * 2 && (opts.outWidth / sample) > reqWidth * 2) {
                    sample *= 2
                }
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                })
            }.getOrNull()
        }
    }
    return state
}

@Immutable
data class B5CoverCardModel(
    val pageId: String,
    val title: String,
    val subtitle: String,
    val emoji: String,
    val coverDef: ConceptACoverDef? = null,
    val coverFile: File? = null,
    val topColor: Color,
    val bottomColor: Color,
    val dotColor: Color,
    val isActive: Boolean,
    val isLightSurface: Boolean = false
)

/**
 * Controllable 3-stop L0 Ambient Aura backdrop matching the canonical B5 Android spec.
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
    val animSpec = tween<Color>(durationMillis = 420, easing = FastOutSlowInEasing)
    val cA by animateColorAsState(auraA, animSpec, label = "auraA")
    val cB by animateColorAsState(auraB, animSpec, label = "auraB")
    val cC by animateColorAsState(auraC, animSpec, label = "auraC")

    Box(modifier = modifier.background(palette.shellBackdrop)) {
        if (auraMode != AuraMode.NEUTRAL && !disableTransparency) {
            val alphaA = if (isDark) 0.34f else 0.36f
            val alphaB = if (isDark) 0.26f else 0.28f
            val alphaC = if (isDark) 0.22f else 0.24f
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
 * Canonical B5 "Шторка-Картотека" (1:1 parity with `skalda-android-canonical.html`).
 *
 * - Full `138.dp` recessed `L1` cover lives directly inside this composable with EXACT `5.dp` inset.
 * - `L3` Cotton Paper Sheet sits in a `Box` at `top = coverHeight - 20.dp` and fills to the bottom
 *   edge with ZERO gap, casting an upward shadow onto `L1` and a `1.dp` top specular rim.
 * - Pulling down on the peek hint, the cover, OR overscrolling downward on the document itself
 *   smoothly drags the active assembly down and cascades open the stacked cover deck.
 */
@Composable
fun B5PullDownCoverDeck(
    tabs: List<B5CoverCardModel>,
    vaultLabel: String,
    activeIsFavorite: Boolean,
    deckOpen: Boolean,
    onDeckOpenChange: (Boolean) -> Unit,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onNewTab: () -> Unit,
    onToggleFavorite: () -> Unit,
    onPickCover: () -> Unit,
    onOpenPageMenu: () -> Unit,
    canCloseTabs: Boolean,
    bottomCapsule: @Composable (pullFraction: Float) -> Unit,
    content: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val pull = remember { Animatable(if (deckOpen) 1f else 0f) }
    var isDragging by remember { mutableStateOf(false) }

    val activeCard = remember(tabs) { tabs.firstOrNull { it.isActive } ?: tabs.firstOrNull() }
    val hasActiveCover = activeCard?.coverDef != null || activeCard?.coverFile?.exists() == true

    val visibleCardCount = tabs.size.coerceIn(1, 4)
    val openOffsetDp: Dp = remember(visibleCardCount) {
        (134 + (visibleCardCount - 1) * 74).dp
    }
    val openOffsetPx = with(density) { openOffsetDp.toPx() }
    val dragRangePx = with(density) { 185.dp.toPx() }
    val springSpec = spring<Float>(dampingRatio = 0.78f, stiffness = 280f)

    LaunchedEffect(deckOpen) {
        if (!isDragging) {
            pull.animateTo(if (deckOpen) 1f else 0f, animationSpec = springSpec)
        }
    }

    val p = pull.value.coerceIn(0f, 1.08f)
    val coverInset = TabletIndexCardGeometry.coverInset
    val outerGap = TabletIndexCardGeometry.phoneOuterHorizontalGap
    val sheetShape = TabletIndexCardGeometry.phoneSheetCorners().toShape()
    val scrimBlack = Color(0xFF000000)
    val warmWhite = Color(0xFFFAF6F0)

    val next1 = remember(tabs) {
        val idx = tabs.indexOfFirst { it.isActive }.coerceAtLeast(0)
        if (tabs.size > 1) tabs[(idx + 1) % tabs.size] else null
    }
    val next2 = remember(tabs) {
        val idx = tabs.indexOfFirst { it.isActive }.coerceAtLeast(0)
        if (tabs.size > 2) tabs[(idx + 2) % tabs.size] else null
    }

    val handleDragDelta: (Float) -> Unit = { dy ->
        isDragging = true
        val next = (pull.value + dy / dragRangePx).coerceIn(0f, 1.08f)
        scope.launch { pull.snapTo(next) }
    }
    val handleDragEnd: () -> Unit = {
        isDragging = false
        val shouldOpen = if (deckOpen) pull.value > 0.72f else pull.value > 0.22f
        onDeckOpenChange(shouldOpen)
        scope.launch { pull.animateTo(if (shouldOpen) 1f else 0f, animationSpec = springSpec) }
    }

    // Allow pulling down from the top of the document sheet itself (when scrolled to 0) to reveal B5 deck!
    val sheetNestedScroll = remember(deckOpen, dragRangePx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && pull.value > 0.001f && available.y < 0f) {
                    val consumedY = available.y
                    handleDragDelta(consumedY)
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f && !deckOpen) {
                    handleDragDelta(available.y * 0.85f)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pull.value > 0.001f && pull.value < 0.999f) {
                    handleDragEnd()
                    return available
                }
                return Velocity.Zero
            }
        }
    }

    val handleWidth by animateDpAsState(
        targetValue = if (isDragging || p > 0.05f) 46.dp else 30.dp,
        animationSpec = spring(dampingRatio = 0.70f, stiffness = 420f),
        label = "b5HandleWidth"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = outerGap)
    ) {
        // Layer 1: Quiet 2-layer peek hint (muted dark-veiled strips strictly above active cover)
        if (tabs.size > 1 && p < 0.92f) {
            Box(
                modifier = Modifier
                    .zIndex(1f)
                    .fillMaxWidth()
                    .height(22.dp)
                    .align(Alignment.TopCenter)
                    .padding(top = 4.dp)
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
                    }
            ) {
                if (next2 != null) {
                    val bmp2 = rememberConceptACoverBitmap(next2.coverDef, 480, 32)
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(horizontal = coverInset + 22.dp)
                            .height(10.dp)
                            .alpha(0.76f)
                            .clip(RoundedCornerShape(topStart = 9.dp, topEnd = 9.dp))
                            .background(Brush.verticalGradient(listOf(next2.topColor, next2.bottomColor)))
                            .drawWithContent {
                                drawContent()
                                drawLine(
                                    color = warmWhite.copy(alpha = 0.22f),
                                    start = Offset(0f, 0.8f),
                                    end = Offset(size.width, 0.8f),
                                    strokeWidth = 1.dp.toPx()
                                )
                            }
                    ) {
                        if (bmp2 != null) {
                            Image(bmp2.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            warmWhite.copy(alpha = 0.10f),
                                            scrimBlack.copy(alpha = if (palette.isDark) 0.44f else 0.16f)
                                        )
                                    )
                                )
                        )
                    }
                }
                if (next1 != null) {
                    val bmp1 = rememberConceptACoverBitmap(next1.coverDef, 560, 40)
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 5.dp)
                            .fillMaxWidth()
                            .padding(horizontal = coverInset + 10.dp)
                            .height(12.dp)
                            .alpha(0.95f)
                            .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                            .background(Brush.verticalGradient(listOf(next1.topColor, next1.bottomColor)))
                            .drawWithContent {
                                drawContent()
                                drawLine(
                                    color = warmWhite.copy(alpha = 0.28f),
                                    start = Offset(0f, 0.8f),
                                    end = Offset(size.width, 0.8f),
                                    strokeWidth = 1.dp.toPx()
                                )
                            }
                    ) {
                        if (bmp1 != null) {
                            Image(bmp1.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            warmWhite.copy(alpha = 0.12f),
                                            scrimBlack.copy(alpha = if (palette.isDark) 0.34f else 0.12f)
                                        )
                                    )
                                )
                        )
                    }
                }
            }
        }

        // Layer 2: Revealed Pull-Down Cover Deck (EXACT 5dp horizontal inset on every card!)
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
                        val newTabInt = remember { MutableInteractionSource() }
                        Surface(
                            onClick = {
                                onDeckOpenChange(false)
                                onNewTab()
                            },
                            interactionSource = newTabInt,
                            shape = CircleShape,
                            color = palette.accentFill,
                            contentColor = palette.onAccentFill,
                            modifier = Modifier.b5SpringPress(newTabInt)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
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
                        val closeDeckInt = remember { MutableInteractionSource() }
                        Surface(
                            onClick = { onDeckOpenChange(false) },
                            interactionSource = closeDeckInt,
                            shape = CircleShape,
                            color = palette.elevatedMenuSurface.copy(alpha = 0.90f),
                            contentColor = palette.inkPrimary,
                            modifier = Modifier.b5SpringPress(closeDeckInt)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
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
                        .heightIn(max = openOffsetDp - 34.dp),
                    verticalArrangement = Arrangement.spacedBy((-14).dp),
                    contentPadding = PaddingValues(bottom = 18.dp)
                ) {
                    itemsIndexed(tabs, key = { _, item -> item.pageId }) { idx, card ->
                        val cardBmp = rememberConceptACoverBitmap(card.coverDef, 680, 180)
                        val photoBmp = rememberCoverPhotoBitmap(card.coverFile, 680, 180)
                        val artBmp = photoBmp ?: cardBmp
                        val textInk = if (card.isLightSurface) palette.inkPrimary else warmWhite
                        val subInk = textInk.copy(alpha = 0.86f)
                        val cardInt = remember(card.pageId) { MutableInteractionSource() }
                        val cardProgress = ((p - idx * 0.04f) / 0.88f).coerceIn(0f, 1f)

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = coverInset)
                                .height(90.dp)
                                .zIndex(idx.toFloat())
                                .graphicsLayer {
                                    val collapse = (idx * 46f + 12f) * (1f - min(1f, p))
                                    translationY = -collapse
                                    val s = 0.94f + 0.06f * cardProgress
                                    scaleX = s
                                    scaleY = s
                                }
                                .b5SpringPress(cardInt, pressedScale = 0.97f)
                                .skaldaAmbientShadow(
                                    isDark = palette.isDark,
                                    cornerRadius = 18.dp,
                                    offsetY = 4.dp,
                                    blurRadius = 14.dp,
                                    horizontalInset = 4.dp
                                )
                                .clip(RoundedCornerShape(18.dp))
                                .background(Brush.verticalGradient(listOf(card.topColor, card.bottomColor)))
                                .drawWithContent {
                                    drawContent()
                                    drawLine(
                                        brush = Brush.horizontalGradient(
                                            0f to Color.Transparent,
                                            0.12f to warmWhite.copy(alpha = 0.22f),
                                            0.88f to warmWhite.copy(alpha = 0.22f),
                                            1f to Color.Transparent
                                        ),
                                        start = Offset(0f, 1f),
                                        end = Offset(size.width, 1f),
                                        strokeWidth = 1.dp.toPx()
                                    )
                                }
                                .clickable(interactionSource = cardInt, indication = null) {
                                    onSelectTab(card.pageId)
                                    onDeckOpenChange(false)
                                }
                        ) {
                            if (artBmp != null) {
                                Image(
                                    bitmap = artBmp.asImageBitmap(),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            if (!card.isLightSurface) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            Brush.verticalGradient(
                                                listOf(
                                                    scrimBlack.copy(alpha = 0.14f),
                                                    scrimBlack.copy(alpha = 0.62f)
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
                                                    else warmWhite.copy(alpha = 0.22f)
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
                                                    else scrimBlack.copy(alpha = 0.30f)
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

        // Layer 3: Front Active Assembly — FULL 138dp RECESSED COVER + WIDER (+5dp EACH SIDE) L3 SHEET!
        Box(
            modifier = Modifier
                .zIndex(3f)
                .fillMaxSize()
                .padding(top = if (tabs.size > 1) 14.dp else 4.dp, bottom = 5.dp)
                .graphicsLayer {
                    translationY = p * openOffsetPx
                }
        ) {
            val activeArtDef = activeCard?.coverDef
            val activeCoverBmp = rememberConceptACoverBitmap(activeArtDef, 760, 290)
            val activePhotoBmp = rememberCoverPhotoBitmap(activeCard?.coverFile, 1080, 420)
            val activeDisplayBmp = activePhotoBmp ?: activeCoverBmp
            val activeTopCol = activeCard?.topColor ?: Color(0xFF284256)
            val activeBotCol = activeCard?.bottomColor ?: Color(0xFF213441)
            val coverHeight = if (hasActiveCover) 138.dp else 46.dp
            val sheetTopPadding = coverHeight - 20.dp

            // Full 138dp recessed L1 cover (inset EXACTLY 5dp from left & right!)
            val coverShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = coverInset)
                    .height(coverHeight)
                    .clip(coverShape)
                    .background(Brush.verticalGradient(listOf(activeTopCol, activeBotCol)))
                    .border(0.75.dp, warmWhite.copy(alpha = if (palette.isDark) 0.15f else 0.34f), coverShape)
                    .pointerInput(deckOpen) {
                        detectVerticalDragGestures(
                            onVerticalDrag = { _, dragAmount -> handleDragDelta(dragAmount) },
                            onDragEnd = { handleDragEnd() },
                            onDragCancel = { handleDragEnd() }
                        )
                    }
            ) {
                if (hasActiveCover && activeDisplayBmp != null) {
                    Image(
                        bitmap = activeDisplayBmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                // Subtle inner recess shade so L1 sits physically behind L3
                if (hasActiveCover) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    0f to scrimBlack.copy(alpha = 0.10f),
                                    0.60f to Color.Transparent,
                                    1f to scrimBlack.copy(alpha = 0.38f)
                                )
                            )
                    )
                }
                // Animated top micro-handle (30 -> 46 dp while dragging)
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 6.dp)
                        .width(handleWidth)
                        .height(3.5.dp)
                        .clip(CircleShape)
                        .background(
                            if (hasActiveCover) warmWhite.copy(alpha = if (isDragging) 0.88f else 0.56f)
                            else palette.inkPrimary.copy(alpha = 0.32f)
                        )
                )
                // Top floating micro-pills (vault label left + frosted [★ | 🎨 | •••] right)
                if (hasActiveCover) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .height(29.dp)
                                .clip(CircleShape)
                                .background(scrimBlack.copy(alpha = 0.36f))
                                .border(0.75.dp, warmWhite.copy(alpha = 0.14f), CircleShape)
                                .padding(horizontal = 11.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = vaultLabel,
                                color = warmWhite.copy(alpha = 0.94f),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                        val pillBg = if (palette.isDark) {
                            palette.elevatedMenuSurface.copy(alpha = 0.86f)
                        } else {
                            palette.glassyPlateColor
                        }
                        Row(
                            modifier = Modifier
                                .height(34.dp)
                                .skaldaAmbientShadow(
                                    isDark = palette.isDark,
                                    cornerRadius = 17.dp,
                                    offsetY = 4.dp,
                                    blurRadius = 12.dp,
                                    horizontalInset = 1.dp
                                )
                                .clip(CircleShape)
                                .background(pillBg)
                                .border(0.75.dp, warmWhite.copy(alpha = if (palette.isDark) 0.16f else 0.72f), CircleShape)
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val favInt = remember { MutableInteractionSource() }
                            val favBg by animateColorAsState(
                                targetValue = if (activeIsFavorite) palette.accentFill.copy(alpha = if (palette.isDark) 0.24f else 0.18f) else Color.Transparent,
                                animationSpec = tween(180),
                                label = "favBg"
                            )
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .b5SpringPress(favInt, pressedScale = 0.86f)
                                    .clip(CircleShape)
                                    .background(favBg)
                                    .clickable(interactionSource = favInt, indication = null) { onToggleFavorite() },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (activeIsFavorite) Icons.Outlined.Star else Icons.Outlined.StarOutline,
                                    contentDescription = stringResource(R.string.editor_favorite),
                                    tint = if (activeIsFavorite) palette.accentText else palette.inkSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            val coverInt = remember { MutableInteractionSource() }
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .b5SpringPress(coverInt, pressedScale = 0.86f)
                                    .clip(CircleShape)
                                    .clickable(interactionSource = coverInt, indication = null) { onPickCover() },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Palette,
                                    contentDescription = stringResource(R.string.editor_change_cover),
                                    tint = palette.inkSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            val moreInt = remember { MutableInteractionSource() }
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .b5SpringPress(moreInt, pressedScale = 0.86f)
                                    .clip(CircleShape)
                                    .clickable(interactionSource = moreInt, indication = null) { onOpenPageMenu() },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.MoreHoriz,
                                    contentDescription = stringResource(R.string.editor_block_options),
                                    tint = palette.inkSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Elevated L3 Cotton Paper Sheet — OVERHANGS cover by EXACTLY 5dp on left & right,
            // spans cleanly to bottom edge (ZERO gap!), casts deep upward shadow + 0.75dp glass rim!
            val targetSheetBg = if (hasActiveCover && !palette.disableTransparency) {
                lerp(palette.sheetSurface, activeTopCol, if (palette.isDark) 0.08f else 0.025f)
            } else {
                palette.sheetSurface
            }
            val animatedSheetBg by animateColorAsState(targetSheetBg, tween(380), label = "b5SheetBg")
            val sheetPerimeterRim = if (palette.isDark) {
                warmWhite.copy(alpha = 0.09f)
            } else {
                scrimBlack.copy(alpha = 0.05f)
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = sheetTopPadding)
                    .nestedScroll(sheetNestedScroll)
                    .skaldaSheetLevitation(
                        isDark = palette.isDark,
                        cornerRadius = TabletIndexCardGeometry.phoneSheetCornerRadius
                    )
                    .clip(sheetShape)
                    .background(animatedSheetBg)
                    .border(0.75.dp, sheetPerimeterRim, sheetShape)
            ) {
                AnimatedContent(
                    targetState = activeCard?.pageId ?: "",
                    transitionSpec = {
                        (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                            slideInVertically(tween(240, easing = FastOutSlowInEasing)) { it / 28 })
                            .togetherWith(fadeOut(tween(130)))
                    },
                    label = "b5SheetPageSwap"
                ) {
                    content()
                }

                // Soft 88dp phone-bottom-scrim so document content gently fades under floating capsule
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(88.dp)
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                0.58f to animatedSheetBg.copy(alpha = 0.78f),
                                1f to animatedSheetBg.copy(alpha = 0.98f)
                            )
                        )
                )

                // When deck is open, tapping or dragging up on the pushed-down sheet closes it cleanly
                if (deckOpen || p > 0.4f) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable { onDeckOpenChange(false) }
                            .pointerInput(deckOpen) {
                                detectVerticalDragGestures(
                                    onVerticalDrag = { _, dragAmount -> handleDragDelta(dragAmount) },
                                    onDragEnd = { handleDragEnd() },
                                    onDragCancel = { handleDragEnd() }
                                )
                            }
                    )
                }
            }
        }

        // Layer 4: Soft bottom vignette fading the pushed-down anchor sheet while deck is open
        if (p > 0.02f) {
            val vignetteInt = remember { MutableInteractionSource() }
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
                    .clickable(interactionSource = vignetteInt, indication = null) {
                        onDeckOpenChange(false)
                    }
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
