# Skalda Android — Progress Log (`PROGRESS.md`)

## 2027-01-01 — `v1.0.0-beta.1` Native Rust Core + Canonical B5 UI (`versionCode = 100001`)

- **Native Rust Core (`rust/skalda-core`, `:core-rust`):**
  - Installed Rust `1.101.0` (`stable-x86_64-pc-windows-gnu` host + `aarch64-linux-android`, `armv7-linux-androideabi`, `x86_64-linux-android`) and Android NDK `27.2.12479018`.
  - Ported core logic from Windows R3 into `rust/skalda-core` (`formula.rs`, `crdt.rs` with `yrs 0.24` & `snow 0.10`, `r3_model.rs`, `search.rs`, `aura.rs`, panic-safe JNI `lib.rs`).
  - Built stripped LTO `libskalda_core.so` for all 3 ABIs with `-Wl,-z,max-page-size=16384` (`arm64-v8a` `897.3 KB`, `armeabi-v7a` `598.7 KB`, `x86_64` `1076.1 KB`), verified `0x4000` ELF `LOAD` alignment via `llvm-readelf`.
  - Integrated `SkaldaRustBridge` into `MainActivity` (Aura L0 + startup log), `DatabaseScreen` (`FORMULA` evaluation), and `SettingsScreen` (live **Native Rust Core** version row).
- **Canonical B5 "Шторка-Картотека" UI (4A × One UI 9.5):**
  - Added `AuraMode` (`COVER` / `ACCENT` / `NEUTRAL`), `AmbientAuraBackdrop`, and `B5PullDownCoverDeck` with `4 dp` phone outer gap, `7 dp` tablet outer gap, uniform `5 dp` cover inset, 2-layer peek hint, spring drag gesture, bottom fade vignette, auto-tucking capsule, and default `54 dp` rail on `Medium`.
  - Updated all 12 `strings.xml` locales, `ConceptATokens.kt`, `NavigationAndCardStackSpecs.kt`, `docs/design/design-tokens.json`, `THIRD-PARTY-NOTICES.md`, and geometry/token tests.
- **Verification & Google Play Pre-Release:**
  - `.\gradlew.bat testDebugUnitTest assembleRelease bundleRelease --no-daemon`: **BUILD SUCCESSFUL** (all tests green including `LocalizationCompletenessTest`, `ConceptATokensTest`, `AdaptiveContrastEngineTest`, `SkaldaRustBridgeTest`).
  - Signed Release APK (`dist/Skalda-v1.0.0-beta.1-android.apk`, 53.32 MB) and AAB (`dist/Skalda-v1.0.0-beta.1-android.aab`, 29.88 MB) verified via `apksigner verify --verbose` (v2) and `zipalign -c -P 16 -v 4` (all 3 `libskalda_core.so` OK).
  - Live cold-start on `emulator-5554` (`Medium_Phone_API_37.0`): `PID=4561`, 0 crashes, `nativeloader: Load .../lib/x86_64/libskalda_core.so ...: ok`. Visually verified Main B5, 2-layer peek hint, opened B5 Cover Deck (`Open Tabs (3)`), Modal Drawer, and Settings (`Skalda Rust Core v1.0.0-beta.1 (yrs 0.24, noise-xx)` + `Backdrop Aura (L0)`).

## 2026-12-26 — `v0.2.6-pre-alpha.3` Final Pre-Release (`versionCode = 20603`)

- **Release Bump & Packaging (JDK 21):**
  - Bumped `VERSION` and `app/build.gradle.kts` (`versionName = "0.2.6-pre-alpha.3"`, `versionCode = 20603`), updated `FEATURES.md`, and consolidated `CHANGELOG.md` covering the low-latency stylus engine with Stylus-Only mode & offline ML Kit HTR across all 12 languages, 2-/3-finger Undo/Redo gestures, 100% P2P/TLS/CRDT parity with Skalda Windows, 30 Concept A procedural covers, 8 curated OKLCH accents, and PII-redacted diagnostics log export.
  - `./gradlew testDebugUnitTest testReleaseUnitTest :app:assembleRelease` on JDK `21.0.12.1`: **94 tests across 22 suites, 0 failures**.
  - Built signed Release APK `dist/Skalda-v0.2.6-pre-alpha.3-android.apk` (53,119,043 bytes, SHA-256: `e8b91219f1fd82c869e3c102609eb3f7434ac3d8b2bfe5ad90b5b1b989676b97`) + `dist/SHA256SUMS.txt`.
  - Verified `apksigner verify --verbose` PASSED (APK Signature Scheme v2), `zipalign -c -P 16 4` PASSED (16 KB page-size aligned), and `aapt2 dump badging` (`versionCode='20603'`, `versionName='0.2.6-pre-alpha.3'`, `compileSdkVersion='36'`).
  - Verified live cold start and visual inspection of `dist/Skalda-v0.2.6-pre-alpha.3-android.apk` on `emulator-5554` (`Medium_Phone_API_37.0`): alive `PID=6472`, 0 fatal errors in `logcat`, visually confirmed Editor (`cover:fjord-mist`, unclipped responsive ink toolbar, floating bottom capsule), Modal Drawer, and Settings with zero clipping or navigation-bar overlap.

## 2026-12-26 — Stage 3: P2P/CRDT Parity Completion, 30 Covers Verification, DB/Backup Round-Trip & Stylus Reliability

- **P2P & CRDT Parity (`P2PTransport`, `P2PCoordinator`, `CrdtWorkspaceBridge`):**
  - Completed clean RFC 6455 WebSocket close handshake (`P2PConnection.closeGracefully` with peer Close echo wait before TLS teardown), explicit TLS/SNI failure logging (`skalda.p2p.local`), Concept A Presence palette parity (`#C78D37`–`#DB815D`), strict `IncludeSubpages=false` and authenticated peer author enforcement on incoming CRDT ops, and per-section asset authorization (`isAssetAuthorizedForSession`) blocking cross-section private asset access.
  - Added regression test covering sustained multi-cycle Ping/Pong heartbeat survival, clean close handshake, and private unshared asset rejection.
- **Visual, Database & Backup Parity (`ConceptACoversTest`, `DatabaseNumberFormat`, `MarkdownService`, `InkCanvasAndBlockUi`, `InkRecognitionSheets`):**
  - Verified all 30 Concept A covers (`cover:fjord-mist` .. `cover:studio-grid`) match Windows IDs/categories and clear WCAG AA (`>= 4.5:1`) contrast on top-band inks and cover action pills.
  - Ported Windows cross-locale `DatabaseNumberFormat` (`12,5`, `50%` → `0.5`, NBSP/currency stripping) and `Count` calculation formatting into `:core-database` (`FormulaEngine`) and `DatabaseScreen`.
  - Preserved `cover:*` (YAML frontmatter) and `"ink"` blocks (`asset:<sha256>` preview + strokes + recognized text) across both `.skalda.zip` backup/restore and Markdown export/import round-trips.
  - Fixed `InlineInkBlockView` responsive toolbar using `Modifier.onSizeChanged` (compact icon mode + 2-row wrap `< 300 dp`) so the ink color circle never clips on phones or narrow tablet split panes, removed duplicate language pills in the `Aa` recognition sheet, and cleaned up remaining brand-specific stylus mentions.
- **Reliability & Stylus Ergonomics (`SkaldaDiagnosticsLog`, `SettingsStore`, `StylusPreferencesStore`, `MultiFingerTapDetector`, `proguard-rules.pro`):**
  - Added bounded PII-redacted ring-buffer diagnostic log (`SkaldaDiagnosticsLog` wired to `SkaldaP2P`, `SkaldaInk`, `SkaldaPrefs`, `SkaldaApp`) with **Settings → About → Share logs** (`FileProvider` export).
  - Added corrupt-file backup (`.corrupt.<ts>.bak`) and silent fallback to defaults in both `SettingsStore` and `StylusPreferencesStore` (`ReplaceFileCorruptionHandler`).
  - Added **2-finger tap Undo / 3-finger tap Redo** (`MultiFingerTapDetector` in `LowLatencyInkView`, works in Stylus-Only mode without stray marks, toggle in **Settings → Stylus & Handwriting**) and a quiet dismissible ML Kit offline model download banner on first opening a handwriting block/canvas, localized across all 12 languages.
  - Hardened `app/proguard-rules.pro` keep rules for ML Kit Digital Ink, `kotlinx.serialization`, `InkDocument`/`InkStroke`, and P2P models.
- **Verification (JDK 21 + Signed Release APK on `emulator-5554` Phone & Tablet `1600×2560`):**
  - `./gradlew :app:assembleRelease testReleaseUnitTest testDebugUnitTest`: **94 tests across 22 suites, 0 failures** (`LocalizationCompletenessTest` & `BrandHygieneTest` passed).
  - Signed Release APK saved to `dist/Skalda-v0.2.6-pre-alpha.1-stage3-android.apk` + `dist/SHA256SUMS.txt`: `apksigner verify --verbose` PASSED (v2), `zipalign -c -P 16` PASSED (16 KB aligned).
  - Live Release APK verification on `emulator-5554` (Phone `1080×2400` + Tablet `1600×2560` portrait/landscape + `wm size reset` back to `1080×2400`): cold start (`PID=6160`, 0 fatal logcat errors), visually inspected `cover:fjord-mist`, `Tab 0` `ΔX = 0`, collapsed/expanded sidebar with zero orphan buttons, unclipped inline ink toolbar & color circle, duplicate-free `Aa` sheet with live ML Kit recognition (`При`), and Settings (`Share logs` + `2- & 3-finger tap Undo / Redo`).

## 2026-12-25 — P0 Stylus Ink Persistence, ML Kit Digital Ink Diagnostics & Concept A Polish

- **P0 Fix #1 — Eliminated Disappearing Handwriting Strokes:**
  - Disabled `scratchOutEnabled` by default (`StylusSettings`, `StylusPreferencesStore`, `LowLatencyInkView`) and tightened `InkGeometryEngine.detectScratchOutTargets` to require 5+ wide horizontal reversals (`>= max(28f, 28% width)`), dense path length (`>= 4.2x width`), `>= 3` true polyline segment crossings, and a `1200 ms` fresh-stroke guard so Russian cursive loops never erase text.
  - Added monotonic `InkDocument.revision`, `InkDocumentStateGuard`, and `MainActivity`'s `liveInkDocuments` / `latestInkRevisions` cache so asynchronous SQLite / Compose Flow emissions and background PNG/FTS jobs never clobber freshly drawn strokes.
  - Hardened `LowLatencyInkView` with `activePointerId` multi-touch tracking (stylus priority even when palm lands first, palm ignored while stylus draws, immediate `requestDisallowInterceptTouchEvent(true)`, commit-on-`ACTION_CANCEL` for accumulated strokes) and protected `LiveInkToTextStrip` from clearing strokes on error/missing model or clearing strokes drawn during recognition.
- **P0 Fix #2 — Restored ML Kit Digital Ink Recognition, R8 Rules & Transparent Diagnostics:**
  - Fixed `InlineInkBlockView` → `PageEditorScreen` so `Aa` always passes live `localDoc.strokes` directly instead of stale `block.propsJson`.
  - Added explicit `RecognitionStatus` (`SUCCESS`, `EMPTY_CANVAS`, `MODEL_NOT_DOWNLOADED`, `MODEL_DOWNLOAD_FAILED`, `NO_TEXT_RECOGNIZED`, `RECOGNITION_ERROR`), `SkaldaInk` Logcat diagnostics, whole-canvas segmentation fallback, monotonic positive timestamp sanitization, and removed silent exception swallowing in `MlKitHandwritingRecognizer`.
  - Expanded `app/proguard-rules.pro` keep rules for `com.google.mlkit.common.**`, `com.google.mlkit.vision.common.**`, `com.google.android.gms.tasks.**`, `com.google.firebase.components.**`, and `com.skalda.feature.editor.ink.**`.
  - Upgraded `InkRecognitionPreviewSheet` with quick `Русский`/`English` language switcher, live in-sheet model download progress (without closing the sheet), automatic recognition immediately after download, and clear error/retry states.
- **UI/UX Polish & Skalda-Windows Parity:**
  - Ported all 30 curated Concept A procedural covers (`ConceptACovers.kt`, 4 categories, `cover:fjord-mist` default welcome cover) with seamless active `Tab 0` top-edge continuation and `topStart = 0.dp` shadow alignment.
  - Upgraded `InlineInkBlockView` header into a full concentric toolbar (`Stylus-Only`, `Pen`, `Eraser`, `Color & Width` popover, `Undo`/`Redo`, `Aa`, `Expand`).
  - Wired `__title__` live P2P Presence highlight & badge in `PageEditorScreen`, wired `onNewInkPage` in `ExpandedWorkspaceSidebar`, and replaced all brand-specific stylus mentions across all 12 `strings.xml` locales (plus starter-block migration).
- **Verification (JDK 21 + Signed Release APK on `emulator-5554` Phone & Tablet):**
  - `./gradlew testReleaseUnitTest testDebugUnitTest :app:assembleRelease`: **74 tests across 18 suites, 0 failures**.
  - `apksigner verify --verbose` PASSED (v2), `zipalign -c -P 16` PASSED (16 KB aligned); saved to `dist/Skalda-v0.2.6-pre-alpha.1-stylus-android.apk`.
  - Live Release APK verification on `emulator-5554` (Phone + `1600×2560` Tablet landscape, Dark & Light, `ru-RU` & `en-US`): cold start (`PID=3787`, 0 fatal logcat errors), Stylus-Only rejected finger input (0 marks), 8 drawn strokes survived 5+ seconds + theme/layout switches with 0 losses, `Aa` received `rawStrokes=8` in `SkaldaInk` logcat, downloaded Russian ML Kit model in-sheet (`3.2 s`), and auto-recognized `При` (`[При, при, ПРИ]`).

## 2026-12-25 — Low-Latency Stylus Engine, Stylus-Only Mode & On-Device Offline HTR

- **Data Model, Two Full Modes & Windows/P2P Compatibility:**
  - Added `InkModels.kt` (`InkDocument`, `InkStroke`, `InkPoint` with `pressure`/`tilt`/`timestampMs`, `InkTool`: `FOUNTAIN_PEN`, `BALLPOINT`, `PENCIL`, `HIGHLIGHTER`, `InkPaperTemplate`: `BLANK`/`RULED`/`DOT_GRID`/`SQUARED_GRID`/`CORNELL`, `InkColorRole`, `StylusSettings`, `InkDocumentSerializer` with legacy `SKETCH` compatibility) and `BlockType.INK`.
  - Added `InkPreviewRenderer` generating transparent-background PNG previews stored as content-addressed `asset:<sha256>` + `"hash"` so `P2PChunkSyncService` and Skalda Windows sync and display handwritten notes without breaking SQLite schema v4.
  - Added **Mode A (Fullscreen Ink Canvas Page)** (`createInkPage`, `InkCanvasScreen` with auto-expanding vertical paper, 2-finger pinch-zoom `0.5x–3.0x` + pan, collapsible Concept A floating stylus capsule) and **Mode B (Embedded Ink Field)** (`InlineInkBlockView` via `/ink`, `/draw`, `/рукопись`, `/рисунок`, keyboard bar, DB rows, plus `InkLibraryPickerSheet` copy/reference insertion, drag-to-resize, auto-grow, Smart Stylus Start, and instant fullscreen expansion).
- **Hardware Low-Latency Stylus Engine & Ironclad Stylus-Only Mode:**
  - Implemented `StylusInputFilter` & `LowLatencyInkView` reading full `MotionEvent` `historySize` (`getHistoricalX/Y/Pressure/Tilt/EventTime`) + `androidx.input:input-motionprediction` (`MotionEventPredictor`), `TOOL_TYPE_ERASER`, `BUTTON_STYLUS_PRIMARY` (Eraser/Lasso), `ACTION_HOVER_MOVE` cursor ring, Stroke & Point erasers, Lasso selection/move/recolor/duplicate/to-text, Hold-to-Snap shapes (`LINE`, `ARROW`, `RECTANGLE`, `ELLIPSE`), and Scratch-out zigzag erase.
  - Persisted `StylusSettings` atomically via Jetpack DataStore (`StylusPreferencesStore`) + `SettingsStore`, with 1-tap pinned `Stylus / Touch` toggle on the floating toolbar and in Settings.
  - Implemented `InkColorPalette` adapting primary ink automatically between warm graphite (`#241E1A`) on light paper and warm ivory (`#EDE6DC`) on dark paper, plus curated Concept A swatches.
- **On-Device Offline Handwriting Recognition (All 12 App Languages, Russian Cursive Focus):**
  - Integrated `com.google.mlkit:digital-ink-recognition:19.0.0` (16 KB aligned) behind `HandwritingRecognizer` / `RawInkBackend` with `InkLanguageRegistry` mapping all 12 Skalda locales and a full Offline Language Model Manager in Settings and the Ink Toolbar.
  - Built `InkSegmentationPipeline`: filters highlighters/underlines/frames, clusters & deskews slanted lines (±12°), attaches delayed diacritics (`ё`/`й`/`i`/`t`) by spatial proximity, orders words left-to-right while preserving intra-word `timestampMs`, detects leading structural markers (`□`/`☑` → TODO, `-`/`•` → BULLETED, large title → H2), passes `WritingArea` + rolling `preContext`, assists mixed RU+EN/digits, cleans punctuation, and builds Top-3 interactive word candidate chips (`InkRecognitionPreviewSheet` + `LiveInkToTextStrip` + background FTS5 `recognizedText` indexing).
- **12-Language Localization & Verification:**
  - Added 70 localized string keys across all 12 `core-designsystem/src/main/res/values*/strings.xml` files.
  - `./gradlew testReleaseUnitTest testDebugUnitTest :app:assembleRelease` (JDK 21): **71 tests across 18 suites, 0 failures**.
  - Signed Release APK `dist/Skalda-v0.2.6-pre-alpha.1-stylus-android.apk`: `apksigner verify --verbose` PASSED (v2 signature), `zipalign -c -P 16` PASSED (16 KB page-size aligned).
  - Live `emulator-5554` (`Medium_Phone_API_37.0`) verification: cold start passed (`PID=9877`, 0 fatal logcat errors); confirmed Stylus-Only rejects `input touchscreen swipe` (0 strokes) while toggling Touch draws crisp strokes; visually inspected Light & Dark Mode A Ink Page (adaptive ink graphite↔ivory), Mode B Embedded Ink Field, `/` Slash Menu, `Аа` Recognition Preview Sheet, and `Settings → Stylus & Handwriting` with all 12 offline languages.

## 2026-12-25 — `v0.2.6-pre-alpha.1` (K2B Icon Pack + Concept A One UI 9.5)

- **K2B Adaptive Icon & Monochrome Assets:**
  - Ported finalized `K2B` ("Clean Two-Tier Deck") Adaptive Icon layers (`viewportWidth="108"`, `viewportHeight="108"`, scale `0.84375`) for all 6 skins (`paper`, `walnut`, `cranberry`, `ochre`, `moss`, `slate`) in `app/src/main/res/drawable/` and `app/src/main/res/mipmap-anydpi-v26/`.
  - Added unified `evenOdd` Android 13+ Material You `ic_launcher_monochrome.xml` and antialiased `mdpi`–`xxxhdpi` raster fallbacks for the default Warm Paper skin.
  - Added live Compose `SkaldaAppIcon` (`SkaldaSquircleShape`) in `:core-designsystem`, wired into Settings → About, Settings → Appearance (`AppIconColorCard`), and the Compact Workspace Drawer.
- **Safe Launcher Alias Switching (`AppIconManager`):**
  - Kept `MainActivity` permanently `android:enabled="true"` and `android:exported="true"` (without `CATEGORY_LAUNCHER`) and registered 6 `<activity-alias>` launcher entries (`SkaldaLauncherPaper` enabled by default).
  - Implemented `AppIconManager` to always enable the target alias (`COMPONENT_ENABLED_STATE_ENABLED`, `DONT_KILL_APP`) before disabling the remaining aliases, persisted in `AppSettings.appIcon` (`settings.json`).
  - Added JVM unit tests (`AppIconManagerTest`, `SkaldaAppIconTest`) covering key mapping, fallback to `paper`, and strict enable-before-disable ordering.
- **12-Language Localization:**
  - Added 14 localized keys (`settings_app_icon_title`, `settings_app_icon_hint`, and full + short labels for all 6 icon colors) across all 12 `core-designsystem/src/main/res/values*/strings.xml` files.
- **Verification & Release Build:**
  - `./gradlew testReleaseUnitTest testDebugUnitTest assembleRelease` (JDK 21): **57 tests across 14 suites, 0 failures**.
  - Signed Release APK `dist/Skalda-v0.2.6-pre-alpha.1-android.apk`: `apksigner verify --verbose` PASSED (v2 signature), `zipalign -c -P 16` PASSED (16 KB page-size aligned).
  - Live `emulator-5554` (`Medium_Phone_API_37.0`) verification: cold start passed (`PID=7862`, 0 fatal logcat errors), visual inspection of Dark & Light Settings icon picker card + About row + Drawer + Home dock adaptive icon passed with zero clipping, alias switch `paper -> walnut -> paper` confirmed via `cmd package query-activities` & `dumpsys package` (strictly 1 active alias at all times), and repeated cold start passed cleanly (`PID=8525`, 0 fatal errors).
