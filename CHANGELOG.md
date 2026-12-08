# Changelog

All notable changes to **Skalda for Android** are documented in this file.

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
