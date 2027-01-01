package com.skalda.core.designsystem

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Canonical navigation action identifiers used across Phone (Compact) and Tablet/Fold/DeX (Expanded)
 * layouts so there is zero duplication between the bottom capsule and the drawer/sidebar.
 */
enum class SkaldaNavAction {
    MENU,
    TOGGLE_SIDEBAR,
    SEARCH,
    CREATE,
    P2P,
    PROFILE,
    TRASH,
    APPEARANCE,
    SETTINGS
}

/**
 * Pure specification of adaptive navigation slots (Phone `< 600dp` vs Tablet/Fold/DeX `>= 600dp`).
 */
object NavigationHierarchySpec {
    /** Compact (`< 600dp`) floating glassy bottom capsule: strictly 4 thumb-zone actions. */
    val compactBottomBarActions: List<SkaldaNavAction> = listOf(
        SkaldaNavAction.MENU,
        SkaldaNavAction.SEARCH,
        SkaldaNavAction.CREATE,
        SkaldaNavAction.P2P
    )

    /** Compact (`< 600dp`) modal drawer footer capsule: strictly 3 system actions, 0 overlap with bottom bar. */
    val compactDrawerFooterActions: List<SkaldaNavAction> = listOf(
        SkaldaNavAction.TRASH,
        SkaldaNavAction.APPEARANCE,
        SkaldaNavAction.SETTINGS
    )

    /** Expanded (`>= 600dp`) floating bottom capsule is completely hidden. */
    val expandedBottomBarActions: List<SkaldaNavAction> = emptyList()

    /** Expanded (`>= 600dp`) monolithic sidebar Row 0 (top tonal capsule). */
    val expandedSidebarTopActions: List<SkaldaNavAction> = listOf(
        SkaldaNavAction.TOGGLE_SIDEBAR,
        SkaldaNavAction.SEARCH,
        SkaldaNavAction.CREATE
    )

    /** Expanded (`>= 600dp`) monolithic sidebar Row 2 (bottom tonal utility capsule). */
    val expandedSidebarBottomActions: List<SkaldaNavAction> = listOf(
        SkaldaNavAction.PROFILE,
        SkaldaNavAction.P2P,
        SkaldaNavAction.TRASH,
        SkaldaNavAction.SETTINGS
    )
}

/**
 * Canonical Concept A Concentric Radius Law (`docs/design/design-tokens.json`):
 * `R_inner = max(4.dp, outer - padding)`.
 * Guarantees every nested button, pill, highlight, and card inside a rounded container
 * forms crisp concentric arcs with zero sharp rectangular corners inside rounded capsules.
 */
fun concentricInnerRadius(outer: Dp, padding: Dp): Dp = (outer - padding).coerceAtLeast(4.dp)

/**
 * Pure geometric invariants for the One UI 9.5 Tablet/DeX Index Card Stack («Картотека»)
 * and Floating Workspace Sheet (`ContentSheet`), synced with `docs/design/design-tokens.json`.
 */
object TabletIndexCardGeometry {
    fun concentricInnerRadius(outer: Dp, padding: Dp): Dp =
        com.skalda.core.designsystem.concentricInnerRadius(outer, padding)

    /** Uniform outer & inter-panel gap on Tablet / Fold / DeX (`7 dp`, canonical B5). */
    val shellOuterGap: Dp = 7.dp

    /** Expanded and collapsed widths of the monolithic One UI 9.5 sidebar on Tablet / DeX. */
    val expandedSidebarWidth: Dp = 272.dp
    val collapsedSidebarRailWidth: Dp = 54.dp

    /** Canonical uniform cover & tab-strip inset inside WorkArea / Phone stage (`5 dp` everywhere). */
    val coverInset: Dp = 5.dp

    /** Horizontal offset difference (`ΔX`) between `TabletTabStrip` and `ContentSheet` inside `WorkArea`. */
    val workAreaLeftDelta: Dp = coverInset
    val workAreaRightDelta: Dp = coverInset

    /** Free corner radius of `ContentSheet` on Tablet / DeX. */
    val tabletSheetCornerRadius: Dp = 20.dp

    /** 4-corner squircle radius of `ContentSheet` on Smartphone (`< 600dp`). */
    val phoneSheetCornerRadius: Dp = 24.dp
    val phoneOuterHorizontalGap: Dp = 4.dp
    val phoneOuterTopGap: Dp = 2.dp
    val phoneOuterBottomGap: Dp = 5.dp

    /** Soft One UI 9.5 upper corner radius of each tab spine (`bottomStart = 0.dp`, `bottomEnd = 0.dp`). */
    val spineTopCornerRadius: Dp = 16.dp

    /** Interactive / visible header height of `TabletTabStrip` above `ContentSheet`. */
    val visibleTabHeight: Dp = 42.dp

    /**
     * Downward visual extension of every tab spine *behind* the opaque `ContentSheet`.
     * Strictly greater than `tabletSheetCornerRadius` (`24.dp > 20.dp`) so the top-left rounded corner pocket
     * when Tab `i > 0` is active reveals 100% of Tab 0's spine with zero backdrop pixels peeking through.
     */
    val spineTailOverlap: Dp = 24.dp

    /** Total visual height of each spine (`42.dp + 24.dp = 66.dp`). */
    val totalSpineHeight: Dp = visibleTabHeight + spineTailOverlap

    /** Concept A Index Card overlap & contact shadow opacities (`design-tokens.json`). */
    const val OVERLAP_SIDE_ALPHA_LIGHT: Float = 0.09f
    const val OVERLAP_SIDE_ALPHA_DARK: Float = 0.26f
    const val OVERLAP_BOTTOM_CONTACT_LIGHT: Float = 0.12f
    const val OVERLAP_BOTTOM_CONTACT_DARK: Float = 0.24f

    /** Ambient levitation shadow geometry behind `ContentSheet`. */
    val shadowOffsetY: Dp = 7.dp
    val shadowBlurRadius: Dp = 24.dp
    val shadowHorizontalInset: Dp = 4.dp
    const val SHADOW_ALPHA_DARK: Float = 0.36f
    const val SHADOW_ALPHA_LIGHT: Float = 0.14f

    fun spineShape(): RoundedCornerShape = RoundedCornerShape(
        topStart = spineTopCornerRadius,
        topEnd = spineTopCornerRadius,
        bottomEnd = 0.dp,
        bottomStart = 0.dp
    )

    data class SheetCornerRadii(
        val topStart: Dp,
        val topEnd: Dp,
        val bottomEnd: Dp,
        val bottomStart: Dp
    ) {
        fun toShape(): RoundedCornerShape = RoundedCornerShape(
            topStart = topStart,
            topEnd = topEnd,
            bottomEnd = bottomEnd,
            bottomStart = bottomStart
        )
    }

    /**
     * Computes `ContentSheet` corner radii on Tablet / DeX:
     * - When the 1st tab (`activeTabIndex == 0` and strip is at leading edge) is active, `topStart = 0.dp`
     *   so the 1st spine and `ContentSheet` form a single seamless monolithic floating card.
     * - When the 2nd or any subsequent tab (`activeTabIndex > 0`) is active, `topStart = 20.dp`,
     *   revealing the 1st inactive spine's `+24.dp` tail cleanly inside the corner pocket.
     */
    fun tabletSheetCorners(activeTabIndex: Int, hasTabsStrip: Boolean = true): SheetCornerRadii {
        val r = tabletSheetCornerRadius
        if (!hasTabsStrip) {
            return SheetCornerRadii(topStart = r, topEnd = r, bottomEnd = r, bottomStart = r)
        }
        val topStart = if (activeTabIndex == 0) 0.dp else r
        return SheetCornerRadii(
            topStart = topStart,
            topEnd = r,
            bottomEnd = r,
            bottomStart = r
        )
    }

    fun phoneSheetCorners(): SheetCornerRadii {
        val r = phoneSheetCornerRadius
        return SheetCornerRadii(topStart = r, topEnd = r, bottomEnd = r, bottomStart = r)
    }

    /**
     * Pure helper mirroring Windows `PageTabViewModel.HasCover` (`5776b3e`):
     * - Empty or `"none"` -> `false` (no cover; clean page sheet without empty dark cover gap)
     * - `"asset:<sha256>"` -> `true` ONLY when the photo asset file is already downloaded and non-empty on disk
     * - `"color:..."` / `"gradient:..."` / `"pattern:..."` -> `true`
     */
    fun hasRenderableCover(coverSpec: String?, coverFileExists: Boolean): Boolean {
        val trimmed = coverSpec?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.equals("none", ignoreCase = true)) return false
        if (trimmed.startsWith("asset:", ignoreCase = true)) return coverFileExists
        return true
    }

    /**
     * Pure helper mirroring Windows `Bind.IconMarginForPage(hasCover, isRemote)` (`5776b3e`):
     * Negative upward icon overlap onto the cover cap is permitted ONLY when a cover is genuinely rendered
     * AND the page does NOT show a remote collaboration banner between the cover and the title.
     */
    fun shouldOverlapIconOnCover(hasRenderableCover: Boolean, isRemotePage: Boolean): Boolean =
        hasRenderableCover && !isRemotePage
}
