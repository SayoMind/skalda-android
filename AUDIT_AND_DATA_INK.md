# ТОТАЛЬНЫЙ АУДИТ СОХРАННОСТИ ДАННЫХ, СТИЛУСА, ML KIT И R8 — `Skalda-Android` (Фаза 5, только чтение)

**Дата аудита:** 2026-12-29
**Роль:** Principal Android Data Reliability, Input Pipeline & ML Systems Auditor
**Режим:** Строго только чтение (исходный код, XML, Gradle и git-история не изменялись; коммиты не выполнялись).

---

## 1. Паспорт проверки

| Параметр | Значение |
|---|---|
| **Коммит (`HEAD`)** | `916eefd` (`release(v0.2.6-pre-alpha.3): stylus engine, ML Kit HTR, 100% P2P parity, 30 covers & diagnostics log`) |
| **Release APK (с R8)** | `app/build/outputs/apk/release/app-release.apk` (`53 119 043` байт, сборка от `26.12.26 13:15:45`) |
| **Подпись (`apksigner verify --verbose`)** | **PASS** — `Verified using v2 scheme (APK Signature Scheme v2): true`, `Number of signers: 1` (v1/v3/v4: `false`) |
| **ZIP-выравнивание (`zipalign -c -P 16 4`)** | **PASS** — exit code `0` |
| **ELF 16 KB page alignment** | **PASS для 64-bit ABI** — 12/12 `.so` (`arm64-v8a`: 6/6, `x86_64`: 6/6, включая `libdigitalink.so` и `libsqlite3x.so`) имеют `min_LOAD_align = 16384`. На 32-bit `armeabi-v7a` и `x86`: `libdigitalink.so` и `libsqlite3x.so` — `4096` (32-bit ABI не подпадают под требование Android 15/16 16 KB) |
| **JDK / Gradle** | `jdk-21.0.12.1` (`JAVA_HOME`), юнит-тесты `:core-database`, `:core-storage`, `:feature-editor`, `:feature-workspace`: **BUILD SUCCESSFUL** (`92 actionable tasks: 92 up-to-date`) |
| **Устройство живой проверки** | AVD `Medium_Phone_API_37.0` (`emulator-5554`, `sdk_gphone64_x86_64`, API 37) |
| **R8 артефакты** | `mapping.txt` (`71.2 МБ`), `seeds.txt` (`9.5 МБ`), `usage.txt` (`5.8 МБ`), `configuration.txt` (`78.2 КБ`), 2 DEX: `classes.dex` (`9.8 МБ`), `classes2.dex` (`4.4 МБ`) |
| **Холодный старт Release APK** | **PASS** — `PID=7125`, `AndroidRuntime:E` / `libc:F` / `DEBUG:F` чисты при запуске |

---

## 2. Сводная таблица по 7 обязательным направлениям

| № | Направление аудита | Статус | Живой тест на `emulator-5554` | Ключевые находки |
|---|---|---|---|---|
| **1** | Сохранность данных при убийстве процесса и жизненном цикле (`am force-stop`, сворачивание, поворот) | **PARTIAL** | Выполнен: текст + штрихи через ~200 мс → `HOME` → `am force-stop` → перезапуск (`PID=7641`): **всё сохранилось**; поворот landscape ↔ portrait: без потерь и краша | Нет `onPause`/`onStop` flush hook; `scope` отменяется при уничтожении `MainActivity`; `revisionDebounceJobs` (450 мс) и `inkBackgroundJobs` (650 мс для PNG/FTS5) теряются при быстром kill; `sessionStore.save` на Main thread без проверки `renameTo()` |
| **2** | SQLite, FTS5, транзакции, битые конфиги, `.skalda.zip` и Markdown | **PARTIAL** | Проверен FTS5-поиск `PersistCheck123` (`Найдено: 1`), юнит-тесты `DatabaseNumberFormatTest`, `VaultBackupAndMarkdownTest`, `SettingsRecoveryAndDiagLogTest` | `inTransaction()` использует EXCLUSIVE `beginTransaction()` вместо WAL `beginTransactionNonExclusive()`; смешанные потоки записи без retry на `SQLITE_BUSY`; `importZipLauncher` не отменяет `inkBackgroundJobs`/`textDbRefreshJob` перед закрытием БД; `StylusPreferencesStore` не создаёт `.bak` в `ReplaceFileCorruptionHandler`; `MarkdownService` дублирует `recognizedText` и теряет YAML `title:`/`1. `/вложенность; `purgeBlock` оставляет сироты `comment_threads` |
| **3** | Устойчивость штрихов стилуса (Zero Disappearing Ink) и мультитач | **PARTIAL** | Выполнены: авторасширение высоты inline-холста, поворот landscape ↔ portrait, 1-finger скролл страницы поверх inline-блока при `Stylus-Only ON` (**скролл 822 px, 0 новых штрихов**) | При разворачивании inline-блока в полноэкранный режим нижняя панель `StylusFloatingToolbar` перекрывается плавающей нижней капсулой (`PageEditorScreen.kt:1061`); при стирании всех штрихов `recognizedText`/`previewAsset` не очищаются; в `LowLatencyInkView` `ACTION_CANCEL` теряет 1-точечные точки, баг панорамирования finger→2-finger, `MotionEventPredictor` пропущен при `pointerIndex != 0` |
| **4** | Режим «Только стилус» + быстрые жесты Undo/Redo + инструменты | **PASS / PARTIAL** | Выполнены: `Stylus-Only ON` (inline и Mode A) — **0 точек/штрихов** при тапах и свайпах пальцем; `Stylus-Only OFF` — рисование `ДОМ`, ластик (удалил 2 штриха `Д`), палитра (6 цветов, толщина, шаблоны), автоинверсия `ink_primary` Тёмная (`#EDE6DC`) ↔ Светлая (`#241E1A`) | В портрете: в верхней капсуле действий страницы полностью обрезана кнопка `⋮` («Ещё»); в Mode A на узком телефоне частично обрезана иконка карандаша справа у `Аа`; в заголовке шторки имя профиля (`Skalda User`) сжато до 24–79 px. Примечание: аппаратный S Pen / 2-3-пальцевые тапы проверялись по коду и юнит-тестам (adb не генерирует `TOOL_TYPE_STYLUS` и синхронный 2/3-finger tap) |
| **5** | Оффлайн-распознавание ML Kit Digital Ink и FTS5-индексация | **PARTIAL** | Выполнены в **Airplane Mode (`airplane_mode=1`)**: `EMPTY_CANVAS` на пустом inline-блоке, **оффлайн-распознавание `ДОМ` → `Дом`** (`Русский ✓`), `MODEL_NOT_DOWNLOADED` на `English`, спокойный баннер ошибки загрузки оффлайн (`Подключитесь к сети один раз…`) | **Утечка распознанного текста заметок в Release `logcat`** (`D SkaldaInk`); усечение кандидатов до **Top-3 вместо Top-5** (при том, что ML Kit вернул 5 кандидатов!); `b.height < 24f` в px ломает привязку диакритик (`ё`/`й`) на High-DPI; стёртые штрихи остаются в FTS5; `primaryScore > 1.8f` не срабатывает (у `ru` все `score == null`); кириллический ввод через `adb` недоступен, поэтому FTS5-поиск по `recognizedText` подтверждён юнит-тестом `InkStorageAndFtsTest` |
| **6** | Аудит R8 / ProGuard, ICU `Regex`, OOM и PNG-превью | **FAIL (из-за P0-краша)** | **ВОСПРОИЗВЕДЁН ЖИВОЙ P0-КРАШ** в Release APK при редактировании стартового блока (`PatternSyntaxException` на `,\s*}`); проверены `mapping.txt`, `usage.txt`, DEX | **P0: неэкранированная `}` в `MainActivity.kt:2492` (`stripStarterSlotProp`) роняет приложение на Android ART ICU**. Классы ML Kit и `kotlinx.serialization` **сохранены R8**; `BackupManifest$$serializer` обфусцирован в `y3.f` (но не вырезан). `InkPreviewRenderer.kt:40` обрезает холсты > 5760 px; `InkLibraryPickerSheet` декодирует PNG на Main thread без `inSampleSize` |
| **7** | Диагностические логи, ротация, ПДн и `FileProvider` | **PARTIAL** | Выполнен живой тест `Настройки → Поделиться логами`: системный Share sheet открылся с `skalda-diagnostics.log`, **0 `FileUriExposedException`** | **Утечка текста рукописи в Release `logcat`** (`Log.d` не вырезается R8 в `MlKitHandwritingRecognizer.kt:219` и `InkSegmentationPipeline.kt:391,510`); синхронный файловый I/O и ротация 256 КБ под `synchronized(gate)` на потоке вызывающего (включая Main thread при старте) |

---

## 3. Полный реестр дефектов (`AND-DATA-01` … `AND-DATA-22`)

### Приоритет **P0** (критические краши в Release)

#### `AND-DATA-01` — P0 · [Проверка 6] Краш `PatternSyntaxException` при редактировании/конвертации/дублировании любого стартового блока
- **Где:** `app/src/main/kotlin/com/skalda/android/MainActivity.kt:2489-2495` (`stripStarterSlotProp`)
- **Воспроизведение:**
  1. Установить подписанный Release APK.
  2. На стартовой странице «Начало работы» тапнуть по первому блоку («Добро пожаловать в Skalda…», содержит `"starter_slot"` в `propsJson`).
  3. Ввести любой символ (например, `X`).
- **Доказательство (живой `logcat` Release APK, `PID 7125` мгновенно упал):**
  ```text
  12-29 21:14:41.575  7125  7165 E AndroidRuntime: FATAL EXCEPTION: DefaultDispatcher-worker-5
  12-29 21:14:41.575  7125  7165 E AndroidRuntime: Process: com.skalda.android, PID: 7125
  12-29 21:14:41.575  7125  7165 E AndroidRuntime: java.util.regex.PatternSyntaxException: Syntax error in regexp pattern near index 5
  12-29 21:14:41.575  7125  7165 E AndroidRuntime: ,\s*}
  12-29 21:14:41.575  7125  7165 E AndroidRuntime: 	at com.android.icu.util.regex.PatternNative.compileImpl(Native Method)
  ...
  12-29 21:14:41.575  7125  7165 E AndroidRuntime: 	at com.skalda.android.MainActivity.stripStarterSlotProp(SourceFile:33)
  ```
  `stripStarterSlotProp` вызывается также при дублировании страницы (`MainActivity.kt:557`) и конвертации блока (`MainActivity.kt:1524`). Причина: JVM-движок `java.util.regex` допускает неэкранированную `}`, а движок **ICU** в Android ART требует `\\}`.
- **Фикс:** Заменить `Regex(""",\s*}""")` на `Regex(""",\s*\}""")` (либо удалять ключ `"starter_slot"` через `kotlinx.serialization.json.JsonObject` без regex). Добавить Android instrumented/Robolectric тест для `stripStarterSlotProp`.

---

### Приоритет **P1** (риск потери данных, серьёзные UI-блокеры, приватность, точность ML Kit)

#### `AND-DATA-02` — P1 · [Проверка 1] Отсутствие `onPause`/`onStop` flush и привязка записей к `rememberCoroutineScope()`
- **Где:** `app/src/main/kotlin/com/skalda/android/MainActivity.kt:104-117, 263-266, 988-1045, 1385-1392, 1452-1486`
- **Воспроизведение:** Ввести текст / нарисовать штрихи и в течение `< 650 мс` повернуть экран или свернуть + убить процесс (`am kill`).
- **Доказательство (код + живой тест):**
  - В `MainActivity` переопределён только `onDestroy()` (закрывает SQLite), но нет `onPause()` / `onStop()` flush.
  - Записи `onTitleChange`, `onBlockTextChange`, `saveInkDocumentWithPreviewAndFts` запускаются в `scope = rememberCoroutineScope()`, который отменяется при уничтожении композиции (поворот/пересоздание Activity).
  - *Важно:* на живом тесте `HOME` + `am force-stop` через `200 мс` после штрихов сами **текст и штрихи сохранились**, так как `dbWriteDispatcher` стартует без `delay()`. Однако фоновые `revisionDebounceJobs` (`450 мс`), `inkBackgroundJobs` (`650 мс` — генерация PNG-превью `asset:<sha256>` и FTS5-индексация `recognizedText`) и `textDbRefreshJob` (`220/320 мс`) отменяются без выполнения. Кроме того, при повороте `liveInkDocuments`, `latestInkRevisions`, `undoStack`, `redoStack` сбрасываются.
- **Фикс:** Вынести запись и фоновые задачи из `rememberCoroutineScope()` в `ViewModel` / `Application`-уровень `CoroutineScope(SupervisorJob())`; добавить синхронный/гарантированный flush незавершённых `dbWriteDispatcher` / `revisionDebounceJobs` / `inkBackgroundJobs` в `onPause()`/`onStop()` (например, через `LifecycleEventObserver`).

#### `AND-DATA-03` — P1 · [Проверка 2] `importZipLauncher` не отменяет `inkBackgroundJobs` и `textDbRefreshJob` перед закрытием `oldDb`
- **Где:** `app/src/main/kotlin/com/skalda/android/MainActivity.kt:656-666`
- **Воспроизведение:** Нарисовать штрихи в инк-блоке и в течение `650 мс` запустить восстановление `.skalda.zip`.
- **Доказательство (код):**
  ```kotlin
  revisionDebounceJobs.values.forEach { it.cancel() }
  revisionDebounceJobs.clear()
  val oldBridge = bridge
  val oldDb = db
  runCatching { oldBridge.close() }
  runCatching { oldDb.driver.close() }
  ```
  `inkBackgroundJobs` (строка 263) и `textDbRefreshJob` (строка 266) **не отменяются** — фоновая задача `inkBackgroundJobs` может попытаться записать `previewAsset`/`recognizedText` в закрытый `oldDb` или перезаписать только что восстановленный `skalda.db`!
- **Фикс:** Перед `oldDb.driver.close()` отменить и дождаться завершения (`join`) `inkBackgroundJobs`, `textDbRefreshJob` и любых pending-записей в `dbWriteDispatcher`, а также очистить `liveInkDocuments` / `latestInkRevisions` после восстановления.

#### `AND-DATA-04` — P1 · [Проверка 3 / 4] Разворачивание inline-блока рукописи на весь экран перекрывает `StylusFloatingToolbar` нижней капсулой
- **Где:** `feature-editor/src/main/kotlin/com/skalda/feature/editor/PageEditorScreen.kt:1061`
- **Воспроизведение:** На телефоне в портрете открыть любую страницу с `Поле рукописи` → нажать кнопку «Развернуть на весь экран» (`OpenInFull`).
- **Доказательство (живой скриншот `11_fullscreen_ink.png` + `ui_11.xml`):**
  - `PageEditorScreen.kt:1061` жёстко передаёт `hasFloatingBottomBar = false` в `InkCanvasScreen`, хотя `MainActivity` продолжает рисовать нижнюю Glassy-капсулу (`bounds=[159,2163][921,2289]`) поверх него.
  - Координаты `StylusFloatingToolbar`: `y=2074..2200` — нижняя половина панели (включая `Стилус`, инструменты, `Аа`, `RU`, кнопку сворачивания) **похоронена под нижней капсулой**. (На отдельной странице Mode A перекрытия нет — см. `12_ink_page_mode_a.png`.)
- **Фикс:** Передавать в полноэкранный оверлей реальный `hasFloatingBottomBar` (либо скрывать нижнюю капсулу `MainActivity` на время открытого полноэкранного `InkCanvasScreen`, что предпочтительнее для максимальной площади письма).

#### `AND-DATA-05` — P1 · [Проверка 4] Верхняя капсула действий страницы обрезает кнопку `⋮` («Ещё») в портретной ориентации
- **Где:** `feature-editor/src/main/kotlin/com/skalda/feature/editor/PageEditorScreen.kt:471-546`
- **Воспроизведение:** Открыть любую страницу на телефоне в портрете (`1080×2400`).
- **Доказательство (живые скриншоты `01_cold_start.png`, `04_new_page_with_ink.png` + `ui_01.xml`):**
  - `bounds` кнопки `Ещё` (`Icons.Outlined.MoreVert`): `[964,516][1078,642]`, сама иконка: `[1000,553][1015,606]` — **видимы только 15 px из 53 px**; в `04_new_page_with_ink.png` кнопка практически не видна и не кликабельна без неочевидного горизонтального скролла капсулы.
  - Из-за этого на телефоне в 1 касание недоступны пункты «Стиль страницы», «Обложка» и **«Удалить страницу»**.
- **Фикс:** Уменьшить горизонтальные отступы/ширину иконок капсулы на узких экранах (`widthIn`/`maxWidth`) либо вынести второстепенные действия («Комментарии», «История», «Перо → Текст») внутрь меню `⋮`, закрепив `⋮` вне `horizontalScroll` справа.

#### `AND-DATA-06` — P1 · [Проверка 5 / 7] Утечка пользовательского текста рукописи в Release `logcat`
- **Где:**
  - `feature-editor/src/main/kotlin/com/skalda/feature/editor/ink/MlKitHandwritingRecognizer.kt:45, 219`
  - `feature-editor/src/main/kotlin/com/skalda/feature/editor/ink/InkSegmentationPipeline.kt:391, 510`
- **Воспроизведение:** В Release APK с включённым R8 нарисовать слово на холсте и нажать `Аа`, затем выполнить `adb logcat -d -s SkaldaInk:D`.
- **Доказательство (живой `logcat` подписанного Release APK, `PID 7641`):**
  ```text
  12-29 21:17:16.413  7641  7667 D SkaldaInk: ML Kit raw candidates(ru): [Дом(null), дом(null), дам(null), Дам(null), Доми(null)]
  12-29 21:17:16.415  7641  7667 D SkaldaInk: Segment #0 (ru) candidates=[Дом, дом, дам]
  12-29 21:17:16.417  7641  7667 D SkaldaInk: recognize() -> SUCCESS: lines=1, text='Дом'
  ```
  R8 не вырезает вызовы `android.util.Log.d` без правила `-assumenosideeffects`. В результате приватные заметки пользователя попадают в системный `logcat` (прямое нарушение приватности и заявленного контракта «без личных заметок»).
- **Фикс:** Убрать логирование `c.text` и `fullText` (оставить только счётчики `strokes`, `pts`, `candidates.size`, `lang`, `status`), либо закрыть `Log.d` проверкой `BuildConfig.DEBUG` + добавить `-assumenosideeffects` в `proguard-rules.pro`.

#### `AND-DATA-07` — P1 · [Проверка 2] `AndroidSqliteDriver.inTransaction()` использует EXCLUSIVE блокировку и нет retry на `SQLITE_BUSY`
- **Где:** `core-database/src/main/kotlin/com/skalda/core/database/AndroidSqliteDriver.kt:15, 53`
- **Доказательство (код):**
  - Строка 53 вызывает `db.beginTransaction()` (EXCLUSIVE lock в Android SQLite, блокирующий даже конкурентных читателей!), вместо `db.beginTransactionNonExclusive()` (IMMEDIATE в режиме WAL).
  - Записи идут с **нескольких потоков одновременно**: `dbWriteDispatcher` (`onTitleChange`, `onBlockTextChange`, `saveInkDocumentWithPreviewAndFts`), `Dispatchers.Main` (`onBlockToggleTodo`, `onAddBlock`, `onDeleteBlock`, `onUpdatePageMeta`, `setDbCellValue`), `Dispatchers.IO` (`InkPreviewRenderer.renderAndStorePreviewAsset` → `db.upsertAssetMeta`) и фоновые потоки P2P (`CrdtWorkspaceBridge`). Retry-обёртки на `SQLITE_BUSY` / `SQLITE_LOCKED` нет (есть только `PRAGMA busy_timeout=5000`).
- **Фикс:** Переключить `inTransaction()` на `db.beginTransactionNonExclusive()`, централизовать все записи в единый сериализованный write-экзекьютор/mutex (или отдельный write-connection pool с `SQLITE_BUSY` retry + backoff) и убрать прямую запись в БД с `Dispatchers.Main`.

#### `AND-DATA-08` — P1 · [Проверка 2] `StylusPreferencesStore` не создаёт `.bak` при коррупции protobuf-файла DataStore
- **Где:** `feature-workspace/src/main/kotlin/com/skalda/feature/workspace/StylusPreferencesStore.kt:39-47`
- **Доказательство (код):**
  - `ReplaceFileCorruptionHandler` (строки 39–46) перехватывает `CorruptionException` внутри DataStore и возвращает `emptyPreferences()`, **не вызывая** `backupCorruptStylusDataStoreFile()`.
  - `backupCorruptStylusDataStoreFile()` вызывается только в `.catch` у `Flow`, который при активном `ReplaceFileCorruptionHandler` **никогда не сработает** на `CorruptionException`. Юнит-тест `SettingsRecoveryAndDiagLogTest.backupCorruptStylusDataStoreFile_createsBackupAndLogs` тестирует только внутренний хелпер напрямую.
- **Фикс:** Передавать `context.filesDir` (или вызывать `backupCorruptStylusDataStoreFile(context.filesDir, ex)` прямо внутри `ReplaceFileCorruptionHandler` перед `emptyPreferences()`).

#### `AND-DATA-09` — P1 · [Проверка 2] Ошибки раунтрипа Markdown (`recognizedText` дублируется, игнор YAML `title:`, нет `1. ` / вложенности / БД)
- **Где:**
  - `core-storage/src/main/kotlin/com/skalda/core/storage/MarkdownService.kt:54, 87, 196-197`
  - `app/src/main/kotlin/com/skalda/android/MainActivity.kt:747-751`
- **Доказательство (код):**
  1. `exportPageMarkdown` (строки 196–197) выводит `inkDoc.recognizedText` строкой после `![ink](asset:...)`, а `importMarkdown` (строка 87) пропускает **только** `![ink](asset:...)` — в итоге при каждом импорте `recognizedText` превращается в **лишний дублирующий `PARAGRAPH`-блок**. (Юнит-тест `VaultBackupAndMarkdownTest` проверял только `first { it.type == BlockType.INK }`, не проверяя `blocks.size`.)
  2. `MainActivity.kt:747` передаёт непустой `title = ctx.getString(DsR.string.imported_note_title)` → `MarkdownService.kt:54` (`title.ifBlank { fmTitle ?: "" }`) **всегда игнорирует YAML frontmatter `title:`**.
  3. `importMarkdown` не парсит нумерованные списки (`1. ` → `PARAGRAPH`), не сохраняет вложенность блоков, а `exportPageMarkdown` не выгружает `DATABASE`, `IMAGE`, `TOGGLE`, `EQUATION`.
- **Фикс:** Пропускать/оборачивать `recognizedText` комментарием или сверять с `inkDoc.recognizedText` при импорте; в `MainActivity.kt:747` передавать `title = ""`, если заголовок есть в frontmatter (использовать `imported_note_title` как fallback); добавить парсинг `1. ` и отступов.

#### `AND-DATA-10` — P1 · [Проверка 3 / 5] После стирания всех штрихов `recognizedText` и `previewAsset` не очищаются (призрак в FTS5)
- **Где:** `app/src/main/kotlin/com/skalda/android/MainActivity.kt:1007-1035`
- **Доказательство (код):**
  - В `saveInkDocumentWithPreviewAndFts` при `stampedDoc.strokes.isEmpty()` `previewPair` и `recognizedText` становятся `null`, а при слиянии используется оператор `?:`:
    ```kotlin
    previewAsset = previewPair?.first ?: latest.previewAsset,
    previewHash = previewPair?.second ?: latest.previewHash,
    recognizedText = recognizedText ?: latest.recognizedText,
    ```
  - В результате полностью стёртая рукописная заметка навсегда остаётся со старым `previewAsset` (в библиотеке набросков) и старым `recognizedText` (в **SQLite FTS5 поиске**!).
- **Фикс:** При `latest.strokes.isEmpty()` явно сбрасывать `previewAsset = null`, `previewHash = null`, `recognizedText = ""` и вызывать `db.updateBlock(...)` (что переиндексирует FTS5).

#### `AND-DATA-11` — P1 · [Проверка 5] Усечение кандидатов ML Kit до Top-3 вместо Top-5 и нерабочая эвристика `primaryScore > 1.8f`
- **Где:**
  - `feature-editor/src/main/kotlin/com/skalda/feature/editor/ink/InkSegmentationPipeline.kt:391, 415, 533, 550`
  - `feature-editor/src/main/kotlin/com/skalda/feature/editor/ink/InkRecognitionSheets.kt:454`
- **Доказательство (живой тест `16_word_alternatives.png` + `logcat`):**
  - ML Kit вернул **5 кандидатов**: `[Дом(null), дом(null), дам(null), Дам(null), Доми(null)]`.
  - `InkSegmentationPipeline.kt:415` берёт только `.take(3)`, а строка 550 обрезает `alts.size >= 2` — пользователь видит лишь 1 основной вариант + **2 альтернативы** (`дом`, `дам`), теряя `Дам` и `Доми`.
  - Все `score` у русской модели ML Kit равны `null`, поэтому `primaryScore > 1.8f` (строка 533) никогда не срабатывает для смешанного RU+EN ввода.
- **Фикс:** Увеличить лимит до `take(5)` и `alts.size >= 4` (Top-5 альтернатив, как заявлено в спецификации); для mixed RU+EN при `score == null` полагаться на геометрию/символьный состав или опцию двуязычного прогона.

#### `AND-DATA-12` — P1 · [Проверка 5] Привязка диакритик (`ё`/`й`) использует жёсткий порог `b.height < 24f` в сырых пикселях
- **Где:** `feature-editor/src/main/kotlin/com/skalda/feature/editor/ink/InkSegmentationPipeline.kt:86-88`
- **Доказательство (код):**
  ```kotlin
  val isSmallDiacritic = b.height < medianHeight * 0.62f &&
      b.width < medianHeight * 0.95f &&
      b.height < 24f
  ```
  На планшетах/смартфонах с высокой плотностью (`xxhdpi` / `xxxhdpi`, где 1 мм ≈ 16–22 px) точки над `ё` и галочка над `й` легко достигают `25–45 px` высоты, поэтому не попадают в `smallMarks` и могут порождать отдельные «осиротевшие» строки.
- **Фикс:** Удалить абсолютный пиксельный порог `b.height < 24f` и использовать только относительный порог к `medianHeight` (например, `b.height < medianHeight * 0.45f && b.width < medianHeight * 0.85f`).

---

### Приоритет **P2** (надёжность крайних случаев, память, UI-полировка, R8 hardening)

#### `AND-DATA-13` — P2 · [Проверка 2] `purgeBlock` оставляет сироты `comment_threads`, а `restoreFromTrash` воскрешает ранее удалённых детей
- **Где:** `core-database/src/main/kotlin/com/skalda/core/database/WorkspaceDatabase.kt:350-367, 824` и `SchemaMigrations.kt:134-147`
- **Доказательство (код):**
  - В `comment_threads` нет `REFERENCES blocks(id) ON DELETE CASCADE`, и `purgeBlock()` удаляет только из `search` и `blocks`, оставляя висячие треды комментариев/реакций.
  - `restoreFromTrash(blockId)` вызывает `collectSubtreeIds(blockId, includeDeleted = true)` — если пользователь удалил блок Б, потом удалил страницу А и восстановил страницу А, блок Б также воскреснет. При восстановлении дочерней страницы с удалённым родителем страница остаётся невидимой в `getPageTree()`.
- **Фикс:** В `purgeBlock` удалять `comment_threads` по `block_id IN (...)` / `page_id = ?`; в `restoreFromTrash` восстанавливать только узлы с `deleted_at >= root.deleted_at` и при удалённом родителе переносить узел на верхний уровень (`parent_id = NULL`).

#### `AND-DATA-14` — P2 · [Проверка 3] Крайние случаи `LowLatencyInkView`: `ACTION_CANCEL`, панорамирование finger→2-finger и `MotionEventPredictor`
- **Где:** `feature-editor/src/main/kotlin/com/skalda/feature/editor/ink/LowLatencyInkView.kt:362, 398, 556, 641`
- **Доказательство (код):**
  - **Строка 398:** При `ACTION_CANCEL` коммитится только `activePoints.size >= 2` — одиночные точки (точка в конце предложения, точка над `i`/`ё`) теряются при перехвате жеста.
  - **Строка 362:** При переходе с 1 пальца на 2 пальца в Mode A вызывается `handlePanOnlyEvent(event)` на `ACTION_POINTER_DOWN`, который не инициализирует `panningPointerId` (инициализируется только на `ACTION_DOWN` в строке 643) — 1-пальцевое панорамирование после зума не работает до отрыва.
  - **Строка 556:** `MotionEventPredictor` вызывается только при `pointerIndex == 0`; если ладонь коснулась первой, а стилус вторым, предсказание кончика стилуса отключается.
- **Фикс:** Коммитить `activePoints.isNotEmpty()` на `ACTION_CANCEL` (если не multi-touch zoom); инициализировать `panningPointerId` в `ACTION_POINTER_DOWN`/`ACTION_POINTER_UP`; убрать ограничение `pointerIndex == 0` для `motionPredictor`.

#### `AND-DATA-15` — P2 · [Проверка 6] `InkPreviewRenderer` обрезает холсты больше `5760 px` вместо масштабирования
- **Где:** `feature-editor/src/main/kotlin/com/skalda/feature/editor/ink/InkPreviewRenderer.kt:36-43`
- **Доказательство (код):**
  ```kotlin
  val scale = minOf(1.0f, maxDimensionPx.toFloat() / max(contentW, contentH)).coerceAtLeast(0.25f)
  val bmpW = ceil(contentW * scale).toInt().coerceIn(64, maxDimensionPx)
  val bmpH = ceil(contentH * scale).toInt().coerceIn(64, maxDimensionPx)
  ```
  OOM невозможен (верхняя граница `1440×1440×4 ≈ 8.3 МБ`), однако при `max(contentW, contentH) > 5760f` (`1440 / 0.25`) нижний clamp `0.25f` не даёт уменьшить масштаб дальше, и часть рукописи **молча обрезается** на PNG-превью.
- **Фикс:** Убрать `.coerceAtLeast(0.25f)` (или снизить до `0.05f`), чтобы весь конспект целиком умещался в `1440 px`.

#### `AND-DATA-16` — P2 · [Проверка 6] `InkLibraryPickerSheet` декодирует PNG-превью на Main thread без `inSampleSize`
- **Где:** `feature-editor/src/main/kotlin/com/skalda/feature/editor/ink/InkRecognitionSheets.kt:716-720`
- **Доказательство (код):** `BitmapFactory.decodeFile(f.absolutePath)` вызывается синхронно внутри `remember(...)` на главном потоке при скролле списка, без `Dispatchers.IO` и без `inSampleSize` — риск лагов и избыточного расхода памяти при большом количестве сохранённых инк-блоков.
- **Фикс:** Перевести на `rememberSampledBitmap` (как уже сделано в `PageEditorScreen.kt:95`) с `Dispatchers.IO` и `inSampleSize`.

#### `AND-DATA-17` — P2 · [Проверка 7] Синхронный файловый I/O и ротация 256 КБ под `synchronized(gate)` на потоке вызывающего
- **Где:** `core-model/src/main/kotlin/com/skalda/core/model/SkaldaDiagnosticsLog.kt:66-78`
- **Доказательство (код):** `file.appendText(...)` и `trimFileLocked(file)` (`readBytes()` + `writeBytes()` до 256 КБ) выполняются синхронно под замком `gate` на потоке вызывающего (включая Main thread при старте в `MainActivity.kt:120` и в Compose UI).
- **Фикс:** Буферизировать запись в фоновом single-thread `Executor` / `Channel`.

#### `AND-DATA-18` — P2 · [Проверка 2] Непроверенный `renameTo()` и тихий сброс без `.bak`/логов в `SessionStateStore` и `ProfileStore`
- **Где:**
  - `feature-workspace/src/main/kotlin/com/skalda/feature/workspace/SessionStateStore.kt:11-21`
  - `feature-workspace/src/main/kotlin/com/skalda/feature/workspace/ProfileStore.kt:28-38`
  - `app/src/main/kotlin/com/skalda/android/MainActivity.kt:799`
- **Доказательство (код):** `tmp.renameTo(file)` не проверяет возвращаемое значение (в отличие от `SettingsStore.kt:47-51`, где есть fallback); при битом `profiles.json` или `session.json` исключение глушится без бэкапа и без записи в `SkaldaDiagnosticsLog`; `sessionStore.save(...)` вызывается синхронно в `LaunchedEffect` на главном потоке.
- **Фикс:** Вынести общий helper атомарной записи и recovery с `.bak` и логированием, выполнять `sessionStore.save` на `Dispatchers.IO`.

#### `AND-DATA-19` — P2 · [Проверка 6] Мёртвый helper `parseSketchStrokes` с неэкранированной `]` (потенциальная мина ICU Regex)
- **Где:** `feature-editor/src/main/kotlin/com/skalda/feature/editor/PageEditorScreen.kt:114-149`
- **Доказательство (код):** Приватные функции `parseSketchStrokes` / `serializeSketchStrokes` не вызываются (используется `InkDocumentSerializer`), но содержат неэкранированную `]` в `strokeRegex`/`pointRegex`. На Android ART ICU при случайном повторном подключении возможен `PatternSyntaxException`.
- **Фикс:** Удалить мёртвые функции.

#### `AND-DATA-20` — P2 · [Проверка 6] `BackupManifest$$serializer` обфусцирован R8 в `y3.f`
- **Где:** `app/proguard-rules.pro:26-40`, `app/build/outputs/mapping/release/mapping.txt`
- **Доказательство:** R8 переименовал `BackupManifest$$serializer -> y3.f` и `BackupManifest$Companion -> y3.g` (методы `deserialize`, `serialize`, `write$Self$core_storage_release` и поле `Companion` **сохранены**, не вырезаны!).
- **Фикс:** Для консистентности и безопасности будущих обновлений R8 можно добавить `-keep class com.skalda.core.storage.BackupManifest$$serializer { *; }` (или `com.skalda.core.storage.**$$serializer`).

#### `AND-DATA-21` — P2 · [Проверка 4 / UX] Мелкие клиппинги на узких экранах (портрет `1080×2400`)
- **Где:**
  - `feature-editor/src/main/kotlin/com/skalda/feature/editor/ink/StylusFloatingToolbar.kt` — в Mode A (`12_ink_page_mode_a.png`) иконка карандаша справа у кнопки `Аа` частично обрезана границей `horizontalScroll`;
  - `feature-workspace/src/main/kotlin/com/skalda/feature/workspace/WorkspaceTreeAndSearchUi.kt` (`ui_drawer.xml`) — имя профиля `Skalda User` и название хранилища `Моя Skalda` в шапке шторки сжаты до `24–79 px` (`bounds=[210,138][289,201]`);
  - `GlobalSearchScreen` (`22_fts5_search.png`) — попадания по дочерним блокам отображают заголовок `'Без названия'`, так как в таблице `search` для дочерних блоков хранится `title = ""`.

#### `AND-DATA-22` — P2 · [Проверка 5] UX распознавания в Mode A и несогласованность кнопки `Аа`
- **Где:** `feature-editor/src/main/kotlin/com/skalda/feature/editor/ink/InkCanvasAndBlockUi.kt:132-144`, `StylusFloatingToolbar.kt:361`
- **Доказательство (код):** В `InkCanvasScreen` лист `InkRecognitionPreviewSheet` не открывается с прогресс-индикатором во время `isRecognizing == true` (в отличие от inline-распознавания в `PageEditorScreen`). Кнопка `Аа` в Mode A отключена при `hasStrokes == false`, поэтому пользователь не видит честного сообщения `EMPTY_CANVAS`, как в inline-блоке.

---

## 4. Что подтверждено как работающее (Verified PASS)

1. **Реальная оффлайн-работа ML Kit Digital Ink в Airplane Mode (`airplane_mode=1`):** рукописное слово `ДОМ` на подписанном Release APK с R8 корректно распознано как `Дом` полностью без сети (`15_mode_a_mlkit_offline.png`).
2. **Честные статусы распознавания:** проверены `EMPTY_CANVAS` (`На холсте пока нет рукописи.`, `05_empty_canvas_rec.png`), `MODEL_NOT_DOWNLOADED` (`Оффлайн-модель для языка «English» ещё не загружена.`, `17_model_not_downloaded.png`) и оффлайн-отказ загрузки (`Подключитесь к сети один раз…`, `18_offline_download_err.png`).
3. **Режим «Только стилус» (`Stylus-Only ON`):** на живом тесте оставляет ровно **0 новых точек/штрихов** и на inline-блоке (`09`/`10`), и на Mode A странице (`12`/`13`); **1-пальцевый вертикальный скролл страницы поверх inline-холста работает плавно** (сдвиг на `822 px`, `26_welcome_after_scroll.png`).
4. **Инструменты `Stylus-Only OFF` и автоинверсия чернил:** рисование, ластик (чистое удаление отдельных штрихов в режиме Stroke — `20_after_erase.png`), панель 6 цветов / толщины / 5 шаблонов бумаги (`21_style_drawer.png`) и автоматическая инверсия `ink_primary` при переключении **Тёмная (`#EDE6DC`) ↔ Светлая (`#241E1A`)** (`24_light_mode_ink_inversion.png`) работают чисто.
5. **Сохранность при быстром `am force-stop` (~200 мс) и повороте:** `PersistTitle`, `PersistCheck123`, два нарисованных штриха и авторасширенная высота inline-холста полностью пережили `HOME` + `am force-stop` + перезапуск (`06_after_kill_relaunch.png`) и поворот landscape ↔ portrait (`07_landscape_rotation.png`, `08_portrait_restored.png`).
6. **Сырые точки и монотонные `timestampMs`:** `LowLatencyInkView` собирает сырые `getHistoricalX/Y/Pressure/Tilt/EventTime` (не Bezier-сглаженные), а `InkSegmentationPipeline.enforceMonotonicTimestamps` гарантирует строго неубывающие метки времени для ML Kit.
7. **R8, подпись и 16 KB page size:** `apksigner verify` v2 **PASS**, `zipalign -c -P 16 4` **PASS**, 12/12 64-bit `.so` (включая `libdigitalink.so` и `libsqlite3x.so`) выровнены под `16384`, все ключевые классы ML Kit, `kotlinx.serialization`, `InkDocument`/`InkStroke`/`InkPoint`, `P2PMessage`, `CrdtOperation`, enum-ы и `BackupManifest` сохранены в Release DEX.
8. **Экспорт диагностических логов через `FileProvider`:** `Настройки → Поделиться логами` открывает системный Share sheet с `skalda-diagnostics.log` без `FileUriExposedException` (`23_share_logs.png`), а `SkaldaDiagnosticsLog.sanitize()` маскирует email и токены/пароли/сиды.
9. **Бэкап `.skalda.zip` и числа в БД:** `VaultBackupService` использует `checkpointWalTruncate()` + `vacuumInto()` + проверку SHA-256 + удаление устаревших `-wal`/`-shm`/`-journal` при восстановлении; `DatabaseNumberFormat` корректно парсит `12,5`, `50%`, `1 234,56 ₽` (подтверждено юнит-тестами).

---

## 5. Примечание по ограничениям среды
- На `emulator-5554` нельзя программно через `adb shell input` эмулировать аппаратный `TOOL_TYPE_STYLUS` / `TOOL_TYPE_ERASER` / `BUTTON_STYLUS_PRIMARY`, одновременный мультитач 2–3 пальцев (Undo/Redo) и кириллический ввод в строку поиска. Эти сценарии проверены статическим аудитом кода (`StylusInputFilter.kt`, `LowLatencyInkView.kt`) и зелёными JVM юнит-тестами (`StylusInputFilterAndGeometryTest`, `InkStorageAndFtsTest`, `InkSegmentationPipelineTest`).
- Все временные артефакты (`%TEMP%\skalda-audit`, `%TEMP%\skalda-dex-audit`, `/sdcard/ui.xml`) подлежат удалению, Airplane Mode выключается, ориентация возвращается в портрет (`user_rotation = 0`).
