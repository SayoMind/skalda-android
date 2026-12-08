package com.skalda.feature.p2p

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.skalda.core.designsystem.OneUiSquircleIsland
import com.skalda.core.model.PageMeta
import com.skalda.core.model.UserProfile
import com.skalda.core.p2p.*

/**
 * One UI 9 Share Dialog for a page/section:
 * - Title ALWAYS uses real `page.title`
 * - Inline Sign-in / Create Local Profile immediately unlocks P2P reactively
 * - Displays active LAN IP:Port (Hotspot / Wi-Fi / Ethernet) & Windows-compatible `skalda-p2p://` QR
 * - Exposes Android Quick Share (`.skalda.zip` or `.md` via FileProvider + native Sharesheet)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharePageBottomSheet(
    page: PageMeta,
    activeProfile: UserProfile?,
    availableProfiles: List<UserProfile>,
    isSectionShared: Boolean,
    sharePolicy: SharePolicy?,
    hostPort: Int,
    endpoints: List<NetworkEndpointInfo>,
    onCreateAndSignInProfile: (name: String, avatar: String) -> Unit,
    onSelectProfile: (UserProfile) -> Unit,
    onStartSharing: (access: ShareAccessLevel, admission: ShareAdmissionMode) -> Unit,
    onStopSharing: () -> Unit,
    onQuickShareZip: () -> Unit,
    onQuickShareMarkdown: () -> Unit,
    onDismiss: () -> Unit
) {
    val realTitle = page.title.ifBlank { "Untitled" }
    var selectedEndpointIdx by remember(endpoints) { mutableIntStateOf(0) }
    var selectedAccess by remember(sharePolicy) {
        mutableStateOf(ShareAccessLevel.fromWire(sharePolicy?.defaultAccess ?: ShareAccessLevel.EDIT.wireValue))
    }
    var selectedAdmission by remember(sharePolicy) {
        mutableStateOf(ShareAdmissionMode.fromWire(sharePolicy?.admissionMode ?: ShareAdmissionMode.MANUAL_APPROVAL.wireValue))
    }
    var showCreateProfileForm by remember { mutableStateOf(false) }
    var newProfileName by remember { mutableStateOf("") }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Share", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(realTitle, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close")
                }
            }

            if (activeProfile == null) {
                OneUiSquircleIsland {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Sign in to enable LAN P2P", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Anonymous P2P is disabled. Create or choose a local profile to generate an Ed25519 identity and share immediately.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (availableProfiles.isNotEmpty() && !showCreateProfileForm) {
                            availableProfiles.forEach { p ->
                                OutlinedButton(
                                    onClick = { onSelectProfile(p) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("${p.avatarEmoji} Sign in as ${p.displayName}")
                                }
                            }
                        }
                        if (showCreateProfileForm || availableProfiles.isEmpty()) {
                            OutlinedTextField(
                                value = newProfileName,
                                onValueChange = { newProfileName = it },
                                label = { Text("Profile name") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = {
                                    onCreateAndSignInProfile(newProfileName.ifBlank { "Skalda User" }, "🦊")
                                    showCreateProfileForm = false
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Sign in & Unlock P2P")
                            }
                        } else {
                            TextButton(onClick = { showCreateProfileForm = true }) {
                                Text("Create new local profile")
                            }
                        }
                    }
                }
            } else {
                // LAN P2P Live Sharing Island
                OneUiSquircleIsland {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("LAN P2P Collaboration", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${activeProfile.avatarEmoji} ${activeProfile.displayName} • Ed25519 ${activeProfile.keyFingerprint.take(16)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = isSectionShared,
                                onCheckedChange = { checked ->
                                    if (checked) onStartSharing(selectedAccess, selectedAdmission)
                                    else onStopSharing()
                                }
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = selectedAccess == ShareAccessLevel.EDIT,
                                onClick = {
                                    selectedAccess = ShareAccessLevel.EDIT
                                    if (isSectionShared) onStartSharing(selectedAccess, selectedAdmission)
                                },
                                label = { Text("Edit") }
                            )
                            FilterChip(
                                selected = selectedAccess == ShareAccessLevel.READ_ONLY,
                                onClick = {
                                    selectedAccess = ShareAccessLevel.READ_ONLY
                                    if (isSectionShared) onStartSharing(selectedAccess, selectedAdmission)
                                },
                                label = { Text("Read-Only") }
                            )
                        }

                        if (isSectionShared && hostPort > 0) {
                            val chosenEp = endpoints.getOrNull(selectedEndpointIdx)
                                ?: NetworkEndpointInfo("127.0.0.1", "Loopback", "Local", 99)
                            if (endpoints.size > 1) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    endpoints.take(3).forEachIndexed { idx, ep ->
                                        FilterChip(
                                            selected = idx == selectedEndpointIdx,
                                            onClick = { selectedEndpointIdx = idx },
                                            label = { Text("${ep.kind}: ${ep.ip}") }
                                        )
                                    }
                                }
                            }
                            val qrUri = P2PQrPayload.buildUri(
                                host = chosenEp.ip,
                                port = hostPort,
                                keyFingerprint = activeProfile.keyFingerprint.take(16),
                                sectionPageId = page.id,
                                sectionTitle = realTitle
                            )
                            val qrBitmap = remember(qrUri) { renderQrBitmap(qrUri, 512) }
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "${chosenEp.kind} • ${chosenEp.ip}:$hostPort",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                if (qrBitmap != null) {
                                    Image(
                                        bitmap = qrBitmap.asImageBitmap(),
                                        contentDescription = "Skalda P2P QR Code",
                                        modifier = Modifier
                                            .size(200.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Android Quick Share / Nearby Share Island
            OneUiSquircleIsland {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Send copy nearby (Quick Share)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Export this page or vault snapshot and hand it off to Android Quick Share / Nearby Share.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onQuickShareMarkdown, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Outlined.Description, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Markdown (.md)")
                        }
                        Button(onClick = onQuickShareZip, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Quick Share (.skalda.zip)")
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

/**
 * One UI 9 "Save a copy to my vault" (P2PForkService) dialog available for both Edit & Read-Only peers.
 */
@Composable
fun SaveLocalCopyDialog(
    pageTitle: String,
    localParents: List<PageMeta>,
    isSaving: Boolean,
    progressText: String?,
    onConfirm: (includeSubpages: Boolean, targetParentPageId: String?) -> Unit,
    onDismiss: () -> Unit
) {
    var includeSubpages by remember { mutableStateOf(true) }
    var selectedParentId by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = { Text("Save copy to my vault") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Page: ${pageTitle.ifBlank { "Untitled" }}", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !includeSubpages,
                        onClick = { includeSubpages = false },
                        enabled = !isSaving,
                        label = { Text("Only this page") }
                    )
                    FilterChip(
                        selected = includeSubpages,
                        onClick = { includeSubpages = true },
                        enabled = !isSaving,
                        label = { Text("Entire branch + DBs") }
                    )
                }
                Text("Destination in local workspace:", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = selectedParentId == null,
                        onClick = { selectedParentId = null },
                        enabled = !isSaving,
                        label = { Text("Workspace root") }
                    )
                    localParents.take(2).forEach { parent ->
                        FilterChip(
                            selected = selectedParentId == parent.id,
                            onClick = { selectedParentId = parent.id },
                            enabled = !isSaving,
                            label = { Text(parent.title.ifBlank { "Untitled" }.take(14)) }
                        )
                    }
                }
                if (isSaving) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    if (!progressText.isNullOrBlank()) {
                        Text(progressText, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(includeSubpages, selectedParentId) },
                enabled = !isSaving
            ) {
                Text(if (isSaving) "Saving…" else "Save copy")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) { Text("Cancel") }
        }
    )
}

internal fun renderQrBitmap(content: String, size: Int): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
    for (x in 0 until size) {
        for (y in 0 until size) {
            bmp.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        }
    }
    bmp
}.getOrNull()
