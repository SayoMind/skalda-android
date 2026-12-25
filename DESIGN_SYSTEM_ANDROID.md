# Skalda Android — Design System (`DESIGN_SYSTEM_ANDROID.md`)

> **Design Direction:** **Concept A — Warm Tactile Paper & Index Stack («Тактильная картотека»)**
> **Style Target:** Samsung **One UI 9.5** + **Android 16 (API 36)**
> **Machine-Readable Contract (Windows + Android):** [`docs/design/design-tokens.json`](docs/design/design-tokens.json)
> **Mandatory Rule:** Every Compose screen, bottom sheet, dialog, widget, and overlay in `Skalda Android` MUST follow this specification and `docs/design/design-tokens.json`.

---

## 1. One UI 9.5 Ergonomics, Concentric Radii & Spatial Architecture

### 1.1. Viewing Area vs. Interaction Area & Concentric Radius Law
- **Concentric Radius Law:** `concentricInnerRadius(outer, padding) = max(4.dp, outer - padding)` (`NavigationAndCardStackSpecs.kt`). Every nested pill, button, row highlight, copy control, and status badge inside a rounded container MUST compute its corner radius concentrically so zero sharp rectangular corners appear inside rounded capsules.
- **Collapsible Expanded Header:** Primary hub screens (Search, P2P Hub, Trash, Settings, Database) feature an expanded header occupying the upper viewing zone with large, high-contrast One UI 9.5 typography collapsing smoothly on scroll so interactive controls stay in thumb reach.
- **Bottom-Anchored Glassy Control Bar:** Primary navigation, **Search**, `+ New Page / Database`, and **Nearby / P2P** live in a floating translucent bottom capsule (`RenderEffect` 18px blur on Android 12+, warm linen/walnut plate `#E1D8CB` / `#2A241F` at `84%` with `1 dp` tonal rim; switching cleanly to 100% crisp opaque matte `#DFD6C9` / `#241F1B` when `DisableTransparency` is enabled).

### 1.2. Adaptive Multi-Device Layout & Strict Zero-Duplicate Navigation
- **No Orientation or Aspect Ratio Locks:** Full support for portrait, landscape, split-screen, and freeform desktop windows (`sw >= 600dp`).
- **Compact (`< 600dp` — Smartphones):**
  - **Floating Glassy Bottom Capsule (strictly 4 thumb-zone actions):** `Menu (☰)`, `Search (🔍)`, central `Create (+)` (tap = New Page, long-press = New Page / New Database), and `Nearby / P2P` (with semantic Live status dot). Disappears automatically when the software keyboard (`IME`) opens.
  - **Modal Navigation Drawer (zero overlap with Bottom Capsule):** Top clean Profile Card + Quick New Database button; center scrollable squircle islands (*Favorites*, *Pages*, *Shared over network*); bottom tonal footer capsule of **strictly 3 system actions**: `Trash`, `Appearance`, and `Settings`.
- **Medium / Expanded (`>= 600dp` — Foldables / Tablets / Samsung DeX):**
  - **Bottom Floating Glassy Capsule is completely hidden** (the keyboard formatting toolbar still docks above IME on text focus).
  - **Monolithic Collapsible 3-Row Sidebar (`292 dp` ↔ `64 dp` rail, aligned to `ShellOuterGap = 12 dp`):**
    - `Row 0 (top)`: Unified tonal capsule — Collapse/Expand toggle + `Search` + `Create (+)`.
    - `Row 1 (center, weight 1f)`: Scrollable *Favorites*, *Pages*, and *Shared over network* squircle islands.
    - `Row 2 (bottom)`: Unified tonal utility capsule — `Profile`, `Nearby / P2P` (with Live dot), `Trash`, and `Settings`.
  - **Four Mandatory Index Card Stack Invariants («Картотека», `TabletIndexCardStrip`):**
    1. **Flush `Tab 0` Corner (`ΔX = 0 dp`):** `TabletIndexCardStrip` and `ContentSheet` share the exact horizontal bounds of `WorkArea`. When `Tab 0` is active (at scroll start), `ContentSheet` uses `topStart = 0.dp` (other corners `20.dp`). When `Tab i > 0` is active, `ContentSheet` uses `20.dp` on all 4 corners and `Tab 0`'s `+24.dp` spine tail fills the top-left corner pocket with zero backdrop bleed.
    2. **Monolithic Active Spine Without Cover:** Active coverless tab spine and `ContentSheet` share a byte-identical fill across default warm paper and all 11 colored papers (`PageColors.adapt`), with zero horizontal lines, borders, or shadows crossing the junction.
    3. **Strictly Isolated Single-Tab Hover/Press & Close Button:** Interacting with an inactive tab lifts only that single tab (`inactiveTabSpine → inactiveTabHover`), never affecting sibling tabs; the `×` close button uses its own `MutableInteractionSource` and concentric inner pill. Adjacent inactive spines separate via soft lateral overlap shadows (`0.09` Light / `0.26` Dark) and bottom contact occlusion shadows (`0.12` Light / `0.24` Dark) with zero flat `1 dp` dividers.
    4. **Concentric Radii & Covers/P2P:** Cover gradients and solid covers seamlessly continue their top edge color into the active spine; missing `asset:` covers fall back cleanly to sheet color; protective scrims enforce `>= 4.5:1` on light and dark covers; `RemotePageBanner` inherits `pagePalette.elevatedCard` with zero icon overlap.

---

## 2. Concept A Color System, OKLCH & `AdaptiveContrastEngine`

### 2.1. Six-Level Warm Tactile Paper Surface Ladder (`ConceptATokens.kt`)
| Level | Surface | Light | Dark |
|---|---|---|---|
| **L0** | `WindowBackdrop` | `#E9E2D7` | `#14110F` |
| **L1** | `RailPlate (Glass 84% / Matte 100%)` | `#E1D8CB` / `#DFD6C9` | `#2A241F` / `#241F1B` |
| **L2** | `InactiveTabSpine (Hover)` | `#F1EBE1` (`#F6F1E9`) | `#1D1815` (`#241E1A`) |
| **L3** | `ActiveContentSheet` | `#FAF7F1` | `#25201C` |
| **L4** | `ElevatedCard / Banner / Islands` | `#F3EDE3` | `#2F2924` |
| **L5** | `RecessedWell (Code / Inputs)` | `#EFE8DC` | `#1B1714` |
| — | `InkPrimary / Secondary / Tertiary` | `#241E1A` / `#635A52` / `#7B7066` | `#EDE6DC` / `#B2A89C` / `#968C81` |

### 2.2. Accents, 12 Paper Tones, Semantic P2P & Control Overrides
- **8 Curated Autumn/Forest OKLCH Accents (`>= 5.1:1`):** Cranberry (default: `#B3434E` Light / `#DB7177` Dark), Rowan, Ochre, Pine Moss, Fjord Teal, Storm Slate, Damson Plum, and Espresso — plus `ConceptATokens.adaptCustomAccent` for arbitrary HEX/RGB seeds.
- **Complete Material 3 / Compose Override:** `SkaldaTheme` overrides all `ColorScheme` slots, `LocalTextSelectionColors`, `LocalRippleConfiguration`, `SkaldaSwitch`, `SkaldaCheckbox`, `SkaldaRadioButton`, `SkaldaSlider`, and `skaldaOutlinedTextFieldColors()` so default Material purple/blue never leaks anywhere.
- **12 Paper Tones (`PageColors`):** Default warm paper + 11 tinted paper keys (`cream`, `sand`, `peach`, `rose`, `lavender`, `sky`, `ocean`, `mint`, `sage`, `lemon`, `graphite`) generating full `PagePalette` (`background`, `text`, `secondaryText`, `inactiveTab`, `inactiveTabHover`, `elevatedCard`, `codeWell`, `borderTint`, `strip`) + `AdaptiveContrastEngine.harmonizePageAccent` for quote bars, checkboxes, and page-local accents.
- **Semantic P2P & Presence:** Calibrated `Live`, `Reconnecting`, `Offline`, `Error`, `Synced` tokens, 6-color warm OKLCH Presence palette (`>= 4.5:1`), callouts, text markers, and database select tags.
- **Micro-Grain Texture (`PaperTextureOverlay`):** Off by default (`false`); capped at `2.2%` Light / `1.8%` Dark.

---

## 3. Android 16, Motion & Accessibility
- **Edge-to-Edge & System Bars:** Dynamic status/navigation bar polarity; mutually exclusive bottom bar vs. keyboard formatting toolbar (`imePadding()`).
- **120 Hz Spring Motion & Touch Targets:** `SkaldaMotion.springSpec()` (`dampingRatio = 0.82f`); all interactive controls `>= 48 dp` with single-line non-wrapping labels and TalkBack `contentDescription`.
