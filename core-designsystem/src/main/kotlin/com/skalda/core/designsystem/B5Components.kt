package com.skalda.core.designsystem

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
 * Canonical B5 "Шторка-Картотека" (1:1 parity with `skalda-android-canonical.html`).
 *
 * The FULL `138.dp` recessed `L1` cover lives directly inside this composable (outside the
 * `LazyColumn` scroller!), so pulling down anywhere on the cover smoothly drags the active
 * `Cover + L3 Sheet` assembly down and reveals the stacked cover deck of all open tabs.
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

    val activeCard = remember(tabs) { tabs.firstOrNull { it.isActive } ?: tabs.firstOrNull() }
    val hasActiveCover = activeCard?.coverDef != null || activeCard?.coverFile?.exists() == true

    val visibleCardCount = tabs.size.coerceIn(1, 4)
    val openOffsetDp: Dp = remember(visibleCardCount) {
        (134 + (visibleCardCount - 1) * 74).dp
    }
    val openOffsetPx = with(density) { openOffsetDp.toPx() }
    val dragRangePx = with(density) { 185.dp.toPx() }
    val springSpec = spring<Float>(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow)

    LaunchedEffect(deckOpen) {
        pull.animateTo(if (deckOpen) 1f else 0f, animationSpec = springSpec)
    }

    val p = pull.value.coerceIn(0f, 1.06f)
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
        val next = (pull.value + dy / dragRangePx).coerceIn(0f, 1.06f)
        scope.launch { pull.snapTo(next) }
    }
    val handleDragEnd: () -> Unit = {
        val shouldOpen = if (deckOpen) pull.value > 0.72f else pull.value > 0.22f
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
                    val bmp2 = rememberConceptACoverBitmap(next2.coverDef, 480, 32)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = coverInset + 22.dp)
                            .height(8.dp)
                            .offset(y = 3.dp)
                            .alpha(0.76f)
                            .clip(RoundedCornerShape(topStart = 9.dp, topEnd = 9.dp))
                            .background(Brush.verticalGradient(listOf(next2.topColor, next2.bottomColor)))
                    ) {
                        if (bmp2 != null) {
                            Image(bmp2.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                    }
                }
                if (next1 != null) {
                    val bmp1 = rememberConceptACoverBitmap(next1.coverDef, 560, 40)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = coverInset + 10.dp)
                            .height(10.dp)
                            .offset(y = 2.dp)
                            .alpha(0.94f)
                            .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                            .background(Brush.verticalGradient(listOf(next1.topColor, next1.bottomColor)))
                    ) {
                        if (bmp1 != null) {
                            Image(bmp1.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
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
                        .heightIn(max = openOffsetDp - 36.dp),
                    verticalArrangement = Arrangement.spacedBy((-14).dp),
                    contentPadding = PaddingValues(bottom = 18.dp)
                ) {
                    itemsIndexed(tabs, key = { _, item -> item.pageId }) { idx, card ->
                        val cardBmp = rememberConceptACoverBitmap(card.coverDef, 680, 180)
                        val photoBmp = rememberCoverPhotoBitmap(card.coverFile, 680, 180)
                        val artBmp = photoBmp ?: cardBmp
                        val textInk = if (card.isLightSurface) palette.inkPrimary else warmWhite
                        val subInk = textInk.copy(alpha = 0.86f)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = coverInset)
                                .height(90.dp)
                                .zIndex(idx.toFloat())
                                .graphicsLayer {
                                    val collapse = (idx * 48f + 12f) * (1f - min(1f, p))
                                    translationY = -collapse
                                }
                                .clip(RoundedCornerShape(18.dp))
                                .background(Brush.verticalGradient(listOf(card.topColor, card.bottomColor)))
                                .clickable {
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

            Column(modifier = Modifier.fillMaxSize()) {
                // Full 138dp recessed L1 cover (inset EXACTLY 5dp from left & right!)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = coverInset)
                        .height(coverHeight)
                        .clip(RoundedCornerShape(topStart = 19.dp, topEnd = 19.dp))
                        .background(Brush.verticalGradient(listOf(activeTopCol, activeBotCol)))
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
                    // Subtle inner recess shade so L1 sits behind L3
                    if (hasActiveCover) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        0f to scrimBlack.copy(alpha = 0.08f),
                                        0.68f to Color.Transparent,
                                        1f to scrimBlack.copy(alpha = 0.28f)
                                    )
                                )
                        )
                    }
                    // Quiet top micro-handle (30 x 3.5 dp)
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 6.dp)
                            .width(32.dp)
                            .height(3.5.dp)
                            .clip(CircleShape)
                            .background(
                                if (hasActiveCover) warmWhite.copy(alpha = 0.56f)
                                else palette.inkPrimary.copy(alpha = 0.30f)
                            )
                    )
                    // Top floating micro-pills (vault label left + [★ | 🎨 | •••] right)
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
                                    .height(30.dp)
                                    .clip(CircleShape)
                                    .background(scrimBlack.copy(alpha = 0.34f))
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
                            Row(
                                modifier = Modifier
                                    .height(34.dp)
                                    .clip(CircleShape)
                                    .background(palette.glassyPlateColor)
                                    .padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(if (activeIsFavorite) palette.accentContainer else Color.Transparent)
                                        .clickable { onToggleFavorite() },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (activeIsFavorite) Icons.Outlined.Star else Icons.Outlined.StarOutline,
                                        contentDescription = stringResource(R.string.editor_favorite),
                                        tint = if (activeIsFavorite) palette.accentText else palette.inkSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .clickable { onPickCover() },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Palette,
                                        contentDescription = stringResource(R.string.editor_change_cover),
                                        tint = palette.inkSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .clickable { onOpenPageMenu() },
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

                // Elevated L3 Cotton Paper Sheet — OVERHANGS cover by EXACTLY 5dp on left & right!
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .offset(y = (-20).dp)
                        .skaldaAmbientShadow(
                            isDark = palette.isDark,
                            cornerRadius = TabletIndexCardGeometry.phoneSheetCornerRadius
                        )
                        .clip(sheetShape)
                        .background(palette.sheetSurface)
                ) {
                    content()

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
