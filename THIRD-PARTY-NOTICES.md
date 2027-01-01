# Third-Party Notices

Skalda Android uses the following open-source libraries under permissive licenses:

| Library | License | Purpose |
|---|---|---|
| Kotlin Standard Library & Coroutines (`org.jetbrains.kotlin`, `org.jetbrains.kotlinx`) | Apache-2.0 | Language runtime, coroutines, JSON serialization |
| AndroidX Core, Activity, Lifecycle, Biometric, Security Crypto, Glance, DataStore, Input MotionPrediction (`androidx.*`) | Apache-2.0 | Android 16 system integration, biometrics, Keystore, FileProvider, Glance widgets, preferences persistence, low-latency stylus prediction |
| Google ML Kit Digital Ink Recognition (`com.google.mlkit:digital-ink-recognition`) | Apache-2.0 | On-device offline handwriting recognition across all supported app languages |
| AndroidX CameraX (`androidx.camera:camera-*`) | Apache-2.0 | Built-in QR code camera scanner for `skalda-p2p://` pairing |
| Jetpack Compose & Material 3 (`androidx.compose.*`) | Apache-2.0 | Native declarative UI & One UI 9 styling |
| Bouncy Castle (`org.bouncycastle:bcprov-jdk18on`, `bcpkix-jdk18on`) | MIT | Lightweight RFC 8032 Ed25519 signing & X.509 ASN.1 certificate builder (signed via Android platform JCA / Conscrypt) |
| SMBJ (`com.hierynomus:smbj`) | Apache-2.0 | SMB2/SMB3 network share client |
| Requery SQLite for Android (`com.github.requery:sqlite-android`) | Apache-2.0 | SQLite with FTS5, JSON1, WAL, and 16 KB page alignment |
| ZXing Core (`com.google.zxing:core`) | Apache-2.0 | QR code generation & camera decoding for LAN P2P pairing |
| Xerial SQLite JDBC (`org.xerial:sqlite-jdbc`) *(test only)* | Apache-2.0 | JVM unit & E2E testing of SQLite schema, FTS5, and P2P |
| JUnit 4 (`junit:junit`) *(test only)* | EPL-1.0 | Unit & E2E test runner |
| Rust `jni` (`0.21`) | MIT / Apache-2.0 | Safe JNI bindings for `libskalda_core.so` |
| Rust `serde` / `serde_json` (`1.x`) | MIT / Apache-2.0 | Cross-platform JSON serialization & Windows R3 `workspace.json` parsing |
| Rust `yrs` (`0.24`) | MIT | Yjs-compatible CRDT merge engine ported from Windows R3 |
| Rust `snow` (`0.10`) | Apache-2.0 / MIT | Noise XX cryptographic handshake support |
| Rust `base64` (`0.22`) | MIT / Apache-2.0 | CRDT state update transport encoding |
