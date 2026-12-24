# Skalda Android — Design System (`DESIGN_SYSTEM_ANDROID.md`)

> **Style Target:** Samsung **One UI 9.5** + **Android 16 (API 36)**
> **Mandatory Rule:** Every Compose screen, bottom sheet, dialog, widget, and overlay in `Skalda Android` MUST follow this specification.

---

## 1. One UI 9 Ergonomics & Spatial Architecture

### 1.1. Viewing Area vs. Interaction Area
- **Collapsible Expanded Header:** Primary hub screens (Workspace, Search/Recents, P2P Hub, Trash, Settings) feature an expanded header occupying ~30–35% of the initial viewport with large, high-contrast One UI typography (`displaySmall` / `headlineLarge`), collapsing smoothly on scroll into a compact top bar so interactive controls stay within thumb reach.
- **Bottom-Anchored Glassy Control Bar:** Primary navigation, **Search**, tab switcher pill, and `+ New Page` FAB/capsule live in a floating translucent bottom bar (`RenderEffect` blur on Android 12+ with clean opaque fallback when `DisableTransparency` is enabled).

### 1.2. Adaptive Multi-Device Layout & Strict Zero-Duplicate Navigation (Phones, Foldables, Tablets, Samsung DeX)
- **No Orientation or Aspect Ratio Locks:** Full support for portrait, landscape, split-screen, and freeform desktop windows (`sw >= 600dp` compliance for Android 16).
- **Compact (`< 600dp` — Smartphones):**
  - **Floating Glassy Bottom Capsule (strictly 4 thumb-zone actions):** `Menu (☰)`, `Search (🔍)`, central `Create (+)` (tap = New Page, long-press = New Page / New Database), and `Nearby / P2P` (with `8 dp` active green connection dot). Excludes `Settings` and `Appearance` to prevent overcrowding and disappears when the software keyboard (`IME`) opens.
  - **Modal Navigation Drawer (zero overlap with Bottom Capsule):** Top clean Profile Card + single Quick New Database button; center scrollable squircle islands (*Favorites*, *Pages*, *Shared over network*); bottom tonal footer capsule of **strictly 3 system actions**: `Trash`, `Appearance / Theme` (fast One UI 9 palette sheet), and `Settings`. `Search` and `P2P` never appear in the Compact Drawer footer.
- **Medium / Expanded (`>= 600dp` — Foldables / Tablets / Samsung DeX):**
  - **Bottom Floating Glassy Capsule is completely hidden** (the keyboard formatting toolbar still docks above IME on text focus).
  - **Monolithic Collapsible 3-Row Sidebar (`292 dp` ↔ `64 dp` rail, aligned to `ShellOuterGap = 12 dp`):**
    - `Row 0 (top)`: Unified tonal capsule — Collapse/Expand toggle + `Search` + `Create (+)`.
    - `Row 1 (center, weight 1f)`: Scrollable *Favorites*, *Pages*, and *Shared over network* squircle islands (collapsing cleanly in `64 dp` rail mode without clipped controls).
    - `Row 2 (bottom)`: Unified tonal utility capsule — `Profile`, `Nearby / P2P` (with active green dot), `Trash`, and `Settings`.
  - **One UI 9 Index Card Stack («Картотека», `TabletIndexCardStrip`):**
    - `TabletIndexCardStrip` (`zIndex = 1f`) and `ContentSheet` (`zIndex = 2f`) share the single right-column container `WorkArea` with identical horizontal bounds (`ΔX = 0 dp`) above the ambient shadow layer (`zIndex = 0f`).
    - Upper spine corners use `RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)`; visible interactive tab header height is `42 dp`, while each spine's opaque body extends **`+24 dp` downward (`66 dp` total, strictly `> 20 dp` sheet corner radius)** directly behind `ContentSheet`.
    - When Tab `0` is active (at scroll start), `ContentSheet` uses `topStart = 0.dp` (remaining corners `20.dp`) and Tab `0`'s spine matches the top surface/cover color of `ContentSheet` (`0 px` seam). When Tab `i > 0` is active, `ContentSheet` uses `20.dp` on all 4 corners and the top-left corner pocket reveals strictly Tab `0`'s inactive spine tail (`0 px` backdrop bleed).
    - Zero bottom indicator bars, zero inter-tab dividers/borders, zero scrollbar, calm OKLCH inactive spines (`>= 4.5:1` text contrast), and hardware shortcuts (`Ctrl+P`, `Ctrl+N`, `Ctrl+Tab`, `Ctrl+\`).

---

## 2. Surfaces, Floating Workspace, Geometry & Motion

- **Squircle Cards & Grouped Islands:** Use large, soft rounded corners (`24 dp`–`28 dp`) for One UI 9 grouped settings islands, database cards, and modal bottom sheets; `16 dp` for inner list tiles and `12 dp` for chips/buttons.
- **Floating Workspace (`ContentSheet`) & Clear OKLCH Depth Hierarchy:**
  - **Dark Mode:** Deep hue-tinted `ShellBackdrop` (`OKLCH L ~ 0.138`, `#07090D` class) separates distinctly from recessed inactive tab spines (`L ~ 0.178`) and the borderless matte floating `ContentSheet` (`L ~ 0.220`, `#141821` class) and tonal controls (`L ~ 0.304`).
  - **Light Mode:** Soft hue-tinted `ShellBackdrop` (`OKLCH L ~ 0.932`) separates cleanly from recessed inactive tab spines (`L ~ 0.964`) and the pure crisp white floating `ContentSheet` (`L = 1.000`, `#FFFFFF`) and tonal controls (`L ~ 0.900`).
  - **Ambient Levitation Shadow (`skaldaAmbientShadow`):** Borderless downward soft shadow (`offsetY = 7 dp`, `blur = 24 dp`, `horizontalInset = 4 dp`, black alpha `0.36` Dark / `0.14` Light) with **zero bright perimeter stroke** around `ContentSheet` or cover caps and zero shadow bleed onto the Tablet sidebar.
  - **Form-Factor Floating Margins:** Uniform `ShellOuterGap = 12 dp` around Sidebar and `WorkArea` on Tablets/DeX; on Smartphones, `ContentSheet` floats as a `24 dp` 4-corner squircle card (`7 dp` left/right, `statusBarsPadding() + 4 dp` top, `navigationBarsPadding() + 6 dp` bottom) over `ShellBackdrop`, clipping page covers cleanly inside the upper rounded corners while system status-bar icons always sit on clean `ShellBackdrop`.
- **Disable Transparency Mode:** When `DisableTransparency` is enabled, all glassy bars, popups, and sheets switch to crisp solid matte fills.
- **120 Hz Spring Motion & Haptics:** Use Compose `spring()` physics (`dampingRatio = 0.82f`, `stiffness = Spring.StiffnessMediumLow`) for sheets, drag-and-drop, and tab switches. Respect system `ANIMATOR_DURATION_SCALE` and in-app animation multiplier (`0x` = instant). Trigger `HapticFeedbackType.LongPress` / `TextHandleMove` on block drag, toggle, and swipe actions.

---

## 3. Color, OKLCH & `AdaptiveContrastEngine`

- **Zero Hardcoded Ink Colors:** Never hardcode `Color.Black`, `Color.White`, or static hex colors for text, icons, or borders over dynamic surfaces.
- **WCAG 2.1 AA Floors:**
  - Body text, titles, badges, and labels: **`>= 4.5:1`** contrast.
  - Icons, borders, dividers, and scrollbars: **`>= 3.0:1`** contrast.
- **Hue-Preserving OKLCH Adaptation:** All user-selected page colors, gradient covers, rich text colors, database select chips, and P2P Presence badges MUST pass through `AdaptiveContrastEngine` (port of Windows `Core/Theming/AdaptiveContrastEngine.cs`), preserving OKLCH Hue without mutating stored DB values.
- **Optional One UI Dynamic Color:** Support Android `dynamicLightColorScheme` / `dynamicDarkColorScheme` alongside Skalda's OKLCH presets and custom color wheel/HEX/RGB picker.

---

## 4. Android 16 & S Pen Specifics

- **Edge-to-Edge & Dynamic System Bar Polarity:** All screens draw behind system bars (`enableEdgeToEdge()`), dynamically switching `isAppearanceLightStatusBars` and `isAppearanceLightNavigationBars` based on actual top-surface luminance (light status icons over dark covers and Dark theme, dark status icons over light headers and scrolled light sheets) with a protective upper status-bar scrim on page covers.
- **Strictly Mutually-Exclusive Bottom Bars:** In reading/browsing mode, only the floating `OneUiGlassyBottomBar` (`navigationBarsPadding()` + `12 dp` clearance) is shown; when the software keyboard (`IME`) opens in an editable block, the navigation capsule hides and only the tonal formatting bar docks cleanly above the keyboard (`imePadding()`).
- **Button & Chip Hygiene:** Every interactive button and pill enforces `minHeight = 48 dp`, `maxLines = 1`, `softWrap = false`, and `TextOverflow.Ellipsis` so labels never fracture across lines.
- **Predictive Back:** All multi-step navigation, drawers, and overlays participate in Android 16 Predictive Back animations.
- **Stylus / S Pen:** Hover highlights on editor tools and block handles, Android Stylus Handwriting support in text fields, and a dedicated freehand Sketch block.
- **Touch Targets & Accessibility:** Every interactive control must be at least `48×48 dp` (or `40×40 dp` with expanded touch delegate) with meaningful `contentDescription` for TalkBack.
