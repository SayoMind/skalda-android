package com.skalda.core.designsystem

import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test

class NavigationAndCardStackGeometryTest {

    @Test
    fun compactNavigation_hasStrictlyFourBottomActionsThreeDrawerFooterActionsAndZeroOverlap() {
        val bottom = NavigationHierarchySpec.compactBottomBarActions
        val drawerFooter = NavigationHierarchySpec.compactDrawerFooterActions

        assertEquals(
            listOf(
                SkaldaNavAction.MENU,
                SkaldaNavAction.SEARCH,
                SkaldaNavAction.CREATE,
                SkaldaNavAction.P2P
            ),
            bottom
        )
        assertEquals(
            listOf(
                SkaldaNavAction.TRASH,
                SkaldaNavAction.APPEARANCE,
                SkaldaNavAction.SETTINGS
            ),
            drawerFooter
        )
        assertTrue(
            "Compact Bottom Bar and Compact Drawer Footer must have zero duplicate actions",
            bottom.intersect(drawerFooter.toSet()).isEmpty()
        )
    }

    @Test
    fun expandedNavigation_hidesBottomBarAndSeparatesTopAndBottomSidebarCapsulesWithoutDuplicates() {
        assertTrue(
            "Expanded mode (>= 600dp) must completely hide the floating bottom capsule",
            NavigationHierarchySpec.expandedBottomBarActions.isEmpty()
        )
        val top = NavigationHierarchySpec.expandedSidebarTopActions
        val bottom = NavigationHierarchySpec.expandedSidebarBottomActions

        assertEquals(
            listOf(
                SkaldaNavAction.TOGGLE_SIDEBAR,
                SkaldaNavAction.SEARCH,
                SkaldaNavAction.CREATE
            ),
            top
        )
        assertEquals(
            listOf(
                SkaldaNavAction.PROFILE,
                SkaldaNavAction.P2P,
                SkaldaNavAction.TRASH,
                SkaldaNavAction.SETTINGS
            ),
            bottom
        )
        assertTrue(
            "Expanded Sidebar Row 0 and Row 2 must not duplicate actions",
            top.intersect(bottom.toSet()).isEmpty()
        )
    }

    @Test
    fun tabletIndexCardGeometry_enforcesZeroDeltaXTailOverlapAndSeamlessCornerSwitching() {
        // 1. Canonical B5 uniform 5.dp cover/tab-strip inset inside WorkArea
        assertEquals(5.dp, TabletIndexCardGeometry.coverInset)
        assertEquals(5.dp, TabletIndexCardGeometry.workAreaLeftDelta)
        assertEquals(5.dp, TabletIndexCardGeometry.workAreaRightDelta)

        // 2. Spine downward tail overlap strictly exceeds ContentSheet corner radius (zero backdrop gap)
        assertTrue(
            "Spine tail overlap (${TabletIndexCardGeometry.spineTailOverlap}) must exceed sheet radius (${TabletIndexCardGeometry.tabletSheetCornerRadius})",
            TabletIndexCardGeometry.spineTailOverlap > TabletIndexCardGeometry.tabletSheetCornerRadius
        )
        assertEquals(20.dp, TabletIndexCardGeometry.tabletSheetCornerRadius)
        assertEquals(24.dp, TabletIndexCardGeometry.spineTailOverlap)
        assertEquals(16.dp, TabletIndexCardGeometry.spineTopCornerRadius)
        assertTrue(TabletIndexCardGeometry.visibleTabHeight in 40.dp..44.dp)

        // 3. Active Tab 0 -> topStart = 0.dp (monolithic seamless card), other corners = 20.dp
        val tab0Corners = TabletIndexCardGeometry.tabletSheetCorners(activeTabIndex = 0, hasTabsStrip = true)
        assertEquals(0.dp, tab0Corners.topStart)
        assertEquals(20.dp, tab0Corners.topEnd)
        assertEquals(20.dp, tab0Corners.bottomEnd)
        assertEquals(20.dp, tab0Corners.bottomStart)

        // 4. Active Tab 1+ -> topStart = 20.dp (reveals Tab 0's +24.dp spine tail in corner pocket)
        for (idx in listOf(1, 2, 5)) {
            val otherCorners = TabletIndexCardGeometry.tabletSheetCorners(activeTabIndex = idx, hasTabsStrip = true)
            assertEquals(20.dp, otherCorners.topStart)
            assertEquals(20.dp, otherCorners.topEnd)
            assertEquals(20.dp, otherCorners.bottomEnd)
            assertEquals(20.dp, otherCorners.bottomStart)
        }

        // 5. Smartphone floating squircle sheet uses 24.dp on all 4 corners
        val phoneCorners = TabletIndexCardGeometry.phoneSheetCorners()
        assertEquals(24.dp, phoneCorners.topStart)
        assertEquals(24.dp, phoneCorners.topEnd)
        assertEquals(24.dp, phoneCorners.bottomEnd)
        assertEquals(24.dp, phoneCorners.bottomStart)
    }

    @Test
    fun resolveDisplayTitle_translatesBlankAndLegacyUntitledStrings() {
        assertEquals("Без названия", SkaldaLocaleManager.resolveDisplayTitle("", "Без названия"))
        assertEquals("Без названия", SkaldaLocaleManager.resolveDisplayTitle("   ", "Без названия"))
        assertEquals("Без названия", SkaldaLocaleManager.resolveDisplayTitle("Untitled", "Без названия"))
        assertEquals("Без названия", SkaldaLocaleManager.resolveDisplayTitle("untitled", "Без названия"))
        assertEquals(
            "Новая база данных",
            SkaldaLocaleManager.resolveDisplayTitle(
                "Untitled Database",
                untitledLabel = "Без названия",
                isDatabase = true,
                untitledDatabaseLabel = "Новая база данных"
            )
        )
        assertEquals("Мои заметки", SkaldaLocaleManager.resolveDisplayTitle("Мои заметки", "Без названия"))
    }

    @Test
    fun coverFallbackAndRemoteBannerIconOffset_matchWindows5776b3eInvariants() {
        // 1. Missing/pending `asset:<sha256>` cover must evaluate to hasRenderableCover == false (no black void)
        assertFalse(TabletIndexCardGeometry.hasRenderableCover(null, coverFileExists = false))
        assertFalse(TabletIndexCardGeometry.hasRenderableCover("", coverFileExists = false))
        assertFalse(TabletIndexCardGeometry.hasRenderableCover("none", coverFileExists = true))
        assertFalse(
            TabletIndexCardGeometry.hasRenderableCover(
                "asset:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                coverFileExists = false
            )
        )
        assertTrue(
            TabletIndexCardGeometry.hasRenderableCover(
                "asset:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                coverFileExists = true
            )
        )
        assertTrue(TabletIndexCardGeometry.hasRenderableCover("gradient:3", coverFileExists = false))
        assertTrue(TabletIndexCardGeometry.hasRenderableCover("color:#3B82F6", coverFileExists = false))

        // 2. Active spine color must fall back to clean sheetSurface when `asset:` file is not yet downloaded
        val darkTokens = AdaptiveContrastEngine.buildThemeTokens("#4F8CFF", isDark = true)
        val pendingAssetSpine = AdaptiveContrastEngine.resolvePageTopSurfaceRgb(
            tokens = darkTokens,
            customBackgroundHex = null,
            coverSpec = "asset:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            isDatabase = false,
            hasUploadedPhotoCover = false
        )
        assertEquals(darkTokens.sheetSurface, pendingAssetSpine)

        // 3. Upward icon overlap is allowed ONLY when cover is renderable AND page is NOT remote
        assertTrue(TabletIndexCardGeometry.shouldOverlapIconOnCover(hasRenderableCover = true, isRemotePage = false))
        assertFalse(TabletIndexCardGeometry.shouldOverlapIconOnCover(hasRenderableCover = true, isRemotePage = true))
        assertFalse(TabletIndexCardGeometry.shouldOverlapIconOnCover(hasRenderableCover = false, isRemotePage = false))
        assertFalse(TabletIndexCardGeometry.shouldOverlapIconOnCover(hasRenderableCover = false, isRemotePage = true))

        // 4. All 30 Concept A covers synced with Skalda Windows match top-edge tab spine seamlessly
        assertEquals(30, ConceptACovers.All.size)
        val welcomeDef = ConceptACovers.tryGet(ConceptACovers.DEFAULT_WELCOME_COVER_ID)
        assertNotNull(welcomeDef)
        assertEquals("fjord-mist", welcomeDef!!.slug)
        assertTrue(TabletIndexCardGeometry.hasRenderableCover(ConceptACovers.DEFAULT_WELCOME_COVER_ID, false))
        for (def in ConceptACovers.All) {
            val spineTop = AdaptiveContrastEngine.resolvePageTopSurfaceRgb(
                tokens = darkTokens,
                customBackgroundHex = null,
                coverSpec = def.id,
                isDatabase = false,
                hasUploadedPhotoCover = false
            )
            assertEquals("Active Tab 0 spine must match cover ${def.id} top edge", def.top, spineTop)
        }
        val rendered = ConceptACovers.renderArgb(welcomeDef, 64, 32)
        assertEquals(64 * 32, rendered.size)
        assertTrue("Rendered cover pixels must be opaque", rendered.all { (it ushr 24) == 0xFF })
    }

    @Test
    fun localizedContextWrapper_preservesContextWrapperChainAndOverridesOnlyResourcesAndAssets() {
        val wrapperClass = SkaldaLocalizedContextWrapper::class.java
        // Must inherit directly from ContextWrapper so Activity / ActivityResultRegistryOwner /
        // OnBackPressedDispatcherOwner lookup walks baseContext intact (0.2.4 cold-start regression).
        assertEquals(android.content.ContextWrapper::class.java, wrapperClass.superclass)
        assertTrue(android.content.ContextWrapper::class.java.isAssignableFrom(wrapperClass))

        val ctor = wrapperClass.getDeclaredConstructor(
            android.content.Context::class.java,
            android.content.Context::class.java
        )
        assertNotNull(ctor)

        // Must override getResources() and getAssets() for localized resources while leaving getBaseContext() untouched
        assertEquals(wrapperClass, wrapperClass.getMethod("getResources").declaringClass)
        assertEquals(wrapperClass, wrapperClass.getMethod("getAssets").declaringClass)
        assertEquals(
            android.content.ContextWrapper::class.java,
            wrapperClass.getMethod("getBaseContext").declaringClass
        )

        // Verify SkaldaLocalizedContent wraps LocalContext.current in SkaldaLocalizedContextWrapper
        var root = java.io.File(".").canonicalFile
        while (root.parentFile != null && !java.io.File(root, "settings.gradle.kts").exists()) {
            root = root.parentFile!!
        }
        val localeSource = java.io.File(
            root,
            "core-designsystem/src/main/kotlin/com/skalda/core/designsystem/SkaldaLocaleManager.kt"
        ).readText()
        assertTrue(
            "SkaldaLocalizedContent must wrap baseContext in SkaldaLocalizedContextWrapper",
            localeSource.contains("SkaldaLocalizedContextWrapper(baseContext, SkaldaLocaleManager.wrapContext(")
        )
    }
}
