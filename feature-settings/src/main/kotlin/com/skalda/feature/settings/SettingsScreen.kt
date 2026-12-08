package com.skalda.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.skalda.core.designsystem.OneUiCollapsibleHeader
import com.skalda.core.designsystem.OneUiSquircleIsland
import com.skalda.core.designsystem.Rgb
import com.skalda.core.model.AppSettings
import com.skalda.core.model.ThemeMode
import com.skalda.core.model.UserProfile
import com.skalda.core.storage.SmbConnectionConfig

data class LanguageOption(val tag: String, val nativeName: String)

val SUPPORTED_LANGUAGES = listOf(
    LanguageOption("en-US", "English"),
    LanguageOption("ru-RU", "Русский"),
    LanguageOption("ar-SA", "العربية (RTL)"),
    LanguageOption("de-DE", "Deutsch"),
    LanguageOption("es-ES", "Español"),
    LanguageOption("fr-FR", "Français"),
    LanguageOption("it-IT", "Italiano"),
    LanguageOption("ja-JP", "日本語"),
    LanguageOption("ko-KR", "한국어"),
    LanguageOption("pt-BR", "Português (Brasil)"),
    LanguageOption("tr-TR", "Türkçe"),
    LanguageOption("zh-CN", "简体中文")
)

@Composable
fun SettingsScreen(
    appVersion: String,
    settings: AppSettings,
    profile: UserProfile,
    onUpdateSettings: (AppSettings) -> Unit,
    onSetPin: (String) -> Unit,
    onToggleBiometric: (Boolean) -> Unit,
    onExportSkaldaZip: () -> Unit,
    onImportSkaldaZip: () -> Unit,
    onExportMarkdown: () -> Unit,
    onImportMarkdown: () -> Unit,
    onProbeSmb: (SmbConnectionConfig, (String) -> Unit) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showColorPicker by remember { mutableStateOf(false) }
    var showPinDialog by remember { mutableStateOf(false) }
    var showSmbDialog by remember { mutableStateOf(false) }
    var showLangDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        OneUiCollapsibleHeader(
            title = "Settings",
            subtitle = "One UI 9 • Skalda v$appVersion",
            actions = {
                IconButton(onClick = onClose) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close")
                }
            }
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 100.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Profile & Security Island
            item {
                SectionLabel("Profile & Security")
                OneUiSquircleIsland {
                    ListItem(
                        headlineContent = { Text(profile.displayName, fontWeight = FontWeight.SemiBold) },
                        supportingContent = { Text("Ed25519: ${profile.keyFingerprint.take(16)}…") },
                        leadingContent = { Text(profile.avatarEmoji, style = MaterialTheme.typography.headlineSmall) }
                    )
                    ListItem(
                        headlineContent = { Text("Profile Password / PIN") },
                        supportingContent = { Text(if (profile.pinHash != null) "Protected" else "Not set") },
                        trailingContent = {
                            TextButton(onClick = { showPinDialog = true }) { Text("Configure") }
                        }
                    )
                    ListItem(
                        headlineContent = { Text("Biometric Unlock") },
                        supportingContent = { Text("Fingerprint or Face unlock") },
                        trailingContent = {
                            Switch(
                                checked = profile.biometricEnabled,
                                onCheckedChange = onToggleBiometric
                            )
                        }
                    )
                }
            }

            // Appearance & OKLCH Island
            item {
                SectionLabel("Appearance & OKLCH Themes")
                OneUiSquircleIsland {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.themeMode == mode,
                                onClick = { onUpdateSettings(settings.copy(themeMode = mode)) },
                                label = { Text(mode.name.lowercase().replaceFirstChar { it.uppercase() }) }
                            )
                        }
                    }
                    ListItem(
                        headlineContent = { Text("Dynamic Color (One UI)") },
                        trailingContent = {
                            Switch(
                                checked = settings.useDynamicColor,
                                onCheckedChange = { onUpdateSettings(settings.copy(useDynamicColor = it)) }
                            )
                        }
                    )
                    ListItem(
                        headlineContent = { Text("Custom Accent (Palette / HEX / RGB)") },
                        supportingContent = { Text(settings.activeTheme.colors.firstOrNull() ?: "#60A5FA") },
                        trailingContent = {
                            val rgb = Rgb.fromHex(settings.activeTheme.colors.firstOrNull() ?: "#60A5FA") ?: Rgb(96, 165, 250)
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Color(rgb.toComposeInt()))
                                    .clickable { showColorPicker = true }
                            )
                        },
                        modifier = Modifier.clickable { showColorPicker = true }
                    )
                    ListItem(
                        headlineContent = { Text("Paper Texture") },
                        trailingContent = {
                            Switch(
                                checked = settings.paperTextureEnabled,
                                onCheckedChange = { onUpdateSettings(settings.copy(paperTextureEnabled = it)) }
                            )
                        }
                    )
                    ListItem(
                        headlineContent = { Text("Disable Transparency") },
                        supportingContent = { Text("Use solid matte surfaces everywhere") },
                        trailingContent = {
                            Switch(
                                checked = settings.disableTransparency,
                                onCheckedChange = { onUpdateSettings(settings.copy(disableTransparency = it)) }
                            )
                        }
                    )
                }
            }

            // Storage, Backups & SMB Island
            item {
                SectionLabel("Storage, Backups & SMB2/SMB3")
                OneUiSquircleIsland {
                    ListItem(
                        headlineContent = { Text("Export Hot Backup (.skalda.zip)") },
                        supportingContent = { Text("SQLite + assets + SHA-256 manifest") },
                        leadingContent = { Icon(Icons.Outlined.Archive, contentDescription = null) },
                        modifier = Modifier.clickable(onClick = onExportSkaldaZip)
                    )
                    ListItem(
                        headlineContent = { Text("Restore Backup (.skalda.zip)") },
                        leadingContent = { Icon(Icons.Outlined.Unarchive, contentDescription = null) },
                        modifier = Modifier.clickable(onClick = onImportSkaldaZip)
                    )
                    ListItem(
                        headlineContent = { Text("Export Markdown (.md)") },
                        leadingContent = { Icon(Icons.Outlined.Description, contentDescription = null) },
                        modifier = Modifier.clickable(onClick = onExportMarkdown)
                    )
                    ListItem(
                        headlineContent = { Text("Import Markdown (.md)") },
                        leadingContent = { Icon(Icons.Outlined.FileOpen, contentDescription = null) },
                        modifier = Modifier.clickable(onClick = onImportMarkdown)
                    )
                    ListItem(
                        headlineContent = { Text("SMB2/SMB3 Network Share") },
                        supportingContent = { Text("Connect corporate/NAS share with .skalda.lock") },
                        leadingContent = { Icon(Icons.Outlined.Lan, contentDescription = null) },
                        modifier = Modifier.clickable { showSmbDialog = true }
                    )
                }
            }

            // Language & About Island
            item {
                SectionLabel("Language & About")
                OneUiSquircleIsland {
                    val curLang = SUPPORTED_LANGUAGES.firstOrNull { it.tag == settings.languageTag }?.nativeName ?: "System"
                    ListItem(
                        headlineContent = { Text("Language (12 locales)") },
                        supportingContent = { Text(curLang) },
                        leadingContent = { Icon(Icons.Outlined.Language, contentDescription = null) },
                        modifier = Modifier.clickable { showLangDialog = true }
                    )
                    ListItem(
                        headlineContent = { Text("Skalda for Android") },
                        supportingContent = { Text("v$appVersion (Pre-Alpha) • MIT License") },
                        leadingContent = { Icon(Icons.Outlined.Info, contentDescription = null) }
                    )
                }
            }
        }
    }

    if (showColorPicker) {
        ManualColorPickerDialog(
            initialHex = settings.activeTheme.colors.firstOrNull() ?: "#60A5FA",
            onDismiss = { showColorPicker = false },
            onConfirm = { hex ->
                onUpdateSettings(settings.copy(activeTheme = settings.activeTheme.copy(colors = listOf(hex))))
                showColorPicker = false
            }
        )
    }

    if (showPinDialog) {
        var pin by remember { mutableStateOf("") }
        var err by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showPinDialog = false },
            title = { Text("Set Profile Password / PIN") },
            text = {
                Column {
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { pin = it; err = null },
                        visualTransformation = PasswordVisualTransformation(),
                        placeholder = { Text("Minimum 4 characters") },
                        isError = err != null
                    )
                    if (err != null) {
                        Text(err!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (pin.length < 4) {
                        err = "Password must be at least 4 characters"
                    } else {
                        onSetPin(pin)
                        showPinDialog = false
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showPinDialog = false }) { Text("Cancel") } }
        )
    }

    if (showSmbDialog) {
        var host by remember { mutableStateOf("") }
        var share by remember { mutableStateOf("") }
        var domain by remember { mutableStateOf("") }
        var user by remember { mutableStateOf("") }
        var pass by remember { mutableStateOf("") }
        var statusMsg by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showSmbDialog = false },
            title = { Text("SMB2/SMB3 Share") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = host, onValueChange = { host = it }, label = { Text("Host / IP") }, singleLine = true)
                    OutlinedTextField(value = share, onValueChange = { share = it }, label = { Text("Share Name") }, singleLine = true)
                    OutlinedTextField(value = domain, onValueChange = { domain = it }, label = { Text("Domain (optional)") }, singleLine = true)
                    OutlinedTextField(value = user, onValueChange = { user = it }, label = { Text("Username") }, singleLine = true)
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        label = { Text("Password") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true
                    )
                    if (statusMsg != null) {
                        Text(statusMsg!!, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    onProbeSmb(SmbConnectionConfig(host, share, "", domain, user, pass)) { result ->
                        statusMsg = result
                    }
                }) { Text("Test Connection") }
            },
            dismissButton = { TextButton(onClick = { showSmbDialog = false }) { Text("Close") } }
        )
    }

    if (showLangDialog) {
        AlertDialog(
            onDismissRequest = { showLangDialog = false },
            title = { Text("Select Language") },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    items(SUPPORTED_LANGUAGES.size) { idx ->
                        val lang = SUPPORTED_LANGUAGES[idx]
                        ListItem(
                            headlineContent = { Text(lang.nativeName) },
                            trailingContent = {
                                if (settings.languageTag == lang.tag) {
                                    Icon(Icons.Outlined.Check, contentDescription = null)
                                }
                            },
                            modifier = Modifier.clickable {
                                onUpdateSettings(settings.copy(languageTag = lang.tag))
                                showLangDialog = false
                            }
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showLangDialog = false }) { Text("Close") } }
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
    )
}

@Composable
private fun ManualColorPickerDialog(
    initialHex: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val initRgb = Rgb.fromHex(initialHex) ?: Rgb(96, 165, 250)
    var r by remember { mutableIntStateOf(initRgb.r) }
    var g by remember { mutableIntStateOf(initRgb.g) }
    var b by remember { mutableIntStateOf(initRgb.b) }
    var hexInput by remember { mutableStateOf(initRgb.toHex()) }
    val presets = listOf("#60A5FA", "#6366F1", "#EC4899", "#10B981", "#F59E0B", "#8B5CF6")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Palette, HEX & RGB") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    presets.forEach { p ->
                        val pRgb = Rgb.fromHex(p)!!
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(Color(pRgb.toComposeInt()))
                                .clickable {
                                    r = pRgb.r; g = pRgb.g; b = pRgb.b; hexInput = p
                                }
                        )
                    }
                }
                OutlinedTextField(
                    value = hexInput,
                    onValueChange = {
                        hexInput = it
                        Rgb.fromHex(it)?.let { parsed -> r = parsed.r; g = parsed.g; b = parsed.b }
                    },
                    label = { Text("HEX") },
                    singleLine = true
                )
                Text("R: $r")
                Slider(value = r.toFloat(), onValueChange = { r = it.toInt(); hexInput = Rgb(r, g, b).toHex() }, valueRange = 0f..255f)
                Text("G: $g")
                Slider(value = g.toFloat(), onValueChange = { g = it.toInt(); hexInput = Rgb(r, g, b).toHex() }, valueRange = 0f..255f)
                Text("B: $b")
                Slider(value = b.toFloat(), onValueChange = { b = it.toInt(); hexInput = Rgb(r, g, b).toHex() }, valueRange = 0f..255f)
            }
        },
        confirmButton = { Button(onClick = { onConfirm(Rgb(r, g, b).toHex()) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
