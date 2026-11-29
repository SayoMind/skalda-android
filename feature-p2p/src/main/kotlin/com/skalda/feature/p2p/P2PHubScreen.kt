package com.skalda.feature.p2p

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.skalda.core.designsystem.AdaptiveContrastEngine
import com.skalda.core.designsystem.OneUiCollapsibleHeader
import com.skalda.core.designsystem.OneUiSquircleIsland
import com.skalda.core.designsystem.Rgb
import com.skalda.core.p2p.*

@Composable
fun P2PHubScreen(
    localIdentity: PeerIdentity,
    localPort: Int,
    discoveredPeers: List<DiscoveredPeer>,
    pendingRequests: List<PendingAccessRequest>,
    activeSessions: List<ActivePeerSession>,
    presencePeers: List<PeerPresenceState>,
    connectionStatus: String,
    isDiscovering: Boolean,
    onToggleDiscovery: () -> Unit,
    onConnectDirect: (host: String, port: Int) -> Unit,
    onApproveRequest: (requestId: String, level: ShareAccessLevel) -> Unit,
    onDeclineRequest: (requestId: String) -> Unit,
    onKickSession: (sessionId: String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    var directHost by remember { mutableStateOf("") }
    var directPort by remember { mutableStateOf("47820") }
    var directError by remember { mutableStateOf<String?>(null) }
    var showQrDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        OneUiCollapsibleHeader(
            title = "LAN P2P",
            subtitle = connectionStatus,
            actions = {
                IconButton(onClick = { showQrDialog = true }) {
                    Icon(Icons.Outlined.QrCode2, contentDescription = "Show QR pairing")
                }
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
            // Presence Avatar Stack
            if (presencePeers.isNotEmpty()) {
                item {
                    OneUiSquircleIsland {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Live Presence:", style = MaterialTheme.typography.labelMedium)
                            presencePeers.forEach { p ->
                                val bg = Rgb.fromHex(p.baseColorHex) ?: Rgb(96, 165, 250)
                                val fg = AdaptiveContrastEngine.selectBestInk(bg)
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(Color(bg.toComposeInt())),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = p.displayName.take(2).uppercase(),
                                        color = Color(fg.toComposeInt()),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Direct IP:Port Connect
            item {
                OneUiSquircleIsland {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Direct Connect (IP:Port / VLAN)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = directHost,
                                onValueChange = { directHost = it; directError = null },
                                label = { Text("Host / IP") },
                                singleLine = true,
                                modifier = Modifier.weight(2f)
                            )
                            OutlinedTextField(
                                value = directPort,
                                onValueChange = { directPort = it; directError = null },
                                label = { Text("Port") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (directError != null) {
                            Text(directError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                val p = directPort.toIntOrNull()
                                if (directHost.isBlank() || p == null || p !in 1..65535) {
                                    directError = "Enter a valid IP/hostname and port (1–65535)"
                                } else {
                                    onConnectDirect(directHost.trim(), p)
                                }
                            }) {
                                Text("Connect")
                            }
                            OutlinedButton(onClick = onToggleDiscovery) {
                                Text(if (isDiscovering) "Stop mDNS" else "Scan LAN (mDNS)")
                            }
                        }
                    }
                }
            }

            // Pending Access Requests
            if (pendingRequests.isNotEmpty()) {
                item {
                    Text("Incoming Access Requests", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                items(pendingRequests, key = { it.requestId }) { req ->
                    OneUiSquircleIsland {
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            Text("${req.peer.displayName} → ${req.sectionTitle}", fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "Ed25519: ${req.peer.keyFingerprint.take(16)}…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { onApproveRequest(req.requestId, ShareAccessLevel.EDIT) }) { Text("Allow Edit") }
                                OutlinedButton(onClick = { onApproveRequest(req.requestId, ShareAccessLevel.READ_ONLY) }) { Text("Read-Only") }
                                TextButton(onClick = { onDeclineRequest(req.requestId) }) { Text("Decline") }
                            }
                        }
                    }
                }
            }

            // Discovered Peers
            if (discoveredPeers.isNotEmpty()) {
                item {
                    Text("Discovered on LAN", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                items(discoveredPeers, key = { "${it.host}:${it.port}" }) { peer ->
                    OneUiSquircleIsland {
                        ListItem(
                            headlineContent = { Text(peer.displayName) },
                            supportingContent = { Text("${peer.host}:${peer.port}") },
                            trailingContent = {
                                Button(onClick = { onConnectDirect(peer.host, peer.port) }) { Text("Join") }
                            }
                        )
                    }
                }
            }

            // Active Sessions
            if (activeSessions.isNotEmpty()) {
                item {
                    Text("Active Sessions", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                items(activeSessions, key = { it.sessionId }) { session ->
                    OneUiSquircleIsland {
                        ListItem(
                            headlineContent = { Text(session.peer.displayName) },
                            supportingContent = { Text("Role: ${session.accessLevel.name}") },
                            trailingContent = {
                                TextButton(onClick = { onKickSession(session.sessionId) }) {
                                    Text("Kick / Revoke", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    if (showQrDialog) {
        val qrPayload = "skalda-p2p://${localIdentity.host.ifBlank { "0.0.0.0" }}:$localPort?fp=${localIdentity.keyFingerprint}"
        val bitmap = remember(qrPayload) { generateQrBitmap(qrPayload, 512) }
        AlertDialog(
            onDismissRequest = { showQrDialog = false },
            title = { Text("Pair via QR Code") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "P2P Pairing QR",
                            modifier = Modifier
                                .size(220.dp)
                                .clip(RoundedCornerShape(16.dp))
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Fingerprint: ${localIdentity.keyFingerprint.take(20)}…",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showQrDialog = false }) { Text("Done") } }
        )
    }
}

private fun generateQrBitmap(content: String, size: Int): Bitmap? {
    return runCatching {
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
        for (x in 0 until size) {
            for (y in 0 until size) {
                bmp.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
            }
        }
        bmp
    }.getOrNull()
}
