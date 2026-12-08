package com.skalda.feature.database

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.skalda.core.designsystem.OneUiCollapsibleHeader
import com.skalda.core.designsystem.OneUiSquircleIsland
import com.skalda.core.model.*

@Composable
fun DatabaseScreen(
    databasePage: PageMeta,
    properties: List<DbProperty>,
    rows: List<DbRow>,
    views: List<DbView>,
    onAddRow: (title: String) -> Unit,
    onUpdateCell: (rowPageId: String, propertyId: String, value: String) -> Unit,
    onOpenRowPage: (rowPageId: String) -> Unit,
    modifier: Modifier = Modifier
) {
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

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        OneUiCollapsibleHeader(
            title = databasePage.title.ifBlank { "Database" },
            subtitle = "${filteredRows.size} items",
            actions = {
                IconButton(onClick = { sortDesc = !sortDesc }) {
                    Icon(Icons.Outlined.SortByAlpha, contentDescription = "Sort")
                }
                IconButton(onClick = { showNewRowDialog = true }) {
                    Icon(Icons.Outlined.Add, contentDescription = "New item")
                }
            }
        )

        // View switcher chips for all 6 views
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(DbViewType.entries) { viewType ->
                FilterChip(
                    selected = activeViewType == viewType,
                    onClick = { activeViewType = viewType },
                    label = {
                        Text(viewType.wireName.replaceFirstChar { it.uppercase() })
                    }
                )
            }
        }

        OutlinedTextField(
            value = filterText,
            onValueChange = { filterText = it },
            placeholder = { Text("Filter rows…") },
            singleLine = true,
            leadingIcon = { Icon(Icons.Outlined.FilterList, contentDescription = null) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        )

        Box(modifier = Modifier.weight(1f).padding(bottom = 84.dp)) {
            when (activeViewType) {
                DbViewType.TABLE -> TableDbView(properties, filteredRows, onUpdateCell, onOpenRowPage)
                DbViewType.BOARD -> BoardDbView(properties, filteredRows, onUpdateCell, onOpenRowPage)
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
            title = { Text("New Item") },
            text = {
                OutlinedTextField(
                    value = rowTitle,
                    onValueChange = { rowTitle = it },
                    placeholder = { Text("Title") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    if (rowTitle.isNotBlank()) {
                        onAddRow(rowTitle.trim())
                        showNewRowDialog = false
                    }
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewRowDialog = false }) { Text("Cancel") }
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
    val hScroll = rememberScrollState()
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .horizontalScroll(hScroll)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(10.dp)
            ) {
                Text("Title", fontWeight = FontWeight.SemiBold, modifier = Modifier.width(160.dp))
                properties.filter { it.type != DbPropertyType.TITLE }.forEach { prop ->
                    Text(prop.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(130.dp))
                }
            }
        }
        items(rows, key = { it.page.id }) { row ->
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .clickable { onOpenRowPage(row.page.id) }
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = row.page.title.ifBlank { "Untitled" },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(160.dp)
                )
                properties.filter { it.type != DbPropertyType.TITLE }.forEach { prop ->
                    val raw = row.cells[prop.id].orEmpty().trim('"')
                    Text(
                        text = raw.ifBlank { "—" },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .width(130.dp)
                            .clickable {
                                val next = if (raw == "Done") "To Do" else "Done"
                                onUpdateCell(row.page.id, prop.id, "\"$next\"")
                            }
                    )
                }
            }
        }
    }
}

@Composable
private fun BoardDbView(
    properties: List<DbProperty>,
    rows: List<DbRow>,
    onUpdateCell: (String, String, String) -> Unit,
    onOpenRowPage: (String) -> Unit
) {
    val statusProp = properties.firstOrNull { it.type == DbPropertyType.STATUS || it.type == DbPropertyType.SELECT }
    val groups = listOf("To Do", "In Progress", "Done")
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(groups) { group ->
            val groupRows = rows.filter { row ->
                val valStr = statusProp?.let { row.cells[it.id]?.trim('"') } ?: "To Do"
                valStr.equals(group, ignoreCase = true) || (group == "To Do" && valStr.isBlank())
            }
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.width(260.dp).fillMaxHeight()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("$group (${groupRows.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(groupRows, key = { it.page.id }) { row ->
                            OneUiSquircleIsland {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenRowPage(row.page.id) }
                                        .padding(12.dp)
                                ) {
                                    Text(row.page.title.ifBlank { "Untitled" }, fontWeight = FontWeight.Medium)
                                    if (statusProp != null) {
                                        val nextGroup = groups[(groups.indexOf(group) + 1) % groups.size]
                                        TextButton(onClick = {
                                            onUpdateCell(row.page.id, statusProp.id, "\"$nextGroup\"")
                                        }) {
                                            Text("Move → $nextGroup")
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
    LazyVerticalGrid(
        columns = GridCells.Fixed(7),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items((1..30).toList()) { day ->
            val dayRows = rows.filterIndexed { idx, _ -> (idx % 30) + 1 == day }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.height(72.dp)
            ) {
                Column(modifier = Modifier.padding(6.dp)) {
                    Text("$day", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    dayRows.take(2).forEach { r ->
                        Text(
                            text = r.page.title,
                            style = MaterialTheme.typography.labelSmall,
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
    LazyVerticalGrid(
        columns = GridCells.Adaptive(160.dp),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(rows, key = { it.page.id }) { row ->
            OneUiSquircleIsland {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenRowPage(row.page.id) }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(84.dp)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(row.page.icon ?: "🗂️", style = MaterialTheme.typography.headlineMedium)
                    }
                    Text(
                        text = row.page.title.ifBlank { "Untitled" },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(12.dp)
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
    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(rows, key = { it.page.id }) { row ->
            OneUiSquircleIsland {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenRowPage(row.page.id) }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(row.page.title.ifBlank { "Untitled" }, fontWeight = FontWeight.Medium)
                    val tag = properties.firstOrNull { it.type != DbPropertyType.TITLE }
                        ?.let { row.cells[it.id]?.trim('"') }
                    if (!tag.isNullOrBlank()) {
                        AssistChip(onClick = {}, label = { Text(tag) })
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineDbView(rows: List<DbRow>, onOpenRowPage: (String) -> Unit) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(rows.indices.toList()) { idx ->
            val row = rows[idx]
            val offsetDp = ((idx % 4) * 32).dp
            Row(modifier = Modifier.fillMaxWidth().padding(start = offsetDp)) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                    modifier = Modifier
                        .fillMaxWidth(0.75f)
                        .clickable { onOpenRowPage(row.page.id) }
                ) {
                    Text(
                        text = row.page.title.ifBlank { "Untitled" },
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}
