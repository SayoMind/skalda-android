# Changelog

All notable changes to **Skalda for Android** are documented in this file.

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
