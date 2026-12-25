# Skalda Android — Progress Log (`PROGRESS.md`)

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
