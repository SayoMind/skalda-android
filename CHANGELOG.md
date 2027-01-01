# Changelog

All notable changes to **Skalda for Android** are documented in this file.

## [1.0.0-beta.1] - 2027-01-01

### Added
- **Native Rust Core (`libskalda_core.so`, 16 KB page-size aligned, `:core-rust` JNI module):**
  - Ported core cross-platform logic from Skalda Windows Rust R3 into `rust/skalda-core`:
    - `formula.rs` — bounded numeric formula parser/evaluator (`prop("...")`, `round/floor/ceil/abs/min/max`, cycle detection `#ERROR`), wired into `feature-database` (`DatabaseScreen`).
    - `crdt.rs` — Yjs-compatible CRDT merge engine (`yrs 0.24`) and Noise XX handshake readiness check (`snow 0.10`).
    - `r3_model.rs` — Windows R3 `workspace.json` schema parser & summary validator.
    - `search.rs` — Unicode case/diacritic-folded prefix search with 8:1 title weighting.
    - `aura.rs` — deterministic 3-stop `L0` Ambient Aura palette resolver.
  - Compiled for all 3 Android ABIs (`arm64-v8a` `897.3 KB`, `armeabi-v7a` `598.7 KB`, `x86_64` `1076.1 KB`) with `-Wl,-z,max-page-size=16384` (verified `0x4000` ELF `LOAD` alignment + `zipalign -c -P 16`).
  - Added panic-safe JNI bridge (`SkaldaRustBridge`), R8 keep rules (`consumer-rules.pro` + `app/proguard-rules.pro`), pure-Kotlin JVM test fallbacks, and live **Native Rust Core** status row in Settings.
- **Canonical B5 "Шторка-Картотека" UI (4A × One UI 9.5):**
  - Implemented `AmbientAuraBackdrop` with controllable **Backdrop Aura (L0)** mode (`Cover` / `Accent` / `Neutral`, persisted in `AppSettings.auraMode`).
  - Implemented `B5PullDownCoverDeck` for compact phone screens (`< 600 dp`): `4 dp` outer frame margins, quiet 2-layer peek hint behind the active cover, uniform **`5 dp`** cover inset aligned across the pull cap and every revealed deck card, spring pull-down animation, auto-tucking bottom glassy capsule, and soft bottom fade vignette.
  - Updated tablet/fold layout (`>= 600 dp`) to `7 dp` outer margins, uniform **`5 dp`** tab-strip/cover inset (`ContentSheet` overhang), `0 px` active tab-to-cover seam, and default `54 dp` spatial-memory rail on `Medium` (`600–839 dp`).
  - Added full 12-language localization for all new B5 / Aura / Rust Core strings and refreshed `docs/design/design-tokens.json` (`#DFD8CE` / `#FAF8F3` Light, `#0B0B0E` / `#23211E` / `#312D28` Dark, WCAG AA `inkTertiary`).
- **Google Play Release Packaging:**
  - Bumped to `v1.0.0-beta.1` (`versionCode = 100001`), produced both signed Release APK (`53.32 MB`) and Google Play App Bundle AAB (`29.88 MB`), verified `apksigner` v2 signature and 16 KB alignment, and validated live cold start on `Medium_Phone_API_37.0` (`libskalda_core.so` loaded, 0 crashes).

## [0.2.6-pre-alpha.3] - 2026-12-26

### Added
- **Flagship Low-Latency Stylus Engine & Ironclad "Stylus Only" Mode:**
  - Implemented `LowLatencyInkView` + `StylusInputFilter` with full `MotionEvent` history (`getHistoricalX/Y/Pressure/Tilt/EventTime`), `androidx.input:input-motionprediction`, hardware `TOOL_TYPE_ERASER`, `BUTTON_STYLUS_PRIMARY` (Eraser / Lasso), `ACTION_HOVER_MOVE` cursor ring, Fountain Pen / Fine Liner / Pencil / Highlighter physics (highlighter layered under ink), Stroke & Point erasers, Lasso selection (move, recolor, duplicate, delete, convert to text), Hold-to-Snap geometric shapes, and optional Scratch-out erase.
  - Added 1-tap **Stylus Only** toggle (pinned on the floating Concept A stylus capsule and in **Settings → Stylus & Handwriting**, persisted via Jetpack DataStore) strictly rejecting finger/palm ink while preserving smooth scrolling and 2-finger pinch-zoom.
  - Added **2-finger tap Undo / 3-finger tap Redo** canvas gestures (`MultiFingerTapDetector` in `LowLatencyInkView`, with Settings toggle, fully compatible with Stylus-Only mode without leaving stray marks).
  - Added **Mode A (Handwriting Page)** with auto-expanding vertical paper, 2-finger zoom (`0.5x–3.0x`), and 5 Concept A paper templates (`Blank`, `Ruled`, `Dot Grid`, `Squared`, `Cornell`), plus **Mode B (Embedded Ink Field `BlockType.INK`)** insertable via `/` slash menu (`/ink`, `/draw`, `/рукопись`, `/рисунок`), keyboard bar, database entries, or **Insert Saved Sketch** (copy or linked reference), with drag-to-resize, auto-grow, Smart Stylus Start, and instant fullscreen expansion.
  - Added automatic Light↔Dark adaptive ink colors (`#241E1A` warm graphite ↔ `#EDE6DC` warm ivory) and automatic transparent PNG preview rendering (`asset:<sha256>`) for seamless P2P chunk sync and Skalda Windows display.
- **100% On-Device Offline Handwriting Recognition (ML Kit Digital Ink, All 12 App Languages):**
  - Added `InkSegmentationPipeline` + `MlKitHandwritingRecognizer` (`com.google.mlkit:digital-ink-recognition:19.0.0`, 16 KB aligned) behind `HandwritingRecognizer`, featuring highlighter/underline/frame filtering, ±12° line deskew, spatial attachment of delayed diacritics (`ё`/`й`/`i`/`t`), intra-word timestamp preservation, structural marker conversion (`□`/`☑` → checklist, `-`/`•` → bulleted list, large title → H2), `WritingArea` + rolling `preContext`, mixed RU+EN assist, Top-3 interactive word candidate chips, **Live Pen → Text** strip, Offline Language Models Manager for all 12 languages, a quiet dismissible first-open model download banner, and background SQLite FTS5 indexing (`recognizedText`).
- **100% P2P / TLS / CRDT Parity with Skalda Windows:**
  - Aligned the full Android P2P/TLS/CRDT/Storage contract 1:1 with Windows (`Wave 1` + `Stage 3`): clean RFC 6455 WebSocket close handshake (`P2PConnection.closeGracefully`), non-silent TLS/SNI failure logging (`skalda.p2p.local`), per-section P2P asset authorization (`isAssetAuthorizedForSession`), `IncludeSubpages=false` & authenticated peer author enforcement on incoming CRDT ops, `__title__` live Presence highlight, and Concept A Presence palette alignment (`#C78D37`–`#DB815D`).
  - Ported cross-locale database number parsing (`12,5`, `50%` → `0.5` in `ru-RU`/`en-US`) and `Count` calculation formatting (`DatabaseNumberFormat`), plus lossless `cover:*` and `"ink"` round-trip across `.skalda.zip` backups and Markdown export/import.
- **30 Concept A Procedural Covers & 8 Curated OKLCH Accents:**
  - Ported all 30 Concept A procedural covers (`ConceptACovers`: `cover:fjord-mist` .. `cover:studio-grid`) with 4-category picker, WCAG AA (`>= 4.5:1`) contrast on top-band inks and action pills, `cover:fjord-mist` default starter cover, and seamless `Tab 0` monolithic junction (`ΔX = 0`, `topStart = 0.dp`).
  - Paired with the 8 curated Concept A autumn/forest OKLCH accents (`>= 5.1:1`) and 12 OKLCH-adapted paper tones across Light and Dark modes.
- **Diagnostics Log Export & Corrupt Settings Recovery:**
  - Added bounded PII-redacted diagnostic ring-buffer log (`SkaldaDiagnosticsLog`) with **Settings → About → Share logs** (`FileProvider` export), plus corrupt settings/DataStore backup (`.corrupt.<ts>.bak`) and silent fallback to defaults.

### Fixed
- **Handwriting Stroke Persistence (`LowLatencyInkView`, `InkDocumentStateGuard`, `InkGeometryEngine`):**
  - Disabled Scratch-out by default and tightened detection (`>= 5` wide reversals, `>= 3` polyline crossings, `1200 ms` fresh-stroke guard) so Russian cursive loops never erase strokes.
  - Eliminated Compose/SQLite state clobbering via monotonic `InkDocument.revision`, `InkDocumentStateGuard`, and `liveInkDocuments` metadata merging during background PNG/FTS jobs.
  - Hardened `LowLatencyInkView` with `activePointerId` stylus priority over palm touches, `requestDisallowInterceptTouchEvent(true)`, and commit-on-`ACTION_CANCEL` for accumulated strokes.
- **On-Device Handwriting Recognition & R8 Release Packaging (`MlKitHandwritingRecognizer`, `InkSegmentationPipeline`, `InkRecognitionPreviewSheet`):**
  - Fixed `Aa` in embedded ink blocks to pass live canvas strokes directly instead of stale `block.propsJson`.
  - Replaced silent failure fallbacks with explicit `RecognitionStatus` diagnostics, `SkaldaInk` logging, monotonic timestamp sanitization, whole-canvas segmentation fallback, and expanded R8 `-keep` rules for ML Kit Digital Ink, `kotlinx.serialization`, `InkDocument`/`InkStroke`, and P2P models.
  - Added in-sheet language switching, live model download progress without dismissing the sheet, automatic recognition upon model download completion, and removed duplicate language chips in the `Aa` recognition sheet.
- **Tablet / Phone Responsive Polish:**
  - Upgraded the embedded ink block header into a responsive concentric toolbar (`Stylus-Only`, `Pen`, `Eraser`, `Color & Width` popover, `Undo`/`Redo`, `Aa`, `Expand`) with `Modifier.onSizeChanged` 2-row fallback `< 300 dp` so the color circle never clips on narrow viewports, and replaced brand-specific stylus text across all 12 languages.

## [0.2.6-pre-alpha.1] - 2026-12-25

### Added
- **New Skalda `K2B` ("Clean Two-Tier Deck") Adaptive Icon & 6 Switchable App Icon Colors:**
  - Replaced the legacy launcher icon with the finalized two-tier index-card deck mark (`K2B`) across all 6 calibrated Concept A color skins: **Warm Paper** (default), **Dark Walnut**, **Cranberry**, **Ochre**, **Pine Moss**, and **Storm Slate**.
  - Added full-bleed `108×108` Android Adaptive Icon vector layers (`background` + 66% safe-zone `foreground`), a single crisp `evenOdd` Android 13+ Material You `monochrome` themed icon layer, and antialiased `mdpi`–`xxxhdpi` raster fallbacks for the default Warm Paper skin.
  - Added safe runtime icon switching via `AppIconManager` backed by 6 `<activity-alias>` launcher entry points (`MainActivity` always stays `enabled="true"` for deep links, widgets, and intents; the new alias is enabled before old aliases are disabled with `DONT_KILL_APP`), covered by `AppIconManagerTest` and `SkaldaAppIconTest`.
  - Added the **App Icon Color** (`3×2` One UI 9.5 tactile Squircle tile grid with concentric radii and live Compose previews) in **Settings → Appearance & Themes**, updated the Settings **About** row and drawer header to display the live selected `K2B` logo, and localized all new strings across all 12 supported languages.
- **Concept A ("Warm Tactile Paper & Index Stack") One UI 9.5 Design System Parity:**
  - Implemented the shared 6-level warm tactile paper surface ladder (`ConceptATokens`, `docs/design/design-tokens.json`), 8 curated autumn/forest OKLCH accents (`>= 5.1:1`), 12 OKLCH-adapted paper tones (`PageColors`), and complete Material 3 / Compose control overrides (`SkaldaSwitch`, `SkaldaCheckbox`, `SkaldaRadioButton`, `SkaldaSlider`, `skaldaOutlinedTextFieldColors`, selection & ripple tokens) eliminating default Material purple/blue bleed.
  - Enforced the Concentric Radius Law (`concentricInnerRadius`), calibrated semantic P2P & 6-color Presence palettes, and warm linen/walnut glassy & matte surfaces across Editor, Databases, Workspace, P2P Hub, and Settings.

## [0.2.5-pre-alpha.1] - 2026-12-24

### Added
- **Interactive Page Style & Cover Pickers:** Tapping a page icon now opens a One UI 9.5 bottom sheet for choosing page icons and OKLCH page backgrounds (with `asset:<sha256>` icon rendering); cover customization now opens a dedicated Cover Picker supporting photo uploads, OKLCH gradients, solid colors, and cover removal.
- **Page Management Actions (Move to Trash / Rename / Duplicate):** Added long-press context menus on workspace tree items and an editor overflow menu so users can rename, duplicate, or move pages to Trash cleanly.
- **Database Inline Cell Editing:** Restricted status cycling to `STATUS`/`SELECT` columns with localized labels and added a clean inline value editor dialog for text, date, number, and URL cells.
- **Regression Test Suite:** Added unit and real-network E2E tests covering `SkaldaLocalizedContextWrapper` `ContextWrapper` chain preservation, missing `asset:` cover fallback, Windows `v0.4.0-beta.2` JSON parity (`ShareInvite`, `PresenceUpdate`, dual `chunkHashes`/`chunks`), 5 s / 13 s heartbeat & auto-reconnect, synchronous `KICK_REVOKE` cleanup, CRDT LWW convergence, P2P section-scope authorization, 64-bit WebSocket frame overflow guarding, and WAL sidecar cleanup on backup restore.

### Fixed
- **Rapid Typing Stability & Performance:** Eliminated character dropping/scrambling during fast typing by guarding `BlockRowItem` and title synchronization against stale echoes, moving block persistence off the Main thread, and debouncing Ed25519 revision signing.
- **Preserved User-Edited Starter Blocks:** Protected edited or checked starter page blocks from being overwritten on cold start or live language switching, and stripped `starter_slot` metadata on edit.
- **WAL-Safe `.skalda.zip` Backup Restore:** Safely closes the active `WorkspaceDatabase` and `CrdtWorkspaceBridge`, removes stale `-wal`/`-shm` sidecars, replaces vault files with copy fallback, reopens the database cleanly, and closes SQLite on Activity teardown.
- **P2P Reliability, Security & CRDT Convergence:**
  - Handled `KICK_REVOKE` synchronously before `onConnectionDisconnected` so kicked peers immediately purge remote pages and never spin up auto-reconnect loops.
  - Added LWW clock registers for `PAGE_META_UPDATE` and materialized remote SQLite mutations from converged CRDT state so concurrent metadata edits converge and stale `BLOCK_INSERT` ops never resurrect deleted blocks.
  - Enforced active-session and section-subtree authorization across `CHUNK_MANIFEST_REQUEST`, `CHUNK_DATA_REQUEST`, `CRDT_SNAPSHOT_REQUEST`, `SECTION_FORK_REQUEST`, and `CRDT_OPERATIONS`.
  - Decoupled the 13 s heartbeat Pong watchdog from outbound blocking Ping writes; moved `P2PConnection.close()` and disconnect I/O off the Main thread; fixed CameraX `unbindAll()`, `P2PForegroundService` `START_NOT_STICKY` cleanup, NSD `resolveService` serialization, multicast IGMP re-join on interface transitions, offline-LAN `ConnectivityManager` tracking, overlay-VPN direct IP fallback, `RawWebSocketFraming` 64-bit length overflow guard, single-page share scope (`includeSubpages`), localized fork progress stages, and missing-extension preservation during chunk sync.
  - Wired CRDT `BLOCK_MOVE`, comment, and database cell replication plus persistent S Pen `SKETCH` strokes and clean `/` slash-command block conversion.
- **One UI 9.5 Layout & Visual Polish:**
  - Preserved active tab, navigation destination, and sidebar state across rotation and locale switches via `rememberSaveable`.
  - Made the collapsed landscape sidebar rail scrollable so all buttons keep full `48 dp` touch targets with zero clipping.
  - Expanded and enabled scrolling on `QuickAppearanceBottomSheet`, `QrPairingBottomSheet`, `SharePageBottomSheet`, and the Portrait `"Open Tabs"` sheet (with active-tab highlight, ellipsized titles, and safe icon/database labels).
  - Fixed `TabletIndexCardStrip` full-width bottom contact occlusion shadows and unoccluded lateral overlap shadows via `drawWithContent`.
  - Fixed `SettingsScreen`, `Insert block`, and `Version History` bottom navigation-bar insets, symmetric `44×48 dp` editor toolbar icon centering, async `inSampleSize` bitmap decoding, reactive `BlockType.IMAGE` updates on P2P download, and R8 keep rules for `AssetChunkEntry`.

## [0.2.4-pre-alpha.1] - 2026-12-16

### Changed
- **Zero-Duplicate Adaptive Navigation (Smartphone vs. Tablet / Fold / DeX):**
  - **Smartphone (`< 600 dp`):** Streamlined the floating `OneUiGlassyBottomBar` to strictly 4 thumb-zone actions (`Menu`, `Search`, central `+` with long-press *New Page / New Database* menu, and `Nearby / P2P` with an active green connection dot). Cleaned up the Modal Drawer with a single Quick New Database button in the profile card and a 3-button tonal footer (`Trash`, `Appearance` quick theme/palette sheet, `Settings`), eliminating all duplicated `Search` and `P2P` buttons.
  - **Tablet / Fold / Samsung DeX (`>= 600 dp`):** Completely hid the floating bottom capsule and introduced `ExpandedWorkspaceSidebar` — a monolithic collapsible 3-row One UI 9 sidebar (`292 dp` expanded ↔ `64 dp` rail, toggleable via button or `Ctrl+\`) with `Row 0` (`Collapse`, `Search`, `+`), `Row 1` (*Favorites*, *Pages*, *Shared over network*), and `Row 2` (`Profile`, `Nearby / P2P` with active green dot, `Trash`, `Settings`).
- **One UI 9 Index Card Stack («Картотека») on Tablet / DeX (`TabletIndexCardStrip`):** Replaced flat stock pill tabs with Skalda's physical 3-layer Index Card Stack inside a shared `WorkArea` container (`ΔX = 0 dp`): `ShadowReceiver` (`zIndex = 0f`) < `TabletIndexCardStrip` (`zIndex = 1f`, `16 dp` upper corners, `42 dp` visible header + `+24 dp` spine tail extending behind the sheet) < borderless opaque `ContentSheet` (`zIndex = 2f`). Dynamically switches `ContentSheet` `topStart` between `0 dp` (seamless monolithic card with Tab 0) and `20 dp` (revealing Tab 0's spine tail in the corner pocket with zero backdrop bleed).
- **True Floating Workspace (`ContentSheet`) & OKLCH Depth Hierarchy:** Widened `AdaptiveContrastEngine` lightness separation between `ShellBackdrop` (`OKLCH L ~ 0.138` Dark / `0.932` Light), recessed `inactiveTabSpine` (`L ~ 0.178` Dark / `0.964` Light), and `ContentSheet` (`L ~ 0.220` Dark / `1.000` Light), added soft downward ambient levitation shadow (`skaldaAmbientShadow`, `offsetY = 7 dp`, `blur = 24 dp`, zero bright perimeter borders), and floated Smartphone `ContentSheet` as a `24 dp` 4-corner One UI 9 squircle card below `statusBarsPadding()` (`ShellOuterGap = 12 dp` on Tablets/DeX).

### Fixed
- **Eliminated `"Untitled"` Fallback Leak Across All 12 Languages:** Created new pages with empty titles (matching Skalda Windows) so the editor displays the localized placeholder (`Без названия` in Russian) without pre-filled literal text, added `SkaldaLocaleManager.resolveDisplayTitle` across trees, tabs, search, trash, databases, and P2P cards, hardened `"system"` locale context wrapping, and normalized untouched legacy `"Untitled"` entries.
- **Fixed Truncated `"Сохранить копию"` Button in Remote P2P Banner:** Shortened `p2p_save_local_copy` across all 12 locales (`Сохранить копию`, `Save copy`, etc.) and balanced `RemotePageBanner` button padding so both `"Сохранить копию"` and `"Отключить"` render without ellipsis on compact phone widths.
- **Editor Bottom Scroll Clearance & Inset Consumption:** Added `WindowInsets.systemBars` consumption on floating shell containers and `112 dp` bottom scroll clearance above the compact floating capsule so `+ Add block or type /` and trailing document blocks always scroll cleanly above the bottom bar.
- **Regression Test Coverage:** Added `NavigationAndCardStackGeometryTest` and expanded `AdaptiveContrastEngineTest` and `LocalizationCompletenessTest`.

## [0.2.3-pre-alpha.1] - 2026-12-08

### Fixed
- **Eliminated `SHA256WITHECDSA for provider BC` P2P Host Crash on Android 9–16:** Removed all `BouncyCastleProvider` / `"BC"` JCA provider calls in `EphemeralTlsCertGenerator` in favor of a direct platform JCA `ContentSigner` (`Signature.getInstance("SHA256withECDSA")` and `CertificateFactory.getInstance("X.509")` via native `AndroidOpenSSL` / Conscrypt), hardened R8 rules, and added `NoBcProviderAndTlsServerTest`.
- **Live Wi-Fi / Hotspot / VPN Network Tracking (`LiveNetworkMonitor`):** Replaced static IP lookup with reactive `ConnectivityManager` callbacks and Wi-Fi/Hotspot state broadcasts; strictly filters out `tun*`, `ppp*`, `rmnet*`, `ccmni*`, `clat*`, loopback, and link-local (`169.254.*`), drops stale old Wi-Fi IPs immediately on network change, binds LAN sockets to active Wi-Fi `Network` when VPN is active, and displays clear localized hints instead of raw `EHOSTUNREACH`.
- **Single Non-Overlapping Editor Bottom Bar & Dynamic Status Bar:** Enforced strict mutual exclusion between the floating `OneUiGlassyBottomBar` (visible only when keyboard is closed, with full `navigationBarsPadding()` clearance) and the keyboard formatting toolbar (visible only when IME is open via `imePadding()`). Added dynamic `isAppearanceLightStatusBars` / `isAppearanceLightNavigationBars` switching and a protective upper status-bar gradient scrim on page covers.
- **Dark Theme Contrast & Readability Overhaul:** Replaced direct `isSystemInDarkTheme()` calls and unadapted M3 colors with `AdaptiveContrastEngine.buildThemeTokens` (`LocalSkaldaPalette`), ensuring clearly separated Dark surfaces (`#0B0D11`-class canvas, elevated squircle islands, distinct tonal buttons/chips) and WCAG 2.1 AA `>= 4.5:1` text contrast across all presets in both Dark and Light modes.
- **100% Real 12-Language Live Localization:** Extracted all UI strings across `:app` and `:feature-*` into `strings.xml` across all 12 locales (`en`, `ru`, `ar`, `de`, `es`, `fr`, `it`, `ja`, `ko`, `pt-rBR`, `tr`, `zh-rCN`), persisted `settings.json`, added Android 13–16 `locales_config.xml` + `SkaldaLocaleManager` live context switching (including live translation of untouched starter pages), and added static hardcoded-text enforcement in `LocalizationCompletenessTest`.

### Changed
- **Human 2-Tap "Share & Nearby" UX:** Replaced technical host/port/`Section Page ID` controls with Auto-Ready background hosting, dual Android NSD + Windows-compatible multicast mDNS discovery, a 2-step flow (*1. What to share* -> *2. Nearby devices* in 1 tap via `SHARE_INVITE`), a unified QR pairing & scanner sheet, Quick Share export, and a collapsed enterprise IP accordion requiring no `Section Page ID`.

## [0.2.2-pre-alpha.1] - 2026-12-08

### Fixed
- **Release APK SQLite Cold-Start Crash:** Replaced `execSQL(...)` calls for row-returning `PRAGMA` statements (`journal_mode`, `busy_timeout`, `wal_checkpoint`, etc.) in `AndroidSqliteDriver` with `enableWriteAheadLogging()`, `setForeignKeyConstraintsEnabled(true)`, and `rawQuery(...).use { it.moveToFirst() }`, backed by `SqlitePragmaRegressionTest`.
- **Android 16 Foreground Service Compatibility:** Switched `P2PForegroundService` from `connectedDevice` to `dataSync` (`FOREGROUND_SERVICE_DATA_SYNC`) to prevent API 36 `SecurityException` on start.
- **Cold-Start Keystore Resilience & R8 Rules:** Added safe recovery/fallback in `KeystoreSecretProtector` and hardened `proguard-rules.pro` for `io.requery`, `kotlinx.serialization`, BouncyCastle, ZXing, CameraX, SMBJ, and Glance widgets.

### Added
- **100% Wire-Compatible LAN P2P with Windows `v0.2.2-alpha.1`:**
  - Raw RFC 6455 WebSocket over TLS 1.2/1.3 (`P2PTransportHost`, `P2PPeerClient`, `P2PConnection`) with ephemeral ECDSA P-256 certificate thumbprint binding and exact Windows Ed25519 handshake transcripts.
  - Full RGA `CrdtDocumentEngine`, `P2PCoordinator` (including `pendingOutgoingSessions` barrier so initial CRDT snapshots are never dropped), `CrdtWorkspaceBridge` (including `SetPageMeta` for title/icon/cover and remote `RevisionEntry` attribution), and `P2PChunkSyncService` (64 KB SHA-256 verified chunks).
  - Local `ProfileStore` (`profiles.json`) immediately generating Ed25519 keys and unlocking P2P without restart; Share dialog uses real `pages.title` with inline sign-in.
  - Active LAN endpoint discovery (Hotspot / Wi-Fi / Ethernet), `skalda-p2p://` QR generator & CameraX + ZXing QR scanner, and Android Quick Share (`.skalda.zip` / `.md` via `FileProvider` + Sharesheet).
  - Dedicated **"Shared over network"** sidebar section grouped by host, One UI 9 remote page banner, strict Read-Only editor enforcement, live Presence avatar stack + participants sheet + smooth scroll-to-block + active block highlight, and **"Save copy to my vault"** (`P2PForkService`).
- **One UI 9 & Android 16 UI Polish:** Top tab strip on tablets/DeX with network icon on remote tabs, mobile tab switcher sheet, real Undo/Redo stack, scroll-driven collapsible headers, full Edge-to-Edge `WindowInsets` / `imePadding`, and 12-language localization coverage.
- **Real-Network E2E Suite:** Added `P2PRealNetworkE2ETests` (6 two-node scenarios over real TCP/TLS/WebSocket sockets and real SQLite databases, zero mocks).

## [0.2.0-pre-alpha.1]
- Initial pre-alpha release for Android 16 / One UI 9.
