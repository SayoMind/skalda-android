package com.skalda.feature.database

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.skalda.core.database.DatabaseNumberFormat
import com.skalda.core.designsystem.*
import com.skalda.core.designsystem.R as DsR
import com.skalda.core.model.*
import com.skalda.core.rust.SkaldaRustBridge
import java.util.Locale
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields
import com.skalda.core.database.DatabaseCells

@Composable
fun DatabaseScreen(
    databasePage: PageMeta,
    properties: List<DbProperty>,
    rows: List<DbRow>,
    views: List<DbView>,
    hasFloatingBottomBar: Boolean = true,
    readOnly: Boolean = false,
    onAddRow: (title: String) -> Unit,
    onAddInkRow: (title: String) -> Unit = onAddRow,
    onUpdateCell: (rowPageId: String, propertyId: String, value: String) -> Unit,
    onOpenRowPage: (rowPageId: String) -> Unit,
    onAddInkToRow: (rowPageId: String) -> Unit = onOpenRowPage,
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    var activeViewType by remember(databasePage.id) {
        mutableStateOf(views.firstOrNull()?.type ?: DbViewType.TABLE)
    }
    var filterText by remember { mutableStateOf("") }
    var sortDesc by remember { mutableStateOf(false) }

    val filteredRows = remember(rows, filterText, sortDesc) {
        val list = if (filterText.isBlank()) rows else rows.filter {
            it.page.title.contains(filterText, ignoreCase = true) ||
                it.cells.values.any { v -> v.contains(filterText, ignoreCase = true) }
        }
        if (sortDesc) list.sortedByDescending { it.page.title } else list.sortedBy { it.page.title }
    }

    var showNewRowDialog by remember { mutableStateOf(false) }

    val untitledStr = stringResource(DsR.string.untitled)
    val untitledDbStr = stringResource(DsR.string.untitled_database)
    val navBarsBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomClearance = if (hasFloatingBottomBar) 108.dp + navBarsBottom else 24.dp

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.sheetSurface)
            .imePadding()
    ) {
        OneUiCollapsibleHeader(
            title = SkaldaLocaleManager.resolveDisplayTitle(
                databasePage.title,
                untitledStr,
                isDatabase = true,
                untitledDatabaseLabel = untitledDbStr
            ),
            subtitle = stringResource(DsR.string.db_items_count_fmt, filteredRows.size),
            actions = {
                if (!readOnly) OneUiTonalIconButton(
                    icon = Icons.Outlined.Draw,
                    contentDescription = stringResource(DsR.string.db_new_ink_entry),
                    onClick = { onAddInkRow("") }
                )
                OneUiTonalIconButton(
                    icon = Icons.Outlined.SortByAlpha,
                    contentDescription = stringResource(DsR.string.db_sort),
                    onClick = { sortDesc = !sortDesc }
                )
                if (!readOnly) OneUiTonalIconButton(
                    icon = Icons.Outlined.Add,
                    contentDescription = stringResource(DsR.string.db_new_item),
                    onClick = { showNewRowDialog = true }
                )
            }
        )

        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            maxItemsInEachRow = 3,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            DbViewType.entries.forEach { viewType ->
                val label = when (viewType) {
                    DbViewType.TABLE -> stringResource(DsR.string.db_view_table)
                    DbViewType.BOARD -> stringResource(DsR.string.db_view_board)
                    DbViewType.CALENDAR -> stringResource(DsR.string.db_view_calendar)
                    DbViewType.GALLERY -> stringResource(DsR.string.db_view_gallery)
                    DbViewType.LIST -> stringResource(DsR.string.db_view_list)
                    DbViewType.TIMELINE -> stringResource(DsR.string.db_view_timeline)
                }
                val selected = activeViewType == viewType
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                        .background(if (selected) palette.accentContainer else Color.Transparent)
                        .clickable { activeViewType = viewType }
                        .heightIn(min = 44.dp).padding(horizontal = 3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(label, style = MaterialTheme.typography.labelLarge,
                        color = if (selected) palette.onAccentContainer else palette.inkSecondary,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }

        OutlinedTextField(
            value = filterText,
            onValueChange = { filterText = it },
            placeholder = { Text(stringResource(DsR.string.db_filter_placeholder)) },
            singleLine = true,
            leadingIcon = { Icon(Icons.Outlined.FilterList, contentDescription = null) },
            shape = RoundedCornerShape(16.dp),
            colors = skaldaOutlinedTextFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        )

        Box(modifier = Modifier.weight(1f).padding(bottom = bottomClearance)) {
            when (activeViewType) {
                DbViewType.TABLE -> BoxWithConstraints(Modifier.fillMaxSize()) {
                    val columns = properties.count { it.type != DbPropertyType.TITLE } + 1
                    val width = ((maxWidth - 60.dp) / columns).coerceIn(94.dp, 168.dp)
                    TableDbView(width, readOnly, properties, filteredRows, onUpdateCell, onOpenRowPage)
                }
                DbViewType.BOARD -> BoardDbView(readOnly, properties, filteredRows, onUpdateCell, onOpenRowPage, onAddInkToRow)
                DbViewType.CALENDAR -> DatedRows(properties, filteredRows, true, onOpenRowPage)
                DbViewType.GALLERY -> GalleryDbView(filteredRows, onOpenRowPage)
                DbViewType.LIST -> ListDbView(properties, filteredRows, onOpenRowPage)
                DbViewType.TIMELINE -> DatedRows(properties, filteredRows, false, onOpenRowPage)
            }
        }
    }

    if (!readOnly && showNewRowDialog) {
        var rowTitle by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewRowDialog = false },
            containerColor = palette.elevatedMenuSurface,
            titleContentColor = palette.inkPrimary,
            textContentColor = palette.inkPrimary,
            title = { Text(stringResource(DsR.string.db_new_item), fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = rowTitle,
                    onValueChange = { rowTitle = it },
                    placeholder = { Text(stringResource(DsR.string.db_col_title)) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = skaldaOutlinedTextFieldColors()
                )
            },
            confirmButton = {
                SkaldaPrimaryButton(
                    text = stringResource(DsR.string.common_create),
                    onClick = {
                        onAddRow(rowTitle.trim())
                        showNewRowDialog = false
                    }
                )
            },
            dismissButton = {
                TextButton(onClick = { showNewRowDialog = false }) {
                    Text(stringResource(DsR.string.common_cancel), color = palette.inkSecondary)
                }
            }
        )
    }
}

private val editableTypes = setOf(
    DbPropertyType.NUMBER, DbPropertyType.TEXT, DbPropertyType.DATE, DbPropertyType.CHECKBOX,
    DbPropertyType.STATUS, DbPropertyType.SELECT, DbPropertyType.URL, DbPropertyType.EMAIL, DbPropertyType.PHONE
)

@Composable
private fun TableDbView(
    columnWidth: androidx.compose.ui.unit.Dp,
    readOnly: Boolean,
    properties: List<DbProperty>,
    rows: List<DbRow>,
    onUpdateCell: (String, String, String) -> Unit,
    onOpenRowPage: (String) -> Unit
) {
    val palette = LocalSkaldaPalette.current
    val untitledStr = stringResource(DsR.string.untitled)
    var editingCell by remember { mutableStateOf<Triple<String, DbProperty, String>?>(null) }

    val hScroll = rememberScrollState()
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .horizontalScroll(hScroll)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(palette.tonalSurface)
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Text(
                    text = stringResource(DsR.string.db_col_title),
                    fontWeight = FontWeight.Bold,
                    color = palette.inkPrimary,
                    modifier = Modifier.width(columnWidth)
                )
                properties.filter { it.type != DbPropertyType.TITLE }.forEach { prop ->
                    Text(
                        text = propertyLabel(prop),
                        fontWeight = FontWeight.Bold,
                        color = palette.inkPrimary,
                        modifier = Modifier.width(columnWidth)
                    )
                }
            }
        }
        items(rows, key = { it.page.id }) { row ->
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = palette.tonalSurface.copy(alpha = 0.65f)
            ) {
                Row(
                    modifier = Modifier
                        .clickable { onOpenRowPage(row.page.id) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = SkaldaLocaleManager.resolveDisplayTitle(row.page.title, untitledStr),
                        color = palette.inkPrimary,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(columnWidth)
                    )
                    properties.filter { it.type != DbPropertyType.TITLE }.forEach { prop ->
                        val rawCell = row.cells[prop.id].orEmpty()
                        val raw = DatabaseCells.display(rawCell)
                        val options = remember(prop) { DatabaseCells.options(prop) }
                        val option = options.firstOrNull { it.id == raw || it.name == raw }
                        val isStatusLike = prop.type == DbPropertyType.STATUS || prop.type == DbPropertyType.SELECT
                        val isNumberLike = prop.type == DbPropertyType.NUMBER
                        val isFormulaLike = prop.type == DbPropertyType.FORMULA
                        val activeLocale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
                        val display = when {
                            isFormulaLike -> {
                                val expr = Regex(""""expression"\s*:\s*"((?:\\.|[^"\\])*)"""")
                                    .find(prop.configJson ?: "")
                                    ?.groupValues?.getOrNull(1)
                                    ?.replace("\\\"", "\"")
                                    ?.takeIf { it.isNotBlank() }
                                    ?: raw
                                if (expr.isBlank()) "—" else {
                                    val namedFields = buildMap<String, String> {
                                        properties.forEach { pDef ->
                                            put(pDef.name, DatabaseCells.display(row.cells[pDef.id].orEmpty()))
                                        }
                                    }
                                    SkaldaRustBridge.evalFormula(expr, namedFields)
                                }
                            }
                            raw.isBlank() -> "—"
                            isStatusLike -> option?.let { optionLabel(it) } ?: raw
                            isNumberLike -> {
                                val parsed = DatabaseNumberFormat.tryParseFlexibleNumber(raw, activeLocale)
                                if (parsed != null) {
                                    val fmt = DatabaseNumberFormat.extractPropertyNumberFormat(prop.configJson)
                                    DatabaseNumberFormat.formatNumber(parsed, fmt, activeLocale)
                                } else {
                                    raw
                                }
                            }
                            else -> raw
                        }
                        Box(
                            modifier = Modifier
                                .width(columnWidth)
                                .clickable(enabled = !readOnly && prop.type in editableTypes) {
                                    if (isStatusLike) {
                                        if (options.isNotEmpty()) {
                                            val next = options[(options.indexOfFirst { it == option } + 1) % options.size]
                                            onUpdateCell(row.page.id, prop.id, DatabaseCells.encode(prop.type, next.id, activeLocale)!!)
                                        }
                                    } else if (prop.type == DbPropertyType.CHECKBOX) {
                                        onUpdateCell(row.page.id, prop.id, (raw != "true").toString())
                                    } else {
                                        editingCell = Triple(row.page.id, prop, raw)
                                    }
                                }
                        ) {
                            if (isStatusLike && raw.isNotBlank()) {
                                val (chipBg, chipFg) = ConceptATokens.resolveDatabaseTagColor(
                                    raw,
                                    palette.tokens.cardSurface,
                                    palette.isDark
                                )
                                Surface(
                                    shape = RoundedCornerShape(concentricInnerRadius(18.dp, 10.dp)),
                                    color = Color(chipBg.toComposeInt())
                                ) {
                                    Text(
                                        text = display,
                                        color = Color(chipFg.toComposeInt()),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            } else {
                                Text(
                                    text = display,
                                    color = palette.inkSecondary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    editingCell?.takeUnless { readOnly }?.let { (rowId, prop, initialVal) ->
        var valueInput by remember(rowId, prop.id) { mutableStateOf(initialVal) }
        val original = rows.firstOrNull { it.page.id == rowId }?.cells?.get(prop.id)
        val payload = DatabaseCells.encode(prop.type, valueInput, androidx.compose.ui.platform.LocalConfiguration.current.locales[0], original)
        AlertDialog(
            onDismissRequest = { editingCell = null },
            containerColor = palette.elevatedMenuSurface,
            title = {
                Text(
                    text = stringResource(DsR.string.db_edit_value_title_fmt, propertyLabel(prop)),
                    color = palette.inkPrimary,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                OutlinedTextField(
                    value = valueInput,
                    isError = payload == null,
                    onValueChange = { valueInput = it },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = skaldaOutlinedTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                SkaldaPrimaryButton(
                    text = stringResource(DsR.string.common_save),
                    enabled = payload != null,
                    onClick = {
                        if (payload == null) return@SkaldaPrimaryButton
                        if (valueInput != initialVal) onUpdateCell(rowId, prop.id, payload)
                        editingCell = null
                    }
                )
            },
            dismissButton = {
                TextButton(onClick = { editingCell = null }) {
                    Text(stringResource(DsR.string.common_cancel), color = palette.inkSecondary)
                }
            }
        )
    }
}

@Composable
private fun BoardDbView(
    readOnly: Boolean,
    properties: List<DbProperty>,
    rows: List<DbRow>,
    onUpdateCell: (String, String, String) -> Unit,
    onOpenRowPage: (String) -> Unit,
    onAddInkToRow: (String) -> Unit
) {
    val palette = LocalSkaldaPalette.current
    val untitledStr = stringResource(DsR.string.untitled)
    val statusProp = properties.firstOrNull { it.type == DbPropertyType.STATUS || it.type == DbPropertyType.SELECT }
    val options = statusProp?.let { DatabaseCells.options(it) }.orEmpty()
    val groups = options.map { it.id to optionLabel(it) }.ifEmpty { listOf("" to stringResource(DsR.string.db_col_title)) }
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(groups.size) { gIdx ->
            val (wireGroup, displayGroup) = groups[gIdx]
            val groupRows = rows.filter { row ->
                val raw = DatabaseCells.display(statusProp?.let { row.cells[it.id] })
                val id = options.firstOrNull { it.id == raw || it.name == raw }?.id ?: groups.first().first
                id == wireGroup
            }
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = palette.tonalSurface,
                modifier = Modifier
                    .width(268.dp)
                    .fillMaxHeight()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "$displayGroup (${groupRows.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.inkPrimary
                    )
                    Spacer(Modifier.height(10.dp))
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(groupRows, key = { it.page.id }) { row ->
                            OneUiSquircleIsland(
                                cornerRadius = concentricInnerRadius(26.dp, 12.dp),
                                contentPadding = PaddingValues(12.dp)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenRowPage(row.page.id) },
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = SkaldaLocaleManager.resolveDisplayTitle(row.page.title, untitledStr),
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.inkPrimary
                                    )
                                    if (!readOnly && statusProp != null && options.size > 1) {
                                        val nextPair = groups[(gIdx + 1) % groups.size]
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            SkaldaTonalButton(
                                                text = stringResource(DsR.string.db_move_to_fmt, nextPair.second),
                                                onClick = {
                                                    onUpdateCell(row.page.id, statusProp.id, DatabaseCells.encode(statusProp.type, nextPair.first, Locale.getDefault())!!)
                                                },
                                                modifier = Modifier.weight(1f)
                                            )
                                            OneUiTonalIconButton(
                                                icon = Icons.Outlined.Draw,
                                                contentDescription = stringResource(DsR.string.block_ink),
                                                onClick = { onAddInkToRow(row.page.id) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun propertyLabel(prop: DbProperty): String = when {
    prop.type == DbPropertyType.STATUS && prop.name == "Status" -> stringResource(DsR.string.db_column_status)
    prop.type == DbPropertyType.DATE && prop.name == "Date" -> stringResource(DsR.string.db_column_date)
    else -> prop.name
}

@Composable
private fun optionLabel(option: DbSelectOption): String = when (option.name) {
    "To Do" -> stringResource(DsR.string.db_status_todo)
    "In Progress" -> stringResource(DsR.string.db_status_in_progress)
    "Done" -> stringResource(DsR.string.db_status_done)
    else -> option.name
}

@Composable
private fun GalleryDbView(rows: List<DbRow>, onOpenRowPage: (String) -> Unit) {
    val palette = LocalSkaldaPalette.current
    val untitledStr = stringResource(DsR.string.untitled)
    LazyVerticalGrid(
        columns = GridCells.Adaptive(160.dp),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(rows, key = { it.page.id }) { row ->
            OneUiSquircleIsland(contentPadding = PaddingValues(0.dp)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenRowPage(row.page.id) }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(84.dp)
                            .background(palette.accentContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(row.page.icon ?: "🗂️", style = MaterialTheme.typography.headlineMedium)
                    }
                    Text(
                        text = SkaldaLocaleManager.resolveDisplayTitle(row.page.title, untitledStr),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ListDbView(
    properties: List<DbProperty>,
    rows: List<DbRow>,
    onOpenRowPage: (String) -> Unit
) {
    val palette = LocalSkaldaPalette.current
    val untitledStr = stringResource(DsR.string.untitled)
    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(rows, key = { it.page.id }) { row ->
            OneUiSquircleIsland(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenRowPage(row.page.id) },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = SkaldaLocaleManager.resolveDisplayTitle(row.page.title, untitledStr),
                        fontWeight = FontWeight.SemiBold,
                        color = palette.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    val tag = properties.firstOrNull { it.type != DbPropertyType.TITLE }?.let { prop ->
                        val value = DatabaseCells.display(row.cells[prop.id])
                        DatabaseCells.options(prop).firstOrNull { it.id == value || it.name == value }
                            ?.let { optionLabel(it) } ?: value
                    }
                    if (!tag.isNullOrBlank()) {
                        val (chipBg, chipFg) = ConceptATokens.resolveDatabaseTagColor(
                            tag,
                            palette.tokens.cardSurface,
                            palette.isDark
                        )
                        Surface(
                            shape = RoundedCornerShape(concentricInnerRadius(26.dp, 16.dp)),
                            color = Color(chipBg.toComposeInt())
                        ) {
                            Text(
                                text = tag,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(chipFg.toComposeInt()),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DatedRows(properties: List<DbProperty>, rows: List<DbRow>, calendar: Boolean, onOpen: (String) -> Unit) {
    val palette = LocalSkaldaPalette.current
    val dateId = properties.firstOrNull { it.type == DbPropertyType.DATE }?.id
    val grouped = remember(rows, dateId) { rows.groupBy { DatabaseCells.date(it.cells[dateId]) } }
    val dates = grouped.keys.filterNotNull().sorted()
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val formatter = DateTimeFormatter.ofPattern("LLLL yyyy", locale)
    val firstDay = WeekFields.of(locale).firstDayOfWeek.value
    val untitled = stringResource(DsR.string.untitled)
    LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (calendar) {
            val months = dates.map { YearMonth.from(it) }.distinct().ifEmpty { listOf(YearMonth.now()) }
            items(months) { month ->
                Text(month.format(formatter), color = palette.inkPrimary, fontWeight = FontWeight.Bold)
                val offset = (month.atDay(1).dayOfWeek.value - firstDay + 7) % 7
                Row(Modifier.fillMaxWidth()) {
                    for (column in 0..6) {
                        val day = java.time.DayOfWeek.of((firstDay - 1 + column) % 7 + 1)
                        Text(day.getDisplayName(java.time.format.TextStyle.SHORT, locale),
                            modifier = Modifier.weight(1f), color = palette.inkSecondary,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            style = MaterialTheme.typography.labelSmall)
                    }
                }
                val count = month.lengthOfMonth()
                for (week in 0 until (offset + count + 6) / 7) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        for (column in 0..6) {
                            val day = week * 7 + column - offset + 1
                            val date = if (day in 1..count) month.atDay(day) else null
                            val entries = if (date != null) grouped[date].orEmpty() else emptyList()
                            Column(Modifier.weight(1f).padding(vertical = 2.dp).clip(RoundedCornerShape(10.dp))
                                .background(if (entries.isEmpty()) Color.Transparent else palette.accentContainer)
                                .padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                if (date != null) Text(day.toString(), color = palette.inkPrimary)
                                entries.forEach { row ->
                                    Text(SkaldaLocaleManager.resolveDisplayTitle(row.page.title, untitled),
                                        style = MaterialTheme.typography.labelSmall, color = palette.onAccentContainer,
                                        modifier = Modifier.clickable { onOpen(row.page.id) }.padding(3.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
        val entries = if (calendar) grouped[null].orEmpty() else dates.flatMap { grouped[it].orEmpty() } + grouped[null].orEmpty()
        items(entries, key = { it.page.id }) { row ->
            OneUiSquircleIsland {
                Row(Modifier.fillMaxWidth().clickable { onOpen(row.page.id) }.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(DatabaseCells.display(row.cells[dateId]).ifBlank { "—" }, color = palette.inkSecondary)
                    Text(SkaldaLocaleManager.resolveDisplayTitle(row.page.title, untitled), color = palette.inkPrimary)
                }
            }
        }
    }
}
