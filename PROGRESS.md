# Skalda Android — Progress Log (`PROGRESS.md`)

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
