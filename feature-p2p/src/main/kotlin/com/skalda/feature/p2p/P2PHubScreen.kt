package com.skalda.feature.p2p

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import com.skalda.core.designsystem.AdaptiveContrastEngine
import com.skalda.core.designsystem.OneUiCollapsibleHeader
import com.skalda.core.designsystem.OneUiSquircleIsland
import com.skalda.core.designsystem.Rgb
import com.skalda.core.p2p.*

@Composable
fun P2PHubScreen(
    localIdentity: PeerIdentity?,
    isHostRunning: Boolean,
    localPort: Int,
    endpoints: List<NetworkEndpointInfo>,
    sharedSections: List<SharePolicy>,
    discoveredPeers: List<DiscoveredPeer>,
    pendingRequests: List<PendingAccessRequest>,
    activeSessions: List<ActivePeerSession>,
    presencePeers: List<PeerPresenceState>,
    connectionStatus: String,
    isDiscovering: Boolean,
    onToggleHost: () -> Unit,
    onToggleDiscovery: () -> Unit,
    onConnectDirect: (host: String, port: Int, sectionPageId: String) -> Unit,
    onApproveRequest: (requestId: String, level: ShareAccessLevel) -> Unit,
    onDeclineRequest: (requestId: String) -> Unit,
    onUpdateSessionAccess: (sessionId: String, level: ShareAccessLevel) -> Unit,
    onKickSession: (sessionId: String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    var directHost by remember { mutableStateOf("") }
    var directPort by remember { mutableStateOf("47820") }
    var directSection by remember { mutableStateOf("") }
    var directError by remember { mutableStateOf<String?>(null) }
    var showQrDialog by remember { mutableStateOf(false) }
    var showQrScanner by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val collapsedFraction by remember {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / 220f).coerceIn(0f, 1f)
        }
    }

    val primaryEp = endpoints.firstOrNull() ?: NetworkEndpointInfo("127.0.0.1", "Loopback", "Local", 99)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        OneUiCollapsibleHeader(
            title = "LAN P2P",
            subtitle = connectionStatus,
            collapsedFraction = collapsedFraction,
            actions = {
                IconButton(onClick = { showQrScanner = true }) {
                    Icon(Icons.Outlined.QrCodeScanner, contentDescription = "Scan QR Code")
                }
                IconButton(onClick = { showQrDialog = true }, enabled = localIdentity != null) {
                    Icon(Icons.Outlined.QrCode2, contentDescription = "Show QR pairing")
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close")
                }
            }
        )

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 110.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Host Node & Active Network Interfaces Island
            item {
                OneUiSquircleIsland {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Local P2P Node", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = if (isHostRunning && localPort > 0) {
                                        "Listening on ${primaryEp.ip}:$localPort (${primaryEp.kind})"
                                    } else {
                                        "Host stopped • Ed25519 TLS/WebSocket ready"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = isHostRunning,
                                onCheckedChange = { onToggleHost() },
                                enabled = localIdentity != null
                            )
                        }
                        if (endpoints.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                endpoints.take(3).forEach { ep ->
                                    AssistChip(
                                        onClick = { directHost = ep.ip },
                                        label = { Text("${ep.kind}: ${ep.ip}") }
                                    )
                                }
                            }
                        }
                    }
                }
            }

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
                                val bg = Rgb.fromHex(p.baseColorHex) ?: Rgb(37, 99, 235)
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

            // Direct IP:Port + QR Scanner Connect
            item {
                OneUiSquircleIsland {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Connect (Wi-Fi / Hotspot / Ethernet)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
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
                        OutlinedTextField(
                            value = directSection,
                            onValueChange = { directSection = it; directError = null },
                            label = { Text("Section Page ID (from host QR / link)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (directError != null) {
                            Text(directError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                val p = directPort.toIntOrNull()
                                if (directHost.isBlank() || p == null || p !in 1..65535) {
                                    directError = "Enter a valid IP/hostname and port (1–65535)"
                                } else {
                                    onConnectDirect(directHost.trim(), p, directSection.trim())
                                }
                            }) {
                                Text("Connect")
                            }
                            OutlinedButton(onClick = { showQrScanner = true }) {
                                Icon(Icons.Outlined.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Scan QR")
                            }
                            OutlinedButton(onClick = onToggleDiscovery) {
                                Text(if (isDiscovering) "Stop mDNS" else "mDNS")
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
                                text = "Ed25519: ${req.peer.keyFingerprint.take(16)}",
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
                                Button(onClick = {
                                    onConnectDirect(peer.host, peer.port, peer.sharedSectionIds.firstOrNull() ?: directSection)
                                }) { Text("Join") }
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
                            headlineContent = { Text(session.peer.displayName, fontWeight = FontWeight.SemiBold) },
                            supportingContent = {
                                Text("${if (session.isIncoming) "Guest" else "Host"} • ${session.accessLevel.name}")
                            },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (session.isIncoming) {
                                        val nextAccess = if (session.accessLevel == ShareAccessLevel.EDIT) ShareAccessLevel.READ_ONLY else ShareAccessLevel.EDIT
                                        TextButton(onClick = { onUpdateSessionAccess(session.sessionId, nextAccess) }) {
                                            Text(if (nextAccess == ShareAccessLevel.EDIT) "Grant Edit" else "Read-Only")
                                        }
                                    }
                                    TextButton(onClick = { onKickSession(session.sessionId) }) {
                                        Text("Kick / Revoke", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    if (showQrDialog && localIdentity != null) {
        val firstShared = sharedSections.firstOrNull()
        val qrPayload = P2PQrPayload.buildUri(
            host = primaryEp.ip,
            port = if (localPort > 0) localPort else 47820,
            keyFingerprint = localIdentity.keyFingerprint.take(16),
            sectionPageId = firstShared?.sectionPageId,
            sectionTitle = firstShared?.sectionTitle
        )
        val bitmap = remember(qrPayload) { renderQrBitmap(qrPayload, 512) }
        AlertDialog(
            onDismissRequest = { showQrDialog = false },
            title = { Text("Pair via QR Code") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${primaryEp.kind} • ${primaryEp.ip}:${if (localPort > 0) localPort else 47820}", fontWeight = FontWeight.SemiBold)
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "P2P Pairing QR",
                            modifier = Modifier
                                .size(220.dp)
                                .clip(RoundedCornerShape(16.dp))
                        )
                    }
                    Text(
                        text = "Ed25519: ${localIdentity.keyFingerprint.take(16)}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showQrDialog = false }) { Text("Done") } }
        )
    }

    if (showQrScanner) {
        QrScannerBottomSheet(
            onQrScanned = { parsed ->
                showQrScanner = false
                directHost = parsed.host
                directPort = parsed.port.toString()
                directSection = parsed.sectionPageId.orEmpty()
                onConnectDirect(parsed.host, parsed.port, parsed.sectionPageId.orEmpty())
            },
            onDismiss = { showQrScanner = false }
        )
    }
}
