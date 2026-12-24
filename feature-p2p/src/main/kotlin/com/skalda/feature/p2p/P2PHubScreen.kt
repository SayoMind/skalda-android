package com.skalda.feature.p2p

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.skalda.core.designsystem.LocalSkaldaPalette
import com.skalda.core.designsystem.OneUiCollapsibleHeader
import com.skalda.core.designsystem.OneUiTonalIconButton
import com.skalda.core.designsystem.R as DsR
import com.skalda.core.model.PageMeta
import com.skalda.core.model.UserProfile
import com.skalda.core.p2p.*

/**
 * Full-screen One UI 9 "Share & Nearby" destination with Collapsible Expanded Header
 * and zero-config 2-tap collaboration flow.
 */
@Composable
fun P2PHubScreen(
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
    statusSubtitle: String?,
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
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalSkaldaPalette.current
    val listState = rememberLazyListState()
    val collapsedFraction by remember {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / 200f).coerceIn(0f, 1f)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.canvasBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        OneUiCollapsibleHeader(
            title = stringResource(DsR.string.p2p_title),
            subtitle = statusSubtitle?.takeIf { it.isNotBlank() }
                ?: stringResource(DsR.string.p2p_subtitle_ready),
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
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 36.dp)
        ) {
            item {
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
            }
        }
    }
}
