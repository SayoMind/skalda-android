package com.skalda.android

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import com.skalda.core.crypto.KeystoreSecretProtector
import com.skalda.core.crypto.PasswordHasher
import com.skalda.core.database.AndroidSqliteDriver
import com.skalda.core.database.WorkspaceDatabase
import com.skalda.core.designsystem.*
import com.skalda.core.designsystem.R as DsR
import com.skalda.core.model.*
import com.skalda.core.p2p.*
import com.skalda.core.storage.*
import com.skalda.feature.database.DatabaseScreen
import com.skalda.feature.editor.PageEditorScreen
import com.skalda.feature.p2p.P2PForegroundService
import com.skalda.feature.p2p.P2PHubScreen
import com.skalda.feature.p2p.SaveLocalCopyDialog
import com.skalda.feature.p2p.SharePageBottomSheet
import com.skalda.feature.settings.SettingsScreen
import com.skalda.feature.workspace.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException

private enum class MainDestination { EDITOR, SEARCH, TRASH, P2P, SETTINGS }

private data class EditorUndoEntry(
    val pageId: String,
    val blockId: String?,
    val isTitle: Boolean,
    val previousText: String,
    val newText: String
)

class MainActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        val savedSettings = SettingsStore(File(newBase.filesDir, "settings.json")).load()
        super.attachBaseContext(SkaldaLocaleManager.wrapContext(newBase, savedSettings.languageTag))
    }

    @OptIn(
        ExperimentalMaterial3WindowSizeClassApi::class,
        ExperimentalMaterial3Api::class,
        ExperimentalFoundationApi::class
    )
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val settingsStore = SettingsStore(File(filesDir, "settings.json"))
        val initialSettings = settingsStore.load()
        val startupCtx = SkaldaLocaleManager.wrapContext(this, initialSettings.languageTag)

        val vaultRoot = File(filesDir, "vaults/default").apply { mkdirs() }
        val vaultInfoFile = File(vaultRoot, "vault.json")
        if (!vaultInfoFile.exists()) {
            val defaultVaultTitle = startupCtx.getString(DsR.string.vault_default_name)
            vaultInfoFile.writeText("""{"formatVersion":1,"name":"$defaultVaultTitle","id":"default"}""")
        }
        val db = WorkspaceDatabase(AndroidSqliteDriver(File(vaultRoot, "skalda.db").absolutePath))
        val assetStore = AssetStore(vaultRoot)
        val sessionStore = SessionStateStore(File(filesDir, "session.json"))
        val secretProtector = KeystoreSecretProtector(this)
        val profileStore = ProfileStore(File(filesDir, "profiles.json"), secretProtector)

        val (savedActiveId, loadedProfiles) = profileStore.loadAll()
        val initialProfileAndSeed: Pair<UserProfile, ByteArray> = if (loadedProfiles.isEmpty()) {
            profileStore.createLocalProfile(startupCtx.getString(DsR.string.profile_default_name), "🦊")
        } else {
            val picked = loadedProfiles.firstOrNull { it.id == savedActiveId } ?: loadedProfiles.first()
            profileStore.loadOrRegenerateSeed(picked)
        }

        // Create localized starter page on fresh install
        if (db.getPageTree().isEmpty()) {
            val welcome = db.createPage(
                title = startupCtx.getString(DsR.string.starter_page_title),
                icon = "✨"
            )
            db.updateBlock(welcome.id, propsJson = """{"starter":true}""")
            db.insertBlock(
                pageId = welcome.id,
                type = BlockType.CALLOUT,
                content = listOf(RichTextSpan(startupCtx.getString(DsR.string.starter_callout_welcome))),
                propsJson = """{"starter_slot":"welcome"}"""
            )
            db.insertBlock(
                pageId = welcome.id,
                type = BlockType.TODO,
                content = listOf(RichTextSpan(startupCtx.getString(DsR.string.starter_todo_slash))),
                propsJson = """{"starter_slot":"slash","checked":false}"""
            )
            db.insertBlock(
                pageId = welcome.id,
                type = BlockType.TODO,
                content = listOf(RichTextSpan(startupCtx.getString(DsR.string.starter_todo_p2p))),
                propsJson = """{"starter_slot":"p2p","checked":false}"""
            )
        }

        var initialPageId: String? = null
        var pendingP2PUri: P2PConnectUri? = null
        intent?.let { incoming ->
            handleIncomingIntent(incoming, db, startupCtx)?.let { (pid, p2p) ->
                if (pid != null) initialPageId = pid
                if (p2p != null) pendingP2PUri = p2p
            }
        }

        setContent {
            var settings by remember { mutableStateOf(initialSettings) }

            SkaldaLocalizedContent(languageTag = settings.languageTag) {
                val ctx = LocalContext.current
                val scope = rememberCoroutineScope()
                val windowSize = calculateWindowSizeClass(this)
                val isExpandedScreen = windowSize.widthSizeClass >= WindowWidthSizeClass.Medium
                val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

                var profiles by remember { mutableStateOf(profileStore.loadAll().second) }
                var activeProfile by remember { mutableStateOf<UserProfile?>(initialProfileAndSeed.first) }
                var activeSeed by remember { mutableStateOf<ByteArray?>(initialProfileAndSeed.second) }

                var dbVersion by remember { mutableIntStateOf(0) }
                var p2pVersion by remember { mutableIntStateOf(0) }
                var editorTopHasDarkCover by remember { mutableStateOf(true) }

                // Automatically translate untouched starter page & default profile title on language change
                LaunchedEffect(settings.languageTag) {
                    val changed = localizeUntouchedStarterContent(db, ctx)
                    if (changed) dbVersion++
                }

                val pageTree = remember(dbVersion) { db.getPageTree() }
                val savedSession = remember { sessionStore.load("default") }

                var openTabs by remember {
                    mutableStateOf(
                        savedSession.tabs.map { it.pageId }.filter { db.getPageMeta(it) != null }.ifEmpty {
                            listOfNotNull(initialPageId ?: pageTree.firstOrNull()?.page?.id)
                        }
                    )
                }
                var activePageId by remember {
                    mutableStateOf(initialPageId ?: openTabs.firstOrNull())
                }
                var selectedSharePageId by remember(activePageId) {
                    mutableStateOf(activePageId)
                }
                var expandedIds by remember { mutableStateOf(savedSession.expandedPageIds) }
                var destination by remember {
                    mutableStateOf(if (pendingP2PUri != null) MainDestination.P2P else MainDestination.EDITOR)
                }
                val drawerState = rememberDrawerState(DrawerValue.Closed)

                val undoStack = remember { mutableStateListOf<EditorUndoEntry>() }
                val redoStack = remember { mutableStateListOf<EditorUndoEntry>() }

                val deviceDisplayName = remember {
                    "${Build.MANUFACTURER} ${Build.MODEL}".trim()
                }
                val liveNetworkMonitor = remember { LiveNetworkMonitor(applicationContext) }
                val networkSnapshot by liveNetworkMonitor.snapshot.collectAsState()

                val coordinator = remember {
                    P2PCoordinator(
                        localPeerId = initialProfileAndSeed.first.id,
                        deviceName = deviceDisplayName
                    ).apply {
                        chunkSync = P2PChunkSyncService(db, assetStore)
                        setProfile(initialProfileAndSeed.first, initialProfileAndSeed.second)
                    }
                }
                val bridge = remember {
                    CrdtWorkspaceBridge(
                        db = db,
                        coordinator = coordinator,
                        profileProvider = { activeProfile },
                        onWorkspaceExternallyChanged = {
                            scope.launch(Dispatchers.Main) {
                                dbVersion++
                                p2pVersion++
                            }
                        }
                    )
                }
                val nsdDiscovery = remember {
                    AndroidNsdDiscovery(applicationContext).apply {
                        configureLocalNode(
                            identityProvider = { coordinator.getLocalIdentity() },
                            deviceName = deviceDisplayName,
                            portProvider = { coordinator.boundPort },
                            sectionsProvider = { coordinator.getSharedSections() }
                        )
                    }
                }
                LaunchedEffect(coordinator, nsdDiscovery) {
                    coordinator.discoveryRefreshCallback = { nsdDiscovery.triggerImmediateAnnounce() }
                }
                val discoveredPeers = remember { mutableStateListOf<DiscoveredPeer>() }
                val pendingAutoOpenSectionId = remember { mutableStateOf<String?>(null) }
                var isDiscoveryActive by remember { mutableStateOf(false) }
                var p2pStatusSubtitle by remember { mutableStateOf<String?>(null) }

                var showShareSheet by remember { mutableStateOf(false) }
                var showSaveLocalCopyDialog by remember { mutableStateOf(false) }
                var isSavingFork by remember { mutableStateOf(false) }
                var forkProgressText by remember { mutableStateOf<String?>(null) }
                var showTabSwitcherSheet by remember { mutableStateOf(false) }
                var showQuickAppearanceSheet by remember { mutableStateOf(false) }
                var showBottomCreateMenu by remember { mutableStateOf(false) }
                var isSidebarCollapsed by remember { mutableStateOf(false) }

                val formatConnectError: (Throwable) -> String = { err ->
                    val msg = (err.message ?: "").lowercase()
                    val isRefused = err is ConnectException || msg.contains("econnrefused") || msg.contains("refused")
                    val isRouteErr = isRefused ||
                        err is NoRouteToHostException ||
                        err is SocketTimeoutException ||
                        msg.contains("ehostunreach") ||
                        msg.contains("enetunreach") ||
                        msg.contains("timed out") ||
                        msg.contains("no route")
                    when {
                        networkSnapshot.isVpnActive && isRouteErr -> ctx.getString(DsR.string.p2p_connect_failed_vpn)
                        isRefused -> ctx.getString(DsR.string.p2p_connect_failed_firewall)
                        isRouteErr -> ctx.getString(DsR.string.p2p_connect_failed_lan)
                        else -> err.message ?: ctx.getString(DsR.string.p2p_connect_failed_lan)
                    }
                }

                // Auto-Ready P2P helper: transparently ensures host & mDNS discovery are running
                val ensureP2PAutoReady: suspend () -> Unit = {
                    withContext(Dispatchers.IO) {
                        if (coordinator.isAuthenticatedProfile && !coordinator.isRunning) {
                            runCatching { coordinator.startHost(47820) }
                                .recoverCatching { coordinator.startHost(0) }
                                .onSuccess {
                                    nsdDiscovery.registerService(
                                        activeProfile?.displayName ?: "Skalda",
                                        coordinator.boundPort
                                    )
                                }
                        }
                        withContext(Dispatchers.Main) {
                            if (!isDiscoveryActive) {
                                isDiscoveryActive = true
                                nsdDiscovery.startDiscovery(
                                    onPeerFound = { peer ->
                                        coordinator.notifyPeerAnnounced(peer)
                                        scope.launch(Dispatchers.Main) {
                                            val idx = discoveredPeers.indexOfFirst {
                                                (it.keyFingerprint.isNotBlank() && it.keyFingerprint.equals(peer.keyFingerprint, ignoreCase = true)) ||
                                                    (it.host == peer.host && it.port == peer.port)
                                            }
                                            if (idx >= 0) discoveredPeers[idx] = peer else discoveredPeers.add(peer)
                                        }
                                    },
                                    onPeersChanged = { fullList ->
                                        scope.launch(Dispatchers.Main) {
                                            discoveredPeers.clear()
                                            discoveredPeers.addAll(fullList)
                                        }
                                    }
                                )
                            } else {
                                nsdDiscovery.triggerImmediateAnnounce()
                            }
                            p2pVersion++
                        }
                    }
                }

                // Auto-start P2P node on app launch (when profile exists) and refresh whenever Nearby / Share opens
                LaunchedEffect(activeProfile?.id, destination == MainDestination.P2P, showShareSheet) {
                    if (activeProfile != null) {
                        ensureP2PAutoReady()
                    }
                }

                // Re-announce immediately and wake P2P reconnect loops on live Wi-Fi / Hotspot / VPN change
                var lastObservedNetKey by remember {
                    mutableStateOf("${networkSnapshot.primaryIp}|${networkSnapshot.isVpnActive}")
                }
                LaunchedEffect(networkSnapshot.primaryIp, networkSnapshot.isVpnActive) {
                    val curNetKey = "${networkSnapshot.primaryIp}|${networkSnapshot.isVpnActive}"
                    val transitioned = curNetKey != lastObservedNetKey
                    lastObservedNetKey = curNetKey
                    p2pVersion++
                    if (coordinator.isRunning && coordinator.boundPort > 0) {
                        withContext(Dispatchers.IO) {
                            nsdDiscovery.registerService(
                                activeProfile?.displayName ?: "Skalda",
                                coordinator.boundPort
                            )
                            nsdDiscovery.triggerImmediateAnnounce()
                            if (transitioned) {
                                coordinator.onNetworkTransition()
                            }
                        }
                    }
                }

                // Keep Foreground Service alive automatically whenever sections are shared or sessions are active
                LaunchedEffect(p2pVersion) {
                    val hasWork = coordinator.getSharedSections().isNotEmpty() ||
                        coordinator.getActiveSessions().isNotEmpty()
                    if (hasWork) {
                        P2PForegroundService.start(ctx)
                    } else {
                        P2PForegroundService.stop(ctx)
                    }
                }

                DisposableEffect(Unit) {
                    coordinator.onStateChanged = { scope.launch(Dispatchers.Main) { p2pVersion++ } }
                    coordinator.onPresenceChanged = { scope.launch(Dispatchers.Main) { p2pVersion++ } }
                    coordinator.onAccessRequested = {
                        scope.launch(Dispatchers.Main) { p2pVersion++ }
                    }
                    coordinator.onShareInviteReceived = {
                        scope.launch(Dispatchers.Main) { p2pVersion++ }
                    }
                    coordinator.onKickedFromHost = { _, _ ->
                        scope.launch(Dispatchers.Main) {
                            p2pVersion++
                            dbVersion++
                            Toast.makeText(ctx, ctx.getString(DsR.string.toast_kicked_fmt), Toast.LENGTH_LONG).show()
                        }
                    }
                    P2PForegroundService.onStopRequested = {
                        scope.launch(Dispatchers.IO) {
                            coordinator.getSharedSections().forEach { pol ->
                                coordinator.unshareSection(pol.sectionPageId)
                            }
                            coordinator.getActiveSessions().forEach { sess ->
                                if (sess.isIncoming) coordinator.kickPeer(sess.sessionId)
                                else coordinator.disconnectFromSection(sess.sectionPageId)
                            }
                            withContext(Dispatchers.Main) { p2pVersion++ }
                        }
                    }
                    onDispose {
                        nsdDiscovery.unregisterService()
                        nsdDiscovery.stopDiscovery()
                        liveNetworkMonitor.close()
                        bridge.close()
                        coordinator.close()
                    }
                }

                val selectPage: (String) -> Unit = { pid ->
                    activePageId = pid
                    if (!openTabs.contains(pid)) openTabs = openTabs + pid
                    destination = MainDestination.EDITOR
                    showShareSheet = false
                    scope.launch { drawerState.close() }
                    scope.launch(Dispatchers.IO) { coordinator.broadcastPresence(pid, null, 0) }
                }

                val createPage: (String?, Boolean) -> Unit = { parentId, isDb ->
                    // Store empty title (matching Skalda Windows) so the editor displays the localized
                    // placeholder (`Без названия` / `Untitled`) and all lists/tabs dynamically localize.
                    val created = db.createPage("", parentId = parentId, isDatabase = isDb)
                    dbVersion++
                    selectPage(created.id)
                }

                val connectToRemoteHost: (String, Int, String) -> Unit = { host, port, sectionId ->
                    pendingAutoOpenSectionId.value = sectionId.ifBlank { "__any__" }
                    scope.launch(Dispatchers.IO) {
                        ensureP2PAutoReady()
                        runCatching {
                            coordinator.connectToPeer(host, port, sectionId)
                        }.onSuccess { session ->
                            withContext(Dispatchers.Main) {
                                p2pStatusSubtitle = ctx.getString(DsR.string.p2p_connected_to_fmt, session.peer.displayName)
                                p2pVersion++
                                dbVersion++
                                if (session.sectionPageId.isNotBlank()) {
                                    pendingAutoOpenSectionId.value = session.sectionPageId
                                    if (db.getPageMeta(session.sectionPageId) != null) {
                                        pendingAutoOpenSectionId.value = null
                                        selectPage(session.sectionPageId)
                                    }
                                }
                            }
                        }.onFailure { err ->
                            withContext(Dispatchers.Main) {
                                pendingAutoOpenSectionId.value = null
                                val friendly = formatConnectError(err)
                                p2pStatusSubtitle = friendly
                                Toast.makeText(ctx, friendly, Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }

                val ensureLocalSectionShared: suspend (PageMeta, ShareAccessLevel) -> Unit = { pageToShare, access ->
                    ensureP2PAutoReady()
                    val freshTitle = SkaldaLocaleManager.resolveDisplayTitle(
                        db.getPageMeta(pageToShare.id)?.title ?: pageToShare.title,
                        ctx.getString(DsR.string.untitled)
                    )
                    val existing = coordinator.getSharedSections().firstOrNull { it.sectionPageId == pageToShare.id }
                    coordinator.shareSection(
                        (existing ?: SharePolicy(
                            sectionPageId = pageToShare.id,
                            sectionTitle = freshTitle
                        )).copy(
                            sectionTitle = freshTitle,
                            defaultAccess = access.wireValue
                        )
                    )
                    bridge.seedSectionSnapshot(pageToShare.id, emitInitialOps = true)
                    nsdDiscovery.registerService(
                        activeProfile?.displayName ?: "Skalda",
                        coordinator.boundPort
                    )
                    nsdDiscovery.triggerImmediateAnnounce()
                }

                // Auto-connect if launched via `skalda-p2p://connect?...` deep link
                LaunchedEffect(pendingP2PUri) {
                    val uri = pendingP2PUri ?: return@LaunchedEffect
                    pendingP2PUri = null
                    connectToRemoteHost(uri.host, uri.port, uri.sectionPageId.orEmpty())
                }

                // SAF & Photo Picker Launchers
                val exportZipLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("application/zip")
                ) { uri: Uri? ->
                    if (uri != null) {
                        scope.launch(Dispatchers.IO) {
                            contentResolver.openOutputStream(uri)?.use { out ->
                                VaultBackupService.exportBackup(vaultRoot, db, out)
                            }
                            withContext(Dispatchers.Main) {
                                Toast.makeText(ctx, ctx.getString(DsR.string.toast_backup_exported), Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
                val importZipLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()
                ) { uri: Uri? ->
                    if (uri != null) {
                        scope.launch(Dispatchers.IO) {
                            runCatching {
                                contentResolver.openInputStream(uri)?.use { inp ->
                                    VaultBackupService.restoreBackup(inp, vaultRoot)
                                }
                            }.onSuccess {
                                withContext(Dispatchers.Main) {
                                    dbVersion++
                                    Toast.makeText(ctx, ctx.getString(DsR.string.toast_backup_restored), Toast.LENGTH_SHORT).show()
                                }
                            }.onFailure { err ->
                                withContext(Dispatchers.Main) {
                                    Toast.makeText(
                                        ctx,
                                        ctx.getString(DsR.string.toast_restore_failed_fmt, err.message.orEmpty()),
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        }
                    }
                }
                val exportMdLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("text/markdown")
                ) { uri: Uri? ->
                    val pid = activePageId ?: return@rememberLauncherForActivityResult
                    if (uri != null) {
                        scope.launch(Dispatchers.IO) {
                            val md = MarkdownService.exportPageMarkdown(pid, db)
                            contentResolver.openOutputStream(uri)?.use { it.write(md.toByteArray()) }
                        }
                    }
                }
                val importMdLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()
                ) { uri: Uri? ->
                    if (uri != null) {
                        scope.launch(Dispatchers.IO) {
                            val text = contentResolver.openInputStream(uri)?.use {
                                it.readBytes().toString(Charsets.UTF_8)
                            }.orEmpty()
                            val page = MarkdownService.importMarkdown(
                                ctx.getString(DsR.string.imported_note_title),
                                text,
                                db
                            )
                            withContext(Dispatchers.Main) {
                                activePageId = page.id
                                if (!openTabs.contains(page.id)) openTabs = openTabs + page.id
                                dbVersion++
                            }
                        }
                    }
                }
                val photoPickerLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.PickVisualMedia()
                ) { uri: Uri? ->
                    val pid = activePageId ?: return@rememberLauncherForActivityResult
                    if (uri != null) {
                        scope.launch(Dispatchers.IO) {
                            contentResolver.openInputStream(uri)?.use { inp ->
                                val meta = assetStore.storeStream(inp, "cover.jpg", "image/jpeg")
                                db.upsertAssetMeta(meta)
                                db.getPageMeta(pid)?.let { cur ->
                                    db.updatePageMeta(cur.copy(cover = "asset:${meta.hash}"))
                                    bridge.onLocalPageMetaChanged(pid)
                                }
                            }
                            withContext(Dispatchers.Main) { dbVersion++ }
                        }
                    }
                }

                val launchQuickShare: (File, String) -> Unit = { file, mime ->
                    runCatching {
                        val contentUri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                            type = mime
                            putExtra(Intent.EXTRA_STREAM, contentUri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(sendIntent, ctx.getString(DsR.string.p2p_quick_share_button)))
                    }.onFailure { err ->
                        Toast.makeText(
                            ctx,
                            ctx.getString(DsR.string.toast_share_failed_fmt, err.message.orEmpty()),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }

                LaunchedEffect(openTabs, activePageId, expandedIds) {
                    val activeIdx = openTabs.indexOf(activePageId).coerceAtLeast(0)
                    sessionStore.save(
                        SessionState(
                            vaultId = "default",
                            tabs = openTabs.map { TabSessionState(it) },
                            activeTabIndex = activeIdx,
                            expandedPageIds = expandedIds
                        )
                    )
                }

                BackHandler(enabled = destination != MainDestination.EDITOR) {
                    destination = MainDestination.EDITOR
                }

                val remoteSections = remember(p2pVersion) { coordinator.getRemoteSections() }
                val remoteStatuses = remember(p2pVersion) {
                    remoteSections.associate { it.sectionPageId to coordinator.getRemoteSectionStatus(it.sectionPageId) }
                }
                val remotePageIds = remember(remoteSections) {
                    remoteSections.flatMap { it.pages.map { p -> p.pageId } }.toSet()
                }
                val allLocalPages = remember(pageTree, remotePageIds) {
                    val acc = mutableListOf<PageMeta>()
                    fun walk(nodes: List<PageTreeNode>) {
                        for (n in nodes) {
                            if (!remotePageIds.contains(n.page.id)) {
                                acc.add(n.page)
                                walk(n.children)
                            }
                        }
                    }
                    walk(pageTree)
                    acc
                }

                val localId = remember(p2pVersion, activeProfile, networkSnapshot.primaryIp) {
                    coordinator.getLocalIdentity()
                }
                val sharedList = remember(p2pVersion) { coordinator.getSharedSections() }
                val incomingInvites = remember(p2pVersion) { coordinator.getIncomingInvites() }
                val pendingReqs = remember(p2pVersion) { coordinator.getPendingRequests() }
                val activeSess = remember(p2pVersion) { coordinator.getActiveSessions() }

                val handleSendToPeer: (DiscoveredPeer, PageMeta, Boolean, ShareAccessLevel) -> Unit =
                    { peer, pageToShare, _, access ->
                        scope.launch(Dispatchers.IO) {
                            runCatching {
                                ensureLocalSectionShared(pageToShare, access)
                                coordinator.sendShareInviteToPeer(
                                    targetHost = peer.host,
                                    targetPort = peer.port,
                                    sectionPageId = pageToShare.id,
                                    sectionTitle = SkaldaLocaleManager.resolveDisplayTitle(
                                        pageToShare.title,
                                        ctx.getString(DsR.string.untitled)
                                    ),
                                    accessLevel = access,
                                    localHostIpOverride = networkSnapshot.primaryIp
                                )
                            }.onSuccess { remoteId ->
                                withContext(Dispatchers.Main) {
                                    p2pStatusSubtitle = ctx.getString(DsR.string.p2p_invite_sent_fmt, remoteId.displayName)
                                    p2pVersion++
                                    Toast.makeText(
                                        ctx,
                                        ctx.getString(DsR.string.p2p_invite_sent_fmt, remoteId.displayName),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }.onFailure { err ->
                                // Fallback: if target peer is already hosting a shared section (e.g. Windows PC), join it directly
                                if (peer.sharedSectionIds.isNotEmpty()) {
                                    connectToRemoteHost(peer.host, peer.port, peer.sharedSectionIds.first())
                                } else {
                                    withContext(Dispatchers.Main) {
                                        val friendly = formatConnectError(err)
                                        p2pStatusSubtitle = friendly
                                        Toast.makeText(ctx, friendly, Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        }
                    }

                // Auto-open shared page immediately once `SectionTreeSync` writes it into SQLite (`dbVersion`)
                LaunchedEffect(dbVersion, p2pVersion) {
                    val targetSec = pendingAutoOpenSectionId.value ?: return@LaunchedEffect
                    val resolvedId = if (targetSec == "__any__") {
                        coordinator.getRemoteSections().firstOrNull()?.sectionPageId
                    } else {
                        targetSec
                    }
                    if (!resolvedId.isNullOrBlank() && db.getPageMeta(resolvedId) != null) {
                        pendingAutoOpenSectionId.value = null
                        selectPage(resolvedId)
                    }
                }

                val handleAcceptInvite: (IncomingShareInvite) -> Unit = { invite ->
                    pendingAutoOpenSectionId.value = invite.sectionPageId
                    scope.launch(Dispatchers.IO) {
                        runCatching {
                            coordinator.acceptShareInvite(invite.inviteId)
                        }.onSuccess { session ->
                            withContext(Dispatchers.Main) {
                                p2pVersion++
                                dbVersion++
                                if (session.sectionPageId.isNotBlank()) {
                                    pendingAutoOpenSectionId.value = session.sectionPageId
                                    if (db.getPageMeta(session.sectionPageId) != null) {
                                        pendingAutoOpenSectionId.value = null
                                        selectPage(session.sectionPageId)
                                    }
                                }
                            }
                        }.onFailure { err ->
                            withContext(Dispatchers.Main) {
                                pendingAutoOpenSectionId.value = null
                                Toast.makeText(ctx, formatConnectError(err), Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }

                SkaldaTheme(
                    themeMode = settings.themeMode,
                    useDynamicColor = settings.useDynamicColor,
                    disableTransparency = settings.disableTransparency,
                    accentHex = settings.activeTheme.colors.firstOrNull() ?: "#4F8CFF"
                ) {
                    val palette = LocalSkaldaPalette.current
                    val view = LocalView.current
                    val haptics = LocalHapticFeedback.current

                    // Status bar & navigation bar sit over clean ShellBackdrop on both Phone and Tablet!
                    SideEffect {
                        val window = (view.context as? Activity)?.window ?: this@MainActivity.window
                        if (window != null) {
                            WindowCompat.getInsetsController(window, view).apply {
                                isAppearanceLightStatusBars = !palette.isDark
                                isAppearanceLightNavigationBars = !palette.isDark
                            }
                        }
                    }

                    val untitledStr = stringResource(DsR.string.untitled)
                    val untitledDbStr = stringResource(DsR.string.untitled_database)
                    val hasActiveP2P = activeSess.isNotEmpty() || sharedList.isNotEmpty() || incomingInvites.isNotEmpty()

                    val disconnectRemoteSection: (String) -> Unit = { secId ->
                        coordinator.disconnectFromSection(secId)
                        if (activePageId != null && remotePageIds.contains(activePageId)) {
                            activePageId = allLocalPages.firstOrNull()?.id
                        }
                        p2pVersion++
                        dbVersion++
                    }

                    val updateAndPersistSettings: (AppSettings) -> Unit = { next ->
                        val langChanged = next.languageTag != settings.languageTag
                        settings = next
                        settingsStore.save(next)
                        if (langChanged) {
                            SkaldaLocaleManager.applySystemAppLocale(this@MainActivity, next.languageTag)
                        }
                    }

                    val destinationContent: @Composable (Boolean) -> Unit = { hasFloatingBottomBar ->
                        when (destination) {
                            MainDestination.SEARCH -> {
                                var q by remember { mutableStateOf("") }
                                var incTrash by remember { mutableStateOf(false) }
                                val hits = remember(q, incTrash, dbVersion) { db.search(q, incTrash) }
                                GlobalSearchScreen(
                                    query = q,
                                    includeTrash = incTrash,
                                    hits = hits,
                                    onQueryChange = { q = it },
                                    onToggleIncludeTrash = { incTrash = !incTrash },
                                    onSelectHit = { hit -> selectPage(hit.pageId.ifBlank { hit.blockId }) },
                                    onClose = { destination = MainDestination.EDITOR }
                                )
                            }
                            MainDestination.TRASH -> {
                                val trashItems = remember(dbVersion) { db.getTrashItems() }
                                TrashScreen(
                                    items = trashItems,
                                    onRestore = { id -> db.restoreFromTrash(id); dbVersion++ },
                                    onPurge = { id -> db.purgeBlock(id); dbVersion++ },
                                    onClose = { destination = MainDestination.EDITOR }
                                )
                            }
                            MainDestination.P2P -> {
                                val shareTarget = remember(selectedSharePageId, allLocalPages, dbVersion) {
                                    selectedSharePageId?.let { id -> allLocalPages.firstOrNull { it.id == id } }
                                        ?: allLocalPages.firstOrNull()
                                }
                                P2PHubScreen(
                                    selectedPage = shareTarget,
                                    allLocalPages = allLocalPages,
                                    activeProfile = activeProfile,
                                    availableProfiles = profiles,
                                    localIdentity = localId,
                                    localPort = coordinator.boundPort,
                                    primaryIp = networkSnapshot.primaryIp,
                                    isVpnActive = networkSnapshot.isVpnActive,
                                    sharedSections = sharedList,
                                    discoveredPeers = discoveredPeers,
                                    incomingInvites = incomingInvites,
                                    pendingRequests = pendingReqs,
                                    activeSessions = activeSess,
                                    remoteSections = remoteSections,
                                    remoteStatuses = remoteStatuses,
                                    statusSubtitle = p2pStatusSubtitle,
                                    onSelectPageToShare = { selectedSharePageId = it.id },
                                    onCreateAndSignInProfile = { name, avatar ->
                                        val (prof, seed) = profileStore.createLocalProfile(name, avatar)
                                        activeProfile = prof
                                        activeSeed = seed
                                        profiles = profileStore.loadAll().second
                                        coordinator.setProfile(prof, seed)
                                        p2pVersion++
                                    },
                                    onSelectProfile = { selected ->
                                        val (prof, seed) = profileStore.loadOrRegenerateSeed(selected)
                                        profileStore.setActiveProfile(prof.id)
                                        activeProfile = prof
                                        activeSeed = seed
                                        coordinator.setProfile(prof, seed)
                                        p2pVersion++
                                    },
                                    onSendToPeer = handleSendToPeer,
                                    onEnsurePageSharedForQr = { page, access ->
                                        scope.launch(Dispatchers.IO) {
                                            ensureLocalSectionShared(page, access)
                                            withContext(Dispatchers.Main) { p2pVersion++ }
                                        }
                                    },
                                    onStopSharingSection = { secId ->
                                        scope.launch(Dispatchers.IO) {
                                            coordinator.unshareSection(secId)
                                            withContext(Dispatchers.Main) { p2pVersion++ }
                                        }
                                    },
                                    onAcceptInvite = handleAcceptInvite,
                                    onDeclineInvite = { coordinator.declineShareInvite(it.inviteId) },
                                    onApproveRequest = { reqId, level ->
                                        scope.launch(Dispatchers.IO) {
                                            coordinator.resolvePendingRequest(reqId, grant = true, accessLevel = level)
                                            withContext(Dispatchers.Main) { p2pVersion++ }
                                        }
                                    },
                                    onDeclineRequest = { reqId ->
                                        scope.launch(Dispatchers.IO) {
                                            coordinator.resolvePendingRequest(reqId, grant = false)
                                            withContext(Dispatchers.Main) { p2pVersion++ }
                                        }
                                    },
                                    onUpdateSessionAccess = { sid, level ->
                                        scope.launch(Dispatchers.IO) {
                                            coordinator.updatePeerAccess(sid, level)
                                            withContext(Dispatchers.Main) { p2pVersion++ }
                                        }
                                    },
                                    onKickSession = { sid ->
                                        scope.launch(Dispatchers.IO) {
                                            val entry = activeSess.firstOrNull { it.sessionId == sid }
                                            if (entry != null && !entry.isIncoming) {
                                                coordinator.disconnectFromSection(entry.sectionPageId)
                                            } else {
                                                coordinator.kickPeer(sid)
                                            }
                                            withContext(Dispatchers.Main) { p2pVersion++ }
                                        }
                                    },
                                    onDisconnectRemoteSection = disconnectRemoteSection,
                                    onConnectByIp = { host, port -> connectToRemoteHost(host, port, "") },
                                    onConnectByQr = { parsed ->
                                        connectToRemoteHost(parsed.host, parsed.port, parsed.sectionPageId.orEmpty())
                                    },
                                    onQuickShareZip = {
                                        scope.launch(Dispatchers.IO) {
                                            val exportDir = File(cacheDir, "shared_exports").apply { mkdirs() }
                                            val safeName = (shareTarget?.title ?: "skalda")
                                                .ifBlank { "skalda" }
                                                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                                            val outFile = File(exportDir, "$safeName.skalda.zip")
                                            outFile.outputStream().use { out ->
                                                VaultBackupService.exportBackup(vaultRoot, db, out)
                                            }
                                            withContext(Dispatchers.Main) { launchQuickShare(outFile, "application/zip") }
                                        }
                                    },
                                    onQuickShareMarkdown = {
                                        val pid = shareTarget?.id ?: return@P2PHubScreen
                                        scope.launch(Dispatchers.IO) {
                                            val exportDir = File(cacheDir, "shared_exports").apply { mkdirs() }
                                            val safeName = shareTarget.title.ifBlank { "skalda" }
                                                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                                            val outFile = File(exportDir, "$safeName.md")
                                            outFile.writeText(MarkdownService.exportPageMarkdown(pid, db))
                                            withContext(Dispatchers.Main) { launchQuickShare(outFile, "text/markdown") }
                                        }
                                    },
                                    onClose = { destination = MainDestination.EDITOR }
                                )
                            }
                            MainDestination.SETTINGS -> {
                                val curProfile = activeProfile ?: initialProfileAndSeed.first
                                SettingsScreen(
                                    appVersion = BuildConfig.VERSION_NAME,
                                    settings = settings,
                                    profile = curProfile,
                                    onUpdateSettings = updateAndPersistSettings,
                                    onSetPin = { pin ->
                                        val updated = curProfile.copy(pinHash = PasswordHasher.hash(pin))
                                        profileStore.updateProfile(updated)
                                        activeProfile = updated
                                        profiles = profileStore.loadAll().second
                                    },
                                    onToggleBiometric = { enabled ->
                                        val updated = curProfile.copy(biometricEnabled = enabled)
                                        profileStore.updateProfile(updated)
                                        activeProfile = updated
                                        profiles = profileStore.loadAll().second
                                    },
                                    onExportSkaldaZip = { exportZipLauncher.launch("skalda-backup.skalda.zip") },
                                    onImportSkaldaZip = { importZipLauncher.launch(arrayOf("application/zip", "*/*")) },
                                    onExportMarkdown = { exportMdLauncher.launch("page.md") },
                                    onImportMarkdown = { importMdLauncher.launch(arrayOf("text/markdown", "text/plain", "*/*")) },
                                    onProbeSmb = { cfg, cb ->
                                        scope.launch(Dispatchers.IO) {
                                            val res = SmbVaultClient().probe(cfg)
                                            withContext(Dispatchers.Main) {
                                                cb(res.reachable, res.error)
                                            }
                                        }
                                    },
                                    onClose = { destination = MainDestination.EDITOR }
                                )
                            }
                            MainDestination.EDITOR -> {
                                val pid = activePageId
                                val pageMeta = remember(pid, dbVersion) { pid?.let { db.getPageMeta(it) } }
                                val pageBlock = remember(pid, dbVersion) { pid?.let { db.getBlock(it) } }
                                val remoteMeta = remember(pid, p2pVersion) { pid?.let { bridge.getRemoteMetadataForPage(it) } }
                                val pagePresence = remember(pid, p2pVersion) { pid?.let { coordinator.getPresenceForPage(it) }.orEmpty() }

                                if (pid != null && pageMeta != null && pageBlock?.type == BlockType.DATABASE) {
                                    LaunchedEffect(palette.isDark) {
                                        editorTopHasDarkCover = palette.isDark
                                    }
                                    val props = remember(pid, dbVersion) { db.getDbProperties(pid) }
                                    val rows = remember(pid, dbVersion) { db.getDbRows(pid) }
                                    val views = remember(pid, dbVersion) { db.getDbViews(pid) }
                                    DatabaseScreen(
                                        databasePage = pageMeta,
                                        properties = props,
                                        rows = rows,
                                        views = views,
                                        hasFloatingBottomBar = hasFloatingBottomBar,
                                        onAddRow = { title -> db.addDbRow(pid, title); dbVersion++ },
                                        onUpdateCell = { rowId, propId, v -> db.setDbCellValue(rowId, propId, v); dbVersion++ },
                                        onOpenRowPage = selectPage
                                    )
                                } else if (pid != null && pageMeta != null) {
                                    val blocks = remember(pid, dbVersion) { db.getPageBlocks(pid) }
                                    val backlinks = remember(pid, dbVersion) { db.getBacklinks(pid) }
                                    val comments = remember(pid, dbVersion) { db.getCommentThreads(pid) }
                                    val revisions = remember(pid, dbVersion) { db.getRevisions(pid) }
                                    val coverFile = remember(pageMeta.cover, dbVersion) {
                                        if (pageMeta.cover?.startsWith("asset:") == true) {
                                            assetStore.findAssetFile(pageMeta.cover!!.removePrefix("asset:"))
                                        } else null
                                    }
                                    PageEditorScreen(
                                        page = pageMeta,
                                        blocks = blocks,
                                        backlinks = backlinks,
                                        comments = comments,
                                        revisions = revisions,
                                        paperTextureEnabled = settings.paperTextureEnabled,
                                        canUndo = undoStack.any { it.pageId == pid },
                                        canRedo = redoStack.any { it.pageId == pid },
                                        coverFile = coverFile,
                                        remoteMeta = remoteMeta,
                                        presencePeers = pagePresence,
                                        hasFloatingBottomBar = hasFloatingBottomBar,
                                        onTopBarDarkSurfaceChanged = { isDarkCover ->
                                            editorTopHasDarkCover = isDarkCover
                                        },
                                        onTitleChange = { newTitle ->
                                            val prev = pageMeta.title
                                            if (prev != newTitle) {
                                                undoStack.add(EditorUndoEntry(pid, null, true, prev, newTitle))
                                                redoStack.clear()
                                                db.updatePageMeta(pageMeta.copy(title = newTitle))
                                                bridge.onLocalPageMetaChanged(pid)
                                                dbVersion++
                                            }
                                        },
                                        onBlockTextChange = { blockId, newText ->
                                            val prev = db.getBlock(blockId)?.plainText ?: ""
                                            if (prev != newText) {
                                                undoStack.add(EditorUndoEntry(pid, blockId, false, prev, newText))
                                                redoStack.clear()
                                                db.updateBlock(blockId, content = listOf(RichTextSpan(newText)))
                                                activeProfile?.let { prof ->
                                                    activeSeed?.let { seed ->
                                                        db.recordRevision(pid, blockId, RevisionAction.UPDATED, prof, prev, newText, seed)
                                                    }
                                                }
                                                bridge.onLocalBlockChanged(blockId)
                                                dbVersion++
                                            }
                                        },
                                        onBlockToggleTodo = { blockId, checked ->
                                            db.updateBlock(blockId, propsJson = """{"checked":$checked}""")
                                            bridge.onLocalBlockChanged(blockId)
                                            dbVersion++
                                        },
                                        onAddBlock = { type, afterId ->
                                            val created = db.insertBlock(pageId = pid, type = type, afterBlockId = afterId)
                                            bridge.onLocalBlockChanged(created.id)
                                            dbVersion++
                                        },
                                        onMoveBlock = { blockId, up ->
                                            val idx = blocks.indexOfFirst { it.id == blockId }
                                            if (up && idx > 0) {
                                                db.moveBlock(blockId, pid, blocks.getOrNull(idx - 2)?.sortKey, blocks[idx - 1].sortKey)
                                                bridge.onLocalBlockChanged(blockId)
                                                dbVersion++
                                            } else if (!up && idx in 0 until blocks.lastIndex) {
                                                db.moveBlock(blockId, pid, blocks[idx + 1].sortKey, blocks.getOrNull(idx + 2)?.sortKey)
                                                bridge.onLocalBlockChanged(blockId)
                                                dbVersion++
                                            }
                                        },
                                        onDeleteBlock = { blockId ->
                                            db.softDeleteBlock(blockId)
                                            bridge.onLocalBlockChanged(blockId)
                                            dbVersion++
                                        },
                                        onUndo = {
                                            val idx = undoStack.indexOfLast { it.pageId == pid }
                                            if (idx >= 0) {
                                                val entry = undoStack.removeAt(idx)
                                                redoStack.add(entry)
                                                if (entry.isTitle) {
                                                    db.getPageMeta(pid)?.let { cur ->
                                                        db.updatePageMeta(cur.copy(title = entry.previousText))
                                                        bridge.onLocalPageMetaChanged(pid)
                                                    }
                                                } else if (entry.blockId != null) {
                                                    db.updateBlock(entry.blockId, content = listOf(RichTextSpan(entry.previousText)))
                                                    bridge.onLocalBlockChanged(entry.blockId)
                                                }
                                                dbVersion++
                                            }
                                        },
                                        onRedo = {
                                            val idx = redoStack.indexOfLast { it.pageId == pid }
                                            if (idx >= 0) {
                                                val entry = redoStack.removeAt(idx)
                                                undoStack.add(entry)
                                                if (entry.isTitle) {
                                                    db.getPageMeta(pid)?.let { cur ->
                                                        db.updatePageMeta(cur.copy(title = entry.newText))
                                                        bridge.onLocalPageMetaChanged(pid)
                                                    }
                                                } else if (entry.blockId != null) {
                                                    db.updateBlock(entry.blockId, content = listOf(RichTextSpan(entry.newText)))
                                                    bridge.onLocalBlockChanged(entry.blockId)
                                                }
                                                dbVersion++
                                            }
                                        },
                                        onToggleFavorite = {
                                            val nextFav = if (pageMeta.favoriteKey == null) "a" else null
                                            db.updatePageMeta(pageMeta.copy(favoriteKey = nextFav))
                                            dbVersion++
                                        },
                                        onOpenPageLink = selectPage,
                                        onAddComment = { blockId, body ->
                                            activeProfile?.let { prof ->
                                                db.createCommentThread(pid, blockId, prof, body)
                                                dbVersion++
                                            }
                                        },
                                        onRestoreRevision = { rev ->
                                            if (rev.blockId != null && rev.newJson != null) {
                                                db.updateBlock(rev.blockId!!, content = listOf(RichTextSpan(rev.newJson!!)))
                                                bridge.onLocalBlockChanged(rev.blockId!!)
                                                dbVersion++
                                            }
                                        },
                                        onOpenShareP2P = {
                                            selectedSharePageId = pid
                                            showShareSheet = true
                                        },
                                        onSaveLocalCopy = { showSaveLocalCopyDialog = true },
                                        onDisconnectRemote = {
                                            remoteMeta?.let { rm ->
                                                coordinator.disconnectFromSection(rm.sectionPageId)
                                                activePageId = allLocalPages.firstOrNull()?.id
                                                p2pVersion++
                                                dbVersion++
                                            }
                                        },
                                        onBlockPresenceChanged = { blockId, caretOffset ->
                                            scope.launch(Dispatchers.IO) {
                                                coordinator.broadcastPresence(pid, blockId, caretOffset)
                                            }
                                        },
                                        onPickCoverPhoto = {
                                            photoPickerLauncher.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                            )
                                        },
                                        resolveAssetFile = { hash -> assetStore.findAssetFile(hash) }
                                    )
                                }
                            }
                        }
                    }

                    val topInvite = incomingInvites.firstOrNull()
                    val floatingInviteOverlay: @Composable BoxScope.() -> Unit = {
                        if (topInvite != null && destination != MainDestination.P2P && !showShareSheet) {
                            OneUiSquircleIsland(
                                containerColor = palette.elevatedMenuSurface,
                                contentPadding = PaddingValues(18.dp),
                                modifier = Modifier
                                    .zIndex(50f)
                                    .align(Alignment.TopCenter)
                                    .statusBarsPadding()
                                    .padding(horizontal = 16.dp, vertical = 10.dp)
                                    .widthIn(max = 520.dp)
                                    .skaldaAmbientShadow(isDark = palette.isDark, cornerRadius = 26.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(
                                        text = stringResource(
                                            DsR.string.p2p_invite_card_title_fmt,
                                            topInvite.fromPeer.displayName,
                                            SkaldaLocaleManager.resolveDisplayTitle(topInvite.sectionTitle, untitledStr)
                                        ),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = palette.inkPrimary
                                    )
                                    val modeLabel = if (topInvite.accessLevel == ShareAccessLevel.EDIT) {
                                        stringResource(DsR.string.p2p_mode_edit_together)
                                    } else {
                                        stringResource(DsR.string.p2p_mode_read_only)
                                    }
                                    Text(
                                        text = listOfNotNull(
                                            topInvite.hostDeviceName.takeIf { it.isNotBlank() },
                                            modeLabel
                                        ).joinToString(" • "),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.inkSecondary
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        SkaldaPrimaryButton(
                                            text = stringResource(DsR.string.p2p_accept),
                                            icon = Icons.Outlined.Check,
                                            onClick = { handleAcceptInvite(topInvite) },
                                            modifier = Modifier.weight(1f)
                                        )
                                        SkaldaTonalButton(
                                            text = stringResource(DsR.string.p2p_decline),
                                            onClick = { coordinator.declineShareInvite(topInvite.inviteId) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (isExpandedScreen) {
                        // EXPANDED MODE (>= 600dp — Tablet / Fold / Samsung DeX):
                        // - Bottom Glassy Capsule completely hidden
                        // - Monolithic Collapsible Sidebar (Row 0 / Row 1 / Row 2) + Index Card Stack + Floating ContentSheet
                        // - Uniform ShellOuterGap = 12.dp on all outer and inter-panel edges
                        val outerGap = TabletIndexCardGeometry.shellOuterGap
                        val tabStripScrollState = rememberScrollState()
                        val tabModels = remember(openTabs, activePageId, dbVersion, remotePageIds, palette) {
                            openTabs.map { tabId ->
                                val tabMeta = db.getPageMeta(tabId)
                                val tabBlock = db.getBlock(tabId)
                                val isTabDb = tabBlock?.type == BlockType.DATABASE
                                val isSelected = tabId == activePageId
                                val isRemoteTab = remotePageIds.contains(tabId)
                                val hasPhotoCover = tabMeta?.cover?.startsWith("asset:") == true &&
                                    assetStore.findAssetFile(tabMeta.cover!!.removePrefix("asset:")) != null
                                val resolvedTitle = SkaldaLocaleManager.resolveDisplayTitle(
                                    tabMeta?.title,
                                    untitledStr,
                                    isTabDb,
                                    untitledDbStr
                                )

                                val spineColor: Color
                                val inkColor: Color
                                val secondaryInkColor: Color
                                if (isSelected) {
                                    val activeTopRgb = AdaptiveContrastEngine.resolvePageTopSurfaceRgb(
                                        tokens = palette.tokens,
                                        customBackgroundHex = tabMeta?.background,
                                        coverSpec = tabMeta?.cover,
                                        isDatabase = isTabDb,
                                        hasUploadedPhotoCover = hasPhotoCover
                                    )
                                    val bestInk = AdaptiveContrastEngine.selectBestInk(
                                        activeTopRgb,
                                        AdaptiveContrastEngine.TEXT_RATIO
                                    )
                                    spineColor = Color(activeTopRgb.toComposeInt())
                                    inkColor = Color(bestInk.toComposeInt())
                                    secondaryInkColor = inkColor.copy(alpha = 0.78f)
                                } else {
                                    val pageTint = tabMeta?.background?.let { Rgb.fromHex(it) }
                                        ?: if (tabMeta?.cover?.startsWith("color:") == true) {
                                            Rgb.fromHex(tabMeta.cover!!.removePrefix("color:"))
                                        } else null
                                    val (inactiveRgb, inactiveInkRgb) = AdaptiveContrastEngine.computeInactiveTabSpine(
                                        palette.tokens,
                                        pageTint
                                    )
                                    spineColor = Color(inactiveRgb.toComposeInt())
                                    inkColor = Color(inactiveInkRgb.toComposeInt())
                                    secondaryInkColor = inkColor.copy(alpha = 0.72f)
                                }

                                val emoji = tabMeta?.icon?.takeIf { it.isNotBlank() && !it.startsWith("asset:") }
                                    ?: if (isTabDb) "🗂️" else "📄"
                                TabletIndexTabModel(
                                    pageId = tabId,
                                    title = resolvedTitle,
                                    emojiIcon = emoji,
                                    leadingVectorIcon = if (isRemoteTab) Icons.Outlined.WifiTethering else null,
                                    isRemote = isRemoteTab,
                                    isSelected = isSelected,
                                    spineColor = spineColor,
                                    inkColor = inkColor,
                                    secondaryInkColor = secondaryInkColor
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(palette.shellBackdrop)
                                .onPreviewKeyEvent { ev ->
                                    if (ev.type == KeyEventType.KeyDown && ev.isCtrlPressed) {
                                        when (ev.key) {
                                            Key.P, Key.K -> { destination = MainDestination.SEARCH; true }
                                            Key.N -> { createPage(null, false); true }
                                            Key.Backslash -> { isSidebarCollapsed = !isSidebarCollapsed; true }
                                            Key.Tab -> {
                                                if (openTabs.size > 1) {
                                                    val curIdx = openTabs.indexOf(activePageId).coerceAtLeast(0)
                                                    val nextIdx = (curIdx + 1) % openTabs.size
                                                    selectPage(openTabs[nextIdx])
                                                }
                                                true
                                            }
                                            else -> false
                                        }
                                    } else false
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .statusBarsPadding()
                                    .navigationBarsPadding()
                                    .consumeWindowInsets(WindowInsets.systemBars)
                                    .padding(outerGap),
                                horizontalArrangement = Arrangement.spacedBy(outerGap)
                            ) {
                                ExpandedWorkspaceSidebar(
                                    collapsed = isSidebarCollapsed,
                                    profile = activeProfile,
                                    tree = pageTree,
                                    remoteSections = remoteSections,
                                    remoteStatuses = remoteStatuses,
                                    activePageId = activePageId,
                                    expandedIds = expandedIds,
                                    hasActiveP2P = hasActiveP2P,
                                    onToggleCollapsed = { isSidebarCollapsed = !isSidebarCollapsed },
                                    onToggleExpand = { id ->
                                        expandedIds = if (expandedIds.contains(id)) expandedIds - id else expandedIds + id
                                    },
                                    onSelectPage = selectPage,
                                    onCreatePage = createPage,
                                    onDisconnectRemoteSection = disconnectRemoteSection,
                                    onOpenSearch = { destination = MainDestination.SEARCH },
                                    onOpenProfile = { showQuickAppearanceSheet = true },
                                    onOpenP2P = { destination = MainDestination.P2P },
                                    onOpenTrash = { destination = MainDestination.TRASH },
                                    onOpenSettings = { destination = MainDestination.SETTINGS }
                                )

                                // Shared Right-Column Container (`WorkArea`, ΔX = 0 dp between TabStrip and ContentSheet)
                                val showCardStackTabs = destination == MainDestination.EDITOR && tabModels.isNotEmpty()
                                val sheetTopOffset = if (showCardStackTabs) {
                                    TabletIndexCardGeometry.visibleTabHeight
                                } else {
                                    0.dp
                                }
                                val activeTabIndex = openTabs.indexOf(activePageId).coerceAtLeast(0)
                                val effectiveTabIndexForCorner = if (activeTabIndex == 0 && tabStripScrollState.value == 0) {
                                    0
                                } else {
                                    1
                                }
                                val sheetShape = TabletIndexCardGeometry.tabletSheetCorners(
                                    activeTabIndex = effectiveTabIndexForCorner,
                                    hasTabsStrip = showCardStackTabs
                                ).toShape()

                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                ) {
                                    // Z-Layer 0: Ambient Levitation Shadow Receiver (behind tabs & ContentSheet)
                                    Box(
                                        modifier = Modifier
                                            .zIndex(0f)
                                            .fillMaxSize()
                                            .padding(top = sheetTopOffset)
                                            .skaldaAmbientShadow(
                                                isDark = palette.isDark,
                                                cornerRadius = TabletIndexCardGeometry.tabletSheetCornerRadius
                                            )
                                    )

                                    // Z-Layer 1: Index Card Stack (`TabletIndexCardStrip`, +24.dp spine tails behind sheet)
                                    if (showCardStackTabs) {
                                        TabletIndexCardStrip(
                                            tabs = tabModels,
                                            canCloseTabs = openTabs.size > 1,
                                            closeContentDescription = stringResource(DsR.string.nav_close_tab),
                                            newTabContentDescription = stringResource(DsR.string.nav_new_tab),
                                            scrollState = tabStripScrollState,
                                            onSelectTab = selectPage,
                                            onCloseTab = { tabId ->
                                                val remaining = openTabs - tabId
                                                openTabs = remaining
                                                if (activePageId == tabId) activePageId = remaining.firstOrNull()
                                            },
                                            onNewTab = { createPage(null, false) },
                                            modifier = Modifier
                                                .zIndex(1f)
                                                .align(Alignment.TopStart)
                                        )
                                    }

                                    // Z-Layer 2: Opaque Floating `ContentSheet` (borderless)
                                    Box(
                                        modifier = Modifier
                                            .zIndex(2f)
                                            .fillMaxSize()
                                            .padding(top = sheetTopOffset)
                                            .clip(sheetShape)
                                            .background(palette.sheetSurface)
                                    ) {
                                        destinationContent(false)
                                    }
                                }
                            }

                            floatingInviteOverlay()
                        }
                    } else {
                        // COMPACT MODE (< 600dp — Smartphone):
                        // - Modal Drawer with 3-button footer (Trash, Appearance, Settings — 0 duplicates!)
                        // - Floating 24dp 4-corner One UI 9 squircle ContentSheet over ShellBackdrop
                        // - Floating 4-action Glassy Bottom Capsule (Menu, Search, +, Nearby / P2P)
                        val phoneSheetShape = remember { TabletIndexCardGeometry.phoneSheetCorners().toShape() }

                        ModalNavigationDrawer(
                            drawerState = drawerState,
                            drawerContent = {
                                ModalDrawerSheet(
                                    drawerShape = RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp),
                                    drawerContainerColor = palette.shellBackdrop,
                                    drawerContentColor = palette.inkPrimary,
                                    windowInsets = WindowInsets(0, 0, 0, 0),
                                    modifier = Modifier.width(312.dp)
                                ) {
                                    WorkspaceSidebarContent(
                                        vaultName = stringResource(DsR.string.vault_default_name),
                                        profile = activeProfile,
                                        tree = pageTree,
                                        remoteSections = remoteSections,
                                        remoteStatuses = remoteStatuses,
                                        activePageId = activePageId,
                                        expandedIds = expandedIds,
                                        openTabsCount = openTabs.size,
                                        onToggleExpand = { id ->
                                            expandedIds = if (expandedIds.contains(id)) expandedIds - id else expandedIds + id
                                        },
                                        onSelectPage = selectPage,
                                        onCreatePage = createPage,
                                        onDisconnectRemoteSection = disconnectRemoteSection,
                                        onOpenTabSwitcher = {
                                            scope.launch { drawerState.close() }
                                            showTabSwitcherSheet = true
                                        },
                                        onOpenProfile = {
                                            destination = MainDestination.SETTINGS
                                            scope.launch { drawerState.close() }
                                        },
                                        onOpenTrash = {
                                            destination = MainDestination.TRASH
                                            scope.launch { drawerState.close() }
                                        },
                                        onOpenAppearance = {
                                            scope.launch { drawerState.close() }
                                            showQuickAppearanceSheet = true
                                        },
                                        onOpenSettings = {
                                            destination = MainDestination.SETTINGS
                                            scope.launch { drawerState.close() }
                                        }
                                    )
                                }
                            }
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(palette.shellBackdrop)
                            ) {
                                if (destination == MainDestination.EDITOR) {
                                    // Floating 24dp One UI 9 squircle ContentSheet over ShellBackdrop
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .statusBarsPadding()
                                            .navigationBarsPadding()
                                            .consumeWindowInsets(WindowInsets.systemBars)
                                            .padding(
                                                start = TabletIndexCardGeometry.phoneOuterHorizontalGap,
                                                end = TabletIndexCardGeometry.phoneOuterHorizontalGap,
                                                top = TabletIndexCardGeometry.phoneOuterTopGap,
                                                bottom = TabletIndexCardGeometry.phoneOuterBottomGap
                                            )
                                            .skaldaAmbientShadow(
                                                isDark = palette.isDark,
                                                cornerRadius = TabletIndexCardGeometry.phoneSheetCornerRadius
                                            )
                                            .clip(phoneSheetShape)
                                            .background(palette.sheetSurface)
                                    ) {
                                        destinationContent(!isImeVisible)
                                    }
                                } else {
                                    destinationContent(false)
                                }

                                floatingInviteOverlay()

                                // Compact Glassy Bottom Bar: STRICTLY 4 thumb-zone actions (hidden when IME is open)
                                if (destination == MainDestination.EDITOR && !isImeVisible) {
                                    val barCutoutColor = if (settings.disableTransparency) {
                                        palette.tonalSurface
                                    } else {
                                        palette.sheetSurface
                                    }
                                    OneUiGlassyBottomBar(
                                        disableTransparency = settings.disableTransparency,
                                        modifier = Modifier.align(Alignment.BottomCenter)
                                    ) {
                                        // 1. Menu (`☰`)
                                        IconButton(
                                            onClick = { scope.launch { drawerState.open() } },
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Icon(
                                                Icons.Outlined.Menu,
                                                contentDescription = stringResource(DsR.string.nav_workspace),
                                                tint = palette.inkPrimary
                                            )
                                        }

                                        // 2. Search (`🔍`)
                                        IconButton(
                                            onClick = { destination = MainDestination.SEARCH },
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Icon(
                                                Icons.Outlined.Search,
                                                contentDescription = stringResource(DsR.string.nav_search),
                                                tint = palette.inkPrimary
                                            )
                                        }

                                        // 3. Create (`+`: tap = New Page, long-press = New Page / New Database)
                                        Box {
                                            Box(
                                                modifier = Modifier
                                                    .size(48.dp)
                                                    .clip(CircleShape)
                                                    .background(palette.accentFill)
                                                    .combinedClickable(
                                                        onClick = { createPage(null, false) },
                                                        onLongClick = {
                                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            showBottomCreateMenu = true
                                                        }
                                                    ),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    Icons.Outlined.Add,
                                                    contentDescription = stringResource(DsR.string.action_new_page),
                                                    tint = palette.onAccentFill
                                                )
                                            }
                                            QuickCreateDropdownMenu(
                                                expanded = showBottomCreateMenu,
                                                onDismiss = { showBottomCreateMenu = false },
                                                onNewPage = {
                                                    showBottomCreateMenu = false
                                                    createPage(null, false)
                                                },
                                                onNewDatabase = {
                                                    showBottomCreateMenu = false
                                                    createPage(null, true)
                                                }
                                            )
                                        }

                                        // 4. Nearby / P2P (with active green connection dot)
                                        Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                            IconButton(
                                                onClick = { destination = MainDestination.P2P },
                                                modifier = Modifier.size(48.dp)
                                            ) {
                                                Icon(
                                                    Icons.Outlined.WifiTethering,
                                                    contentDescription = stringResource(DsR.string.nav_p2p),
                                                    tint = if (hasActiveP2P) palette.accentText else palette.inkPrimary
                                                )
                                            }
                                            if (hasActiveP2P) {
                                                P2PActiveStatusDot(cutoutColor = barCutoutColor)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (showQuickAppearanceSheet) {
                        QuickAppearanceBottomSheet(
                            settings = settings,
                            profile = activeProfile,
                            onUpdateSettings = updateAndPersistSettings,
                            onDismiss = { showQuickAppearanceSheet = false }
                        )
                    }

                    // Editor Share Bottom Sheet (2-tap human flow)
                    val currentSharePage = remember(selectedSharePageId, activePageId, dbVersion, allLocalPages) {
                        (selectedSharePageId ?: activePageId)?.let { id -> db.getPageMeta(id) }
                            ?: allLocalPages.firstOrNull()
                    }
                    if (showShareSheet && currentSharePage != null) {
                        SharePageBottomSheet(
                            selectedPage = currentSharePage,
                            allLocalPages = allLocalPages,
                            activeProfile = activeProfile,
                            availableProfiles = profiles,
                            localIdentity = localId,
                            localPort = coordinator.boundPort,
                            primaryIp = networkSnapshot.primaryIp,
                            isVpnActive = networkSnapshot.isVpnActive,
                            sharedSections = sharedList,
                            discoveredPeers = discoveredPeers,
                            incomingInvites = incomingInvites,
                            pendingRequests = pendingReqs,
                            activeSessions = activeSess,
                            remoteSections = remoteSections,
                            remoteStatuses = remoteStatuses,
                            onSelectPageToShare = { selectedSharePageId = it.id },
                            onCreateAndSignInProfile = { name, avatar ->
                                val (prof, seed) = profileStore.createLocalProfile(name, avatar)
                                activeProfile = prof
                                activeSeed = seed
                                profiles = profileStore.loadAll().second
                                coordinator.setProfile(prof, seed)
                                p2pVersion++
                            },
                            onSelectProfile = { selected ->
                                val (prof, seed) = profileStore.loadOrRegenerateSeed(selected)
                                profileStore.setActiveProfile(prof.id)
                                activeProfile = prof
                                activeSeed = seed
                                coordinator.setProfile(prof, seed)
                                p2pVersion++
                            },
                            onSendToPeer = handleSendToPeer,
                            onEnsurePageSharedForQr = { page, access ->
                                scope.launch(Dispatchers.IO) {
                                    ensureLocalSectionShared(page, access)
                                    withContext(Dispatchers.Main) { p2pVersion++ }
                                }
                            },
                            onStopSharingSection = { secId ->
                                scope.launch(Dispatchers.IO) {
                                    coordinator.unshareSection(secId)
                                    withContext(Dispatchers.Main) { p2pVersion++ }
                                }
                            },
                            onAcceptInvite = handleAcceptInvite,
                            onDeclineInvite = { coordinator.declineShareInvite(it.inviteId) },
                            onApproveRequest = { reqId, level ->
                                scope.launch(Dispatchers.IO) {
                                    coordinator.resolvePendingRequest(reqId, grant = true, accessLevel = level)
                                    withContext(Dispatchers.Main) { p2pVersion++ }
                                }
                            },
                            onDeclineRequest = { reqId ->
                                scope.launch(Dispatchers.IO) {
                                    coordinator.resolvePendingRequest(reqId, grant = false)
                                    withContext(Dispatchers.Main) { p2pVersion++ }
                                }
                            },
                            onUpdateSessionAccess = { sid, level ->
                                scope.launch(Dispatchers.IO) {
                                    coordinator.updatePeerAccess(sid, level)
                                    withContext(Dispatchers.Main) { p2pVersion++ }
                                }
                            },
                            onKickSession = { sid ->
                                scope.launch(Dispatchers.IO) {
                                    val entry = activeSess.firstOrNull { it.sessionId == sid }
                                    if (entry != null && !entry.isIncoming) {
                                        coordinator.disconnectFromSection(entry.sectionPageId)
                                    } else {
                                        coordinator.kickPeer(sid)
                                    }
                                    withContext(Dispatchers.Main) { p2pVersion++ }
                                }
                            },
                            onDisconnectRemoteSection = disconnectRemoteSection,
                            onConnectByIp = { host, port -> connectToRemoteHost(host, port, "") },
                            onConnectByQr = { parsed ->
                                showShareSheet = false
                                connectToRemoteHost(parsed.host, parsed.port, parsed.sectionPageId.orEmpty())
                            },
                            onQuickShareZip = {
                                showShareSheet = false
                                scope.launch(Dispatchers.IO) {
                                    val exportDir = File(cacheDir, "shared_exports").apply { mkdirs() }
                                    val safeName = currentSharePage.title.ifBlank { "skalda-page" }
                                        .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                                    val outFile = File(exportDir, "$safeName.skalda.zip")
                                    outFile.outputStream().use { out ->
                                        VaultBackupService.exportBackup(vaultRoot, db, out)
                                    }
                                    withContext(Dispatchers.Main) { launchQuickShare(outFile, "application/zip") }
                                }
                            },
                            onQuickShareMarkdown = {
                                showShareSheet = false
                                scope.launch(Dispatchers.IO) {
                                    val exportDir = File(cacheDir, "shared_exports").apply { mkdirs() }
                                    val safeName = currentSharePage.title.ifBlank { "skalda-page" }
                                        .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                                    val outFile = File(exportDir, "$safeName.md")
                                    outFile.writeText(MarkdownService.exportPageMarkdown(currentSharePage.id, db))
                                    withContext(Dispatchers.Main) { launchQuickShare(outFile, "text/markdown") }
                                }
                            },
                            onDismiss = { showShareSheet = false }
                        )
                    }

                    // "Save copy to my vault" (P2PForkService) Dialog
                    val forkPage = activePageId?.let { db.getPageMeta(it) }
                    val forkRemoteMeta = activePageId?.let { bridge.getRemoteMetadataForPage(it) }
                    if (showSaveLocalCopyDialog && forkPage != null && forkRemoteMeta != null) {
                        val localRoots = remember(pageTree, remotePageIds) {
                            pageTree.map { it.page }.filter { !remotePageIds.contains(it.id) }
                        }
                        SaveLocalCopyDialog(
                            pageTitle = forkPage.title,
                            localParents = localRoots,
                            isSaving = isSavingFork,
                            progressText = forkProgressText,
                            onConfirm = { includeSubpages, targetParentId ->
                                isSavingFork = true
                                forkProgressText = ctx.getString(DsR.string.p2p_fork_saving)
                                scope.launch(Dispatchers.IO) {
                                    runCatching {
                                        P2PForkService.saveLocalFork(
                                            destDb = db,
                                            coordinator = coordinator,
                                            sectionPageId = forkRemoteMeta.sectionPageId,
                                            rootPageId = forkPage.id,
                                            includeSubpages = includeSubpages,
                                            targetParentPageId = targetParentId
                                        ) { done, total, status ->
                                            val pct = if (total > 0) (done * 100 / total).coerceIn(0, 100) else -1
                                            P2PForegroundService.start(ctx, status, pct)
                                            scope.launch(Dispatchers.Main) { forkProgressText = status }
                                        }
                                    }.onSuccess { res ->
                                        withContext(Dispatchers.Main) {
                                            isSavingFork = false
                                            forkProgressText = null
                                            showSaveLocalCopyDialog = false
                                            dbVersion++
                                            selectPage(res.newRootPageId)
                                            Toast.makeText(
                                                ctx,
                                                ctx.getString(DsR.string.toast_fork_saved_fmt, res.pageCount),
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    }.onFailure { err ->
                                        withContext(Dispatchers.Main) {
                                            isSavingFork = false
                                            forkProgressText = null
                                            Toast.makeText(
                                                ctx,
                                                ctx.getString(DsR.string.toast_fork_failed_fmt, err.message.orEmpty()),
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    }
                                }
                            },
                            onDismiss = { showSaveLocalCopyDialog = false }
                        )
                    }

                    // Compact Tab Switcher Sheet (phones)
                    if (showTabSwitcherSheet) {
                        ModalBottomSheet(
                            onDismissRequest = { showTabSwitcherSheet = false },
                            containerColor = palette.elevatedMenuSurface,
                            contentColor = palette.inkPrimary
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .navigationBarsPadding()
                                    .padding(horizontal = 20.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = stringResource(DsR.string.nav_tabs_fmt, openTabs.size),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.inkPrimary
                                )
                                openTabs.forEach { tabId ->
                                    val meta = db.getPageMeta(tabId)
                                    val isRemote = remotePageIds.contains(tabId)
                                    ListItem(
                                        headlineContent = {
                                            Text(
                                                text = SkaldaLocaleManager.resolveDisplayTitle(meta?.title, untitledStr),
                                                color = palette.inkPrimary,
                                                fontWeight = FontWeight.Medium
                                            )
                                        },
                                        leadingContent = {
                                            if (isRemote) {
                                                Icon(
                                                    Icons.Outlined.WifiTethering,
                                                    contentDescription = stringResource(DsR.string.p2p_shared_over_network),
                                                    tint = palette.accentText
                                                )
                                            } else {
                                                Text(meta?.icon ?: "📄")
                                            }
                                        },
                                        trailingContent = {
                                            if (openTabs.size > 1) {
                                                IconButton(onClick = {
                                                    val remaining = openTabs - tabId
                                                    openTabs = remaining
                                                    if (activePageId == tabId) activePageId = remaining.firstOrNull()
                                                }) {
                                                    Icon(
                                                        Icons.Outlined.Close,
                                                        contentDescription = stringResource(DsR.string.nav_close_tab),
                                                        tint = palette.inkSecondary
                                                    )
                                                }
                                            }
                                        },
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(16.dp))
                                            .clickable {
                                                showTabSwitcherSheet = false
                                                selectPage(tabId)
                                            }
                                    )
                                }
                                Spacer(Modifier.height(12.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Translates the default starter page & starter blocks live when the user switches languages,
     * without ever overwriting pages or blocks that the user edited.
     */
    private fun localizeUntouchedStarterContent(db: WorkspaceDatabase, localizedCtx: Context): Boolean {
        val knownDefaultTitles = rememberKnownStarterTitles(localizedCtx)
        val legacyWelcome = "Welcome to Skalda for Android (One UI 9 + Android 16)."
        val legacyTodo = "Try typing '/' to insert blocks or open LAN P2P to collaborate with Windows."

        var updated = false

        fun normalizeLegacyUntitled(nodes: List<PageTreeNode>) {
            for (n in nodes) {
                val trimmed = n.page.title.trim()
                if ((trimmed.equals("Untitled", ignoreCase = true) ||
                        trimmed.equals("Untitled Database", ignoreCase = true)) &&
                    db.getRevisions(n.page.id).isEmpty()
                ) {
                    db.updatePageMeta(n.page.copy(title = ""))
                    updated = true
                }
                normalizeLegacyUntitled(n.children)
            }
        }
        normalizeLegacyUntitled(db.getPageTree())

        for (node in db.getPageTree()) {
            val block = db.getBlock(node.page.id) ?: continue
            val isStarterPage = block.propsJson.contains("\"starter\":true") ||
                knownDefaultTitles.contains(node.page.title)
            if (!isStarterPage) continue

            val newTitle = localizedCtx.getString(DsR.string.starter_page_title)
            if (knownDefaultTitles.contains(node.page.title) && node.page.title != newTitle) {
                db.updatePageMeta(node.page.copy(title = newTitle))
                updated = true
            }

            val childBlocks = db.getPageBlocks(node.page.id)
            for (cb in childBlocks) {
                when {
                    cb.propsJson.contains("\"starter_slot\":\"welcome\"") || cb.plainText == legacyWelcome -> {
                        val target = localizedCtx.getString(DsR.string.starter_callout_welcome)
                        if (cb.plainText != target) {
                            db.updateBlock(cb.id, content = listOf(RichTextSpan(target)), propsJson = """{"starter_slot":"welcome"}""")
                            updated = true
                        }
                    }
                    cb.propsJson.contains("\"starter_slot\":\"slash\"") || cb.plainText == legacyTodo -> {
                        val target = localizedCtx.getString(DsR.string.starter_todo_slash)
                        if (cb.plainText != target) {
                            db.updateBlock(cb.id, content = listOf(RichTextSpan(target)), propsJson = """{"starter_slot":"slash","checked":false}""")
                            updated = true
                        }
                    }
                    cb.propsJson.contains("\"starter_slot\":\"p2p\"") -> {
                        val target = localizedCtx.getString(DsR.string.starter_todo_p2p)
                        if (cb.plainText != target) {
                            db.updateBlock(cb.id, content = listOf(RichTextSpan(target)), propsJson = """{"starter_slot":"p2p","checked":false}""")
                            updated = true
                        }
                    }
                }
            }
        }
        return updated
    }

    private fun rememberKnownStarterTitles(base: Context): Set<String> {
        val set = HashSet<String>()
        set.add("Getting Started")
        for (loc in SkaldaLocaleManager.SUPPORTED_LOCALES) {
            val c = SkaldaLocaleManager.wrapContext(base, loc.tag)
            set.add(c.getString(DsR.string.starter_page_title))
        }
        return set
    }

    private fun handleIncomingIntent(
        intent: Intent,
        db: WorkspaceDatabase,
        localizedCtx: Context
    ): Pair<String?, P2PConnectUri?>? {
        if (intent.action == Intent.ACTION_VIEW) {
            val data = intent.data
            if (data?.scheme == "skalda" && data.host == "page") {
                return data.lastPathSegment to null
            }
            if (data?.scheme.equals("skalda-p2p", ignoreCase = true)) {
                val parsed = P2PQrPayload.tryParseUri(data.toString())
                if (parsed != null) return null to parsed
            }
        }
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return null
            val page = db.createPage(localizedCtx.getString(DsR.string.shared_note_title), icon = "📥")
            db.insertBlock(page.id, type = BlockType.PARAGRAPH, content = listOf(RichTextSpan(shared)))
            return page.id to null
        }
        return null
    }
}
