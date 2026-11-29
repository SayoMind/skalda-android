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
- **Zero Forbidden References:** Never mention old project names (`Kerno`), specific AI provider/model names (`Claude`, etc.), real corporate domains, local machine paths, or keystore secrets in code, resources, docs, or git history.
- **Keystore Security:** Release keystores and `keystore.properties` must NEVER be committed to git (stored in `%USERPROFILE%\.skalda-signing\`).

## 4. Verification Gate
After every stage:
```powershell
.\gradlew.bat testDebugUnitTest
.\gradlew.bat assembleRelease
```
At release, verify APK signature with `apksigner verify` and 16 KB alignment.
