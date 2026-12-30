# ТОТАЛЬНЫЙ АУДИТ UI, ONE UI 9.5, ТЕЛЕФОНА И ПЛАНШЕТА — `Skalda-Android` (Фаза 6, только чтение)

**Дата аудита:** 2026-12-29
**Роль:** Principal Adversarial Android / Jetpack Compose QA Engineer & One UI 9.5 Visual Auditor
**Режим:** Строго только чтение (исходный код, XML, Gradle и git-история не изменялись; коммиты не выполнялись). Единственный созданный файл — `AUDIT_AND_UI.md`. Существующий `AUDIT_AND_DATA_INK.md` не затронут.

---

## 1. Паспорт проверки

| Параметр | Значение |
|---|---|
| **Коммит (`HEAD`)** | `916eefd` (`release(v0.2.6-pre-alpha.3): stylus engine, ML Kit HTR, 100% P2P parity, 30 covers & diagnostics log`) |
| **Release APK** | `app/build/outputs/apk/release/app-release.apk` (`53 119 043` байт, переустановлен через `adb install -r`) |
| **Устройство** | `emulator-5554` (`sdk_gphone64_x86_64`, API 37) |
| **Режимы экрана** | Телефон: `1080×2400 @ 420 dpi` (`~411.4 dp` портрет) • Планшет: `1600×2560` landscape (`user_rotation 1`) |
| **Темы / Акценты** | Светлая и Тёмная темы • Концепт A (8 акцентов + `Pine Moss` / `Cranberry` + `ManualColorPickerDialog`) • `DisableTransparency` ON/OFF |
| **Локали** | `ru-RU` ↔ `en-US` (живое переключение на лету без перезапуска) |
| **Холодный старт** | **PASS** — `PID=9670` (базовый) и `PID=12378` (после переключения K2B-иконки на `slate`) |
| **`logcat` (вся сессия)** | `AndroidRuntime:E`: **0** • `libc:F`: **0** • `DEBUG:F`: **0** • `System.err:W`: **0** • `ActivityManager` ANR/crash/kill: **0** |

> **Примечание по ранее найденному P0 (`AND-DATA-01`):** В `MainActivity.kt:2489-2495` (`stripStarterSlotProp`) остаётся неэкранированная `}` в `Regex(""",\s*}""")`, вызывающая `PatternSyntaxException` на Android ART ICU при редактировании/конвертации/дублировании стартовых блоков (задокументировано в `AUDIT_AND_DATA_INK.md`). Аудит редактора и слэш-меню в Фазе 6 выполнялся на новой странице, чтобы пройти 100% экранов без блокировки.

---

## 2. Матрица покрытия UI (100% маршрутов)

| № | Экран / Контрол / Сценарий | Режим | Темы | Языки | 3-кратный цикл | Статус | Ключевые дефекты |
|---|---|---|---|---|---|---|---|
| 1.1 | Планшет: стык активной `Tab 0` (`ΔX = 0`, `topStart = 0.dp`) | `1600×2560` land | Light / Dark | `ru-RU` | N/A | **PASS** | `Tab 0.left = 831 px`, `ContentSheet.left = 831 px`, `ΔX = 0 px` |
| 1.2 | Планшет: монолитный корешок (обычная, с обложкой `fjord-mist`, цветная `ocean`) | `1600×2560` land | Light / Dark | `ru-RU` | N/A | **PARTIAL** | Цветная бумага `ocean` и обложка у верха бесшовны; при скролле вниз ниже обложки корешок остаётся синим `#243544` над коричневым листом `#25201C` (`AND-UI-14`) |
| 1.3 | Планшет: переключение вкладок (`Tab 1`, `Tab 2`, карман `Tab 0`) и закрытие `×` | `1600×2560` land | Light / Dark | `ru-RU` | PASS | **PASS** | Карман верхнего левого угла заполнен хвостом `Tab 0` без просвета фона; закрытие `Tab 2` чистое |
| 1.4 | Планшет: 3-строчная левая панель (`292 dp ↔ 64 dp`), без сирот и дублей | `1600×2560` land | Light / Dark | `ru-RU` | PASS (3/3) | **PASS** | Строго `Row 0/1/2`, нижняя капсула скрыта, дублей в корне нет |
| 1.5 | Телефон: верхняя капсула страницы | `411 dp` port | Light / Dark | `ru / en` | N/A | **FAIL** | `Ещё` (`MoreVert`) обрезана до `15/53 px`; ширина клика иконок `40 dp < 48 dp` (`AND-UI-01`) |
| 1.6 | Телефон: нижняя стеклянная капсула (`Меню`, `Поиск`, `+`, `Рядом`) + edge-to-edge | `411 dp` port | Light / Dark | `ru / en` | N/A | **PASS** | Строго 4 действия `48×48 dp`, чистый отступ от жестовой полосы |
| 1.7 | Телефон: меню долгого нажатия `+` (`QuickCreateDropdownMenu`) | `411 dp` port | Light / Dark | `ru / en` | PASS | **PARTIAL** | Все 3 пункта работают; острые углы `4 dp` вместо концентрического радиуса One UI 9.5 (`AND-UI-13`) |
| 1.8 | Телефон: шторка навигации (Drawer) — карточка профиля, острова, футер (3 кнопки) | `411 dp` port | Light / Dark | `ru / en` | Scrim 3/3 | **FAIL** | Back закрывает приложение (`AND-UI-02`); имя `Skalda User` сжато до `S...` (`79 px`), `Моя Skalda` до `...` (`24 px`) (`AND-UI-04`) |
| 1.9 | Телефон: переключатель вкладок (`TabSwitcherSheet`) | `411 dp` port | Light | `ru-RU` | PASS (3/3) | **PASS** | Чистое отображение 3 вкладок и кнопок `×`, Back работает |
| 2.1 | Редактор: слэш-меню `/` и `+` пикер блоков | `411 dp` port | Dark | `ru-RU` | PASS (3/3) | **PARTIAL** | Только 15 типов блоков (нет Table/Image/File/Bookmark/TOC/Columns/Synced/Linked DB, `AND-UI-07`); плейсхолдер фильтра переносится в 2 строки (`AND-UI-11`); ввод `/` в середине строки не открывает пикер (`AND-UI-12`) |
| 2.2 | Редактор: клавиатура IME и панель над клавиатурой | `411 dp` port | Dark | `ru-RU` | N/A | **PARTIAL** | Нижняя капсула скрывается, перекрытия нет; нет кнопок inline-форматирования `B/I/U/S` (`AND-UI-12`) |
| 2.3 | Редактор: шторки `Комментарии` и `История изменений` | `411 dp` port | Dark | `ru-RU` | PASS (3/3) | **PASS** | Подписи Ed25519 отображаются чисто, Back работает |
| 2.4 | Встроенный блок рукописи (`InlineInkBlockView`) — тулбар и палитра цветов | `411 dp` port | Light / Dark | `ru / en` | N/A | **PARTIAL** | Все 6 кружков цветов и слайдер `Толщина` видны без обрезки; кнопки `32–37 dp < 48 dp`, `Аа` и `Expand` перекрываются на `36 px`, маркер `⋮⋮` прижат вниз (`AND-UI-08`) |
| 2.5 | Библиотека набросков (`InkLibraryPickerSheet`) — вставка копии на другую страницу | `411 dp` port | Dark | `ru-RU` | PASS (3/3) | **PARTIAL** | Вставка копии `дом` работает; у `PersistTitle` нет превью, яркий белый фон превью в тёмной теме (`AND-UI-15`) |
| 2.6 | Полноэкранная рукопись из inline-блока (Mode B Expanded) | `411 dp` port | Dark | `ru-RU` | N/A | **FAIL** | `StylusFloatingToolbar` (`y=2079..2195`) перекрывается нижней капсулой (`y=2163..2289`, **32 px**); нет `BackHandler` — Back выкидывает в лаунчер (`AND-UI-03`) |
| 2.7 | Рукописная страница (Mode A) + языковой пикер | `411 dp` port | Light / Dark | `ru-RU` | PASS (3/3) | **PARTIAL** | Нижнего перекрытия нет; на `411 dp` цвет/Undo/Redo/лассо скрыты в горизонтальном скролле без индикатора, заголовок усекается `Рукописная заме...` (`AND-UI-16`); иконки перьевой/капиллярной ручек почти одинаковы |
| 2.8 | Шторка `Аа` (`InkRecognitionPreviewSheet`) | `411 dp` port | Dark | `ru-RU` | PASS (3/3) | **PARTIAL** | 0 дублей языка (`Русский ✓` / `English`), все 3 кнопки действий видны; единственное слово `дом` продублировано (чип + текстовое поле) (`AND-UI-17`) |
| 2.9 | Плашка загрузки модели ML Kit (`InkModelQuietDownloadBanner`) | `411 dp` port | Dark | `ru-RU` | N/A | **PASS** (minor) | Спокойная и читаемая (проверена на `English, ~18 МБ`); кнопка закрытия `×` имеет размер `28 dp < 48 dp` (`AND-UI-18`) |
| 3.1 | 30 обложек `cover:*` (4 категории) + контраст поверх светлых и тёмных обложек | `411 dp` port | Light / Dark | `ru / en` | PASS (3/3) | **PASS** | Все 4 категории (`Пейзажи`, `Бумага и лён`, `Лес и ягоды`, `Геометрия`), `Сменить обложку` всегда на `84% #14110F` (`>= 10:1` поверх `nordic-paper` и `fjord-mist`) |
| 3.2 | 8 акцентов Концепта A + `DisableTransparency` + отсутствие утечек Material 3 | `411 dp` port | Light / Dark | `ru / en` | PASS (3/3) | **PASS** (minor) | 0 утечек M3 purple/blue; матовая панель работает чисто; в `ManualColorPickerDialog` 7-й кружок акцента подрезан справа, 8-й скрыт (`AND-UI-19`) |
| 3.3 | 6 `<activity-alias>` иконок `K2B` (переключение 3 цветов + `dumpsys` + cold start) | `411 dp` port | Dark | `ru / en` | 3/3 | **PASS** | Строго 1 активный launcher-alias после каждого переключения; холодный старт `PID=12378` чист |
| 3.4 | Все экраны Настроек + живой переход `ru ↔ en` + нет «S Pen» + «Поделиться логами» | `411 dp` port | Light / Dark | `ru ↔ en` | PASS (3/3) | **PASS** (minor) | Мгновенный перевод 100% UI; 0 «S Pen» в UI/`strings.xml`; `Share logs` открывает системный Chooser без краша (`SkaldaLocalizedContextWrapper` OK); нет `ClipData` для превью (`AND-UI-19`), разнобой `оффлайн`/`офлайн` и усечение `(.skalda.zi...` (`AND-UI-19`) |
| 4.1 | База данных: все 6 видов (`Table`, `Board`, `Gallery`, `List`, `Calendar`, `Timeline`) | `411 dp` port | Dark | `en-US` | PASS | **FAIL** | `CalendarDbView` и `TimelineDbView` игнорируют поле `Date` (привязаны к `idx % 30` / `idx % 4`); `ListDbView` показывает непереведённый статус; нет пустых состояний (`AND-UI-05`) |
| 4.2 | БД: фильтры, сортировка, ввод `12,5`/`50%`, диалог новой строки, рукописная строка | `411 dp` port | Dark | `en-US` | PASS (3/3) | **FAIL** | Нет UI создания/редактирования столбцов (нельзя создать `NUMBER`-колонку); `DatabaseScreen.kt:264,356` использует `Locale.getDefault()` вместо локали приложения; рукописная строка БД открывается чисто (`AND-UI-06`) |
| 4.3 | Поиск (`GlobalSearchScreen`, FTS5) | `411 dp` port | Dark | `en-US` | PASS (3/3) | **PARTIAL** | Нашёл `PersistCheck123`, строка поиска над IME чиста; в карточке результата показан заголовок `Untitled` вместо `PersistTitle` (`AND-UI-10`); кириллический ввод через `adb` невозможен |
| 4.4 | Шаблоны (`db_templates` / шаблоны страниц) | Code + UI | — | — | N/A | **FAIL** | **0 точек входа в UI** (таблица `db_templates` есть в `SchemaMigrations.kt:80`, а в `FEATURES.md` DB-10 отмечен `[x]`) (`AND-UI-09`) |
| 4.5 | Корзина (`TrashScreen`) | `411 dp` port | Dark | `en-US` | PASS (3/3) | **PASS** | Пустое состояние чистое, Back возвращает в редактор |
| 4.6 | Экран «Рядом / Сеть» (`Share & Nearby`), QR-код, Quick Share, IP-аккордеон | `411 dp` port | Dark | `en-US` | PASS (3/3) | **PASS** | 0 дублирования с Настройками; QR-шторка (`My QR code` + `Scan camera`), Quick Share (`.skalda.zip` / `.md`), IP-аккордеон и зелёный Live-индикатор работают чисто |
| 5.1 | Стресс системной кнопки Back и поворота экрана (`0 ↔ 1`) + `logcat` | Phone + Tablet | Light / Dark | `ru / en` | PASS | **PARTIAL** | 0 крашей/ANR при повороте; Back работает на всех хабах, диалогах и шторках, **кроме Drawer (`AND-UI-02`) и Mode B Fullscreen Ink (`AND-UI-03`)** |

---

## 3. Протокол проверки 6 `<activity-alias>` иконок `K2B`

Все 6 иконок визуально проверены на экране Настроек (`Бумага`, `Орех`, `Клюква`, `Охра`, `Хвоя`, `Сланец`). Выполнено последовательное переключение 3 цветов с контролем `cmd package query-activities` и `dumpsys package com.skalda.android`:

| Шаг | Выбранный скин | Результат `query-activities --brief` (MAIN/LAUNCHER) | Кол-во активных alias |
|---|---|---|---|
| 1 | `cranberry` (Клюква) | `com.skalda.android/.SkaldaLauncherCranberry` | **1** (PASS) |
| 2 | `moss` (Хвоя) | `com.skalda.android/.SkaldaLauncherMoss` | **1** (PASS) |
| 3 | `slate` (Сланец) | `com.skalda.android/.SkaldaLauncherSlate` | **1** (PASS) |
| 4 | `am force-stop` + cold start `monkey -c LAUNCHER 1` | Живой процесс **`PID=12378`**, `AndroidRuntime:E` / `libc:F` / `DEBUG:F` — **0 ошибок** | **PASS** |

---

## 4. Полный реестр дефектов (`AND-UI-01` … `AND-UI-19`)

*(Критическая P0-проблема `AND-DATA-01` в `MainActivity.kt:2489-2495` — неэкранированная `}` в `stripStarterSlotProp` — уже зафиксирована в `AUDIT_AND_DATA_INK.md`; в данном отчёте приведены UI/UX и функциональные дефекты слоя интерфейса.)*

### Приоритет **P1** (серьёзные нарушения UX, обрезка кнопок, выход по Back, фиктивные виды БД)

#### `AND-UI-01` — P1 · Верхняя капсула действий страницы обрезает кнопку `⋮` («Ещё») на узком телефоне
- **Где:** `feature-editor/src/main/kotlin/com/skalda/feature/editor/PageEditorScreen.kt:471-546, 1605-1627`
- **Шаги:** Открыть любую страницу на телефоне (`411 dp` портрет) в Светлой или Тёмной теме (`ru-RU` или `en-US`).
- **Доказательство (XML `01_ui.xml` и `45_db_ui.xml`, скриншоты `01_phone_baseline.png`, `19_phone_dark_portrait.png`):**
  - Иконка `Ещё` / `More actions` (`Icons.Outlined.MoreVert`): контейнер `[964,516][1078,642]`, сама иконка **`[1000,553][1015,606]` — видны лишь 15 из 53 px**!
  - `CapsuleActionIcon` задаёт `.size(width = 40.dp, height = 48.dp)` (`105 px` < рекомендуемых `48 dp`).
  - На телефоне без неочевидного горизонтального скролла капсулы недоступны «Иконка и цвет страницы», «Обложка» и **«Удалить страницу»**.
- **Фикс:** Вынести кнопку `⋮` («Ещё») **вне** `horizontalScroll` справа и закрепить её всегда видимой; на ширине `< 420 dp` переместить второстепенные иконки (`История`, `Комментарии`, `Перо → Текст`) внутрь меню `⋮`.

#### `AND-UI-02` — P1 · Системная кнопка Back при открытой шторке навигации (`ModalNavigationDrawer`) закрывает приложение
- **Где:** `app/src/main/kotlin/com/skalda/android/MainActivity.kt:2009-2065`
- **Шаги:** На телефоне нажать `Меню (☰)` → нажать системную кнопку **Назад** (`keyevent 4`).
- **Доказательство:** `dumpsys activity activities` сразу после Back:
  ```text
  topResumedActivity=ActivityRecord{25801420 u0 com.google.android.apps.nexuslauncher/.NexusLauncherActivity t2}
  ```
  В `MainActivity.kt:809` есть `BackHandler(enabled = destination != MainDestination.EDITOR)`, но **нет** `BackHandler(enabled = drawerState.isOpen) { scope.launch { drawerState.close() } }`.
- **Фикс:** Добавить `BackHandler(enabled = drawerState.isOpen) { scope.launch { drawerState.close() } }` рядом с `ModalNavigationDrawer`.

#### `AND-UI-03` — P1 · Полноэкранная рукопись из inline-блока (Mode B): перекрытие тулбара нижней капсулой и выход по Back
- **Где:** `feature-editor/src/main/kotlin/com/skalda/feature/editor/PageEditorScreen.kt:1038-1085` (строка `1061`: `hasFloatingBottomBar = false`)
- **Шаги:** На телефоне открыть страницу с блоком `Поле рукописи` → нажать кнопку «Развернуть на весь экран» → осмотреть нижнюю панель → нажать **Назад**.
- **Доказательство (XML `30_fs_ui.xml`, скриншот `30_mode_b_fullscreen_overlap.png`):**
  - `StylusFloatingToolbar`: `y = 2079..2195`; плавающая нижняя капсула `MainActivity`: `y = 2163..2289` (**32 px жёсткого перекрытия**, закрывающего нижнюю половину `Стилус`, ластика, пера, `Аа`, `RU` и кнопки сворачивания).
  - После нажатия Back: `topResumedActivity = NexusLauncherActivity` (приложение сворачивается в лаунчер вместо возврата к странице).
- **Фикс:** Сообщать `MainActivity` об открытом полноэкранном режиме (`onFullscreenInkChanged`), чтобы скрывать нижнюю капсулу (и освобождать площадь для письма), и добавить `BackHandler(enabled = fullscreenInkBlockId != null) { fullscreenInkBlockId = null; fullscreenInkInitialDoc = null }`.

#### `AND-UI-04` — P1 · В карточке профиля шторки навигации имя `Skalda User` сжато до `S...`, а `Моя Skalda` до `...`
- **Где:** `feature-workspace/src/main/kotlin/com/skalda/feature/workspace/WorkspaceTreeAndSearchUi.kt:116-175`
- **Шаги:** Открыть шторку навигации на телефоне (`312.dp`) при `>= 2` открытых вкладках.
- **Доказательство (XML `02b_drawer_ui.xml`, скриншот `02b_drawer_open.png`):**
  - `Skalda User`: **`[210,138][289,201]`** (`79 px` ≈ `30 dp`, видно только **`S...`**).
  - `Моя Skalda`: **`[265,201][289,243]`** (`24 px` ≈ `9 dp`, видно только **`...`**).
  - Причина: в одной узкой строке рядом с аватаром `42 dp` стоят сразу **3** кнопки `48 dp` (`Открытые вкладки`, `Рукописная страница`, `Новая база данных`).
- **Фикс:** Перенести кнопки быстрых действий (`Вкладки`, `Рукописная страница`, `Новая БД`) отдельной компактной строкой под именем профиля либо в шапку секции `Страницы`.

#### `AND-UI-05` — P1 · Представления БД `Calendar` и `Timeline` полностью игнорируют свойство `Date`
- **Где:** `feature-database/src/main/kotlin/com/skalda/feature/database/DatabaseScreen.kt:470-510, 609-638`
- **Доказательство (код + скриншот `49_db_calendar.png`):**
  - `CalendarDbView:479`: `rows.filterIndexed { idx, _ -> (idx % 30) + 1 == day }` — строки раскидываются по индексу, всегда ровно **30 дней**, нет месяца, дней недели, переключения месяцев и 31-го числа.
  - `TimelineDbView:618`: `val offsetDp = ((idx % 4) * 28).dp` — сдвиг полос задаётся по модулю индекса без оси времени и дат.
  - Дополнительно: в `ListDbView:581` выводится непереведённая строка `"To Do"` / `"In Progress"` / `"Done"` вместо локализованного `displayStatus(...)`; в `GalleryDbView:530` нет превью обложки/содержимого; у `Gallery`, `List` и `Timeline` отсутствуют пустые состояния при `0` записей.
- **Фикс:** Привязать `CalendarDbView` и `TimelineDbView` к реальному `DbPropertyType.DATE` (с календарным месяцем, днями недели и навигацией), перевести статусы в `ListDbView`, добавить пустые состояния для всех видов.

#### `AND-UI-06` — P1 · В БД нет UI управления столбцами (нельзя создать `NUMBER`-колонку), а парсинг чисел использует `Locale.getDefault()`
- **Где:** `core-database/.../WorkspaceDatabase.kt:67-84`, `feature-database/src/main/kotlin/com/skalda/feature/database/DatabaseScreen.kt:264, 356`
- **Доказательство:**
  - Новая БД по умолчанию создаёт только 3 свойства (`Name`, `Status`, `Date`) — `NUMBER` не создаётся, и в `DatabaseScreen.kt` **нет кнопок добавления/переименования/удаления колонок**, группировки или конструктора фильтров `AND/OR`.
  - В строках `264` и `356` вызывается `Locale.getDefault()` (системная локаль ОС) вместо `LocalConfiguration.current.locales[0]` (активная локаль Skalda). При выборе `ru-RU` в приложении на англоязычном устройстве ввод `12,5` / `50%` форматируется и парсится по правилам `en-US`.
- **Фикс:** Передавать `activeLocale` из `LocalConfiguration.current.locales[0]` в `TableDbView`; добавить базовый диалог управления свойствами БД (минимум добавление `Text`, `Number`, `Select`, `Date`, `Checkbox`).

#### `AND-UI-07` — P1 · В меню `/` и пикере блоков отсутствует половина заявленных типов блоков
- **Где:** `feature-editor/src/main/kotlin/com/skalda/feature/editor/PageEditorScreen.kt:886-903`
- **Доказательство (`21_slash_menu_dark.png`, `25_slash_menu_bottom.png`, `25b_slash_very_bottom.xml`):**
  - В UI доступны ровно **15** пунктов: `Поле рукописи`, `Вставить сохранённый набросок`, `Текст`, `Заголовок 1–3`, `Список задач`, `Маркированный`, `Нумерованный`, `Раскрывающийся`, `Выноска`, `Цитата`, `Код`, `Формула`, `Разделитель`.
  - Полностью отсутствуют: `Таблица`, `Изображение`, `Файл`, `Закладка`, `Оглавление`, `Колонки`, `Синхронизируемый блок` и `Связанная БД` (хотя в `FEATURES.md` `EDIT-01`/`EDIT-04`/`DB-10` отмечены `[x]`).
- **Фикс:** Либо добавить пункты в `blockOptions` с полноценным рендером, либо синхронизировать статус в `FEATURES.md` (`[ ]`/`[~]`).

#### `AND-UI-09` — P1 · Отсутствует какой-либо UI для «Шаблонов» (`db_templates` / шаблоны страниц)
- **Где:** Схема `core-database/.../SchemaMigrations.kt:80` (`CREATE TABLE db_templates`); поиск по `app/` и `feature-*/` вернул **0** совпадений (`DbTemplate`, `PageTemplate`, `btn_templates`, `nav_templates`).
- **Доказательство:** В шторке навигации, сайдбаре планшета, меню долгого нажатия `+`, редакторе и `DatabaseScreen` нет точки входа в шаблоны страниц или БД (хотя `FEATURES.md` `DB-10` отмечен `[x]`).
- **Фикс:** Добавить экран/лист шаблонов страниц и БД (или актуализировать матрицу `FEATURES.md`).

---

### Приоритет **P2** (эргономика, клиппинг второстепенных контролов, полировка One UI 9.5)

#### `AND-UI-08` — P2 · В `InlineInkBlockView` на узком телефоне (`411 dp`) кнопки `< 48 dp`, перекрытие touch-зон `Аа` ↔ `Expand` на `36 px`
- **Где:** `feature-editor/src/main/kotlin/com/skalda/feature/editor/ink/InkCanvasAndBlockUi.kt:578-580, 626-747`
- **Доказательство (`01_ui.xml`, `27_ui.xml`):**
  - `toolBtnSize = 32.dp` при `toolbarWidthDp < 420f`: фактические bounds `Стилус` `[184..281]` (`37 dp`), `Перьевая` `[281..368]` (`33 dp`), `Ластик` `[368..455]` (`33 dp`).
  - Иконки внутри этих кнопок визуально/в XML смещены к правому краю.
  - Touch-зоны `Аа` `[814,592][940,718]` и `Развернуть на весь экран` `[904,591][1030,717]` **перекрываются на `36 px`** (`940 - 904 = 36 px`).
  - Маркер перетаскивания блока `⋮⋮` (`[55,1420][181,1546]`) выровнен по нижнему краю высокого блока рукописи вместо верхнего.
  - *Положительно:* все 6 кружков цветов и слайдер `Толщина` в раскрывающейся панели (`28_inline_ink_colors.png`) видны полностью без обрезки.
- **Фикс:** Увеличить промежуток между `Аа` и `Expand` (либо перенести `Undo/Redo` в компактную вторую строку при `< 360 dp`), выровнять `⋮⋮` по `Alignment.Top` для высоких блоков.

#### `AND-UI-10` — P2 · Поиск выводит заголовок `Untitled` вместо реального заголовка страницы `PersistTitle`
- **Где:** `feature-workspace/src/main/kotlin/com/skalda/feature/workspace/WorkspaceTreeAndSearchUi.kt:1403` (и запрос FTS5 в `:core-database`)
- **Доказательство (скриншот `52_search_results.png`):** При поиске `PersistCheck123` найдена `1` запись (`[PersistCheck123]`), однако заголовок карточки результата — **`Untitled`** вместо `PersistTitle`.
- **Фикс:** В SQL-запросе FTS5 подставлять заголовок родительской страницы (`COALESCE(parent_page.title, hit.title)`).

#### `AND-UI-11` — P2 · Плейсхолдер фильтра в слэш-меню переносится на 2 строки внутри `singleLine = true` поля
- **Где:** `feature-editor/src/main/kotlin/com/skalda/feature/editor/PageEditorScreen.kt:938`
- **Доказательство (`21_slash_menu_dark.png`):** Текст «Фильтр блоков (/рукопись, /рисунок…)» ломается на 2 строки, растягивая поле поиска.
- **Фикс:** Сократить строку `editor_slash_filter_hint` до «Поиск блока (/рукопись…)» или добавить `maxLines = 1`.

#### `AND-UI-12` — P2 · Ввод `/` в середине строки не открывает слэш-меню; на панели над IME нет кнопок `B/I/U/S`
- **Где:** `feature-editor/src/main/kotlin/com/skalda/feature/editor/PageEditorScreen.kt:735-755`
- **Доказательство (`22_editor_ime_formatting.png`, `22b_slash_trigger.xml`):** Панель над IME аккуратно заменяет нижнюю капсулу, но содержит только вставку блоков (`+`, `T`, `Todo`, `Bullet`, `<>`, `Ink`), без inline-маркеров (`Bold`, `Italic`, `Underline`, `Strike`).
- **Фикс:** Добавить inline-переключатели стилей текста (или сделать прокручиваемый ряд) и поддержать триггер `/` в начале слова.

#### `AND-UI-13` — P2 · `QuickCreateDropdownMenu` использует стандартные острые углы M3 (`4.dp`)
- **Где:** `feature-workspace/src/main/kotlin/com/skalda/feature/workspace/WorkspaceTreeAndSearchUi.kt:655`
- **Доказательство (`04_phone_longpress_plus.png`):** Контрастирует со скруглениями One UI 9.5 (`24–28 dp`).
- **Фикс:** Задать `shape = RoundedCornerShape(22.dp)` у `DropdownMenu`.

#### `AND-UI-14` — P2 · На планшете при прокрутке ниже обложки активный корешок `Tab 0` остаётся цветом обложки
- **Где:** `app/src/main/kotlin/com/skalda/android/MainActivity.kt` / `TabletIndexCardStrip`
- **Доказательство (`16_tablet_dark_tab0_cover.png`):** Когда `fjord-mist` прокручена вверх за край, синий корешок `#243544` резко граничит с тёмно-коричневым телом листа `#25201C`.
- **Фикс:** Плавно интерполировать фон активного корешка от `cover.top` к `sheetSurface`, когда `scrollOffset > coverHeight`.

#### `AND-UI-15` — P2 · В `InkLibraryPickerSheet` карточка `PersistTitle` без миниатюры и слишком яркая белая подложка в тёмной теме
- **Где:** `feature-editor/src/main/kotlin/com/skalda/feature/editor/ink/InkRecognitionSheets.kt:682-790`
- **Доказательство (`26_ink_library_picker.png`):** Миниатюра `дом` отрисована на чисто белой карточке поверх тёмной шторки; у записи `PersistTitle (Штрихов: 2)` нет превью.
- **Фикс:** Тонировать фон превью под `palette.cardSurface` (с инверсией `ink_primary` в тёмной теме) и рисовать векторный fallback-эскиз, если `previewAsset` отсутствует.

#### `AND-UI-16` — P2 · На узком телефоне в `Mode A` тулбар стилуса прячет часть инструментов без индикатора прокрутки
- **Где:** `feature-editor/src/main/kotlin/com/skalda/feature/editor/ink/StylusFloatingToolbar.kt:260`
- **Доказательство (`31_mode_a_ink_phone.png`):** На `411 dp` видны `Стилус`, ластик, две почти одинаковые иконки ручек, `Аа`, `RU`, `▾`, а `Карандаш`, кружок цвета, `Undo`, `Redo` и `Лассо` скрыты в `horizontalScroll` без видимого края/градиента. Плейсхолдер заголовка усекается до `Рукописная заме...`.
- **Фикс:** Добавить градиент-индикатор скролла (или вынести цвет и `Undo/Redo` на компактную строку), различить иконки `Ballpoint` vs `Fountain`.

#### `AND-UI-17` — P2 · В шторке `Аа` единственное слово `дом` показано дважды (чип + поле ввода)
- **Где:** `feature-editor/src/main/kotlin/com/skalda/feature/editor/ink/InkRecognitionSheets.kt:260-360`
- **Доказательство (`29_aa_recognition_sheet.png`):** Подсказка «Нажмите на выделенное слово, чтобы выбрать другой вариант» отображается, даже когда альтернатив нет (`1` вариант). Языки (`Русский ✓`, `English`) при этом без дублей.
- **Фикс:** Показывать строку чипов только если `candidates.size > 1` (или хотя бы одно слово имеет альтернативы).

#### `AND-UI-18` — P2 · Малый размер touch-зоны закрытия `×` в `InkModelQuietDownloadBanner`
- **Где:** `feature-editor/src/main/kotlin/com/skalda/feature/editor/ink/InkCanvasAndBlockUi.kt:1069`
- **Доказательство (`33_mlkit_download_banner.png`):** `.size(28.dp)` `< 48.dp`.
- **Фикс:** Увеличить кликабельный контейнер до `44–48.dp` (сохраняя размер глифа `15.dp`).

#### `AND-UI-19` — P2 · Мелкие огрехи в Настройках и Sharesheet (`ManualColorPickerDialog`, `ClipData`, орфография)
- **`SettingsScreen.kt:1142` (`42_manual_color_picker_moss.png`):** В `ManualColorPickerDialog` 7-й кружок пресета (`Damson Plum`) обрезан наполовину, 8-й (`Espresso`) скрыт в горизонтальном скролле без индикатора — заменить на `FlowRow` (4×2) или `Arrangement.SpaceBetween`.
- **`MainActivity.kt:780-788` (`logcat` при `Share logs`):** `ChooserPreview` пишет `Permission Denial` на `content://.../skalda-diagnostics.log` (сам Sharesheet открывается и работает без краша). Добавить `sendIntent.clipData = ClipData.newRawUri(file.name, contentUri)`.
- **Локализация (`40_settings_middle.png`, `41_settings_bottom.png`):** Разнобой написания «оффлайн» (`Оффлайн-языки`, `Загружен оффлайн`) vs «офлайн» (`полностью офлайн`); на `411 dp` заголовок `Экспорт полной копии (.skalda.zi...` усекается.
- **Заголовок БД (`45_db_table_en.png`):** `Untitled Database` переносится в 2 строки на телефоне — уменьшить размер шрифта в `OneUiCollapsibleHeader` при `maxLines = 1` / `autoSize`.

---

## 5. Проверка «S Pen», утечек Material 3 и чистоты `logcat`

- **«S Pen» в UI и `strings.xml`:** **0 совпадений** (встречается только в legacy-массиве миграции `MainActivity.kt:2507-2508`).
- **Жёстко зашитые цвета Material 3 (purple/blue/hex) вне файлов токенов:** **0 совпадений** (единственный `Color(0x...)` — тень `Color(0xFF000000)` в `OneUiComponents.kt:1003`).
- **`logcat` за всю сессию (`AndroidRuntime:E`, `System.err:W`, `libc:F`, `DEBUG:F`, `ActivityManager:W` ANR/crash/kill):** **0 крашей, 0 ANR, 0 нативных ошибок**. Единственное предупреждение — `ChooserPreview` без `ClipData` в `launchQuickShare` (см. `AND-UI-19`).

---

## 6. Рекомендуемый порядок исправлений (Фаза 7)
1. **Сначала (вместе с `AND-DATA-01`):** `AND-UI-02` (`BackHandler` на Drawer), `AND-UI-03` (`hasFloatingBottomBar` + `BackHandler` в Mode B Fullscreen), `AND-UI-01` (закрепить `⋮` в верхней капсуле).
2. **Далее P1:** `AND-UI-04` (шапка профиля в Drawer), `AND-UI-06` (`Locale` из `LocalConfiguration` + UI управления колонками БД), `AND-UI-05` (реальная привязка `Calendar`/`Timeline` к `Date`, переведённый статус в `List`), `AND-UI-07` / `AND-UI-09` (довести блоки и шаблоны либо обновить `FEATURES.md`).
3. **Полировка P2:** `AND-UI-08`, `AND-UI-10`…`AND-UI-19`.
