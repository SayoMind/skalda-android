package com.skalda.feature.p2p

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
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
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.skalda.core.designsystem.*
import com.skalda.core.designsystem.R as DsR
import com.skalda.core.model.PageMeta
import com.skalda.core.model.UserProfile
import com.skalda.core.p2p.*

/**
 * Shared human-first 2-tap P2P collaboration body used inside both the Nearby screen (`P2PHubScreen`)
 * and the Editor's quick `SharePageBottomSheet`:
 * - Zero technical server toggles, ports, or `Section Page ID` fields
 * - Step 1: What to share (page card + branch scope + "Edit together" / "View only" pills)
 * - Step 2: Who (auto-discovered nearby devices on Wi-Fi, 1 tap to collaborate)
 * - Incoming invitations / requests card at the very top with Accept / Decline
 * - Single bottom row: "QR Code" & "Quick Share"
 * - Collapsed-by-default accordion at bottom for enterprise VLAN direct IP connect
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HumanShareFlowContent(
    selectedPage: PageMeta?,
    allLocalPages: List<PageMeta>,
    activeProfile: UserProfile?,
    availableProfiles: List<UserProfile>,
    localIdentity: PeerIdentity?,
    localPort: Int,
    primaryIp: String,
    isVpnActive: Boolean,
    sharedSections: List<SharePolicy>,
    discoveredPeers: List<DiscoveredPeer>,
    incomingInvites: List<IncomingShareInvite>,
    pendingRequests: List<PendingAccessRequest>,
    activeSessions: List<ActivePeerSession>,
    remoteSections: List<SectionTreeSyncPayload> = emptyList(),
    remoteStatuses: Map<String, RemoteSectionStatus> = emptyMap(),
    onSelectPageToShare: (PageMeta) -> Unit,
    onCreateAndSignInProfile: (name: String, avatar: String) -> Unit,
    onSelectProfile: (UserProfile) -> Unit,
    onSendToPeer: (peer: DiscoveredPeer, page: PageMeta, includeBranch: Boolean, access: ShareAccessLevel) -> Unit,
    onEnsurePageSharedForQr: (page: PageMeta, access: ShareAccessLevel) -> Unit,
    onStopSharingSection: (sectionPageId: String) -> Unit,
    onAcceptInvite: (IncomingShareInvite) -> Unit,
    onDeclineInvite: (IncomingShareInvite) -> Unit,
    onApproveRequest: (requestId: String, level: ShareAccessLevel) -> Unit,
    onDeclineRequest: (requestId: String) -> Unit,
    onUpdateSessionAccess: (sessionId: String, level: ShareAccessLevel) -> Unit,
    onKickSession: (sessionId: String) -> Unit,
    onDisconnectRemoteSection: (sectionPageId: String) -> Unit = {},
    onConnectByIp: (host: String, port: Int) -> Unit,
    onConnectByQr: (P2PConnectUri) -> Unit,
    onQuickShareZip: () -> Unit,
    onQuickShareMarkdown: () -> Unit
) {
    val palette = LocalSkaldaPalette.current
    val untitledStr = stringResource(DsR.string.untitled)
    val defaultUserStr = stringResource(DsR.string.profile_default_name)

    val activeSharePolicy = remember(sharedSections, selectedPage?.id) {
        selectedPage?.let { p -> sharedSections.firstOrNull { it.sectionPageId == p.id } }
    }
    var selectedAccess by remember(activeSharePolicy) {
        mutableStateOf(
            ShareAccessLevel.fromWire(activeSharePolicy?.defaultAccess ?: ShareAccessLevel.EDIT.wireValue)
        )
    }
    var shareEntireBranch by remember { mutableStateOf(true) }
    var showPageChooser by remember { mutableStateOf(false) }
    var showQrSheet by remember { mutableStateOf(false) }
    var showQuickShareMenu by remember { mutableStateOf(false) }
    var expandIpAccordion by remember { mutableStateOf(false) }
    var ipInput by remember { mutableStateOf("") }
    var portInput by remember { mutableStateOf("47820") }
    var ipInvalid by remember { mutableStateOf(false) }
    var newProfileName by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // 0. Profile setup card ONLY if user somehow has no profile
        if (activeProfile == null) {
            OneUiSquircleIsland(contentPadding = PaddingValues(18.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(DsR.string.p2p_signin_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.inkPrimary
                    )
                    Text(
                        text = stringResource(DsR.string.p2p_signin_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.inkSecondary
                    )
                    availableProfiles.forEach { p ->
                        SkaldaTonalButton(
                            text = "${p.avatarEmoji} ${p.displayName}",
                            onClick = { onSelectProfile(p) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    OutlinedTextField(
                        value = newProfileName,
                        onValueChange = { newProfileName = it },
                        label = { Text(stringResource(DsR.string.p2p_profile_name_label)) },
                        singleLine = true,
                        shape = RoundedCornerShape(concentricInnerRadius(26.dp, 14.dp)),
                        colors = skaldaOutlinedTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    SkaldaPrimaryButton(
                        text = stringResource(DsR.string.p2p_continue),
                        onClick = {
                            onCreateAndSignInProfile(newProfileName.ifBlank { defaultUserStr }, "🦊")
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            return@Column
        }

        // 1. Incoming Share Invitations ("<Name> делится страницей <Title>")
        incomingInvites.forEach { invite ->
            OneUiSquircleIsland(
                containerColor = palette.accentContainer,
                contentPadding = PaddingValues(18.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(palette.accentFill),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = palette.onAccentFill
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(
                                    DsR.string.p2p_invite_card_title_fmt,
                                    invite.fromPeer.displayName,
                                    SkaldaLocaleManager.resolveDisplayTitle(invite.sectionTitle, untitledStr)
                                ),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = palette.onAccentContainer
                            )
                            val modeLabel = if (invite.accessLevel == ShareAccessLevel.EDIT) {
                                stringResource(DsR.string.p2p_mode_edit_together)
                            } else {
                                stringResource(DsR.string.p2p_mode_read_only)
                            }
                            val subtitle = listOfNotNull(
                                invite.hostDeviceName.takeIf { it.isNotBlank() },
                                modeLabel
                            ).joinToString(" • ")
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.onAccentContainer.copy(alpha = 0.85f)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SkaldaPrimaryButton(
                            text = stringResource(DsR.string.p2p_accept),
                            icon = Icons.Outlined.Check,
                            onClick = { onAcceptInvite(invite) },
                            modifier = Modifier.weight(1f)
                        )
                        SkaldaTonalButton(
                            text = stringResource(DsR.string.p2p_decline),
                            onClick = { onDeclineInvite(invite) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // 2. Incoming Join Requests (from Windows PC or direct QR/IP peer)
        pendingRequests.forEach { req ->
            OneUiSquircleIsland(
                containerColor = palette.accentContainer,
                contentPadding = PaddingValues(18.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = stringResource(
                            DsR.string.p2p_request_card_title_fmt,
                            req.peer.displayName,
                            SkaldaLocaleManager.resolveDisplayTitle(req.sectionTitle, untitledStr)
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.onAccentContainer
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SkaldaPrimaryButton(
                            text = stringResource(DsR.string.p2p_accept),
                            icon = Icons.Outlined.Check,
                            onClick = { onApproveRequest(req.requestId, selectedAccess) },
                            modifier = Modifier.weight(1f)
                        )
                        SkaldaTonalButton(
                            text = stringResource(DsR.string.p2p_decline),
                            onClick = { onDeclineRequest(req.requestId) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // STEP 1: WHAT TO SHARE ("Что передаём")
        if (selectedPage != null) {
            Column {
                OneUiSectionHeader(stringResource(DsR.string.p2p_step1_what))
                OneUiSquircleIsland(contentPadding = PaddingValues(16.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        // Selected page summary card (One UI 9.5 concentric tonal surface)
                        Surface(
                            shape = RoundedCornerShape(concentricInnerRadius(26.dp, 12.dp)),
                            color = palette.tonalSurface,
                            border = if (palette.disableTransparency) BorderStroke(1.dp, palette.borderSubtle) else null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = allLocalPages.size > 1) { showPageChooser = true }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = selectedPage.icon?.takeIf { !it.startsWith("asset:") } ?: "📄",
                                    style = MaterialTheme.typography.headlineSmall
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = SkaldaLocaleManager.resolveDisplayTitle(selectedPage.title, untitledStr),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.inkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (shareEntireBranch) {
                                            stringResource(DsR.string.p2p_scope_branch)
                                        } else {
                                            stringResource(DsR.string.p2p_scope_page)
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.inkSecondary,
                                        maxLines = 1
                                    )
                                }
                                if (allLocalPages.size > 1) {
                                    Text(
                                        text = stringResource(DsR.string.p2p_change_page),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.accentText,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }

                        // Scope pills: Current page vs Entire branch
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SkaldaSelectablePill(
                                text = stringResource(DsR.string.p2p_scope_page),
                                selected = !shareEntireBranch,
                                onClick = { shareEntireBranch = false },
                                modifier = Modifier.weight(1f)
                            )
                            SkaldaSelectablePill(
                                text = stringResource(DsR.string.p2p_scope_branch),
                                selected = shareEntireBranch,
                                onClick = { shareEntireBranch = true },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        // Mode pills: Edit together vs View only
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SkaldaSelectablePill(
                                text = stringResource(DsR.string.p2p_mode_edit_together),
                                selected = selectedAccess == ShareAccessLevel.EDIT,
                                icon = Icons.Outlined.Edit,
                                onClick = { selectedAccess = ShareAccessLevel.EDIT },
                                modifier = Modifier.weight(1f)
                            )
                            SkaldaSelectablePill(
                                text = stringResource(DsR.string.p2p_mode_read_only),
                                selected = selectedAccess == ShareAccessLevel.READ_ONLY,
                                icon = Icons.Outlined.Visibility,
                                onClick = { selectedAccess = ShareAccessLevel.READ_ONLY },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        if (activeSharePolicy != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(
                                        DsR.string.p2p_sharing_active_fmt,
                                        SkaldaLocaleManager.resolveDisplayTitle(activeSharePolicy.sectionTitle, untitledStr)
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.accentText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { onStopSharingSection(activeSharePolicy.sectionPageId) }) {
                                    Text(
                                        text = stringResource(DsR.string.p2p_stop_sharing),
                                        color = palette.dangerText,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // STEP 2: WHO — DEVICES NEARBY ("Устройства рядом")
        Column {
            OneUiSectionHeader(stringResource(DsR.string.p2p_step2_who))

            if (isVpnActive) {
                OneUiSquircleIsland(
                    containerColor = palette.tonalSurface,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    modifier = Modifier.padding(bottom = 10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Outlined.VpnLock,
                            contentDescription = null,
                            tint = palette.warningFill,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = stringResource(DsR.string.p2p_vpn_warning),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.inkPrimary
                        )
                    }
                }
            }

            OneUiSquircleIsland(contentPadding = PaddingValues(vertical = 8.dp)) {
                if (discoveredPeers.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Outlined.WifiFind,
                            contentDescription = null,
                            tint = palette.accentText,
                            modifier = Modifier.size(34.dp)
                        )
                        Text(
                            text = stringResource(DsR.string.p2p_scanning_hint),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.inkPrimary
                        )
                        Text(
                            text = stringResource(DsR.string.p2p_no_devices_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.inkSecondary
                        )
                    }
                } else {
                    discoveredPeers.forEachIndexed { idx, peer ->
                        if (idx > 0) OneUiIslandDivider(startIndent = 68.dp)
                        val isDesktop = looksLikeDesktopDevice(peer.deviceName)
                        val deviceLabel = peer.deviceName.takeIf { it.isNotBlank() }
                            ?: if (isDesktop) stringResource(DsR.string.p2p_device_pc)
                            else stringResource(DsR.string.p2p_device_phone)

                        val subtitleText = if (peer.sharedSectionTitles.isNotEmpty()) {
                            stringResource(DsR.string.p2p_tap_to_join_fmt, peer.sharedSectionTitles.first())
                        } else {
                            stringResource(DsR.string.p2p_tap_to_send)
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 68.dp)
                                .clickable {
                                    if (selectedPage != null) {
                                        onSendToPeer(peer, selectedPage, shareEntireBranch, selectedAccess)
                                    } else if (peer.sharedSectionIds.isNotEmpty()) {
                                        onConnectByIp(peer.host, peer.port)
                                    }
                                }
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
                                Icon(
                                    imageVector = if (isDesktop) Icons.Outlined.Computer else Icons.Outlined.Smartphone,
                                    contentDescription = null,
                                    tint = palette.onAccentContainer,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${peer.displayName} • $deviceLabel",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.inkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = subtitleText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.accentText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                Icons.AutoMirrored.Outlined.Send,
                                contentDescription = null,
                                tint = palette.accentText,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }

        // ACTIVE COLLABORATORS & RECONNECTING REMOTE SECTIONS ("Сейчас подключены")
        val orphanRemoteSections = remember(remoteSections, activeSessions) {
            val activeOutgoingSecIds = activeSessions.filter { !it.isIncoming }.map { it.sectionPageId }.toSet()
            remoteSections.filter { !activeOutgoingSecIds.contains(it.sectionPageId) }
        }
        if (activeSessions.isNotEmpty() || orphanRemoteSections.isNotEmpty()) {
            Column {
                OneUiSectionHeader(stringResource(DsR.string.p2p_connected_now))
                OneUiSquircleIsland(contentPadding = PaddingValues(vertical = 6.dp)) {
                    var renderedRows = 0
                    orphanRemoteSections.forEach { sec ->
                        if (renderedRows > 0) OneUiIslandDivider(startIndent = 62.dp)
                        renderedRows++
                        val st = remoteStatuses[sec.sectionPageId] ?: RemoteSectionStatus.RECONNECTING
                        val badgeBg = when (st) {
                            RemoteSectionStatus.ONLINE -> palette.tokens.successFill
                            RemoteSectionStatus.RECONNECTING -> palette.tokens.warningFill
                            RemoteSectionStatus.OFFLINE -> palette.tokens.offlineFill
                        }
                        val badgeInk = AdaptiveContrastEngine.selectBestInk(badgeBg)
                        val stLabel = when (st) {
                            RemoteSectionStatus.ONLINE -> stringResource(DsR.string.p2p_status_online)
                            RemoteSectionStatus.RECONNECTING -> stringResource(DsR.string.p2p_status_reconnecting)
                            RemoteSectionStatus.OFFLINE -> stringResource(DsR.string.p2p_status_offline)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 60.dp)
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(Color(badgeBg.toComposeInt())),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Outlined.Sync,
                                    contentDescription = null,
                                    tint = Color(badgeInk.toComposeInt()),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = listOfNotNull(
                                        sec.hostDisplayName.takeIf { it.isNotBlank() },
                                        sec.hostMachineName.takeIf { it.isNotBlank() }
                                    ).joinToString(" • "),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.inkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "$stLabel • ${SkaldaLocaleManager.resolveDisplayTitle(sec.sectionTitle, untitledStr)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (st == RemoteSectionStatus.RECONNECTING) palette.warningFill else palette.inkSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OneUiTonalIconButton(
                                icon = Icons.Outlined.LinkOff,
                                contentDescription = stringResource(DsR.string.p2p_disconnect),
                                onClick = { onDisconnectRemoteSection(sec.sectionPageId) }
                            )
                        }
                    }

                    activeSessions.forEach { session ->
                        if (renderedRows > 0) OneUiIslandDivider(startIndent = 62.dp)
                        renderedRows++
                        val peerBg = ConceptATokens.resolvePresenceColor(
                            P2PCoordinator.colorForPeer(session.peer.peerId),
                            palette.tokens.cardSurface,
                            palette.isDark
                        )
                        val peerFg = AdaptiveContrastEngine.selectBestInk(peerBg)
                        val roleStr = if (session.isIncoming) {
                            stringResource(DsR.string.p2p_role_guest)
                        } else {
                            stringResource(DsR.string.p2p_role_host)
                        }
                        val accessStr = if (session.accessLevel == ShareAccessLevel.EDIT) {
                            stringResource(DsR.string.p2p_edit)
                        } else {
                            stringResource(DsR.string.p2p_read_only)
                        }
                        val liveStatusStr = if (!session.isIncoming) {
                            when (remoteStatuses[session.sectionPageId] ?: RemoteSectionStatus.ONLINE) {
                                RemoteSectionStatus.ONLINE -> stringResource(DsR.string.p2p_status_online)
                                RemoteSectionStatus.RECONNECTING -> stringResource(DsR.string.p2p_status_reconnecting)
                                RemoteSectionStatus.OFFLINE -> stringResource(DsR.string.p2p_status_offline)
                            }
                        } else {
                            stringResource(DsR.string.p2p_status_online)
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 60.dp)
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(Color(peerBg.toComposeInt())),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = session.peer.displayName.take(2).uppercase(),
                                    color = Color(peerFg.toComposeInt()),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = session.peer.displayName,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.inkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "$roleStr • $accessStr • $liveStatusStr",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.inkSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (session.isIncoming) {
                                val nextAccess = if (session.accessLevel == ShareAccessLevel.EDIT) {
                                    ShareAccessLevel.READ_ONLY
                                } else {
                                    ShareAccessLevel.EDIT
                                }
                                OneUiTonalIconButton(
                                    icon = if (session.accessLevel == ShareAccessLevel.EDIT) {
                                        Icons.Outlined.Edit
                                    } else {
                                        Icons.Outlined.Visibility
                                    },
                                    contentDescription = accessStr,
                                    onClick = { onUpdateSessionAccess(session.sessionId, nextAccess) }
                                )
                            }
                            OneUiTonalIconButton(
                                icon = Icons.Outlined.LinkOff,
                                contentDescription = stringResource(DsR.string.p2p_disconnect),
                                onClick = { onKickSession(session.sessionId) }
                            )
                        }
                    }
                }
            }
        }

        // QUICK ALTERNATIVES ROW: "QR-код" & "Quick Share" (1 neat row, zero word wrap!)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SkaldaTonalButton(
                text = stringResource(DsR.string.p2p_qr_button),
                icon = Icons.Outlined.QrCode2,
                onClick = {
                    if (selectedPage != null) {
                        onEnsurePageSharedForQr(selectedPage, selectedAccess)
                    }
                    showQrSheet = true
                },
                modifier = Modifier.weight(1f)
            )
            SkaldaTonalButton(
                text = stringResource(DsR.string.p2p_quick_share_button),
                icon = Icons.Outlined.Share,
                onClick = { showQuickShareMenu = true },
                modifier = Modifier.weight(1f)
            )
        }

        // COLLAPSED ACCORDION FOR ENTERPRISE VLAN DIRECT IP CONNECT (no Section Page ID!)
        OneUiSquircleIsland(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clickable { expandIpAccordion = !expandIpAccordion },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(DsR.string.p2p_ip_accordion),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = palette.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (expandIpAccordion) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = palette.inkSecondary
                )
            }
            AnimatedVisibility(visible = expandIpAccordion) {
                Column(
                    modifier = Modifier.padding(top = 10.dp, bottom = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = ipInput,
                            onValueChange = { ipInput = it; ipInvalid = false },
                            label = { Text(stringResource(DsR.string.p2p_ip_label)) },
                            singleLine = true,
                            isError = ipInvalid,
                            shape = RoundedCornerShape(concentricInnerRadius(26.dp, 14.dp)),
                            colors = skaldaOutlinedTextFieldColors(),
                            modifier = Modifier.weight(2f)
                        )
                        OutlinedTextField(
                            value = portInput,
                            onValueChange = { portInput = it; ipInvalid = false },
                            label = { Text(stringResource(DsR.string.p2p_port_label)) },
                            singleLine = true,
                            isError = ipInvalid,
                            shape = RoundedCornerShape(concentricInnerRadius(26.dp, 14.dp)),
                            colors = skaldaOutlinedTextFieldColors(),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (ipInvalid) {
                        Text(
                            text = stringResource(DsR.string.p2p_ip_invalid),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.dangerText
                        )
                    }
                    SkaldaPrimaryButton(
                        text = stringResource(DsR.string.action_connect),
                        onClick = {
                            val parsedPort = portInput.trim().toIntOrNull()
                            val cleanHost = ipInput.trim()
                            if (cleanHost.isBlank() || parsedPort == null || parsedPort !in 1..65535) {
                                ipInvalid = true
                            } else {
                                onConnectByIp(cleanHost, parsedPort)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }

    // Page Selector Sheet
    if (showPageChooser) {
        ModalBottomSheet(
            onDismissRequest = { showPageChooser = false },
            containerColor = palette.elevatedMenuSurface,
            contentColor = palette.inkPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(DsR.string.p2p_choose_page_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = palette.inkPrimary
                )
                LazyColumn(
                    modifier = Modifier.heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(allLocalPages, key = { it.id }) { p ->
                        val isCurrent = p.id == selectedPage?.id
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (isCurrent) palette.accentContainer else palette.tonalSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelectPageToShare(p)
                                    showPageChooser = false
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(p.icon?.takeIf { !it.startsWith("asset:") } ?: "📄")
                                Text(
                                    text = SkaldaLocaleManager.resolveDisplayTitle(p.title, untitledStr),
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isCurrent) palette.onAccentContainer else palette.inkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (isCurrent) {
                                    Icon(Icons.Outlined.Check, contentDescription = null, tint = palette.onAccentContainer)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }

    // Unified QR Pairing Sheet
    if (showQrSheet) {
        val qrPayload = remember(localIdentity, primaryIp, localPort, selectedPage, untitledStr) {
            if (localIdentity != null && primaryIp.isNotBlank() && primaryIp != "127.0.0.1") {
                P2PQrPayload.buildUri(
                    host = primaryIp,
                    port = if (localPort > 0) localPort else 47820,
                    keyFingerprint = localIdentity.keyFingerprint.take(16),
                    sectionPageId = selectedPage?.id,
                    sectionTitle = selectedPage?.let { SkaldaLocaleManager.resolveDisplayTitle(it.title, untitledStr) }
                )
            } else null
        }
        QrPairingBottomSheet(
            myQrPayload = qrPayload,
            pageTitle = selectedPage?.let { SkaldaLocaleManager.resolveDisplayTitle(it.title, untitledStr) }
                ?: stringResource(DsR.string.app_name),
            onQrScanned = { parsed ->
                showQrSheet = false
                onConnectByQr(parsed)
            },
            onDismiss = { showQrSheet = false }
        )
    }

    // Quick Share Format Picker Sheet (.skalda.zip or .md)
    if (showQuickShareMenu) {
        val quickShareSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showQuickShareMenu = false },
            sheetState = quickShareSheetState,
            containerColor = palette.elevatedMenuSurface,
            contentColor = palette.inkPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(DsR.string.p2p_quick_share_sheet_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = palette.inkPrimary
                )
                SkaldaPrimaryButton(
                    text = stringResource(DsR.string.p2p_quick_share_zip),
                    icon = Icons.Outlined.Archive,
                    onClick = {
                        showQuickShareMenu = false
                        onQuickShareZip()
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                SkaldaTonalButton(
                    text = stringResource(DsR.string.p2p_quick_share_md),
                    icon = Icons.Outlined.Description,
                    onClick = {
                        showQuickShareMenu = false
                        onQuickShareMarkdown()
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

/**
 * Editor quick-share Bottom Sheet wrapping `HumanShareFlowContent`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharePageBottomSheet(
    selectedPage: PageMeta,
    allLocalPages: List<PageMeta>,
    activeProfile: UserProfile?,
    availableProfiles: List<UserProfile>,
    localIdentity: PeerIdentity?,
    localPort: Int,
    primaryIp: String,
    isVpnActive: Boolean,
    sharedSections: List<SharePolicy>,
    discoveredPeers: List<DiscoveredPeer>,
    incomingInvites: List<IncomingShareInvite>,
    pendingRequests: List<PendingAccessRequest>,
    activeSessions: List<ActivePeerSession>,
    remoteSections: List<SectionTreeSyncPayload> = emptyList(),
    remoteStatuses: Map<String, RemoteSectionStatus> = emptyMap(),
    onSelectPageToShare: (PageMeta) -> Unit,
    onCreateAndSignInProfile: (name: String, avatar: String) -> Unit,
    onSelectProfile: (UserProfile) -> Unit,
    onSendToPeer: (peer: DiscoveredPeer, page: PageMeta, includeBranch: Boolean, access: ShareAccessLevel) -> Unit,
    onEnsurePageSharedForQr: (page: PageMeta, access: ShareAccessLevel) -> Unit,
    onStopSharingSection: (sectionPageId: String) -> Unit,
    onAcceptInvite: (IncomingShareInvite) -> Unit,
    onDeclineInvite: (IncomingShareInvite) -> Unit,
    onApproveRequest: (requestId: String, level: ShareAccessLevel) -> Unit,
    onDeclineRequest: (requestId: String) -> Unit,
    onUpdateSessionAccess: (sessionId: String, level: ShareAccessLevel) -> Unit,
    onKickSession: (sessionId: String) -> Unit,
    onDisconnectRemoteSection: (sectionPageId: String) -> Unit = {},
    onConnectByIp: (host: String, port: Int) -> Unit,
    onConnectByQr: (P2PConnectUri) -> Unit,
    onQuickShareZip: () -> Unit,
    onQuickShareMarkdown: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalSkaldaPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.canvasBg,
        contentColor = palette.inkPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(DsR.string.p2p_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = palette.inkPrimary
                )
                OneUiTonalIconButton(
                    icon = Icons.Outlined.Close,
                    contentDescription = stringResource(DsR.string.common_close),
                    onClick = onDismiss
                )
            }

            HumanShareFlowContent(
                selectedPage = selectedPage,
                allLocalPages = allLocalPages,
                activeProfile = activeProfile,
                availableProfiles = availableProfiles,
                localIdentity = localIdentity,
                localPort = localPort,
                primaryIp = primaryIp,
                isVpnActive = isVpnActive,
                sharedSections = sharedSections,
                discoveredPeers = discoveredPeers,
                incomingInvites = incomingInvites,
                pendingRequests = pendingRequests,
                activeSessions = activeSessions,
                remoteSections = remoteSections,
                remoteStatuses = remoteStatuses,
                onSelectPageToShare = onSelectPageToShare,
                onCreateAndSignInProfile = onCreateAndSignInProfile,
                onSelectProfile = onSelectProfile,
                onSendToPeer = onSendToPeer,
                onEnsurePageSharedForQr = onEnsurePageSharedForQr,
                onStopSharingSection = onStopSharingSection,
                onAcceptInvite = onAcceptInvite,
                onDeclineInvite = onDeclineInvite,
                onApproveRequest = onApproveRequest,
                onDeclineRequest = onDeclineRequest,
                onUpdateSessionAccess = onUpdateSessionAccess,
                onKickSession = onKickSession,
                onDisconnectRemoteSection = onDisconnectRemoteSection,
                onConnectByIp = onConnectByIp,
                onConnectByQr = onConnectByQr,
                onQuickShareZip = onQuickShareZip,
                onQuickShareMarkdown = onQuickShareMarkdown
            )
            Spacer(Modifier.height(12.dp))
        }
    }
}

/**
 * One UI 9 "Save a copy to my vault" (`P2PForkService`) dialog available for both Edit & Read-Only peers.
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
    val palette = LocalSkaldaPalette.current
    val untitledStr = stringResource(DsR.string.untitled)
    var includeSubpages by remember { mutableStateOf(true) }
    var selectedParentId by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        containerColor = palette.elevatedMenuSurface,
        titleContentColor = palette.inkPrimary,
        textContentColor = palette.inkPrimary,
        title = { Text(stringResource(DsR.string.p2p_save_local_copy), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = SkaldaLocaleManager.resolveDisplayTitle(pageTitle, untitledStr),
                    fontWeight = FontWeight.SemiBold,
                    color = palette.inkPrimary
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SkaldaSelectablePill(
                        text = stringResource(DsR.string.p2p_fork_only_page),
                        selected = !includeSubpages,
                        enabled = !isSaving,
                        onClick = { includeSubpages = false },
                        modifier = Modifier.fillMaxWidth()
                    )
                    SkaldaSelectablePill(
                        text = stringResource(DsR.string.p2p_fork_branch),
                        selected = includeSubpages,
                        enabled = !isSaving,
                        onClick = { includeSubpages = true },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Text(
                    text = stringResource(DsR.string.p2p_fork_destination),
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.inkSecondary
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SkaldaSelectablePill(
                        text = stringResource(DsR.string.p2p_fork_root),
                        selected = selectedParentId == null,
                        enabled = !isSaving,
                        onClick = { selectedParentId = null },
                        modifier = Modifier.fillMaxWidth()
                    )
                    localParents.take(2).forEach { parent ->
                        SkaldaSelectablePill(
                            text = SkaldaLocaleManager.resolveDisplayTitle(parent.title, untitledStr),
                            selected = selectedParentId == parent.id,
                            enabled = !isSaving,
                            onClick = { selectedParentId = parent.id },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                if (isSaving) {
                    LinearProgressIndicator(
                        color = palette.accentFill,
                        trackColor = palette.recessedWell,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!progressText.isNullOrBlank()) {
                        Text(progressText, style = MaterialTheme.typography.bodySmall, color = palette.inkSecondary)
                    }
                }
            }
        },
        confirmButton = {
            SkaldaPrimaryButton(
                text = if (isSaving) stringResource(DsR.string.p2p_fork_saving) else stringResource(DsR.string.common_save),
                enabled = !isSaving,
                onClick = { onConfirm(includeSubpages, selectedParentId) }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) {
                Text(stringResource(DsR.string.common_cancel), color = palette.inkSecondary)
            }
        }
    )
}

internal fun looksLikeDesktopDevice(deviceName: String): Boolean {
    if (deviceName.isBlank()) return false
    val lower = deviceName.lowercase()
    val mobileBrands = listOf("samsung", "galaxy", "sm-", "pixel", "android", "xiaomi", "redmi", "oneplus", "motorola", "nothing")
    if (mobileBrands.any { lower.contains(it) }) return false
    val pcHints = listOf("win", "desktop", "laptop", "pc", "workstation", "mac", "book", "thinkpad")
    return pcHints.any { lower.contains(it) } || !lower.contains(" ")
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
