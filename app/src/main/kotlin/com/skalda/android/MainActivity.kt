package com.skalda.android

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.skalda.core.crypto.Ed25519Engine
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
import com.skalda.feature.settings.SettingsScreen
import com.skalda.feature.workspace.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class MainDestination { EDITOR, SEARCH, TRASH, P2P, SETTINGS }

class MainActivity : ComponentActivity() {
    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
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

        // Ensure default local Ed25519 identity
        val profileId = "local_default"
        val seed = secretProtector.unprotectSeed(profileId) ?: Ed25519Engine.generateKeyPair().also {
            secretProtector.protectSeed(profileId, it.privateSeed)
        }.privateSeed
        val keyPair = Ed25519Engine.fromPrivateSeed(seed)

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

        // Handle deep link or Share target
        var initialPageId: String? = null
        intent?.let { handleIncomingIntent(it, db)?.let { pid -> initialPageId = pid } }

        setContent {
            val ctx = LocalContext.current
            val scope = rememberCoroutineScope()
            val windowSize = calculateWindowSizeClass(this)
            val isExpandedScreen = windowSize.widthSizeClass >= WindowWidthSizeClass.Medium

            var settings by remember { mutableStateOf(AppSettings()) }
            var profile by remember {
                mutableStateOf(
                    UserProfile(
                        id = profileId,
                        displayName = "Skalda User",
                        avatarEmoji = "🦊",
                        publicKeyBase64 = keyPair.publicKeyBase64,
                        keyFingerprint = keyPair.keyFingerprint
                    )
                )
            }
            var dbVersion by remember { mutableIntStateOf(0) }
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
            var destination by remember { mutableStateOf(MainDestination.EDITOR) }
            val drawerState = rememberDrawerState(DrawerValue.Closed)

            // P2P state
            val nsdDiscovery = remember { AndroidNsdDiscovery(ctx) }
            val discoveredPeers = remember { mutableStateListOf<DiscoveredPeer>() }
            val pendingRequests = remember { mutableStateListOf<PendingAccessRequest>() }
            val activeSessions = remember { mutableStateListOf<ActivePeerSession>() }
            var isDiscovering by remember { mutableStateOf(false) }
            var p2pStatus by remember { mutableStateOf("Idle (LAN P2P ready)") }
            val localIdentity = remember(profile) {
                PeerIdentity(
                    peerId = profile.id,
                    displayName = profile.displayName,
                    domainAccount = profile.domainAccount,
                    publicKeyBase64 = profile.publicKeyBase64,
                    keyFingerprint = profile.keyFingerprint
                )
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
                            }
                        }
                        withContext(Dispatchers.Main) { dbVersion++ }
                    }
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

            // Predictive Back handling
            BackHandler(enabled = destination != MainDestination.EDITOR) {
                destination = MainDestination.EDITOR
            }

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
                        activePageId = activePageId,
                        expandedIds = expandedIds,
                        onToggleExpand = { id ->
                            expandedIds = if (expandedIds.contains(id)) expandedIds - id else expandedIds + id
                        },
                        onSelectPage = selectPage,
                        onCreatePage = createPage,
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
                                P2PHubScreen(
                                    localIdentity = localIdentity,
                                    localPort = 47820,
                                    discoveredPeers = discoveredPeers,
                                    pendingRequests = pendingRequests,
                                    activeSessions = activeSessions,
                                    presencePeers = emptyList(),
                                    connectionStatus = p2pStatus,
                                    isDiscovering = isDiscovering,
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
                                                onPeerFound = { peer -> discoveredPeers.add(peer) },
                                                onError = { err -> p2pStatus = err; isDiscovering = false }
                                            )
                                        }
                                    },
                                    onConnectDirect = { host, port ->
                                        p2pStatus = "Connecting to $host:$port…"
                                        P2PForegroundService.start(ctx, "Connected to $host:$port")
                                        val client = P2PWebSocketClient(localIdentity, keyPair.privateSeed)
                                        client.connect(host, port, useTls = true, onMessage = {}, onStateChanged = { s -> p2pStatus = s })
                                    },
                                    onApproveRequest = { reqId, _ -> pendingRequests.removeAll { it.requestId == reqId } },
                                    onDeclineRequest = { reqId -> pendingRequests.removeAll { it.requestId == reqId } },
                                    onKickSession = { sid -> activeSessions.removeAll { it.sessionId == sid } },
                                    onClose = { destination = MainDestination.EDITOR }
                                )
                            }
                            MainDestination.SETTINGS -> {
                                SettingsScreen(
                                    appVersion = BuildConfig.VERSION_NAME,
                                    settings = settings,
                                    profile = profile,
                                    onUpdateSettings = { settings = it },
                                    onSetPin = { pin -> profile = profile.copy(pinHash = PasswordHasher.hash(pin)) },
                                    onToggleBiometric = { enabled -> profile = profile.copy(biometricEnabled = enabled) },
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
                                        canUndo = false,
                                        canRedo = false,
                                        onTitleChange = { newTitle ->
                                            db.updatePageMeta(pageMeta.copy(title = newTitle))
                                            dbVersion++
                                        },
                                        onBlockTextChange = { blockId, newText ->
                                            db.updateBlock(blockId, content = listOf(RichTextSpan(newText)))
                                            db.recordRevision(pid, blockId, RevisionAction.UPDATED, profile, null, newText, keyPair.privateSeed)
                                            dbVersion++
                                        },
                                        onBlockToggleTodo = { blockId, checked ->
                                            db.updateBlock(blockId, propsJson = """{"checked":$checked}""")
                                            dbVersion++
                                        },
                                        onAddBlock = { type, afterId ->
                                            db.insertBlock(pageId = pid, type = type, afterBlockId = afterId)
                                            dbVersion++
                                        },
                                        onMoveBlock = { blockId, up ->
                                            val idx = blocks.indexOfFirst { it.id == blockId }
                                            if (up && idx > 0) {
                                                db.moveBlock(blockId, pid, blocks.getOrNull(idx - 2)?.sortKey, blocks[idx - 1].sortKey)
                                                dbVersion++
                                            } else if (!up && idx in 0 until blocks.lastIndex) {
                                                db.moveBlock(blockId, pid, blocks[idx + 1].sortKey, blocks.getOrNull(idx + 2)?.sortKey)
                                                dbVersion++
                                            }
                                        },
                                        onDeleteBlock = { blockId ->
                                            db.softDeleteBlock(blockId)
                                            dbVersion++
                                        },
                                        onUndo = {},
                                        onRedo = {},
                                        onToggleFavorite = {
                                            val nextFav = if (pageMeta.favoriteKey == null) "a" else null
                                            db.updatePageMeta(pageMeta.copy(favoriteKey = nextFav))
                                            dbVersion++
                                        },
                                        onOpenPageLink = selectPage,
                                        onAddComment = { blockId, body ->
                                            db.createCommentThread(pid, blockId, profile, body)
                                            dbVersion++
                                        },
                                        onRestoreRevision = { rev ->
                                            if (rev.blockId != null && rev.newJson != null) {
                                                db.updateBlock(rev.blockId!!, content = listOf(RichTextSpan(rev.newJson!!)))
                                                dbVersion++
                                            }
                                        },
                                        onOpenShareP2P = { destination = MainDestination.P2P },
                                        onPickCoverPhoto = {
                                            photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                        }
                                    )
                                }
                            }
                        }

                        // One UI 9 Glassy Bottom Capsule Bar
                        if (destination == MainDestination.EDITOR) {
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
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent, db: WorkspaceDatabase): String? {
        if (intent.action == Intent.ACTION_VIEW && intent.data?.scheme == "skalda" && intent.data?.host == "page") {
            return intent.data?.lastPathSegment
        }
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return null
            val page = db.createPage("Shared Note", icon = "📥")
            db.insertBlock(page.id, type = BlockType.PARAGRAPH, content = listOf(RichTextSpan(shared)))
            return page.id
        }
        return null
    }
}
