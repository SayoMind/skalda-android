# Changelog

All notable changes to **Skalda for Android** are documented in this file.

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
