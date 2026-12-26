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
import java.util.Locale

@Composable
fun DatabaseScreen(
    databasePage: PageMeta,
    properties: List<DbProperty>,
    rows: List<DbRow>,
    views: List<DbView>,
    hasFloatingBottomBar: Boolean = true,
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
                OneUiTonalIconButton(
                    icon = Icons.Outlined.Draw,
                    contentDescription = stringResource(DsR.string.db_new_ink_entry),
                    onClick = { onAddInkRow("") }
                )
                OneUiTonalIconButton(
                    icon = Icons.Outlined.SortByAlpha,
                    contentDescription = stringResource(DsR.string.db_sort),
                    onClick = { sortDesc = !sortDesc }
                )
                OneUiTonalIconButton(
                    icon = Icons.Outlined.Add,
                    contentDescription = stringResource(DsR.string.db_new_item),
                    onClick = { showNewRowDialog = true }
                )
            }
        )

        // View switcher pills for all 6 views
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(DbViewType.entries) { viewType ->
                val label = when (viewType) {
                    DbViewType.TABLE -> stringResource(DsR.string.db_view_table)
                    DbViewType.BOARD -> stringResource(DsR.string.db_view_board)
                    DbViewType.CALENDAR -> stringResource(DsR.string.db_view_calendar)
                    DbViewType.GALLERY -> stringResource(DsR.string.db_view_gallery)
                    DbViewType.LIST -> stringResource(DsR.string.db_view_list)
                    DbViewType.TIMELINE -> stringResource(DsR.string.db_view_timeline)
                }
                SkaldaSelectablePill(
                    text = label,
                    selected = activeViewType == viewType,
                    onClick = { activeViewType = viewType }
                )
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
                DbViewType.TABLE -> TableDbView(properties, filteredRows, onUpdateCell, onOpenRowPage)
                DbViewType.BOARD -> BoardDbView(properties, filteredRows, onUpdateCell, onOpenRowPage, onAddInkToRow)
                DbViewType.CALENDAR -> CalendarDbView(filteredRows, onOpenRowPage)
                DbViewType.GALLERY -> GalleryDbView(filteredRows, onOpenRowPage)
                DbViewType.LIST -> ListDbView(properties, filteredRows, onOpenRowPage)
                DbViewType.TIMELINE -> TimelineDbView(filteredRows, onOpenRowPage)
            }
        }
    }

    if (showNewRowDialog) {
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
                        if (rowTitle.isNotBlank()) {
                            onAddRow(rowTitle.trim())
                            showNewRowDialog = false
                        }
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

@Composable
private fun TableDbView(
    properties: List<DbProperty>,
    rows: List<DbRow>,
    onUpdateCell: (String, String, String) -> Unit,
    onOpenRowPage: (String) -> Unit
) {
    val palette = LocalSkaldaPalette.current
    val untitledStr = stringResource(DsR.string.untitled)
    val todoLabel = stringResource(DsR.string.db_status_todo)
    val inProgressLabel = stringResource(DsR.string.db_status_in_progress)
    val doneLabel = stringResource(DsR.string.db_status_done)
    val statusCycle = listOf("To Do", "In Progress", "Done")
    fun displayStatus(wire: String): String = when (wire.lowercase()) {
        "to do" -> todoLabel
        "in progress" -> inProgressLabel
        "done" -> doneLabel
        else -> wire
    }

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
                    modifier = Modifier.width(168.dp)
                )
                properties.filter { it.type != DbPropertyType.TITLE }.forEach { prop ->
                    Text(
                        text = prop.name,
                        fontWeight = FontWeight.Bold,
                        color = palette.inkPrimary,
                        modifier = Modifier.width(136.dp)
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
                        modifier = Modifier.width(168.dp)
                    )
                    properties.filter { it.type != DbPropertyType.TITLE }.forEach { prop ->
                        val rawCell = row.cells[prop.id].orEmpty()
                        val raw = rawCell.trim().trim('"')
                        val isStatusLike = prop.type == DbPropertyType.STATUS || prop.type == DbPropertyType.SELECT
                        val isNumberLike = prop.type == DbPropertyType.NUMBER
                        val activeLocale = Locale.getDefault()
                        val display = when {
                            raw.isBlank() -> "—"
                            isStatusLike -> displayStatus(raw)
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
                                .width(136.dp)
                                .clickable {
                                    if (isStatusLike) {
                                        val curIdx = statusCycle.indexOfFirst { it.equals(raw, ignoreCase = true) }
                                        val next = statusCycle[(curIdx + 1) % statusCycle.size]
                                        onUpdateCell(row.page.id, prop.id, "\"$next\"")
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
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    editingCell?.let { (rowId, prop, initialVal) ->
        var valueInput by remember(rowId, prop.id) { mutableStateOf(initialVal) }
        AlertDialog(
            onDismissRequest = { editingCell = null },
            containerColor = palette.elevatedMenuSurface,
            title = {
                Text(
                    text = stringResource(DsR.string.db_edit_value_title_fmt, prop.name),
                    color = palette.inkPrimary,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                OutlinedTextField(
                    value = valueInput,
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
                    onClick = {
                        val trimmed = valueInput.trim()
                        val payload = if (prop.type == DbPropertyType.NUMBER) {
                            val parsed = DatabaseNumberFormat.tryParseFlexibleNumber(trimmed, Locale.getDefault())
                            if (parsed != null) {
                                DatabaseNumberFormat.formatJsonNumber(parsed)
                            } else {
                                val escaped = trimmed.replace("\\", "\\\\").replace("\"", "\\\"")
                                "\"$escaped\""
                            }
                        } else {
                            val escaped = trimmed.replace("\\", "\\\\").replace("\"", "\\\"")
                            "\"$escaped\""
                        }
                        onUpdateCell(rowId, prop.id, payload)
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
    properties: List<DbProperty>,
    rows: List<DbRow>,
    onUpdateCell: (String, String, String) -> Unit,
    onOpenRowPage: (String) -> Unit,
    onAddInkToRow: (String) -> Unit
) {
    val palette = LocalSkaldaPalette.current
    val untitledStr = stringResource(DsR.string.untitled)
    val statusProp = properties.firstOrNull { it.type == DbPropertyType.STATUS || it.type == DbPropertyType.SELECT }
    val groups = listOf(
        "To Do" to stringResource(DsR.string.db_status_todo),
        "In Progress" to stringResource(DsR.string.db_status_in_progress),
        "Done" to stringResource(DsR.string.db_status_done)
    )
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(groups.size) { gIdx ->
            val (wireGroup, displayGroup) = groups[gIdx]
            val groupRows = rows.filter { row ->
                val valStr = statusProp?.let { row.cells[it.id]?.trim('"') } ?: "To Do"
                valStr.equals(wireGroup, ignoreCase = true) || (wireGroup == "To Do" && valStr.isBlank())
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
                                    if (statusProp != null) {
                                        val nextPair = groups[(gIdx + 1) % groups.size]
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            SkaldaTonalButton(
                                                text = stringResource(DsR.string.db_move_to_fmt, nextPair.second),
                                                onClick = {
                                                    onUpdateCell(row.page.id, statusProp.id, "\"${nextPair.first}\"")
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
private fun CalendarDbView(rows: List<DbRow>, onOpenRowPage: (String) -> Unit) {
    val palette = LocalSkaldaPalette.current
    LazyVerticalGrid(
        columns = GridCells.Fixed(7),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items((1..30).toList()) { day ->
            val dayRows = rows.filterIndexed { idx, _ -> (idx % 30) + 1 == day }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.tonalSurface.copy(alpha = 0.65f),
                modifier = Modifier.height(74.dp)
            ) {
                Column(modifier = Modifier.padding(6.dp)) {
                    Text(
                        text = "$day",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = palette.inkSecondary
                    )
                    dayRows.take(2).forEach { r ->
                        Text(
                            text = SkaldaLocaleManager.resolveDisplayTitle(
                                r.page.title,
                                stringResource(DsR.string.untitled)
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accentText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clickable { onOpenRowPage(r.page.id) }
                        )
                    }
                }
            }
        }
    }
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
                    val tag = properties.firstOrNull { it.type != DbPropertyType.TITLE }
                        ?.let { row.cells[it.id]?.trim('"') }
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
private fun TimelineDbView(rows: List<DbRow>, onOpenRowPage: (String) -> Unit) {
    val palette = LocalSkaldaPalette.current
    val untitledStr = stringResource(DsR.string.untitled)
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(rows.indices.toList()) { idx ->
            val row = rows[idx]
            val offsetDp = ((idx % 4) * 28).dp
            Row(modifier = Modifier.fillMaxWidth().padding(start = offsetDp)) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = palette.accentContainer,
                    modifier = Modifier
                        .fillMaxWidth(0.78f)
                        .clickable { onOpenRowPage(row.page.id) }
                ) {
                    Text(
                        text = SkaldaLocaleManager.resolveDisplayTitle(row.page.title, untitledStr),
                        color = palette.onAccentContainer,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                }
            }
        }
    }
}
