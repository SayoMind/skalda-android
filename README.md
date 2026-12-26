# Skalda for Android

**Offline-first block workspace, 6-view databases, OKLCH themes, and LAN P2P collaboration — built for Samsung One UI 9 & Android 16 (API 36).**

> **Pre-Alpha Notice (`v0.2.3-pre-alpha.1`):** This is an early pre-alpha release. Keep regular `.skalda.zip` backups of your workspaces. Developed with AI assistance.

Companion mobile client to the canonical Windows desktop application: **[Skalda (Windows)](https://github.com/SayoMind/Skalda-Windows)**.

---

## Highlights

- **100% Data & Network Parity with Windows Skalda:**
  - Identical `skalda.db` SQLite + FTS5 schema (`PRAGMA user_version = 4`)
  - Hot `.skalda.zip` backup & restore with per-file SHA-256 verification
  - SMB2/SMB3 network share client with `.skalda.lock` safety
  - Full Markdown (`.md`) import & export
  - Wire-compatible LAN P2P (`_skalda-p2p._tcp.local`, Direct `IP:Port`, QR pairing, TLS + WebSocket + Ed25519 handshake, CRDT convergence, Live Presence, SHA-256 chunked asset sync)
- **Samsung One UI 9 & Android 16 (API 36):**
  - Collapsible expanded headers & bottom-anchored glassy navigation capsule (`RenderEffect` blur + solid fallback)
  - `AdaptiveContrastEngine` (WCAG 2.1 AA `>= 4.5:1` text, hue-preserving OKLCH adaptation) + procedural paper texture
  - Edge-to-Edge layout, Predictive Back, Adaptive Two-Pane Tablet / Foldable / Samsung DeX layout with keyboard shortcuts (`Ctrl+P`, `Ctrl+N`)
  - Stylus freehand handwriting & sketch block, BiometricPrompt unlock, Glance Home Screen Widget, `skalda://page/<id>` deep links, Intent Share Target, and 16 KB page-size native alignment
  - **12 Languages:** `en`, `ru`, `ar` (RTL), `de`, `es`, `fr`, `it`, `ja`, `ko`, `pt-BR`, `tr`, `zh-CN`

See [FEATURES.md](FEATURES.md) for the complete parity matrix and [DESIGN_SYSTEM_ANDROID.md](DESIGN_SYSTEM_ANDROID.md) for UI guidelines.

---

## Build & Verify

```bash
./gradlew testDebugUnitTest
./gradlew assembleRelease
```

Licensed under the [MIT License](LICENSE). See [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) for dependency attributions.
