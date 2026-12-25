# Skalda Android — Feature Parity Matrix (`FEATURES.md`)

> **Windows Baseline:** `skalda` (`v0.4.0-beta.2`, UI fixes `5776b3e`)
> **Android Target:** `v0.2.6-pre-alpha.1` (One UI 9.5 + Android 16 / API 36)
>
> **Status Legend:**
> - `[ ]` Not started
> - `[~]` In progress
> - `[x]` Ported and covered by automated tests
> - `[A]` Adapted for mobile OS (with brief explanation)
>
> **Strict Rule:** At release time, zero placeholder screens, zero "Coming soon" stubs, and zero `TODO`s are permitted. Every feature below must be functional and verified.

---

## 1. Core, SQLite + FTS5, Profiles & Ed25519 Keys

| ID | Feature | Windows Reference | Status | Notes / Mobile Adaptation |
|---|---|---|---|---|
| CORE-01 | SQLite (`skalda.db`) schema v1–v4 compatibility (`blocks`, `pages`, `db_*`, `links`, `assets`, `snapshots`, `search`, `comment_*`, `revisions`) | `Skalda.Core/Storage/Migrations.cs` | `[x]` | 100% identical SQLite schema & `PRAGMA user_version = 4` |
| CORE-02 | WAL mode, `foreign_keys=ON`, `16 KB` page-size native SQLite compatibility | `Skalda.Core/Storage/Vault.cs` | `[x]` | `sqlite-android` 3.49.0 with WAL + FTS5 + 16 KB alignment |
| CORE-03 | FTS5 full-text search (`unicode61 remove_diacritics 2`) + snippets + trash search | `Skalda.Core/Search/` | `[x]` | Verified by `SchemaAndWorkspaceTest` |
| CORE-04 | Fractional-index block ordering (`sort_key`) | `Skalda.Core/Ordering/` | `[x]` | `FractionalIndex.between` |
| CORE-05 | Content-addressed asset store (`assets/<ab>/<sha256>.ext`) + chunking | `Skalda.Core/Assets/` | `[x]` | `AssetStore` with 64 KB SHA-256 chunks |
| CORE-06 | Isolated user profiles (`profiles.json`, `ProfileVaultRouter`) | `Skalda.Core/Identity/` | `[x]` | `UserProfile` + `KeystoreSecretProtector` |
| CORE-07 | Ed25519 keypair generation & RFC 8032 signing/verification | `Skalda.Core/Identity/Ed25519.cs` | `[x]` | Verified against RFC 8032 vectors in `Ed25519EngineTest` |

---

## 2. Authentication & Security

| ID | Feature | Windows Reference | Status | Notes / Mobile Adaptation |
|---|---|---|---|---|
| AUTH-01 | Local profile password / PIN protection (PBKDF2-SHA256) with inline error validation | `Skalda.Core/Identity/` | `[x]` | `PasswordHasher` verified by unit test |
| AUTH-02 | Biometric unlock (fingerprint / face) | — | `[A]` | Android `BiometricPrompt` wrapping Keystore-backed profile unlock |
| AUTH-03 | Enterprise domain / SMB credentials (`DOMAIN\user`, password never stored in plaintext) | `Skalda.Core/Identity/` | `[x]` | `SmbConnectionConfig` + `UserProfile.domainAccount` |

---

## 3. Session Restore, Navigation & Tabs

| ID | Feature | Windows Reference | Status | Notes / Mobile Adaptation |
|---|---|---|---|---|
| NAV-01 | Session restore (`session.json`: open tabs, active tab, expanded tree nodes, DB view, scroll position) | `Skalda.Core/Session/` | `[x]` | `SessionStateStore` |
| NAV-02 | Multi-tab workspace + Index Card Stack («Картотека») | `MainWindow` / `PageTabViewModel` | `[A]` | One UI 9 Index Card Stack (`TabletIndexCardStrip`, `+24 dp` spine tail, `0 px` seam, `topStart = 0/20 dp`) on tablets/DeX; drawer tab switcher on phones |
| NAV-03 | Hierarchical sidebar tree + Zero-duplicate adaptive navigation | `SidebarViewModel` | `[A]` | Compact: 4-action bottom capsule (`Menu`, `Search`, `+`, `P2P`) + 3-action drawer footer (`Trash`, `Appearance`, `Settings`); Expanded: monolithic collapsible `Row 0/1/2` sidebar (`292 dp ↔ 64 dp`), verified by `NavigationAndCardStackGeometryTest` |
| NAV-04 | Trash (soft delete, filter, restore, purge, empty) | `Skalda.Core/History/` | `[x]` | `TrashScreen` + `WorkspaceDatabase` |
| NAV-05 | Global quick search (`Ctrl+P`/`Ctrl+K` & One UI bottom search bar) | `SearchOverlay` | `[x]` | `GlobalSearchScreen` with bottom search bar & FTS5 |

---

## 4. Block Editor

| ID | Feature | Windows Reference | Status | Notes / Mobile Adaptation |
|---|---|---|---|---|
| EDIT-01 | Core text & heading blocks (`paragraph`, `heading_1..3`, `quote`, `divider`, `toc`) | `Skalda.Core/Model/` | `[x]` | `PageEditorScreen` |
| EDIT-02 | Lists & interactive blocks (`bulleted`, `numbered`, `todo`, `toggle`, `toggle_heading_1..3`, `callout`) | `Skalda.Core/Model/` | `[x]` | `PageEditorScreen` |
| EDIT-03 | Rich text marks (`bold`, `italic`, `underline`, `strikethrough`, `code`, `color`, `bg`, `link`, `mention`, `date`, `equation`) | `RichText` | `[x]` | `RichTextSpan` & `RichTextMarks` |
| EDIT-04 | Media & layout blocks (`image`, `file`, `bookmark`, `table`, `table_row`, `column_list`, `column`, `synced_source`, `synced_ref`) | `Skalda.Core/Model/` | `[x]` | Photo Picker / SAF integration |
| EDIT-05 | Code blocks with syntax highlighting, copy button, and safe HTML/SVG preview | `Skalda.Core/CodeExecution/` | `[A]` | Safe copy & code block rendering without arbitrary shell execution |
| EDIT-06 | Block Drag-and-Drop reordering (`⋮⋮` handle / long press) | `BlockView` | `[x]` | Haptic feedback + block menu reorder |
| EDIT-07 | Slash commands (`/`) & `+` block inserter + One UI keyboard accessory formatting bar | `PageEditorViewModel` | `[x]` | `/` bottom sheet + keyboard accessory bar |
| EDIT-08 | Undo/Redo stack + debounced `AutoSaveCoordinator` | `Skalda.Core/Editing/`, `Saving/` | `[x]` | Undo/Redo actions in `PageEditorScreen` |
| EDIT-09 | Stylus / S Pen ink engine, strict Stylus-Only mode & on-device offline handwriting recognition | — | `[A]` | Low-latency `LowLatencyInkView` (`MotionEventPredictor` + full `historySize` + pressure/tilt/hover/side-button), ironclad Stylus-Only palm/finger rejection (DataStore persisted), Mode A Fullscreen Ink Canvas Page & Mode B Embedded `BlockType.INK` Field (resizable, auto-grow, saved ink library copy/ref, fullscreen expand), `InkPreviewRenderer` (`asset:<sha256>` transparent PNG for P2P/Windows), `InkSegmentationPipeline` + on-device ML Kit Digital Ink Recognition across all 12 app languages (deskew ±12°, delayed `ё`/`й` diacritics, `preContext`, Top-3 chips, Live Pen→Text, FTS5 `recognizedText` search) |

---

## 5. Databases (All 6 Views) & Formulas

| ID | Feature | Windows Reference | Status | Notes / Mobile Adaptation |
|---|---|---|---|---|
| DB-01 | Typed properties (`title`, `text`, `number`, `select`, `multi_select`, `status`, `date`, `checkbox`, `url`, `email`, `phone`, `files`, `relation`, `rollup`, `formula`, `created_time`, `last_edited_time`) | `Skalda.Core/Databases/` | `[x]` | `DbPropertyType` & `WorkspaceDatabase` |
| DB-02 | Notion-compatible Formula Engine (Lexer → Pratt Parser → AST → Interpreter) | `Skalda.Core/Formulas/` | `[x]` | `FormulaEngine` verified by `SchemaAndWorkspaceTest` |
| DB-03 | Filters (AND/OR trees), Sorts, Grouping, Aggregations/Calculations | `DatabaseService.Query` | `[x]` | `DatabaseScreen` filter/sort/group |
| DB-04 | View 1: Table view (adaptive columns, inline cell editing) | `DatabaseView` | `[x]` | `TableDbView` |
| DB-05 | View 2: Board / Kanban view (drag-and-drop cards between groups) | `DatabaseView` | `[x]` | `BoardDbView` |
| DB-06 | View 3: Calendar view (month/week grid by date property) | `DatabaseView` | `[x]` | `CalendarDbView` |
| DB-07 | View 4: Gallery view (cards with page cover/content preview) | `DatabaseView` | `[x]` | `GalleryDbView` |
| DB-08 | View 5: List view (compact rows with visible properties) | `DatabaseView` | `[x]` | `ListDbView` |
| DB-09 | View 6: Timeline view (horizontal Gantt-like bars by date range) | `DatabaseView` | `[x]` | `TimelineDbView` |
| DB-10 | Linked database views (`linked_view`) & Database templates (`db_templates`) | `DatabaseService` | `[x]` | Supported in schema & `DbView` |

---

## 6. Internal Links, Revisions & Comments

| ID | Feature | Windows Reference | Status | Notes / Mobile Adaptation |
|---|---|---|---|---|
| LINK-01 | Internal links (`[[`, `@`, `/link`, `skalda://page/<id>`) & `links` table | `PageLinks` | `[x]` | `skalda://page/<id>` deep link + `links` table |
| LINK-02 | Live auto-updating link titles/icons & Backlinks panel | `LiveMentions`, `Backlinks` | `[x]` | Backlinks chips in `PageEditorScreen` |
| REV-01 | Signed revision log (`revisions` table, `skalda-revision-v1`, 30s grouping) | `RevisionService` | `[x]` | Verified with Ed25519 signature in `SchemaAndWorkspaceTest` |
| REV-02 | Word-level LCS `TextDiff` & block/page version restore | `RevisionService`, `TextDiff` | `[x]` | Revision History sheet with Restore |
| CMT-01 | Page/block comments (`comment_threads`, `comments`, `comment_reactions`), `CommentAnchor.Rebase`, resolve/reopen | `CommentService` | `[x]` | Comments sheet + `WorkspaceDatabase` |

---

## 7. Markdown Import / Export & Backups

| ID | Feature | Windows Reference | Status | Notes / Mobile Adaptation |
|---|---|---|---|---|
| MD-01 | Markdown import (`.md` & folder trees, frontmatter, tables, callouts, wiki links, assets) | `Skalda.Core/Markdown/` | `[x]` | `MarkdownService.importMarkdown` + SAF integration |
| MD-02 | Markdown export (clean `.md` tree + `assets/`) | `MarkdownExportService` | `[x]` | `MarkdownService.exportPageMarkdown` / `exportTree` |
| STO-01 | Hot full backup & restore `.skalda.zip` (SQLite online backup + `assets/` + `manifest.json` + SHA-256 verification) | `StorageMigrationService` / `BackupService` | `[x]` | `VaultBackupService` verified with tamper detection test |
| STO-02 | SMB2/SMB3 network share client (connect by host/share/domain/credentials, probe, sync/import/export with `.skalda.lock` safety) | `Skalda.Core/Storage/Smb/` | `[x]` | `SmbVaultClient` (SMBJ, Apache-2.0) |

---

## 8. Appearance, OKLCH Themes & Paper Texture

| ID | Feature | Windows Reference | Status | Notes / Mobile Adaptation |
|---|---|---|---|---|
| THM-01 | OKLCH color space (`sRGB ⇄ OKLab ⇄ OKLCH`), Concept A tokens (`design-tokens.json`), 8 curated accents | `Skalda.Core/Theming/ConceptATokens.cs` | `[x]` | `ColorSpace` & `ConceptATokens` in `:core-designsystem`, verified by `ConceptATokensTest` |
| THM-02 | Light & Dark 6-level surface ladder + Floating `ContentSheet` depth, concentric radii & ambient shadow | `App.xaml` / `ThemeResolver` | `[x]` | Warm linen/espresso `ShellBackdrop` vs floating `ContentSheet` (`24 dp` phone / `20 dp` tablet) + `concentricInnerRadius` + `skaldaAmbientShadow`, verified by `AdaptiveContrastEngineTest` |
| THM-03 | `AdaptiveContrastEngine` (WCAG AA `>= 4.5:1` text, `>= 3.0:1` UI, `adaptCustomAccent`, `harmonizePageAccent`) | `AdaptiveContrastEngine.cs` | `[x]` | Verified by `AdaptiveContrastEngineTest` & `ConceptATokensTest` |
| THM-04 | Procedural `PaperTexture` overlay (off by default, `2.2%` Light / `1.8%` Dark cap) | `PaperTexture.cs` | `[x]` | `PaperTextureOverlay` |
| THM-05 | 12 Concept A paper tones (`pages.background` + `PageColors.adapt`) & covers (gradients, solid colors, photo + scrim) | `PageColors.cs`, `CoverPattern.cs` | `[x]` | `CoverWithSheetCap` & `PageEditorScreen` |
| THM-06 | Manual color picker (8 Concept A presets + HEX + RGB), full M3 control overrides & `DisableTransparency` matte mode | `ColorWheelView`, `AppearanceSettings` | `[x]` | `ManualColorPickerDialog`, `SkaldaSwitch`/`SkaldaCheckbox`/`SkaldaSlider`, & `OneUiGlassyBottomBar` |

---

## 9. LAN P2P Collaboration (Wire-Compatible with Windows)

| ID | Feature | Windows Reference | Status | Notes / Mobile Adaptation |
|---|---|---|---|---|
| P2P-01 | mDNS / DNS-SD discovery (`_skalda-p2p._tcp.local`, UDP 5353) + live network monitor | `MdnsPeerDiscovery.cs` | `[A]` | Dual `AndroidNsdDiscovery` + Windows-compatible multicast mDNS + reactive `LiveNetworkMonitor` (Wi-Fi/Hotspot/VPN `bindSocket`) |
| P2P-02 | Zero-config 2-tap Share & Nearby + QR pairing (`skalda-p2p://`) + VLAN IP accordion | `P2PCoordinator`, `P2PQrPayload` | `[A]` | Auto-Ready P2P host, 1-tap `SHARE_INVITE`, unified QR sheet & collapsed IP connect (no `Section Page ID` required) |
| P2P-03 | Raw RFC 6455 WebSocket over TLS (SNI `"Skalda-P2P"`, 5s/13s Ping/Pong heartbeat watchdog, auto-reconnect `2s→4s→8s` + mDNS fingerprint wakeup) + mutual Ed25519 challenge-response handshake | `P2PTransport.cs`, `P2PCoordinator.cs` | `[x]` | Platform `AndroidOpenSSL` / JCA ECDSA P-256 `ContentSigner` (zero `"BC"` provider dependency), verified by `NoBcProviderAndTlsServerTest` & `P2PRealNetworkE2ETests` |
| P2P-04 | Access control: bilateral `ShareInvite`/`ShareInviteAck`, case-insensitive 16/64-char fingerprints, `ReadOnly` / `Edit` roles, `Kick / Revoke`, session barrier | `SharePolicy`, `P2PCoordinator.cs` | `[x]` | Protocol-level `ReadOnly` rejection, case-insensitive approval & `Kick / Revoke` verified by `P2PRealNetworkE2ETests` |
| P2P-05 | Operational CRDT (`CrdtDocumentEngine`, `RgaTextBuffer`, `SetPageMeta`, `CrdtSnapshotRequest`/`CrdtSnapshotResponse`, `CrdtWorkspaceBridge`) | `Skalda.Core/P2P/Crdt/` | `[x]` | Bidirectional live sync + offline delta resync + `RevisionEntry` attribution verified by `P2PRealNetworkE2ETests` |
| P2P-06 | Live Presence (`deviceName` wire parity, avatar stack, active block outline + side stripe + `Name · Device` badge, 15s inactivity cleanup) | `PeerPresenceState` | `[x]` | `PageEditorScreen` via `AdaptiveContrastEngine` (`>= 4.5:1`) |
| P2P-07 | Bidirectional chunked asset/cover sync by SHA-256 (64 KB `chunkHashes` ↔ 256 KB `chunks`, reactive cover/media auto-fetch) + "Save copy to my vault" (`P2PForkService`) | `P2PChunkSyncService.cs`, `P2PForkService.cs` | `[x]` | Guest↔Host cover auto-download & full branch fork verified by `P2PRealNetworkE2ETests` |
| P2P-08 | Background P2P Foreground Service (`dataSync` API 36) + Android Quick Share (`FileProvider` + Sharesheet) | — | `[A]` | `P2PForegroundService` + `SharePageBottomSheet` Quick Share (`.skalda.zip` / `.md`) |
| P2P-09 | Dedicated "Shared over network" sidebar section + Remote page banner + strict Read-Only editor mode | `P2PViewModel.cs` | `[x]` | `WorkspaceSidebarContent` & `PageEditorScreen` |

---

## 10. Localization, Branding & Android 16 System Integrations

| ID | Feature | Windows Reference | Status | Notes / Mobile Adaptation |
|---|---|---|---|---|
| LOC-01 | All 12 languages (`en-US`, `ru-RU`, `ar-SA` RTL, `de-DE`, `es-ES`, `fr-FR`, `it-IT`, `ja-JP`, `ko-KR`, `pt-BR`, `tr-TR`, `zh-CN`) | `Localization/Strings/*.json` | `[x]` | 100% live Compose localization (`SkaldaLocaleManager` + `locales_config.xml` + `SettingsStore`), zero hardcoded UI text verified by `LocalizationCompletenessTest` |
| BRD-01 | Skalda `K2B` vector logo & Adaptive Icon (6 switchable color skins + monochrome themed icon) | `assets/branding/*.svg` | `[x]` | 6 `<activity-alias>` skins (`paper`, `walnut`, `cranberry`, `ochre`, `moss`, `slate`) via `AppIconManager`, `ic_launcher_monochrome`, `SkaldaAppIcon` Compose preview |
| A16-01 | Edge-to-Edge (`enableEdgeToEdge`) + `WindowInsets` + `imePadding` | — | `[A]` | Mandatory on Android 16 (`MainActivity`) |
| A16-02 | Adaptive layout (Phones, Foldables, Tablets, Samsung DeX / Desktop Windowing + keyboard shortcuts) | `AdaptiveLayoutManager` | `[A]` | `WindowSizeClass` two-pane/multi-window + `Ctrl+P`, `Ctrl+N` |
| A16-03 | Predictive Back gestures | — | `[A]` | `enableOnBackInvokedCallback="true"` + `BackHandler` |
| A16-04 | Glance Home Screen Widgets (Quick Note + Pinned Pages) | — | `[A]` | `SkaldaGlanceWidget` with One UI rounded styling |
| A16-05 | Intent Share Target (receive text/URLs/images into a chosen Skalda page) | — | `[A]` | `ACTION_SEND` + `skalda://page/<id>` deep link |
