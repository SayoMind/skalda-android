# Skalda Android — Design System (`DESIGN_SYSTEM_ANDROID.md`)

> **Style Target:** Samsung **One UI 9** + **Android 16 (API 36)**
> **Mandatory Rule:** Every Compose screen, bottom sheet, dialog, widget, and overlay in `Skalda Android` MUST follow this specification.

---

## 1. One UI 9 Ergonomics & Spatial Architecture

### 1.1. Viewing Area vs. Interaction Area
- **Collapsible Expanded Header:** Primary hub screens (Workspace, Search/Recents, P2P Hub, Trash, Settings) feature an expanded header occupying ~30–35% of the initial viewport with large, high-contrast One UI typography (`displaySmall` / `headlineLarge`), collapsing smoothly on scroll into a compact top bar so interactive controls stay within thumb reach.
- **Bottom-Anchored Glassy Control Bar:** Primary navigation, **Search**, tab switcher pill, and `+ New Page` FAB/capsule live in a floating translucent bottom bar (`RenderEffect` blur on Android 12+ with clean opaque fallback when `DisableTransparency` is enabled).

### 1.2. Adaptive Multi-Device Layout (Phones, Foldables, Tablets, Samsung DeX)
- **No Orientation or Aspect Ratio Locks:** Full support for portrait, landscape, split-screen, and freeform desktop windows (`sw >= 600dp` compliance for Android 16).
- **Compact (`< 600dp`):** Single-pane editor/database with modal navigation drawer/sheet for the page tree and bottom glassy navigation bar.
- **Medium / Expanded (`>= 600dp` / Foldables / Tablets / DeX):** Persistent collapsible left sidebar (`240–360 dp`), top tab strip with mouse wheel & `Ctrl+Tab` support, and hardware keyboard shortcuts (`Ctrl+P`, `Ctrl+N`, `Ctrl+Z`, `Ctrl+Shift+Z`, `Ctrl+\`).

---

## 2. Surfaces, Geometry & Motion

- **Squircle Cards & Grouped Islands:** Use large, soft rounded corners (`24 dp`–`28 dp`) for One UI 9 grouped settings islands, database cards, and modal bottom sheets; `16 dp` for inner list tiles and `12 dp` for chips/buttons.
- **Matte & Glare-Free Surfaces:** Clear separation between window/canvas background and elevated card islands. In Light mode, a soft hue-tinted canvas (`L ~ 95.5%`) hosts crisp white floating squircle islands and the rounded-top Skalda editor sheet (`L = 100%`) with tonal controls (`L ~ 90.5%`). In Dark mode, a deep hue-tinted slate canvas (`#0B0D11` class) separates cleanly from elevated card islands (`#171A23`) and tonal button/chip pills (`#252A37` with a `1 dp` low-opacity hairline rim where needed).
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
