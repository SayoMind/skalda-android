# Skalda Android — Project Rules (`GEMINI.md`)

## 1. Stack & Architecture
- **Language & UI:** Kotlin 2.x + **Jetpack Compose** + Material 3 customized for **Samsung One UI 9**, built with Gradle Kotlin DSL (`.kts`).
- **SDK Targets:** `compileSdk = 36`, `targetSdk = 36` (Android 16), `minSdk = 29` (Android 10+).
- **16 KB Page Size:** All native libraries (including SQLite and cryptography) MUST be 16 KB page-size aligned for Android 16 compatibility.
- **Modular Structure:**
  - `:core-model` (pure Kotlin, zero Android deps)
  - `:core-crypto` (Ed25519 + Keystore/Biometric abstractions)
  - `:core-database` (SQLite + FTS5, 100% compatible with Windows `skalda.db` schema v4)
  - `:core-storage` (assets, `.skalda.zip` backup/restore, Markdown import/export, SMB2/SMB3 client)
  - `:core-p2p` (NSD/mDNS, direct `IP:Port`, TLS + WebSocket + Ed25519 handshake, CRDT, Presence, SHA-256 chunk sync)
  - `:core-designsystem` (OKLCH, `AdaptiveContrastEngine`, `PaperTexture`, One UI 9 components)
  - `:feature-workspace`, `:feature-editor`, `:feature-database`, `:feature-p2p`, `:feature-settings`, `:app`

## 2. Parity & Verification Discipline
- **Reference Source:** The canonical Windows `skalda` repository is the reference for SQLite schemas, JSON formats, OKLCH math, CRDT operations, and P2P wire protocol (`P2PMessage`).
- **Feature Matrix (`FEATURES.md`):** Update `FEATURES.md` after every completed module. Zero `TODO`s, zero placeholder screens, and zero "Coming soon" stubs are allowed.
- **Design Compliance (`DESIGN_SYSTEM_ANDROID.md`):** Consult `DESIGN_SYSTEM_ANDROID.md` before building or modifying any UI component. Never hardcode text/icon contrast colors; always route through `AdaptiveContrastEngine`.
- **12-Language Localization:** All user-visible strings must exist in all 12 Android `values*` resource qualifiers matching the Windows app (`en`, `ru`, `ar`, `de`, `es`, `fr`, `it`, `ja`, `ko`, `pt-rBR`, `tr`, `zh-rCN`), verified by `LocalizationCompletenessTest`.

## 3. Clean-Room, Legal & Brand Hygiene
- **Permissive Licenses Only:** `MIT`, `Apache-2.0`, `BSD-2-Clause`, `BSD-3-Clause`, `ISC`. Document every dependency in `THIRD-PARTY-NOTICES.md`.
- **Zero Forbidden References:** Never mention legacy project names, specific AI provider/model names, real corporate domains, local machine paths, or keystore secrets in code, resources, docs, or git history.
- **Keystore Security:** Release keystores and `keystore.properties` must NEVER be committed to git (stored in `%USERPROFILE%\.skalda-signing\`).

## 4. Verification Gate
After every stage:
```powershell
.\gradlew.bat testDebugUnitTest
.\gradlew.bat assembleRelease
```
At release, verify APK signature with `apksigner verify` and 16 KB alignment.
## Mandatory Release APK Cold-Start & Visual Verification (Device or AVD Emulator)

Перед публикацией любого Android-релиза, обновлением тега или заявлением о готовности сборки обязательно проверяется реальный холодный старт **и визуальный контроль** подписанного Release APK — зелёных юнит-тестов и `assembleRelease` недостаточно.

1. **Выбор цели (`adb devices`):**
   - Если подключено физическое устройство или уже запущен эмулятор (`emulator-5554` со статусом `device`), проверка выполняется на нём.
   - Если `adb devices` пуст, проверяется список доступных образов (`emulator -list-avds` из `$ANDROID_HOME` или стандартного каталога Android SDK) и запускается первый доступный AVD с флагами `-no-audio -no-boot-anim` с ожиданием `sys.boot_completed = 1`.
   - Пропуск этапа допустим **только** если `emulator -list-avds` вернул пустой список (это обязательно фиксируется в отчёте как ограничение среды).

2. **Протокол проверки холодного старта:**
   - Установить именно итоговый Release APK: `adb install -r <path-to-release-apk>`.
   - Очистить буфер логов (`adb logcat -c`) и остановить старый процесс (`adb shell am force-stop com.skalda.android`).
   - Запустить приложение через launcher intent (`adb shell monkey -p com.skalda.android -c android.intent.category.LAUNCHER 1`).
   - Выждать 6–8 секунд и проверить:
     - `adb shell pidof com.skalda.android` возвращает живой числовой PID;
     - `adb logcat -d -s AndroidRuntime:E libc:F DEBUG:F` не содержит `FATAL EXCEPTION`, нативных крашей и исключений Compose/SQLite/криптографии.

3. **Обязательный визуальный контроль и проверка локализации/бинарников:**
   - Снять скриншоты (`adb exec-out screencap -p`) и визуально осмотреть ключевые экраны (редактор, меню/сайдбар в портрете и ландшафте, нижние листы/панели, настройки, P2P) на отсутствие клиппинга, наложений на системную навигационную панель, перекосов иконок и битых отступов.
   - После изменений в `SkaldaLocaleManager`, `MainActivity` или ресурсах `strings.xml` проверяется смена локали (`en-US` / `ru-RU`) без краша `LocalActivityResultRegistryOwner` и без отката UI на хардкод.
   - Перед выкладкой APK проверяются `apksigner verify --verbose` и выравнивание `.so` под 16 KB page size.
   - После проверки удалить временные скриншоты и артефакты с устройства (`/sdcard/`) и из рабочей директории репозитория.
