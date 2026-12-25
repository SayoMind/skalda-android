package com.skalda.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.skalda.core.designsystem.*
import com.skalda.core.designsystem.R as DsR
import com.skalda.core.model.AppSettings
import com.skalda.core.model.ThemeMode
import com.skalda.core.model.UserProfile
import com.skalda.core.storage.SmbConnectionConfig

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
    onProbeSmb: (SmbConnectionConfig, (Boolean, String?) -> Unit) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    var showColorPicker by remember { mutableStateOf(false) }
    var showPinDialog by remember { mutableStateOf(false) }
    var showSmbDialog by remember { mutableStateOf(false) }
    var showLangDialog by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val collapsedFraction by remember {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / 200f).coerceIn(0f, 1f)
        }
    }

    val currentAccentHex = settings.activeTheme.colors.firstOrNull()
        ?: ConceptATokens.DefaultAccent.lightFill.toHex()
    val activeIconSkin = remember(settings.appIcon) { SkaldaAppIconSkin.fromKey(settings.appIcon) }
    val systemLangLabel = stringResource(DsR.string.settings_language_system)
    val currentLanguageName = remember(settings.languageTag, systemLangLabel) {
        if (settings.languageTag.isBlank() || settings.languageTag.equals("system", ignoreCase = true)) {
            systemLangLabel
        } else {
            SkaldaLocaleManager.SUPPORTED_LOCALES
                .firstOrNull { it.tag.equals(settings.languageTag, ignoreCase = true) }
                ?.nativeName ?: systemLangLabel
        }
    }

    val navBarsBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.canvasBg)
            .statusBarsPadding()
            .imePadding()
    ) {
        OneUiCollapsibleHeader(
            title = stringResource(DsR.string.nav_settings),
            subtitle = stringResource(DsR.string.settings_subtitle_fmt, appVersion),
            collapsedFraction = collapsedFraction,
            actions = {
                OneUiTonalIconButton(
                    icon = Icons.Outlined.Close,
                    contentDescription = stringResource(DsR.string.common_close),
                    onClick = onClose
                )
            }
        )

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 36.dp + navBarsBottom),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Language & About Island (placed prominently for instant discoverability)
            item {
                OneUiSectionHeader(stringResource(DsR.string.settings_language_about))
                OneUiSquircleIsland {
                    SettingsActionRow(
                        icon = Icons.Outlined.Language,
                        title = stringResource(DsR.string.settings_language),
                        subtitle = currentLanguageName,
                        onClick = { showLangDialog = true }
                    )
                    OneUiIslandDivider(startIndent = 56.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 60.dp)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        SkaldaAppIcon(
                            skin = activeIconSkin,
                            size = 40.dp
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(DsR.string.settings_about_title),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = palette.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = stringResource(DsR.string.settings_about_desc_fmt, appVersion),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.inkSecondary
                            )
                        }
                    }
                }
            }

            // 2. Appearance & OKLCH Themes Island
            item {
                OneUiSectionHeader(stringResource(DsR.string.settings_appearance))
                OneUiSquircleIsland {
                    // Theme Mode Pills (System / Light / Dark)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SkaldaSelectablePill(
                            text = stringResource(DsR.string.settings_theme_system),
                            selected = settings.themeMode == ThemeMode.SYSTEM,
                            onClick = { onUpdateSettings(settings.copy(themeMode = ThemeMode.SYSTEM)) },
                            modifier = Modifier.weight(1f)
                        )
                        SkaldaSelectablePill(
                            text = stringResource(DsR.string.settings_theme_light),
                            selected = settings.themeMode == ThemeMode.LIGHT,
                            onClick = { onUpdateSettings(settings.copy(themeMode = ThemeMode.LIGHT)) },
                            modifier = Modifier.weight(1f)
                        )
                        SkaldaSelectablePill(
                            text = stringResource(DsR.string.settings_theme_dark),
                            selected = settings.themeMode == ThemeMode.DARK,
                            onClick = { onUpdateSettings(settings.copy(themeMode = ThemeMode.DARK)) },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    OneUiIslandDivider()

                    SettingsToggleRow(
                        icon = Icons.Outlined.Palette,
                        title = stringResource(DsR.string.settings_dynamic_color),
                        subtitle = stringResource(DsR.string.settings_dynamic_color_desc),
                        checked = settings.useDynamicColor,
                        onCheckedChange = { onUpdateSettings(settings.copy(useDynamicColor = it)) }
                    )

                    OneUiIslandDivider(startIndent = 56.dp)

                    // Skalda OKLCH Accent Swatches + Custom Picker
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showColorPicker = true }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val curPreset = ConceptATokens.findAccentPreset(currentAccentHex)
                        val curRgb = curPreset?.fillForTheme(palette.isDark)
                            ?: Rgb.fromHex(currentAccentHex)
                            ?: ConceptATokens.DefaultAccent.fillForTheme(palette.isDark)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(DsR.string.settings_accent_color),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = palette.inkPrimary
                                )
                                Text(
                                    text = curRgb.toHex(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.inkSecondary
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(Color(curRgb.toComposeInt()))
                                    .border(2.dp, palette.borderSubtle, CircleShape)
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            val activePresetId = ConceptATokens.findAccentPreset(currentAccentHex)?.id
                            ConceptATokens.Accents.forEach { preset ->
                                val pRgb = preset.fillForTheme(palette.isDark)
                                val isSelected = !settings.useDynamicColor && activePresetId == preset.id
                                val checkInk = preset.onAccentForTheme(palette.isDark)
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(Color(pRgb.toComposeInt()))
                                        .border(
                                            width = if (isSelected) 2.5.dp else 1.dp,
                                            color = if (isSelected) palette.inkPrimary else palette.borderSubtle,
                                            shape = CircleShape
                                        )
                                        .clickable {
                                            onUpdateSettings(
                                                settings.copy(
                                                    useDynamicColor = false,
                                                    activeTheme = settings.activeTheme.copy(colors = listOf(preset.lightFill.toHex()))
                                                )
                                            )
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isSelected) {
                                        Icon(
                                            Icons.Outlined.Check,
                                            contentDescription = null,
                                            tint = Color(checkInk.toComposeInt()),
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    OneUiIslandDivider()

                    SettingsToggleRow(
                        icon = Icons.Outlined.AutoFixHigh,
                        title = stringResource(DsR.string.settings_paper_texture),
                        subtitle = null,
                        checked = settings.paperTextureEnabled,
                        onCheckedChange = { onUpdateSettings(settings.copy(paperTextureEnabled = it)) }
                    )

                    OneUiIslandDivider(startIndent = 56.dp)

                    SettingsToggleRow(
                        icon = Icons.Outlined.Layers,
                        title = stringResource(DsR.string.settings_disable_transparency),
                        subtitle = stringResource(DsR.string.settings_disable_transparency_desc),
                        checked = settings.disableTransparency,
                        onCheckedChange = { onUpdateSettings(settings.copy(disableTransparency = it)) }
                    )
                }

                Spacer(Modifier.height(12.dp))

                AppIconColorCard(
                    selectedSkin = activeIconSkin,
                    onSelectSkin = { skin ->
                        if (skin.key != settings.appIcon) {
                            onUpdateSettings(settings.copy(appIcon = skin.key))
                        }
                    }
                )
            }

            // 3. Profile & Security Island
            item {
                OneUiSectionHeader(stringResource(DsR.string.settings_profile_security))
                OneUiSquircleIsland {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(CircleShape)
                                .background(palette.accentContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(profile.avatarEmoji, style = MaterialTheme.typography.headlineSmall)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = profile.displayName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = palette.inkPrimary
                            )
                            Text(
                                text = stringResource(DsR.string.settings_profile_key_fmt, profile.keyFingerprint.take(12)),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.inkSecondary
                            )
                        }
                    }

                    OneUiIslandDivider()

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 56.dp)
                            .clickable { showPinDialog = true }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(DsR.string.settings_pin_title),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = palette.inkPrimary
                            )
                            Text(
                                text = if (profile.pinHash != null) {
                                    stringResource(DsR.string.settings_pin_protected)
                                } else {
                                    stringResource(DsR.string.settings_pin_not_set)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.inkSecondary
                            )
                        }
                        SkaldaTonalButton(
                            text = stringResource(DsR.string.common_configure),
                            onClick = { showPinDialog = true }
                        )
                    }

                    OneUiIslandDivider()

                    SettingsToggleRow(
                        icon = Icons.Outlined.Fingerprint,
                        title = stringResource(DsR.string.settings_biometric_title),
                        subtitle = stringResource(DsR.string.settings_biometric_desc),
                        checked = profile.biometricEnabled,
                        onCheckedChange = onToggleBiometric
                    )
                }
            }

            // 4. Storage, Backups & SMB2/SMB3 Island
            item {
                OneUiSectionHeader(stringResource(DsR.string.settings_storage))
                OneUiSquircleIsland {
                    SettingsActionRow(
                        icon = Icons.Outlined.Archive,
                        title = stringResource(DsR.string.settings_export_zip),
                        subtitle = stringResource(DsR.string.settings_export_zip_desc),
                        onClick = onExportSkaldaZip
                    )
                    OneUiIslandDivider(startIndent = 56.dp)
                    SettingsActionRow(
                        icon = Icons.Outlined.Unarchive,
                        title = stringResource(DsR.string.settings_import_zip),
                        subtitle = null,
                        onClick = onImportSkaldaZip
                    )
                    OneUiIslandDivider(startIndent = 56.dp)
                    SettingsActionRow(
                        icon = Icons.Outlined.Description,
                        title = stringResource(DsR.string.settings_export_md),
                        subtitle = null,
                        onClick = onExportMarkdown
                    )
                    OneUiIslandDivider(startIndent = 56.dp)
                    SettingsActionRow(
                        icon = Icons.Outlined.FileOpen,
                        title = stringResource(DsR.string.settings_import_md),
                        subtitle = null,
                        onClick = onImportMarkdown
                    )
                    OneUiIslandDivider(startIndent = 56.dp)
                    SettingsActionRow(
                        icon = Icons.Outlined.Lan,
                        title = stringResource(DsR.string.settings_smb_title),
                        subtitle = stringResource(DsR.string.settings_smb_desc),
                        onClick = { showSmbDialog = true }
                    )
                }
            }
        }
    }

    if (showColorPicker) {
        ManualColorPickerDialog(
            initialHex = currentAccentHex,
            onDismiss = { showColorPicker = false },
            onConfirm = { hex ->
                onUpdateSettings(
                    settings.copy(
                        useDynamicColor = false,
                        activeTheme = settings.activeTheme.copy(colors = listOf(hex))
                    )
                )
                showColorPicker = false
            }
        )
    }

    if (showPinDialog) {
        var pin by remember { mutableStateOf("") }
        var showMinErr by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showPinDialog = false },
            containerColor = palette.elevatedMenuSurface,
            titleContentColor = palette.inkPrimary,
            textContentColor = palette.inkPrimary,
            title = { Text(stringResource(DsR.string.settings_pin_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { pin = it; showMinErr = false },
                        visualTransformation = PasswordVisualTransformation(),
                        placeholder = { Text(stringResource(DsR.string.settings_pin_min_chars)) },
                        isError = showMinErr,
                        shape = RoundedCornerShape(concentricInnerRadius(28.dp, 14.dp)),
                        colors = skaldaOutlinedTextFieldColors(),
                        singleLine = true
                    )
                    if (showMinErr) {
                        Text(
                            text = stringResource(DsR.string.settings_pin_min_chars),
                            color = palette.dangerText,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                SkaldaPrimaryButton(
                    text = stringResource(DsR.string.common_save),
                    onClick = {
                        if (pin.length < 4) {
                            showMinErr = true
                        } else {
                            onSetPin(pin)
                            showPinDialog = false
                        }
                    }
                )
            },
            dismissButton = {
                TextButton(onClick = { showPinDialog = false }) {
                    Text(stringResource(DsR.string.common_cancel), color = palette.inkSecondary)
                }
            }
        )
    }

    if (showSmbDialog) {
        var host by remember { mutableStateOf("") }
        var share by remember { mutableStateOf("") }
        var domain by remember { mutableStateOf("") }
        var user by remember { mutableStateOf("") }
        var pass by remember { mutableStateOf("") }
        var smbConnected by remember { mutableStateOf<Boolean?>(null) }
        var smbError by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { showSmbDialog = false },
            containerColor = palette.elevatedMenuSurface,
            titleContentColor = palette.inkPrimary,
            textContentColor = palette.inkPrimary,
            title = { Text(stringResource(DsR.string.settings_smb_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = host,
                        onValueChange = { host = it },
                        label = { Text(stringResource(DsR.string.settings_smb_host)) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = skaldaOutlinedTextFieldColors()
                    )
                    OutlinedTextField(
                        value = share,
                        onValueChange = { share = it },
                        label = { Text(stringResource(DsR.string.settings_smb_share)) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = skaldaOutlinedTextFieldColors()
                    )
                    OutlinedTextField(
                        value = domain,
                        onValueChange = { domain = it },
                        label = { Text(stringResource(DsR.string.settings_smb_domain)) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = skaldaOutlinedTextFieldColors()
                    )
                    OutlinedTextField(
                        value = user,
                        onValueChange = { user = it },
                        label = { Text(stringResource(DsR.string.settings_smb_user)) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = skaldaOutlinedTextFieldColors()
                    )
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        label = { Text(stringResource(DsR.string.settings_smb_password)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = skaldaOutlinedTextFieldColors()
                    )
                    if (smbConnected == true) {
                        Text(
                            text = stringResource(DsR.string.settings_smb_ok),
                            color = palette.accentText,
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else if (smbConnected == false) {
                        Text(
                            text = stringResource(DsR.string.settings_smb_err_fmt, smbError.orEmpty()),
                            color = palette.dangerText,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                SkaldaPrimaryButton(
                    text = stringResource(DsR.string.settings_smb_test),
                    onClick = {
                        onProbeSmb(SmbConnectionConfig(host, share, "", domain, user, pass)) { ok, err ->
                            smbConnected = ok
                            smbError = err
                        }
                    }
                )
            },
            dismissButton = {
                TextButton(onClick = { showSmbDialog = false }) {
                    Text(stringResource(DsR.string.common_close), color = palette.inkSecondary)
                }
            }
        )
    }

    if (showLangDialog) {
        AlertDialog(
            onDismissRequest = { showLangDialog = false },
            containerColor = palette.elevatedMenuSurface,
            titleContentColor = palette.inkPrimary,
            textContentColor = palette.inkPrimary,
            title = { Text(stringResource(DsR.string.settings_language), fontWeight = FontWeight.Bold) },
            text = {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    item {
                        val isSys = settings.languageTag.isBlank() ||
                            settings.languageTag.equals("system", ignoreCase = true)
                        LanguageChoiceRow(
                            label = stringResource(DsR.string.settings_language_system),
                            selected = isSys,
                            onClick = {
                                onUpdateSettings(settings.copy(languageTag = "system"))
                                showLangDialog = false
                            }
                        )
                    }
                    items(SkaldaLocaleManager.SUPPORTED_LOCALES.size) { idx ->
                        val lang = SkaldaLocaleManager.SUPPORTED_LOCALES[idx]
                        val isSel = settings.languageTag.equals(lang.tag, ignoreCase = true)
                        LanguageChoiceRow(
                            label = lang.nativeName,
                            selected = isSel,
                            onClick = {
                                onUpdateSettings(settings.copy(languageTag = lang.tag))
                                showLangDialog = false
                            }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLangDialog = false }) {
                    Text(stringResource(DsR.string.common_close), color = palette.inkSecondary)
                }
            }
        )
    }
}

@Composable
private fun LanguageChoiceRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalSkaldaPalette.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) palette.accentContainer else Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) palette.onAccentContainer else palette.inkPrimary
            )
            if (selected) {
                Icon(
                    Icons.Outlined.Check,
                    contentDescription = null,
                    tint = palette.onAccentContainer
                )
            }
        }
    }
}

@Composable
private fun SettingsActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    onClick: (() -> Unit)?
) {
    val palette = LocalSkaldaPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = palette.accentText,
            modifier = Modifier.size(22.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = palette.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.inkSecondary
                )
            }
        }
        if (onClick != null) {
            Icon(
                Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = palette.inkSecondary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun SettingsToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val palette = LocalSkaldaPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = palette.accentText,
            modifier = Modifier.size(22.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = palette.inkPrimary
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.inkSecondary
                )
            }
        }
        SkaldaSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun ManualColorPickerDialog(
    initialHex: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val palette = LocalSkaldaPalette.current
    val initRgb = Rgb.fromHex(initialHex) ?: ConceptATokens.DefaultAccent.lightFill
    var r by remember { mutableIntStateOf(initRgb.r) }
    var g by remember { mutableIntStateOf(initRgb.g) }
    var b by remember { mutableIntStateOf(initRgb.b) }
    var hexInput by remember { mutableStateOf(initRgb.toHex()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.elevatedMenuSurface,
        titleContentColor = palette.inkPrimary,
        textContentColor = palette.inkPrimary,
        title = { Text(stringResource(DsR.string.settings_color_picker_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ConceptATokens.Accents.forEach { p ->
                        val pRgb = p.fillForTheme(palette.isDark)
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color(pRgb.toComposeInt()))
                                .border(1.dp, palette.borderSubtle, CircleShape)
                                .clickable {
                                    r = p.lightFill.r; g = p.lightFill.g; b = p.lightFill.b
                                    hexInput = p.lightFill.toHex()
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
                    label = { Text(stringResource(DsR.string.settings_hex_label)) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = skaldaOutlinedTextFieldColors()
                )
                Text(stringResource(DsR.string.settings_channel_r_fmt, r), color = palette.inkPrimary)
                SkaldaSlider(
                    value = r.toFloat(),
                    onValueChange = { r = it.toInt(); hexInput = Rgb(r, g, b).toHex() },
                    valueRange = 0f..255f
                )
                Text(stringResource(DsR.string.settings_channel_g_fmt, g), color = palette.inkPrimary)
                SkaldaSlider(
                    value = g.toFloat(),
                    onValueChange = { g = it.toInt(); hexInput = Rgb(r, g, b).toHex() },
                    valueRange = 0f..255f
                )
                Text(stringResource(DsR.string.settings_channel_b_fmt, b), color = palette.inkPrimary)
                SkaldaSlider(
                    value = b.toFloat(),
                    onValueChange = { b = it.toInt(); hexInput = Rgb(r, g, b).toHex() },
                    valueRange = 0f..255f
                )
            }
        },
        confirmButton = {
            SkaldaPrimaryButton(
                text = stringResource(DsR.string.common_apply),
                onClick = { onConfirm(Rgb(r, g, b).toHex()) }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(DsR.string.common_cancel), color = palette.inkSecondary)
            }
        }
    )
}

@Composable
private fun AppIconColorCard(
    selectedSkin: SkaldaAppIconSkin,
    onSelectSkin: (SkaldaAppIconSkin) -> Unit
) {
    val palette = LocalSkaldaPalette.current
    val outerRadius = 26.dp
    val cardPadding = 12.dp
    val tileRadius = concentricInnerRadius(outerRadius, cardPadding)
    val rows = remember { SkaldaAppIconSkin.entries.chunked(3) }

    OneUiSquircleIsland(
        cornerRadius = outerRadius,
        contentPadding = PaddingValues(cardPadding)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(DsR.string.settings_app_icon_title),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = palette.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Surface(
                shape = RoundedCornerShape(concentricInnerRadius(tileRadius, 4.dp)),
                color = palette.accentContainer
            ) {
                Text(
                    text = stringResource(selectedSkin.fullNameRes),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.onAccentContainer,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEach { rowSkins ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowSkins.forEach { skin ->
                        AppIconSkinTile(
                            skin = skin,
                            isSelected = skin == selectedSkin,
                            cornerRadius = tileRadius,
                            onClick = { onSelectSkin(skin) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        Text(
            text = stringResource(DsR.string.settings_app_icon_hint),
            style = MaterialTheme.typography.bodySmall,
            color = palette.inkSecondary,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }
}

@Composable
private fun AppIconSkinTile(
    skin: SkaldaAppIconSkin,
    isSelected: Boolean,
    cornerRadius: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    val shape = RoundedCornerShape(cornerRadius)
    val tileBg = if (isSelected) palette.accentContainer else palette.recessedWell
    val tileBorder = if (isSelected) {
        BorderStroke(2.dp, palette.accentFill)
    } else {
        BorderStroke(1.dp, palette.borderSubtle)
    }

    Surface(
        shape = shape,
        color = tileBg,
        border = tileBorder,
        modifier = modifier
            .defaultMinSize(minHeight = 96.dp)
            .clip(shape)
            .semantics { selected = isSelected }
            .clickable(role = Role.RadioButton, onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 10.dp)
        ) {
            if (isSelected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(palette.accentFill),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = null,
                        tint = palette.onAccentFill,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(top = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                SkaldaAppIcon(
                    skin = skin,
                    size = 48.dp
                )
                Text(
                    text = stringResource(skin.shortNameRes),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = if (isSelected) palette.onAccentContainer else palette.inkPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
