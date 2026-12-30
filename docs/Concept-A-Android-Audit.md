# Concept A Android release audit

## Changes and regression coverage

Source locations refer to the Android modules. The three dated audit reports at the repository root describe the earlier build.

| Area | Changes | Source |
|---|---|---|
| Phone navigation | Keep the profile and gear together. Move tabs, handwriting, database, trash and appearance into the scrollable drawer. Hide the main action bar during drawer motion and fullscreen ink. Back closes the overlay. | WorkspaceTreeAndSearchUi.kt:158,195 · MainActivity.kt:2065,2161 · PageEditorScreen.kt:1064 |
| Editor | Keep Share and More visible, group lower priority actions in More, wrap the cover chooser and ink controls. | PageEditorScreen.kt:480,1284 · InkCanvasAndBlockUi.kt:577 · StylusFloatingToolbar.kt:247 |
| Theme | Sync the Windows JSON metrics and match cover edge shading, vignette and paper grain. Registry comparison found 30 identical IDs. Token tests check the eight accent pairs and sampled cover contrast. | design-tokens.json:11 · ConceptACovers.kt:333,471 · ConceptATokensTest.kt:79 · ConceptACoversTest.kt:40 |
| Editing and storage | Replace the Android-incompatible starter-property regex with JSON parsing. Drain queued primary writes and revision callbacks on pause, stop and disposal. Stop preview jobs before restoring. Use checked atomic replacements and back up corrupt stylus preferences. | MainActivity.kt:106,285,692,2660 · AndroidSqliteDriver.kt:48 · SessionStateStore.kt:21 · ProfileStore.kt:40 · StylusPreferencesStore.kt:47 |
| Backups | Check manifest coverage and database header before replacement. Stage previous files and roll back failed moves. Honor frontmatter titles, import numbered items and avoid duplicate ink transcripts. | VaultBackupService.kt:154 · MarkdownService.kt:54,91,135 |
| Handwriting | Reject older snapshots before the first local edit. Clear stale preview and recognized text on erase, reject late recognition merges and scale long previews. Keep five primary candidates, apply alternatives at the caret and remove handwriting from debug output. | InkGeometryAndGestures.kt:559 · MainActivity.kt:1031,1065,2657 · InkPreviewRenderer.kt:35 · InkSegmentationPipeline.kt:85,390,414,461,509 · MlKitHandwritingRecognizer.kt:212 · InkRecognitionSheets.kt:158,392,715 |
| Database | Wrap six view labels, fit default columns to the available width, restrict read-only actions, use option IDs, typed cell JSON and real calendar dates. Emit new row and ink changes. | DatabaseScreen.kt:45,108,155,209,391,593 · DatabaseCells.kt:16,41 · MainActivity.kt:1355 |
| CRDT | Preserve surrogate pairs through Windows utf16Unit. Add view upserts, property deletion tombstones and sort keys. Use the actual comment ID and clear disconnected caches. | CrdtDocumentEngine.kt:63,562,859 · CrdtWorkspaceBridge.kt:380,906,970,1022 · MainActivity.kt:1649 |
| Sessions and assets | Serialize outgoing updates per session. Scope incoming access changes, snapshots, presence and section trees. Relay verified author data. Expire pending requests, close sockets on shutdown, constrain extensions and include database file references in forks. | P2PCoordinator.kt:45,230,837,1230,1285,1370,1798 · P2PChunkSyncService.kt:131 · P2PForkService.kt:113,145,213 · P2PProtocol.kt:342 |

## Boundaries

The release keystore referenced by the local signing configuration was unavailable. The test build uses a temporary local QA certificate and cannot update an installation signed by the original publisher. Keep the existing installation and its data intact. The original signed APK supplied the baseline.

The JVM network tests exercise loopback peers and Windows wire fixtures. They do not establish end-to-end Windows interoperability. Android exports a database-based ZIP. Cross-import with a Windows JSON archive, complete styled-text synchronization and every property type remain unverified. Derived ink previews and recognition run asynchronously. An abrupt kill before a write completes can bypass Android lifecycle callbacks.

## Verification

- JDK 21, minified Release APK. Both Release and Debug ran 102 JVM tests across 23 suites each with zero failures, errors or skips. This includes 11 real-socket loopback cases per variant.
- One v2 signer. ZIP alignment passed with 16 KB pages. All 24 uncompressed native libraries have 16 KB aligned ZIP offsets. The checksum in dist matches the Gradle output.
- Cold start through the Paper launcher alias took 1330 ms on the temporary API 37 AVD. One launcher resolved, six aliases are declared. The fatal log filter returned no entries.
- Inspected 360 and 411 dp portrait layouts and 2560 by 1600 landscape. In light and dark screenshots, the tab and sheet both start at pixel 831. Checked all four cover categories, all six database views, the launcher choices, Share logs chooser and the Nearby screen. The screen samples do not cover every combination of locale, accent, theme and viewport.
- Used injected stylus and multi-touch input. Finger input panned without writing, two fingers undid the last stroke and three restored it. Five strokes remained after Home, force-stop and relaunch. English and Russian models recognized input. The Russian two-line pass supplied nonempty context to the second line. Edited starter content survived the language switch.
- The ZIP and Markdown regression tests run on the JVM. A physical Samsung device and a live Windows peer were outside the test setup.
