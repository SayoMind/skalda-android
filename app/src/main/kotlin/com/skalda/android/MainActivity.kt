package com.skalda.android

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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.skalda.core.crypto.KeystoreSecretProtector
import com.skalda.core.crypto.PasswordHasher
import com.skalda.core.database.AndroidSqliteDriver
import com.skalda.core.database.WorkspaceDatabase
import com.skalda.core.designsystem.OneUiGlassyBottomBar
import com.skalda.core.designsystem.SkaldaTheme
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

private enum class MainDestination { EDITOR, SEARCH, TRASH, P2P, SETTINGS }

private data class EditorUndoEntry(
    val pageId: String,
    val blockId: String?,
    val isTitle: Boolean,
    val previousText: String,
    val newText: String
)

class MainActivity : ComponentActivity() {
    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class, ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val vaultRoot = File(filesDir, "vaults/default").apply { mkdirs() }
        val vaultInfoFile = File(vaultRoot, "vault.json")
        if (!vaultInfoFile.exists()) {
            vaultInfoFile.writeText("""{"formatVersion":1,"name":"My Skalda","id":"default"}""")
        }
        val db = WorkspaceDatabase(AndroidSqliteDriver(File(vaultRoot, "skalda.db").absolutePath))
        val assetStore = AssetStore(vaultRoot)
        val sessionStore = SessionStateStore(File(filesDir, "session.json"))
        val secretProtector = KeystoreSecretProtector(this)
        val profileStore = ProfileStore(File(filesDir, "profiles.json"), secretProtector)

        // Load or initialize default local profile with valid Ed25519 identity
        val (savedActiveId, loadedProfiles) = profileStore.loadAll()
        val initialProfileAndSeed: Pair<UserProfile, ByteArray> = if (loadedProfiles.isEmpty()) {
            profileStore.createLocalProfile("Skalda User", "🦊")
        } else {
            val picked = loadedProfiles.firstOrNull { it.id == savedActiveId } ?: loadedProfiles.first()
            profileStore.loadOrRegenerateSeed(picked)
        }

        // Ensure starter page exists
        if (db.getPageTree().isEmpty()) {
            val welcome = db.createPage("Getting Started", icon = "✨")
            db.insertBlock(
                pageId = welcome.id,
                type = BlockType.CALLOUT,
                content = listOf(RichTextSpan("Welcome to Skalda for Android (One UI 9 + Android 16)."))
            )
            db.insertBlock(
                pageId = welcome.id,
                type = BlockType.TODO,
                content = listOf(RichTextSpan("Try typing '/' to insert blocks or open LAN P2P to collaborate with Windows."))
            )
        }

        // Handle deep link (`skalda://page/<id>` or `skalda-p2p://connect?...`) or Share target
        var initialPageId: String? = null
        var pendingP2PUri: P2PConnectUri? = null
        intent?.let { incoming ->
            handleIncomingIntent(incoming, db)?.let { (pid, p2p) ->
                if (pid != null) initialPageId = pid
                if (p2p != null) pendingP2PUri = p2p
            }
        }

        setContent {
            val ctx = LocalContext.current
            val scope = rememberCoroutineScope()
            val windowSize = calculateWindowSizeClass(this)
            val isExpandedScreen = windowSize.widthSizeClass >= WindowWidthSizeClass.Medium
            val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

            var settings by remember { mutableStateOf(AppSettings()) }
            var profiles by remember { mutableStateOf(profileStore.loadAll().second) }
            var activeProfile by remember { mutableStateOf<UserProfile?>(initialProfileAndSeed.first) }
            var activeSeed by remember { mutableStateOf<ByteArray?>(initialProfileAndSeed.second) }

            var dbVersion by remember { mutableIntStateOf(0) }
            var p2pVersion by remember { mutableIntStateOf(0) }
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
            var expandedIds by remember { mutableStateOf(savedSession.expandedPageIds) }
            var destination by remember {
                mutableStateOf(if (pendingP2PUri != null) MainDestination.P2P else MainDestination.EDITOR)
            }
            val drawerState = rememberDrawerState(DrawerValue.Closed)

            // Real Undo/Redo stacks
            val undoStack = remember { mutableStateListOf<EditorUndoEntry>() }
            val redoStack = remember { mutableStateListOf<EditorUndoEntry>() }

            // Real P2P Coordinator + CrdtWorkspaceBridge + ChunkSync
            val coordinator = remember {
                P2PCoordinator(
                    localPeerId = initialProfileAndSeed.first.id,
                    deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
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
            val nsdDiscovery = remember { AndroidNsdDiscovery(ctx) }
            val discoveredPeers = remember { mutableStateListOf<DiscoveredPeer>() }
            var isDiscovering by remember { mutableStateOf(false) }
            var p2pStatus by remember { mutableStateOf("LAN P2P ready (Ed25519 TLS/WebSocket)") }

            // Share, Fork, and Tab Switcher dialogs
            var showShareSheet by remember { mutableStateOf(false) }
            var showSaveLocalCopyDialog by remember { mutableStateOf(false) }
            var isSavingFork by remember { mutableStateOf(false) }
            var forkProgressText by remember { mutableStateOf<String?>(null) }
            var showTabSwitcherSheet by remember { mutableStateOf(false) }

            DisposableEffect(Unit) {
                coordinator.onStateChanged = { scope.launch(Dispatchers.Main) { p2pVersion++ } }
                coordinator.onPresenceChanged = { scope.launch(Dispatchers.Main) { p2pVersion++ } }
                coordinator.onAccessRequested = { req ->
                    scope.launch(Dispatchers.Main) {
                        p2pVersion++
                        Toast.makeText(ctx, "P2P request: ${req.peer.displayName}", Toast.LENGTH_LONG).show()
                    }
                }
                coordinator.onKickedFromHost = { _, reason ->
                    scope.launch(Dispatchers.Main) {
                        p2pVersion++
                        dbVersion++
                        Toast.makeText(ctx, "Disconnected by host: $reason", Toast.LENGTH_LONG).show()
                    }
                }
                coordinator.onProtocolError = { code, msg ->
                    scope.launch(Dispatchers.Main) {
                        Toast.makeText(ctx, "P2P [$code]: $msg", Toast.LENGTH_SHORT).show()
                    }
                }
                P2PForegroundService.onStopRequested = {
                    scope.launch(Dispatchers.IO) {
                        coordinator.stopHost()
                        nsdDiscovery.unregisterService()
                        nsdDiscovery.stopDiscovery()
                    }
                }
                onDispose {
                    nsdDiscovery.unregisterService()
                    nsdDiscovery.stopDiscovery()
                    bridge.close()
                    coordinator.close()
                }
            }

            // Auto-connect if launched via `skalda-p2p://connect?...` deep link
            LaunchedEffect(pendingP2PUri) {
                val uri = pendingP2PUri ?: return@LaunchedEffect
                pendingP2PUri = null
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        coordinator.connectToPeer(uri.host, uri.port, uri.sectionPageId.orEmpty())
                    }.onSuccess { session ->
                        withContext(Dispatchers.Main) {
                            p2pStatus = "Connected to ${session.peer.displayName}"
                            p2pVersion++
                            dbVersion++
                            if (session.sectionPageId.isNotBlank()) {
                                activePageId = session.sectionPageId
                                if (!openTabs.contains(session.sectionPageId)) openTabs = openTabs + session.sectionPageId
                                destination = MainDestination.EDITOR
                            }
                        }
                    }.onFailure { err ->
                        withContext(Dispatchers.Main) {
                            p2pStatus = "Connect failed: ${err.message}"
                        }
                    }
                }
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
                            Toast.makeText(ctx, "Backup exported (.skalda.zip)", Toast.LENGTH_SHORT).show()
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
                                Toast.makeText(ctx, "Backup restored", Toast.LENGTH_SHORT).show()
                            }
                        }.onFailure { err ->
                            withContext(Dispatchers.Main) {
                                Toast.makeText(ctx, "Restore failed: ${err.message}", Toast.LENGTH_LONG).show()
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
                        val text = contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
                        val page = MarkdownService.importMarkdown("Imported Note", text, db)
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

            // Quick Share helper via FileProvider + Android Sharesheet
            val launchQuickShare: (File, String) -> Unit = { file, mime ->
                runCatching {
                    val contentUri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        type = mime
                        putExtra(Intent.EXTRA_STREAM, contentUri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(sendIntent, "Send via Quick Share"))
                }.onFailure { err ->
                    Toast.makeText(ctx, "Share failed: ${err.message}", Toast.LENGTH_LONG).show()
                }
            }

            // Save session on tab/tree changes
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
            val localEndpoints = remember(p2pVersion) { P2PNetworkInterfaceHelper.getActiveLanEndpoints() }

            SkaldaTheme(
                themeMode = settings.themeMode,
                useDynamicColor = settings.useDynamicColor,
                accentHex = settings.activeTheme.colors.firstOrNull() ?: "#60A5FA"
            ) {
                val selectPage: (String) -> Unit = { pid ->
                    activePageId = pid
                    if (!openTabs.contains(pid)) openTabs = openTabs + pid
                    destination = MainDestination.EDITOR
                    scope.launch { drawerState.close() }
                    scope.launch(Dispatchers.IO) { coordinator.broadcastPresence(pid, null, 0) }
                }
                val createPage: (String?, Boolean) -> Unit = { parentId, isDb ->
                    val created = db.createPage(if (isDb) "Untitled Database" else "Untitled", parentId = parentId, isDatabase = isDb)
                    dbVersion++
                    selectPage(created.id)
                }

                val sidebarComposable: @Composable () -> Unit = {
                    WorkspaceSidebarContent(
                        vaultName = "My Skalda",
                        tree = pageTree,
                        remoteSections = remoteSections,
                        remoteStatuses = remoteStatuses,
                        activePageId = activePageId,
                        expandedIds = expandedIds,
                        onToggleExpand = { id ->
                            expandedIds = if (expandedIds.contains(id)) expandedIds - id else expandedIds + id
                        },
                        onSelectPage = selectPage,
                        onCreatePage = createPage,
                        onDisconnectRemoteSection = { secId ->
                            coordinator.disconnectFromSection(secId)
                            if (activePageId != null && remotePageIds.contains(activePageId)) {
                                activePageId = pageTree.firstOrNull { !remotePageIds.contains(it.page.id) }?.page?.id
                            }
                            p2pVersion++
                            dbVersion++
                        },
                        onOpenSearch = { destination = MainDestination.SEARCH; scope.launch { drawerState.close() } },
                        onOpenTrash = { destination = MainDestination.TRASH; scope.launch { drawerState.close() } },
                        onOpenP2P = { destination = MainDestination.P2P; scope.launch { drawerState.close() } },
                        onOpenSettings = { destination = MainDestination.SETTINGS; scope.launch { drawerState.close() } }
                    )
                }

                val mainContent: @Composable () -> Unit = {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                            .onPreviewKeyEvent { ev ->
                                if (ev.type == KeyEventType.KeyDown && ev.isCtrlPressed) {
                                    when (ev.key) {
                                        Key.P, Key.K -> { destination = MainDestination.SEARCH; true }
                                        Key.N -> { createPage(null, false); true }
                                        else -> false
                                    }
                                } else false
                            }
                    ) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            // Top Tab Strip for Tablets / Foldables / Samsung DeX with compact network icon on remote tabs
                            if (isExpandedScreen && destination == MainDestination.EDITOR && openTabs.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .statusBarsPadding()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    openTabs.forEach { tabId ->
                                        val tabMeta = remember(tabId, dbVersion) { db.getPageMeta(tabId) }
                                        val isSelected = tabId == activePageId
                                        val isRemoteTab = remotePageIds.contains(tabId)
                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                            else MaterialTheme.colorScheme.surfaceVariant,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(14.dp))
                                                .clickable { selectPage(tabId) }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                if (isRemoteTab) {
                                                    Icon(
                                                        Icons.Outlined.WifiTethering,
                                                        contentDescription = "Shared over network",
                                                        modifier = Modifier.size(14.dp),
                                                        tint = MaterialTheme.colorScheme.primary
                                                    )
                                                }
                                                Text(
                                                    text = tabMeta?.title?.ifBlank { "Untitled" } ?: "Untitled",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (openTabs.size > 1) {
                                                    Icon(
                                                        Icons.Outlined.Close,
                                                        contentDescription = "Close tab",
                                                        modifier = Modifier
                                                            .size(14.dp)
                                                            .clickable {
                                                                val remaining = openTabs - tabId
                                                                openTabs = remaining
                                                                if (activePageId == tabId) activePageId = remaining.firstOrNull()
                                                            }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            Box(modifier = Modifier.weight(1f)) {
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
                                        val localId = remember(p2pVersion, activeProfile) { coordinator.getLocalIdentity() }
                                        val sharedList = remember(p2pVersion) { coordinator.getSharedSections() }
                                        val pendingReqs = remember(p2pVersion) { coordinator.getPendingRequests() }
                                        val activeSess = remember(p2pVersion) { coordinator.getActiveSessions() }
                                        val presence = remember(p2pVersion) { coordinator.getAllPresence() }
                                        P2PHubScreen(
                                            localIdentity = localId,
                                            isHostRunning = coordinator.isRunning,
                                            localPort = coordinator.boundPort,
                                            endpoints = localEndpoints,
                                            sharedSections = sharedList,
                                            discoveredPeers = discoveredPeers,
                                            pendingRequests = pendingReqs,
                                            activeSessions = activeSess,
                                            presencePeers = presence,
                                            connectionStatus = p2pStatus,
                                            isDiscovering = isDiscovering,
                                            onToggleHost = {
                                                scope.launch(Dispatchers.IO) {
                                                    if (coordinator.isRunning) {
                                                        coordinator.stopHost()
                                                        nsdDiscovery.unregisterService()
                                                        P2PForegroundService.stop(ctx)
                                                        withContext(Dispatchers.Main) {
                                                            p2pStatus = "P2P Host stopped"
                                                            p2pVersion++
                                                        }
                                                    } else {
                                                        runCatching {
                                                            coordinator.startHost(47820)
                                                        }.recoverCatching {
                                                            coordinator.startHost(0)
                                                        }.onSuccess {
                                                            val port = coordinator.boundPort
                                                            nsdDiscovery.registerService(activeProfile?.displayName ?: "Skalda", port)
                                                            P2PForegroundService.start(ctx, "Hosting LAN P2P on port $port")
                                                            withContext(Dispatchers.Main) {
                                                                p2pStatus = "Host listening on port $port"
                                                                p2pVersion++
                                                            }
                                                        }.onFailure { err ->
                                                            withContext(Dispatchers.Main) {
                                                                p2pStatus = "Host error: ${err.message}"
                                                            }
                                                        }
                                                    }
                                                }
                                            },
                                            onToggleDiscovery = {
                                                if (isDiscovering) {
                                                    nsdDiscovery.stopDiscovery()
                                                    isDiscovering = false
                                                    p2pStatus = "Discovery stopped"
                                                } else {
                                                    discoveredPeers.clear()
                                                    isDiscovering = true
                                                    p2pStatus = "Scanning LAN (_skalda-p2p._tcp)…"
                                                    nsdDiscovery.startDiscovery(
                                                        onPeerFound = { peer ->
                                                            if (discoveredPeers.none { it.host == peer.host && it.port == peer.port }) {
                                                                discoveredPeers.add(peer)
                                                            }
                                                        },
                                                        onError = { err -> p2pStatus = err; isDiscovering = false }
                                                    )
                                                }
                                            },
                                            onConnectDirect = { host, port, sectionId ->
                                                p2pStatus = "Connecting to $host:$port…"
                                                scope.launch(Dispatchers.IO) {
                                                    runCatching {
                                                        P2PForegroundService.start(ctx, "Connected to $host:$port")
                                                        coordinator.connectToPeer(host, port, sectionId)
                                                    }.onSuccess { session ->
                                                        withContext(Dispatchers.Main) {
                                                            p2pStatus = "Connected to ${session.peer.displayName}"
                                                            p2pVersion++
                                                            dbVersion++
                                                            if (session.sectionPageId.isNotBlank()) {
                                                                selectPage(session.sectionPageId)
                                                            }
                                                        }
                                                    }.onFailure { err ->
                                                        withContext(Dispatchers.Main) {
                                                            p2pStatus = "Error: ${err.message}"
                                                            Toast.makeText(ctx, "P2P connect failed: ${err.message}", Toast.LENGTH_LONG).show()
                                                        }
                                                    }
                                                }
                                            },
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
                                                    coordinator.kickPeer(sid)
                                                    withContext(Dispatchers.Main) { p2pVersion++ }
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
                                            onUpdateSettings = { settings = it },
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
                                                        cb(if (res.reachable) "Connected (write=${res.canWrite})" else "Error: ${res.error}")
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
                                            val props = remember(pid, dbVersion) { db.getDbProperties(pid) }
                                            val rows = remember(pid, dbVersion) { db.getDbRows(pid) }
                                            val views = remember(pid, dbVersion) { db.getDbViews(pid) }
                                            DatabaseScreen(
                                                databasePage = pageMeta,
                                                properties = props,
                                                rows = rows,
                                                views = views,
                                                onAddRow = { title -> db.addDbRow(pid, title); dbVersion++ },
                                                onUpdateCell = { rowId, propId, v -> db.setDbCellValue(rowId, propId, v); dbVersion++ },
                                                onOpenRowPage = selectPage
                                            )
                                        } else if (pid != null && pageMeta != null) {
                                            val blocks = remember(pid, dbVersion) { db.getPageBlocks(pid) }
                                            val backlinks = remember(pid, dbVersion) { db.getBacklinks(pid) }
                                            val comments = remember(pid, dbVersion) { db.getCommentThreads(pid) }
                                            val revisions = remember(pid, dbVersion) { db.getRevisions(pid) }
                                            PageEditorScreen(
                                                page = pageMeta,
                                                blocks = blocks,
                                                backlinks = backlinks,
                                                comments = comments,
                                                revisions = revisions,
                                                paperTextureEnabled = settings.paperTextureEnabled,
                                                canUndo = undoStack.any { it.pageId == pid },
                                                canRedo = redoStack.any { it.pageId == pid },
                                                remoteMeta = remoteMeta,
                                                presencePeers = pagePresence,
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
                                                onOpenShareP2P = { showShareSheet = true },
                                                onSaveLocalCopy = { showSaveLocalCopyDialog = true },
                                                onDisconnectRemote = {
                                                    remoteMeta?.let { rm ->
                                                        coordinator.disconnectFromSection(rm.sectionPageId)
                                                        activePageId = pageTree.firstOrNull { !remotePageIds.contains(it.page.id) }?.page?.id
                                                        p2pVersion++
                                                        dbVersion++
                                                    }
                                                },
                                                onBlockFocusChanged = { blockId ->
                                                    scope.launch(Dispatchers.IO) {
                                                        coordinator.broadcastPresence(pid, blockId, 0)
                                                    }
                                                },
                                                onPickCoverPhoto = {
                                                    photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // One UI 9 Glassy Bottom Capsule Bar (auto-hides when IME is open so keyboard accessory bar is never obscured)
                        if (destination == MainDestination.EDITOR && !isImeVisible) {
                            OneUiGlassyBottomBar(
                                disableTransparency = settings.disableTransparency,
                                modifier = Modifier.align(Alignment.BottomCenter)
                            ) {
                                if (!isExpandedScreen) {
                                    IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                        Icon(Icons.Outlined.Menu, contentDescription = "Workspace")
                                    }
                                }
                                IconButton(onClick = { destination = MainDestination.SEARCH }) {
                                    Icon(Icons.Outlined.Search, contentDescription = "Search")
                                }
                                if (!isExpandedScreen) {
                                    IconButton(onClick = { showTabSwitcherSheet = true }) {
                                        Icon(Icons.Outlined.Tab, contentDescription = "Tabs (${openTabs.size})")
                                    }
                                }
                                IconButton(onClick = { createPage(null, false) }) {
                                    Icon(Icons.Outlined.Add, contentDescription = "New Page")
                                }
                                IconButton(onClick = { destination = MainDestination.P2P }) {
                                    Icon(Icons.Outlined.WifiTethering, contentDescription = "LAN P2P")
                                }
                                IconButton(onClick = { destination = MainDestination.SETTINGS }) {
                                    Icon(Icons.Outlined.Settings, contentDescription = "Settings")
                                }
                            }
                        }
                    }
                }

                if (isExpandedScreen) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        Box(modifier = Modifier.width(290.dp)) { sidebarComposable() }
                        Box(modifier = Modifier.weight(1f)) { mainContent() }
                    }
                } else {
                    ModalNavigationDrawer(
                        drawerState = drawerState,
                        drawerContent = {
                            ModalDrawerSheet(modifier = Modifier.width(300.dp)) {
                                sidebarComposable()
                            }
                        },
                        content = mainContent
                    )
                }

                // One UI 9 Share Dialog (always uses real `pages.title` + inline Sign-in + Quick Share)
                val currentSharePage = activePageId?.let { db.getPageMeta(it) }
                if (showShareSheet && currentSharePage != null) {
                    val isShared = remember(p2pVersion, currentSharePage.id) { coordinator.isSectionShared(currentSharePage.id) }
                    val sharePolicy = remember(p2pVersion, currentSharePage.id) {
                        coordinator.getSharedSections().firstOrNull { it.sectionPageId == currentSharePage.id }
                    }
                    SharePageBottomSheet(
                        page = currentSharePage,
                        activeProfile = activeProfile,
                        availableProfiles = profiles,
                        isSectionShared = isShared,
                        sharePolicy = sharePolicy,
                        hostPort = coordinator.boundPort,
                        endpoints = localEndpoints,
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
                        onStartSharing = { access, admission ->
                            scope.launch(Dispatchers.IO) {
                                if (!coordinator.isRunning) {
                                    runCatching { coordinator.startHost(47820) }
                                        .recoverCatching { coordinator.startHost(0) }
                                }
                                val freshTitle = db.getPageMeta(currentSharePage.id)?.title ?: currentSharePage.title
                                coordinator.shareSection(
                                    SharePolicy(
                                        sectionPageId = currentSharePage.id,
                                        sectionTitle = freshTitle,
                                        admissionMode = admission.wireValue,
                                        defaultAccess = access.wireValue
                                    )
                                )
                                bridge.seedSectionSnapshot(currentSharePage.id, emitInitialOps = true)
                                val port = coordinator.boundPort
                                nsdDiscovery.registerService(activeProfile?.displayName ?: "Skalda", port)
                                P2PForegroundService.start(ctx, "Sharing \"$freshTitle\" on port $port")
                                withContext(Dispatchers.Main) { p2pVersion++ }
                            }
                        },
                        onStopSharing = {
                            scope.launch(Dispatchers.IO) {
                                coordinator.unshareSection(currentSharePage.id)
                                withContext(Dispatchers.Main) { p2pVersion++ }
                            }
                        },
                        onQuickShareZip = {
                            showShareSheet = false
                            scope.launch(Dispatchers.IO) {
                                val exportDir = File(cacheDir, "shared_exports").apply { mkdirs() }
                                val safeName = currentSharePage.title.ifBlank { "skalda-page" }.replace(Regex("[^a-zA-Z0-9._-]"), "_")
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
                                val safeName = currentSharePage.title.ifBlank { "skalda-page" }.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                                val outFile = File(exportDir, "$safeName.md")
                                outFile.writeText(MarkdownService.exportPageMarkdown(currentSharePage.id, db))
                                withContext(Dispatchers.Main) { launchQuickShare(outFile, "text/markdown") }
                            }
                        },
                        onDismiss = { showShareSheet = false }
                    )
                }

                // One UI 9 "Save copy to my vault" (P2PForkService) Dialog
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
                            forkProgressText = "Starting transfer…"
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
                                            "Saved local copy (${res.pageCount} pages, ${res.assetCount} assets)",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }.onFailure { err ->
                                    withContext(Dispatchers.Main) {
                                        isSavingFork = false
                                        forkProgressText = null
                                        Toast.makeText(ctx, "Save copy failed: ${err.message}", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        },
                        onDismiss = { showSaveLocalCopyDialog = false }
                    )
                }

                // Compact Tab Switcher Sheet (phones) with network icon on remote tabs
                if (showTabSwitcherSheet) {
                    ModalBottomSheet(onDismissRequest = { showTabSwitcherSheet = false }) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("Open Tabs (${openTabs.size})", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                            openTabs.forEach { tabId ->
                                val meta = db.getPageMeta(tabId)
                                val isRemote = remotePageIds.contains(tabId)
                                ListItem(
                                    headlineContent = { Text(meta?.title?.ifBlank { "Untitled" } ?: "Untitled") },
                                    leadingContent = {
                                        if (isRemote) {
                                            Icon(Icons.Outlined.WifiTethering, contentDescription = "Shared over network", tint = MaterialTheme.colorScheme.primary)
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
                                                Icon(Icons.Outlined.Close, contentDescription = "Close tab")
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

    private fun handleIncomingIntent(intent: Intent, db: WorkspaceDatabase): Pair<String?, P2PConnectUri?>? {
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
            val page = db.createPage("Shared Note", icon = "📥")
            db.insertBlock(page.id, type = BlockType.PARAGRAPH, content = listOf(RichTextSpan(shared)))
            return page.id to null
        }
        return null
    }
}
