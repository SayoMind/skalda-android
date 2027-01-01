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
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.text.style.TextOverflow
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
import com.skalda.core.rust.SkaldaRustBridge
import com.skalda.core.p2p.*
import com.skalda.core.storage.*
import com.skalda.feature.database.DatabaseScreen
import com.skalda.feature.editor.PageEditorScreen
import com.skalda.feature.editor.ink.*
import com.skalda.feature.p2p.P2PForegroundService
import com.skalda.feature.p2p.P2PHubScreen
import com.skalda.feature.p2p.SaveLocalCopyDialog
import com.skalda.feature.p2p.SharePageBottomSheet
import com.skalda.feature.settings.SettingsScreen
import com.skalda.feature.workspace.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicReference

private enum class MainDestination { EDITOR, SEARCH, TRASH, P2P, SETTINGS }

private data class EditorUndoEntry(
    val pageId: String,
    val blockId: String?,
    val isTitle: Boolean,
    val previousText: String,
    val newText: String
)

class MainActivity : ComponentActivity() {
    @Volatile
    private var activeDbRef: WorkspaceDatabase? = null

    override fun attachBaseContext(newBase: Context) {
        val savedSettings = SettingsStore(File(newBase.filesDir, "settings.json")).load()
        super.attachBaseContext(SkaldaLocaleManager.wrapContext(newBase, savedSettings.languageTag))
    }

    private var flushEditor: (() -> Unit)? = null

    override fun onPause() {
        flushEditor?.invoke()
        super.onPause()
    }

    override fun onStop() {
        flushEditor?.invoke()
        super.onStop()
    }

    override fun onDestroy() {
        flushEditor?.invoke()
        super.onDestroy()
        runCatching { activeDbRef?.driver?.close() }
        activeDbRef = null
    }

    @OptIn(
        ExperimentalMaterial3WindowSizeClassApi::class,
        ExperimentalMaterial3Api::class,
        ExperimentalFoundationApi::class,
        ExperimentalCoroutinesApi::class
    )
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        SkaldaDiagnosticsLog.configureFile(File(filesDir, "logs/skalda-diag.log"))
        SkaldaDiagnosticsLog.i("SkaldaApp", "Startup version=${BuildConfig.VERSION_NAME} api=${Build.VERSION.SDK_INT}")
        SkaldaDiagnosticsLog.i("SkaldaRust", "engine=${SkaldaRustBridge.engineVersion()} nativeLoaded=${SkaldaRustBridge.isNativeLoaded}")

        val settingsStore = SettingsStore(File(filesDir, "settings.json"))
        val stylusPrefsStore = StylusPreferencesStore(applicationContext)
        val initialSettings = settingsStore.load()
        val startupCtx = SkaldaLocaleManager.wrapContext(this, initialSettings.languageTag)

        val vaultRoot = File(filesDir, "vaults/default").apply { mkdirs() }
        val vaultInfoFile = File(vaultRoot, "vault.json")
        if (!vaultInfoFile.exists()) {
            val defaultVaultTitle = startupCtx.getString(DsR.string.vault_default_name)
            vaultInfoFile.writeText("""{"formatVersion":1,"name":"$defaultVaultTitle","id":"default"}""")
        }
        val initialDb = WorkspaceDatabase(AndroidSqliteDriver(File(vaultRoot, "skalda.db").absolutePath))
        activeDbRef = initialDb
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

        // Create 4 canonical localized starter pages on fresh install so B5 peek hint & Cover Deck match canonical HTML 1:1
        if (initialDb.getPageTree().isEmpty()) {
            val welcome = initialDb.createPage(
                title = startupCtx.getString(DsR.string.starter_page_title),
                icon = "👋"
            )
            initialDb.updatePageMeta(welcome.copy(cover = ConceptACovers.DEFAULT_WELCOME_COVER_ID))
            initialDb.updateBlock(welcome.id, propsJson = """{"starter":true}""")
            initialDb.insertBlock(
                pageId = welcome.id,
                type = BlockType.PARAGRAPH,
                content = listOf(RichTextSpan(startupCtx.getString(DsR.string.starter_intro_paragraph))),
                propsJson = """{"starter_slot":"intro"}"""
            )
            initialDb.insertBlock(
                pageId = welcome.id,
                type = BlockType.HEADING_2,
                content = listOf(RichTextSpan(startupCtx.getString(DsR.string.starter_heading_tasks))),
                propsJson = """{"starter_slot":"heading"}"""
            )
            initialDb.insertBlock(
                pageId = welcome.id,
                type = BlockType.TODO,
                content = listOf(RichTextSpan(startupCtx.getString(DsR.string.starter_todo_slash))),
                propsJson = """{"starter_slot":"slash","checked":true}"""
            )
            initialDb.insertBlock(
                pageId = welcome.id,
                type = BlockType.TODO,
                content = listOf(RichTextSpan(startupCtx.getString(DsR.string.starter_todo_p2p))),
                propsJson = """{"starter_slot":"p2p","checked":false}"""
            )
            initialDb.insertBlock(
                pageId = welcome.id,
                type = BlockType.CALLOUT,
                content = listOf(RichTextSpan(startupCtx.getString(DsR.string.starter_callout_welcome))),
                propsJson = """{"starter_slot":"welcome"}"""
            )

            val ideas = initialDb.createPage(
                title = startupCtx.getString(DsR.string.starter_page_ideas),
                icon = "🌿"
            )
            initialDb.updatePageMeta(ideas.copy(cover = "cover:aurora-whisper"))
            initialDb.insertBlock(
                pageId = ideas.id,
                type = BlockType.PARAGRAPH,
                content = listOf(RichTextSpan(startupCtx.getString(DsR.string.starter_intro_paragraph)))
            )
            initialDb.insertBlock(
                pageId = ideas.id,
                type = BlockType.HEADING_2,
                content = listOf(RichTextSpan(startupCtx.getString(DsR.string.starter_heading_tasks)))
            )
            initialDb.insertBlock(
                pageId = ideas.id,
                type = BlockType.TODO,
                content = listOf(RichTextSpan(startupCtx.getString(DsR.string.starter_todo_slash))),
                propsJson = """{"checked":true}"""
            )
            initialDb.insertBlock(
                pageId = ideas.id,
                type = BlockType.TODO,
                content = listOf(RichTextSpan(startupCtx.getString(DsR.string.starter_todo_p2p))),
                propsJson = """{"checked":false}"""
            )
            initialDb.insertBlock(
                pageId = ideas.id,
                type = BlockType.CALLOUT,
                content = listOf(RichTextSpan(startupCtx.getString(DsR.string.starter_callout_welcome)))
            )

            val tasks = initialDb.createPage(
                title = startupCtx.getString(DsR.string.starter_page_tasks),
                icon = "📋"
            )
            initialDb.updatePageMeta(tasks.copy(cover = "cover:rowan-ember"))
            initialDb.insertBlock(
                pageId = tasks.id,
                type = BlockType.TODO,
                content = listOf(RichTextSpan(startupCtx.getString(DsR.string.starter_todo_slash))),
                propsJson = """{"checked":false}"""
            )

            val journal = initialDb.createPage(
                title = startupCtx.getString(DsR.string.starter_page_journal),
                icon = "🌸"
            )
            initialDb.updatePageMeta(journal.copy(cover = "cover:espresso-velvet"))
            initialDb.insertBlock(
                pageId = journal.id,
                type = BlockType.CALLOUT,
                content = listOf(RichTextSpan(startupCtx.getString(DsR.string.starter_callout_welcome)))
            )
        }

        var initialPageId: String? = null
        var pendingP2PUri: P2PConnectUri? = null
        intent?.let { incoming ->
            handleIncomingIntent(incoming, initialDb, startupCtx)?.let { (pid, p2p) ->
                if (pid != null) initialPageId = pid
                if (p2p != null) pendingP2PUri = p2p
            }
        }

        setContent {
            var settings by remember { mutableStateOf(initialSettings) }
            val inkRecognizer = remember { MlKitHandwritingRecognizer(applicationContext) }
            val inkLanguageModels by inkRecognizer.modelsState.collectAsState()

            LaunchedEffect(Unit) {
                val dsStylus = runCatching { stylusPrefsStore.loadOrFallback(initialSettings.stylus) }
                    .getOrDefault(initialSettings.stylus)
                if (dsStylus != settings.stylus) {
                    settings = settings.copy(stylus = dsStylus)
                }
                inkRecognizer.refreshModelStatuses()
            }
            DisposableEffect(inkRecognizer) {
                onDispose { inkRecognizer.close() }
            }

            SkaldaLocalizedContent(languageTag = settings.languageTag) {
                val ctx = LocalContext.current
                val scope = rememberCoroutineScope()
                val dbWriteDispatcher = remember { Dispatchers.IO.limitedParallelism(1) }
                val windowSize = calculateWindowSizeClass(this)
                val isExpandedScreen = windowSize.widthSizeClass >= WindowWidthSizeClass.Medium
                val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

                var db by remember { mutableStateOf(initialDb) }
                var profiles by remember { mutableStateOf(profileStore.loadAll().second) }
                var activeProfile by remember { mutableStateOf<UserProfile?>(initialProfileAndSeed.first) }
                var activeSeed by remember { mutableStateOf<ByteArray?>(initialProfileAndSeed.second) }

                var dbVersion by remember { mutableIntStateOf(0) }
                var p2pVersion by remember { mutableIntStateOf(0) }
                var editorTopHasDarkCover by remember { mutableStateOf(true) }

                // Automatically translate untouched starter page & default profile title on language change
                LaunchedEffect(settings.languageTag, db) {
                    val changed = localizeUntouchedStarterContent(db, ctx)
                    if (changed) dbVersion++
                }

                val pageTree = remember(db, dbVersion) { db.getPageTree() }
                val savedSession = remember { sessionStore.load("default") }

                var openTabs by rememberSaveable {
                    mutableStateOf(
                        savedSession.tabs.map { it.pageId }.filter { db.getPageMeta(it) != null }.ifEmpty {
                            val defaults = pageTree.take(4).map { it.page.id }
                            if (initialPageId != null && !defaults.contains(initialPageId)) {
                                listOf(initialPageId!!) + defaults
                            } else {
                                defaults.ifEmpty { listOfNotNull(initialPageId) }
                            }
                        }
                    )
                }
                var activePageId by rememberSaveable {
                    mutableStateOf(
                        initialPageId
                            ?: savedSession.tabs.getOrNull(savedSession.activeTabIndex)?.pageId?.takeIf { db.getPageMeta(it) != null }
                            ?: openTabs.firstOrNull()
                    )
                }
                val activePageIdRef = remember { AtomicReference<String?>(activePageId) }
                SideEffect { activePageIdRef.set(activePageId) }

                var selectedSharePageId by rememberSaveable {
                    mutableStateOf(activePageId)
                }
                var expandedIdsList by rememberSaveable {
                    mutableStateOf(savedSession.expandedPageIds.toList())
                }
                val expandedIds = remember(expandedIdsList) { expandedIdsList.toSet() }
                var destination by rememberSaveable {
                    mutableStateOf(
                        if (pendingP2PUri != null) MainDestination.P2P else MainDestination.EDITOR
                    )
                }
                val drawerState = rememberDrawerState(DrawerValue.Closed)
                var inlineFullscreen by remember { mutableStateOf(false) }

                val undoStack = remember { mutableStateListOf<EditorUndoEntry>() }
                val redoStack = remember { mutableStateListOf<EditorUndoEntry>() }
                val revisionDebounceJobs = remember { mutableMapOf<String, Job>() }
                val inkBackgroundJobs = remember { mutableMapOf<String, Job>() }
                val liveInkDocuments = remember { mutableStateMapOf<String, InkDocument>() }
                val latestInkRevisions = remember { java.util.concurrent.ConcurrentHashMap<String, Long>() }
                var textDbRefreshJob by remember { mutableStateOf<Job?>(null) }

                // Only non-suspending primary writes run here. Never wait for ML or the main dispatcher.
                val writer = remember { CoroutineScope(SupervisorJob() + dbWriteDispatcher) }
                val pendingRevisions = remember { mutableMapOf<String, () -> Unit>() }
                fun flushWrites() {
                    val revisions = pendingRevisions.values.toList()
                    pendingRevisions.clear()
                    revisionDebounceJobs.values.forEach { it.cancel() }
                    revisionDebounceJobs.clear()
                    revisions.forEach { write -> writer.launch { write() } }
                    val pending = writer.coroutineContext[Job]!!.children.toList()
                    if (pending.isNotEmpty()) kotlinx.coroutines.runBlocking { pending.forEach { it.join() } }
                }
                DisposableEffect(writer) {
                    flushEditor = ::flushWrites
                    onDispose {
                        flushWrites()
                        flushEditor = null
                        writer.cancel()
                    }
                }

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
                        chunkSync = P2PChunkSyncService(initialDb, assetStore)
                        setProfile(initialProfileAndSeed.first, initialProfileAndSeed.second)
                    }
                }
                var bridge by remember {
                    mutableStateOf(
                        CrdtWorkspaceBridge(
                            db = initialDb,
                            coordinator = coordinator,
                            profileProvider = { activeProfile },
                            onWorkspaceExternallyChanged = {
                                scope.launch(Dispatchers.Main) {
                                    dbVersion++
                                    p2pVersion++
                                }
                            }
                        )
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
                var b5DeckOpen by rememberSaveable { mutableStateOf(false) }
                var editorCoverSignal by remember { mutableIntStateOf(0) }
                var editorMoreSignal by remember { mutableIntStateOf(0) }
                var isSidebarCollapsed by rememberSaveable {
                    mutableStateOf(windowSize.widthSizeClass == WindowWidthSizeClass.Medium)
                }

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

                // Observe network transitions in a background IO coroutine (not Compose LaunchedEffect)
                // so VPN/Wi-Fi/Hotspot changes wake mDNS & reconnect loops even when MainActivity is backgrounded.
                DisposableEffect(liveNetworkMonitor, coordinator, nsdDiscovery) {
                    val netScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                    val initialSnap = liveNetworkMonitor.snapshot.value
                    var lastNetKey = "${initialSnap.primaryIp}|${initialSnap.isVpnActive}"
                    netScope.launch {
                        liveNetworkMonitor.snapshot.collect { snap ->
                            val curKey = "${snap.primaryIp}|${snap.isVpnActive}"
                            val transitioned = curKey != lastNetKey
                            lastNetKey = curKey
                            withContext(Dispatchers.Main) { p2pVersion++ }
                            if (coordinator.isRunning && coordinator.boundPort > 0) {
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
                    onDispose { netScope.cancel() }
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
                    coordinator.onShareInviteDeclined = { ev ->
                        scope.launch(Dispatchers.Main) {
                            val msg = ctx.getString(DsR.string.p2p_invite_declined_fmt, ev.peer.displayName)
                            p2pStatusSubtitle = msg
                            p2pVersion++
                            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                        }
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
                        P2PForegroundService.onStopRequested = null
                        P2PForegroundService.stop(applicationContext)
                        val bridgeToClose = bridge
                        CoroutineScope(Dispatchers.IO).launch {
                            runCatching { nsdDiscovery.unregisterService() }
                            runCatching { nsdDiscovery.stopDiscovery() }
                            runCatching { liveNetworkMonitor.close() }
                            runCatching { bridgeToClose.close() }
                            runCatching { coordinator.close() }
                        }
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

                val createInkPage: (String?) -> Unit = { parentId ->
                    val created = db.createInkPage(
                        title = "",
                        parentId = parentId,
                        icon = "🖋️",
                        template = settings.stylus.defaultPaperTemplate
                    )
                    bridge.onLocalBlockChanged(created.id)
                    dbVersion++
                    selectPage(created.id)
                }

                val deleteLocalPage: (String) -> Unit = { pageId ->
                    db.softDeleteBlock(pageId)
                    bridge.onLocalBlockChanged(pageId)
                    val remainingTabs = openTabs.filter { it != pageId }
                    if (remainingTabs.isNotEmpty()) {
                        openTabs = remainingTabs
                        if (activePageId == pageId) {
                            activePageId = remainingTabs.first()
                        }
                    } else {
                        val fallback = db.getPageTree().firstOrNull()?.page
                            ?: db.createPage("", parentId = null, isDatabase = false)
                        openTabs = listOf(fallback.id)
                        activePageId = fallback.id
                    }
                    dbVersion++
                }

                val renameLocalPage: (String, String) -> Unit = { pageId, newTitle ->
                    db.getPageMeta(pageId)?.let { cur ->
                        db.updatePageMeta(cur.copy(title = newTitle))
                        bridge.onLocalPageMetaChanged(pageId)
                        dbVersion++
                    }
                }

                val duplicateLocalPage: (String) -> Unit = { pageId ->
                    val srcMeta = db.getPageMeta(pageId)
                    val srcBlock = db.getBlock(pageId)
                    if (srcMeta != null && srcBlock != null) {
                        val copy = db.createPage(
                            title = srcMeta.title,
                            parentId = srcBlock.parentId,
                            icon = srcMeta.icon,
                            isDatabase = srcBlock.type == BlockType.DATABASE
                        )
                        db.updatePageMeta(
                            copy.copy(
                                cover = srcMeta.cover,
                                coverOffset = srcMeta.coverOffset,
                                font = srcMeta.font,
                                smallText = srcMeta.smallText,
                                fullWidth = srcMeta.fullWidth,
                                background = srcMeta.background
                            )
                        )
                        if (srcBlock.type != BlockType.DATABASE) {
                            for (b in db.getPageBlocks(pageId)) {
                                val cleanProps = stripStarterSlotProp(b.propsJson)
                                db.insertBlock(
                                    pageId = copy.id,
                                    type = b.type,
                                    content = b.content,
                                    propsJson = cleanProps
                                )
                            }
                        }
                        dbVersion++
                        selectPage(copy.id)
                    }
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

                val ensureLocalSectionShared: suspend (PageMeta, ShareAccessLevel, Boolean) -> Unit = { pageToShare, access, includeBranch ->
                    ensureP2PAutoReady()
                    val freshTitle = SkaldaLocaleManager.resolveDisplayTitle(
                        db.getPageMeta(pageToShare.id)?.title ?: pageToShare.title,
                        ctx.getString(DsR.string.untitled)
                    )
                    val existing = coordinator.getSharedSections().firstOrNull { it.sectionPageId == pageToShare.id }
                    coordinator.shareSection(
                        (existing ?: SharePolicy(
                            sectionPageId = pageToShare.id,
                            sectionTitle = freshTitle,
                            includeSubpages = includeBranch
                        )).copy(
                            sectionTitle = freshTitle,
                            defaultAccess = access.wireValue,
                            includeSubpages = includeBranch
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
                        textDbRefreshJob?.cancel()
                        val previews = inkBackgroundJobs.values.toList()
                        previews.forEach { it.cancel() }
                        inkBackgroundJobs.clear()
                        flushWrites()
                        scope.launch(dbWriteDispatcher) {
                            previews.forEach { it.join() }
                            runCatching {
                                val oldBridge = bridge
                                val oldDb = db
                                runCatching { oldBridge.close() }
                                runCatching { oldDb.driver.close() }
                                contentResolver.openInputStream(uri)?.use { inp ->
                                    VaultBackupService.restoreBackup(inp, vaultRoot)
                                } ?: error("Cannot open backup stream")
                                val reopenedDb = WorkspaceDatabase(
                                    AndroidSqliteDriver(File(vaultRoot, "skalda.db").absolutePath)
                                )
                                activeDbRef = reopenedDb
                                coordinator.chunkSync = P2PChunkSyncService(reopenedDb, assetStore)
                                val reopenedBridge = CrdtWorkspaceBridge(
                                    db = reopenedDb,
                                    coordinator = coordinator,
                                    profileProvider = { activeProfile },
                                    onWorkspaceExternallyChanged = {
                                        scope.launch(Dispatchers.Main) {
                                            dbVersion++
                                            p2pVersion++
                                        }
                                    }
                                )
                                val firstRestoredId = reopenedDb.getPageTree().firstOrNull()?.page?.id
                                Triple(reopenedDb, reopenedBridge, firstRestoredId)
                            }.onSuccess { (reopenedDb, reopenedBridge, firstId) ->
                                withContext(Dispatchers.Main) {
                                    liveInkDocuments.clear()
                                    latestInkRevisions.clear()
                                    db = reopenedDb
                                    bridge = reopenedBridge
                                    openTabs = listOfNotNull(firstId)
                                    activePageId = firstId
                                    undoStack.clear()
                                    redoStack.clear()
                                    dbVersion++
                                    p2pVersion++
                                    Toast.makeText(ctx, ctx.getString(DsR.string.toast_backup_restored), Toast.LENGTH_SHORT).show()
                                }
                            }.onFailure { err ->
                                // Reopen DB if restore failed after closing old handle
                                val recoveredDb = runCatching {
                                    WorkspaceDatabase(AndroidSqliteDriver(File(vaultRoot, "skalda.db").absolutePath))
                                }.getOrNull()
                                withContext(Dispatchers.Main) {
                                    if (recoveredDb != null) {
                                        activeDbRef = recoveredDb
                                        coordinator.chunkSync = P2PChunkSyncService(recoveredDb, assetStore)
                                        db = recoveredDb
                                        bridge = CrdtWorkspaceBridge(
                                            db = recoveredDb,
                                            coordinator = coordinator,
                                            profileProvider = { activeProfile },
                                            onWorkspaceExternallyChanged = {
                                                scope.launch(Dispatchers.Main) {
                                                    dbVersion++
                                                    p2pVersion++
                                                }
                                            }
                                        )
                                        dbVersion++
                                    }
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
                    { peer, pageToShare, includeBranch, access ->
                        scope.launch(Dispatchers.IO) {
                            runCatching {
                                ensureLocalSectionShared(pageToShare, access, includeBranch)
                                coordinator.sendShareInviteToPeer(
                                    targetHost = peer.host,
                                    targetPort = peer.port,
                                    sectionPageId = pageToShare.id,
                                    sectionTitle = SkaldaLocaleManager.resolveDisplayTitle(
                                        pageToShare.title,
                                        ctx.getString(DsR.string.untitled)
                                    ),
                                    accessLevel = access,
                                    localHostIpOverride = networkSnapshot.primaryIp,
                                    includeSubpages = includeBranch,
                                    expectedPeerFingerprint = peer.keyFingerprint.takeIf { it.isNotBlank() },
                                    targetCandidateHosts = peer.candidateHosts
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
                    accentHex = settings.activeTheme.colors.firstOrNull()
                        ?: ConceptATokens.DefaultAccent.lightFill.toHex()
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
                        if (activePageId != null && remotePageIds.contains(activePageId)) {
                            activePageId = allLocalPages.firstOrNull()?.id
                        }
                        scope.launch(Dispatchers.IO) {
                            coordinator.disconnectFromSection(secId)
                            withContext(Dispatchers.Main) {
                                p2pVersion++
                                dbVersion++
                            }
                        }
                    }

                    val updateAndPersistSettings: (AppSettings) -> Unit = { next ->
                        val langChanged = next.languageTag != settings.languageTag
                        val iconChanged = AppIconManager.normalizeKey(next.appIcon) != AppIconManager.normalizeKey(settings.appIcon)
                        val stylusChanged = next.stylus != settings.stylus
                        settings = next
                        settingsStore.save(next)
                        if (stylusChanged) {
                            scope.launch(Dispatchers.IO) {
                                runCatching { stylusPrefsStore.save(next.stylus) }
                            }
                        }
                        if (langChanged) {
                            SkaldaLocaleManager.applySystemAppLocale(this@MainActivity, next.languageTag)
                        }
                        if (iconChanged) {
                            AppIconManager.applyIcon(this@MainActivity.applicationContext, next.appIcon)
                        }
                    }

                    val activeResolvedLocaleTag = remember(settings.languageTag) {
                        SkaldaLocaleManager.resolveLocale(settings.languageTag).toLanguageTag()
                    }

                    val saveInkDocumentWithPreviewAndFts: (String, InkDocument) -> Unit = { blockId, doc ->
                        val prevRev = latestInkRevisions[blockId] ?: 0L
                        val stampedRev = maxOf(doc.revision, prevRev + 1L)
                        val stampedDoc = doc.copy(revision = stampedRev).withoutStaleInkMetadata()
                        latestInkRevisions[blockId] = stampedRev
                        liveInkDocuments[blockId] = stampedDoc
                        val encoded = InkDocumentSerializer.encode(stampedDoc)
                        writer.launch {
                            if ((latestInkRevisions[blockId] ?: 0L) <= stampedRev) {
                                db.updateBlock(blockId, propsJson = encoded)
                                bridge.onLocalBlockChanged(blockId)
                            }
                        }
                        inkBackgroundJobs.remove(blockId)?.cancel()
                        inkBackgroundJobs[blockId] = scope.launch(Dispatchers.IO) {
                            delay(650L)
                            val previewPair = runCatching {
                                InkPreviewRenderer.renderAndStorePreviewAsset(stampedDoc, assetStore, db)
                            }.getOrNull()
                            val bcp = InkLanguageRegistry.resolveBcp47(
                                settings.stylus.recognitionLanguageTag,
                                activeResolvedLocaleTag
                            )
                            var recognizedText: String? = null
                            if (stampedDoc.strokes.isNotEmpty() && runCatching { inkRecognizer.isModelDownloaded(bcp) }.getOrDefault(false)) {
                                val out = runCatching {
                                    inkRecognizer.recognize(
                                        strokes = stampedDoc.strokes,
                                        primaryLanguageTag = bcp,
                                        secondaryLanguageTag = settings.stylus.secondaryLanguageTag
                                    )
                                }.getOrNull()
                                if (out != null && out.status == RecognitionStatus.SUCCESS && out.fullText.isNotBlank()) {
                                    recognizedText = out.fullText
                                }
                            }
                            if (previewPair != null || recognizedText != null) {
                                // Merge ONLY metadata (previewAsset/hash/recognizedText) onto the LATEST document
                                // so newer strokes drawn during background processing are NEVER reverted!
                                withContext(Dispatchers.Main) {
                                    val latest = liveInkDocuments[blockId] ?: stampedDoc
                                    if (latest.revision != stampedRev) return@withContext
                                    val merged = latest.copy(
                                        previewAsset = previewPair?.first ?: latest.previewAsset,
                                        previewHash = previewPair?.second ?: latest.previewHash,
                                        recognizedText = recognizedText ?: latest.recognizedText,
                                        languageTag = if (recognizedText != null) bcp else latest.languageTag
                                    )
                                    liveInkDocuments[blockId] = merged
                                    val mergedEncoded = InkDocumentSerializer.encode(merged)
                                    writer.launch {
                                        if ((latestInkRevisions[blockId] ?: 0L) <= merged.revision) {
                                            db.updateBlock(blockId, propsJson = mergedEncoded)
                                            bridge.onLocalBlockChanged(blockId)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    val convertRecognizedLinesToBlocks: (String, String, List<RecognizedLine>, Boolean) -> Unit =
                        { pageId, sourceBlockId, lines, replaceInk ->
                            if (lines.isNotEmpty()) {
                                var anchorId: String? = sourceBlockId.takeIf { it.isNotBlank() }
                                for (ln in lines) {
                                    val props = if (ln.suggestedBlockType == BlockType.TODO) {
                                        """{"checked":${ln.checked == true}}"""
                                    } else "{}"
                                    val created = db.insertBlock(
                                        pageId = pageId,
                                        type = ln.suggestedBlockType,
                                        content = listOf(RichTextSpan(ln.text)),
                                        propsJson = props,
                                        afterBlockId = anchorId
                                    )
                                    bridge.onLocalBlockChanged(created.id)
                                    anchorId = created.id
                                }
                                if (replaceInk && sourceBlockId.isNotBlank()) {
                                    val isSourceInkPagePrimary = db.isInkPage(pageId)
                                    if (isSourceInkPagePrimary) {
                                        // Convert Ink Page into standard text page cleanly
                                        db.updateBlock(pageId, propsJson = "{}")
                                    }
                                    db.softDeleteBlock(sourceBlockId)
                                    bridge.onLocalBlockChanged(sourceBlockId)
                                }
                                dbVersion++
                            }
                        }

                    val handleDownloadInkModel: (String) -> Unit = { bcp47 ->
                        scope.launch(Dispatchers.IO) {
                            val res = inkRecognizer.downloadModel(bcp47)
                            withContext(Dispatchers.Main) {
                                if (res.isFailure && res.exceptionOrNull()?.message == "OFFLINE") {
                                    Toast.makeText(
                                        ctx,
                                        ctx.getString(DsR.string.ink_model_offline_notice),
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        }
                    }

                    val handleDeleteInkModel: (String) -> Unit = { bcp47 ->
                        scope.launch(Dispatchers.IO) {
                            inkRecognizer.deleteModel(bcp47)
                        }
                    }

                    val destinationContent: @Composable (MainDestination, Boolean) -> Unit = { targetDest, hasFloatingBottomBar ->
                        when (targetDest) {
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
                                            ensureLocalSectionShared(page, access, true)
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
                                    inkLanguageModels = inkLanguageModels,
                                    onDownloadInkModel = handleDownloadInkModel,
                                    onDeleteInkModel = handleDeleteInkModel,
                                    onShareLogs = {
                                        scope.launch(Dispatchers.IO) {
                                            val outFile = File(
                                                File(cacheDir, "shared_exports").apply { mkdirs() },
                                                "skalda-diagnostics.log"
                                            )
                                            val report = SkaldaDiagnosticsLog.exportReport(
                                                appVersion = BuildConfig.VERSION_NAME,
                                                androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
                                            )
                                            outFile.writeText(report, Charsets.UTF_8)
                                            withContext(Dispatchers.Main) {
                                                launchQuickShare(outFile, "text/plain")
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
                                        readOnly = remoteMeta?.accessLevel == ShareAccessLevel.READ_ONLY,
                                        properties = props,
                                        rows = rows,
                                        views = views,
                                        hasFloatingBottomBar = hasFloatingBottomBar,
                                        onAddRow = { title ->
                                            val row = db.addDbRow(pid, title)
                                            bridge.onLocalBlockChanged(row.page.id)
                                            bridge.onLocalPageMetaChanged(row.page.id)
                                            dbVersion++
                                        },
                                        onAddInkRow = { title ->
                                            val createdRow = db.addDbRow(pid, title)
                                            bridge.onLocalBlockChanged(createdRow.page.id)
                                            bridge.onLocalPageMetaChanged(createdRow.page.id)
                                            val initDoc = InkDocument(paperTemplate = settings.stylus.defaultPaperTemplate)
                                            val inkBlock = db.insertBlock(
                                                pageId = createdRow.page.id,
                                                type = BlockType.INK,
                                                propsJson = InkDocumentSerializer.encode(initDoc)
                                            )
                                            bridge.onLocalBlockChanged(inkBlock.id)
                                            dbVersion++
                                            selectPage(createdRow.page.id)
                                        },
                                        onUpdateCell = { rowId, propId, v ->
                                            db.setDbCellValue(rowId, propId, v)
                                            bridge.onLocalDbCellChanged(rowId, propId, v)
                                            dbVersion++
                                        },
                                        onOpenRowPage = selectPage,
                                        onAddInkToRow = { rowPageId ->
                                            val existingBlocks = db.getPageBlocks(rowPageId)
                                            if (existingBlocks.none { it.type == BlockType.INK || it.type == BlockType.SKETCH }) {
                                                val initDoc = InkDocument(paperTemplate = settings.stylus.defaultPaperTemplate)
                                                val blk = db.insertBlock(
                                                    pageId = rowPageId,
                                                    type = BlockType.INK,
                                                    propsJson = InkDocumentSerializer.encode(initDoc)
                                                )
                                                bridge.onLocalBlockChanged(blk.id)
                                                dbVersion++
                                            }
                                            selectPage(rowPageId)
                                        }
                                    )
                                } else if (pid != null && pageMeta != null && db.isInkPage(pid)) {
                                    // Mode A — Fullscreen Ink Canvas Page ("Рукописная страница")
                                    val inkBlocks = remember(pid, db, dbVersion) { db.getPageBlocks(pid) }
                                    val primaryInkBlock = remember(pid, inkBlocks) {
                                        inkBlocks.firstOrNull { it.type == BlockType.INK || it.type == BlockType.SKETCH }
                                            ?: db.insertBlock(
                                                pageId = pid,
                                                type = BlockType.INK,
                                                propsJson = InkDocumentSerializer.encode(
                                                    InkDocument(
                                                        paperTemplate = settings.stylus.defaultPaperTemplate,
                                                        canvasHeight = 1600f
                                                    )
                                                )
                                            )
                                    }
                                    val decodedInkDoc = remember(primaryInkBlock.id, primaryInkBlock.propsJson) {
                                        InkDocumentSerializer.decode(primaryInkBlock.propsJson)
                                    }
                                    val inkDoc = liveInkDocuments[primaryInkBlock.id]
                                        ?.takeIf { it.revision >= decodedInkDoc.revision }
                                        ?: decodedInkDoc
                                    InkCanvasScreen(
                                        page = pageMeta,
                                        inkDocument = inkDoc,
                                        stylusSettings = settings.stylus,
                                        activeLanguageTag = activeResolvedLocaleTag,
                                        languageModels = inkLanguageModels,
                                        paperTextureEnabled = settings.paperTextureEnabled,
                                        readOnly = remoteMeta?.accessLevel == ShareAccessLevel.READ_ONLY,
                                        hasFloatingBottomBar = hasFloatingBottomBar,
                                        recognizer = inkRecognizer,
                                        onTitleChange = { newTitle ->
                                            writer.launch {
                                                db.getPageMeta(pid)?.let { cur ->
                                                    db.updatePageMeta(cur.copy(title = newTitle))
                                                    bridge.onLocalPageMetaChanged(pid)
                                                }
                                            }
                                            textDbRefreshJob?.cancel()
                                            textDbRefreshJob = scope.launch {
                                                delay(220L)
                                                dbVersion++
                                            }
                                        },
                                        onDocumentChanged = { updated ->
                                            saveInkDocumentWithPreviewAndFts(primaryInkBlock.id, updated)
                                        },
                                        onUpdateStylusSettings = { nextStylus ->
                                            updateAndPersistSettings(settings.copy(stylus = nextStylus))
                                        },
                                        onDownloadLanguageModel = handleDownloadInkModel,
                                        onDeleteLanguageModel = handleDeleteInkModel,
                                        onConvertToTextBlocks = { lines, replaceInk ->
                                            convertRecognizedLinesToBlocks(pid, primaryInkBlock.id, lines, replaceInk)
                                        },
                                        onOpenShareP2P = {
                                            selectedSharePageId = if (remotePageIds.contains(pid)) {
                                                allLocalPages.firstOrNull()?.id
                                            } else pid
                                            showShareSheet = true
                                        },
                                        onToggleFavorite = {
                                            val nextFav = if (pageMeta.favoriteKey == null) "a" else null
                                            db.updatePageMeta(pageMeta.copy(favoriteKey = nextFav))
                                            dbVersion++
                                        }
                                    )
                                } else if (pid != null && pageMeta != null) {
                                    val blocks = remember(pid, db, dbVersion) { db.getPageBlocks(pid) }
                                    val backlinks = remember(pid, db, dbVersion) { db.getBacklinks(pid) }
                                    val comments = remember(pid, db, dbVersion) { db.getCommentThreads(pid) }
                                    val revisions = remember(pid, db, dbVersion) { db.getRevisions(pid) }
                                    val coverFile = remember(pageMeta.cover, dbVersion) {
                                        if (pageMeta.cover?.startsWith("asset:") == true) {
                                            assetStore.findAssetFile(pageMeta.cover!!.removePrefix("asset:"))
                                        } else null
                                    }
                                    PageEditorScreen(
                                        onFullscreenChange = { inlineFullscreen = it },
                                        page = pageMeta,
                                        blocks = blocks,
                                        backlinks = backlinks,
                                        comments = comments,
                                        revisions = revisions,
                                        paperTextureEnabled = settings.paperTextureEnabled,
                                        canUndo = undoStack.any { it.pageId == pid },
                                        canRedo = redoStack.any { it.pageId == pid },
                                        coverFile = coverFile,
                                        assetVersion = dbVersion,
                                        remoteMeta = remoteMeta,
                                        presencePeers = pagePresence,
                                        hasFloatingBottomBar = hasFloatingBottomBar,
                                        showEmbeddedCover = isExpandedScreen,
                                        auraMode = settings.auraMode,
                                        isP2PActive = hasActiveP2P,
                                        openCoverSignal = editorCoverSignal,
                                        openMoreActionsSignal = editorMoreSignal,
                                        onCycleAuraMode = {
                                            val nextAura = when (settings.auraMode) {
                                                AuraMode.COVER -> AuraMode.ACCENT
                                                AuraMode.ACCENT -> AuraMode.NEUTRAL
                                                AuraMode.NEUTRAL -> AuraMode.COVER
                                            }
                                            updateAndPersistSettings(settings.copy(auraMode = nextAura))
                                        },
                                        onTopBarDarkSurfaceChanged = { isDarkCover ->
                                            editorTopHasDarkCover = isDarkCover
                                        },
                                        onTitleChange = { newTitle ->
                                            val prev = db.getPageMeta(pid)?.title ?: pageMeta.title
                                            if (prev != newTitle) {
                                                undoStack.add(EditorUndoEntry(pid, null, true, prev, newTitle))
                                                redoStack.clear()
                                                writer.launch {
                                                    db.getPageMeta(pid)?.let { cur ->
                                                        db.updatePageMeta(cur.copy(title = newTitle))
                                                        bridge.onLocalPageMetaChanged(pid)
                                                    }
                                                }
                                                textDbRefreshJob?.cancel()
                                                textDbRefreshJob = scope.launch {
                                                    delay(220L)
                                                    dbVersion++
                                                }
                                            }
                                        },
                                        onBlockTextChange = { blockId, newText ->
                                            val currentBlock = blocks.firstOrNull { it.id == blockId }
                                            val prev = currentBlock?.plainText ?: ""
                                            undoStack.add(EditorUndoEntry(pid, blockId, false, prev, newText))
                                            redoStack.clear()
                                            writer.launch {
                                                val liveBlock = db.getBlock(blockId)
                                                val updatedProps = liveBlock?.propsJson?.let { p ->
                                                    if (p.contains("\"starter_slot\"")) stripStarterSlotProp(p) else null
                                                }
                                                db.updateBlock(
                                                    blockId,
                                                    content = listOf(RichTextSpan(newText)),
                                                    propsJson = updatedProps
                                                )
                                                bridge.onLocalBlockChanged(blockId)
                                            }
                                            revisionDebounceJobs.remove(blockId)?.cancel()
                                            val prof = activeProfile
                                            val seed = activeSeed
                                            if (prof != null && seed != null) {
                                                pendingRevisions[blockId] = {
                                                    db.recordRevision(pid, blockId, RevisionAction.UPDATED, prof, prev, newText, seed)
                                                }
                                                revisionDebounceJobs[blockId] = scope.launch {
                                                    delay(450L)
                                                    pendingRevisions.remove(blockId)?.let { write -> writer.launch { write() } }
                                                    revisionDebounceJobs.remove(blockId)
                                                }
                                            }
                                            textDbRefreshJob?.cancel()
                                            textDbRefreshJob = scope.launch {
                                                delay(320L)
                                                dbVersion++
                                            }
                                        },
                                        onBlockToggleTodo = { blockId, checked ->
                                            db.updateBlock(blockId, propsJson = """{"checked":$checked}""")
                                            bridge.onLocalBlockChanged(blockId)
                                            dbVersion++
                                        },
                                        onAddBlock = { type, afterId ->
                                            val initialProps = if (type == BlockType.INK) {
                                                InkDocumentSerializer.encode(
                                                    InkDocument(
                                                        paperTemplate = settings.stylus.defaultPaperTemplate,
                                                        canvasHeight = 420f
                                                    )
                                                )
                                            } else "{}"
                                            val created = db.insertBlock(
                                                pageId = pid,
                                                type = type,
                                                propsJson = initialProps,
                                                afterBlockId = afterId
                                            )
                                            bridge.onLocalBlockChanged(created.id)
                                            dbVersion++
                                        },
                                        onConvertBlockType = { blockId, type ->
                                            val existing = db.getBlock(blockId)
                                            val newProps = when (type) {
                                                BlockType.TODO -> """{"checked":false}"""
                                                BlockType.INK -> InkDocumentSerializer.encode(
                                                    InkDocument(
                                                        paperTemplate = settings.stylus.defaultPaperTemplate,
                                                        canvasHeight = 420f
                                                    )
                                                )
                                                else -> stripStarterSlotProp(existing?.propsJson ?: "{}")
                                            }
                                            db.updateBlock(blockId, content = emptyList(), type = type, propsJson = newProps)
                                            bridge.onLocalBlockChanged(blockId)
                                            dbVersion++
                                        },
                                        onUpdateBlockProps = { blockId, propsJson ->
                                            db.updateBlock(blockId, propsJson = propsJson)
                                            bridge.onLocalBlockChanged(blockId)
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
                                                val commentId = java.util.UUID.randomUUID().toString()
                                                db.createCommentThread(pid, blockId, prof, body, commentId = commentId)
                                                bridge.onLocalCommentAdded(pid, blockId, commentId, body)
                                                dbVersion++
                                            }
                                        },
                                        onRestoreRevision = { rev ->
                                            when (rev.action) {
                                                RevisionAction.UPDATED -> {
                                                    val targetText = rev.newJson ?: rev.previousJson
                                                    if (rev.blockId != null && targetText != null) {
                                                        db.updateBlock(rev.blockId!!, content = listOf(RichTextSpan(targetText)))
                                                        bridge.onLocalBlockChanged(rev.blockId!!)
                                                        dbVersion++
                                                    }
                                                }
                                                RevisionAction.DELETED -> {
                                                    rev.blockId?.let { bid ->
                                                        db.restoreFromTrash(bid)
                                                        bridge.onLocalBlockChanged(bid)
                                                        dbVersion++
                                                    }
                                                }
                                                RevisionAction.PROPERTY_CHANGED -> {
                                                    val cur = db.getPageMeta(pid)
                                                    if (cur != null) {
                                                        val updated = when (rev.previousJson) {
                                                            "title" -> cur.copy(title = rev.newJson.orEmpty())
                                                            "icon" -> cur.copy(icon = rev.newJson)
                                                            "cover" -> cur.copy(cover = rev.newJson)
                                                            else -> null
                                                        }
                                                        if (updated != null) {
                                                            db.updatePageMeta(updated)
                                                            bridge.onLocalPageMetaChanged(pid)
                                                            dbVersion++
                                                        }
                                                    }
                                                }
                                                else -> Unit
                                            }
                                        },
                                        onOpenShareP2P = {
                                            selectedSharePageId = if (remotePageIds.contains(pid)) {
                                                allLocalPages.firstOrNull()?.id
                                            } else {
                                                pid
                                            }
                                            showShareSheet = true
                                        },
                                        onSaveLocalCopy = { showSaveLocalCopyDialog = true },
                                        onDisconnectRemote = {
                                            remoteMeta?.let { rm ->
                                                disconnectRemoteSection(rm.sectionPageId)
                                            }
                                        },
                                        onBlockPresenceChanged = { blockId, caretOffset ->
                                            if (activePageIdRef.get() == pid) {
                                                scope.launch {
                                                    coordinator.broadcastPresence(pid, blockId, caretOffset)
                                                }
                                            }
                                        },
                                        onPickCoverPhoto = {
                                            photoPickerLauncher.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                            )
                                        },
                                        onUpdatePageIcon = { newIcon ->
                                            db.getPageMeta(pid)?.let { cur ->
                                                db.updatePageMeta(cur.copy(icon = newIcon))
                                                bridge.onLocalPageMetaChanged(pid)
                                                dbVersion++
                                            }
                                        },
                                        onUpdatePageBackground = { newBg ->
                                            db.getPageMeta(pid)?.let { cur ->
                                                db.updatePageMeta(cur.copy(background = newBg))
                                                bridge.onLocalPageMetaChanged(pid)
                                                dbVersion++
                                            }
                                        },
                                        onUpdatePageCover = { newCover ->
                                            db.getPageMeta(pid)?.let { cur ->
                                                db.updatePageMeta(cur.copy(cover = newCover))
                                                bridge.onLocalPageMetaChanged(pid)
                                                dbVersion++
                                            }
                                        },
                                        onDeletePage = { deleteLocalPage(pid) },
                                        resolveAssetFile = { hash -> assetStore.findAssetFile(hash) },
                                        stylusSettings = settings.stylus,
                                        activeLanguageTag = activeResolvedLocaleTag,
                                        languageModels = inkLanguageModels,
                                        savedInkLibrary = remember(db, dbVersion) { db.listSavedInkBlocks() },
                                        liveInkDocuments = liveInkDocuments,
                                        recognizer = inkRecognizer,
                                        onUpdateStylusSettings = { nextStylus ->
                                            updateAndPersistSettings(settings.copy(stylus = nextStylus))
                                        },
                                        onUpdateInkDocument = saveInkDocumentWithPreviewAndFts,
                                        onInsertExistingInkBlock = { srcBlockId, asRef, afterId ->
                                            val created = db.insertExistingInkBlock(pid, srcBlockId, asRef, afterId)
                                            if (created != null) {
                                                bridge.onLocalBlockChanged(created.id)
                                                dbVersion++
                                            }
                                        },
                                        onConvertInkToTextBlocks = { blockId, lines, replaceInk ->
                                            convertRecognizedLinesToBlocks(pid, blockId, lines, replaceInk)
                                        },
                                        onDownloadLanguageModel = handleDownloadInkModel,
                                        onDeleteLanguageModel = handleDeleteInkModel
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
                        val tabModels = remember(openTabs, activePageId, db, dbVersion, remotePageIds, palette, untitledStr, untitledDbStr) {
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
                                val hoverSpineColor: Color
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
                                    hoverSpineColor = spineColor
                                    inkColor = Color(bestInk.toComposeInt())
                                    secondaryInkColor = inkColor.copy(alpha = 0.78f)
                                } else {
                                    val (inactiveRgb, inactiveHoverRgb, inactiveInkRgb) =
                                        AdaptiveContrastEngine.computeInactiveTabSpineWithHover(
                                            tokens = palette.tokens,
                                            pageBackgroundSpec = tabMeta?.background,
                                            coverSpec = tabMeta?.cover
                                        )
                                    spineColor = Color(inactiveRgb.toComposeInt())
                                    hoverSpineColor = Color(inactiveHoverRgb.toComposeInt())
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
                                    hoverSpineColor = hoverSpineColor,
                                    inkColor = inkColor,
                                    secondaryInkColor = secondaryInkColor
                                )
                            }
                        }

                        val activeCoverSpec = activePageId?.let { db.getPageMeta(it)?.cover }.orEmpty()
                        val accentHexStr = settings.activeTheme.colors.firstOrNull()
                            ?: ConceptATokens.DefaultAccent.lightFill.toHex()
                        val auraPal = remember(settings.auraMode, activeCoverSpec, accentHexStr) {
                            SkaldaRustBridge.resolveAuraPalette(
                                mode = settings.auraMode.name.lowercase(),
                                coverSpec = activeCoverSpec,
                                accentHex = accentHexStr
                            )
                        }
                        val auraColorA = Color(auraPal.a.getOrElse(0) { 62 }, auraPal.a.getOrElse(1) { 108 }, auraPal.a.getOrElse(2) { 146 })
                        val auraColorB = Color(auraPal.b.getOrElse(0) { 104 }, auraPal.b.getOrElse(1) { 150 }, auraPal.b.getOrElse(2) { 184 })
                        val auraColorC = Color(auraPal.c.getOrElse(0) { 76 }, auraPal.c.getOrElse(1) { 104 }, auraPal.c.getOrElse(2) { 128 })

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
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
                            AmbientAuraBackdrop(
                                auraMode = settings.auraMode,
                                auraA = auraColorA,
                                auraB = auraColorB,
                                auraC = auraColorC,
                                isDark = palette.isDark,
                                disableTransparency = settings.disableTransparency,
                                modifier = Modifier.fillMaxSize()
                            )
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
                                        expandedIdsList = if (expandedIds.contains(id)) {
                                            (expandedIds - id).toList()
                                        } else {
                                            (expandedIds + id).toList()
                                        }
                                    },
                                    onSelectPage = selectPage,
                                    onCreatePage = createPage,
                                    onCreateInkPage = createInkPage,
                                    onDeletePage = deleteLocalPage,
                                    onRenamePage = renameLocalPage,
                                    onDuplicatePage = duplicateLocalPage,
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
                                    val activeTopStartRadius = if (effectiveTabIndexForCorner == 0 && showCardStackTabs) {
                                        0.dp
                                    } else {
                                        TabletIndexCardGeometry.tabletSheetCornerRadius
                                    }

                                    // Z-Layer 0: Ambient Levitation Shadow Receiver (behind tabs & ContentSheet)
                                    Box(
                                        modifier = Modifier
                                            .zIndex(0f)
                                            .fillMaxSize()
                                            .padding(top = sheetTopOffset)
                                            .skaldaAmbientShadow(
                                                isDark = palette.isDark,
                                                cornerRadius = TabletIndexCardGeometry.tabletSheetCornerRadius,
                                                topStartCornerRadius = activeTopStartRadius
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
                                                .padding(horizontal = TabletIndexCardGeometry.coverInset)
                                        )
                                    }

                                    // Z-Layer 2: Opaque Floating `ContentSheet` (borderless, byte-identical to active spine)
                                    val activeSheetBg = remember(activePageId, db, dbVersion, palette) {
                                        val meta = activePageId?.let { db.getPageMeta(it) }
                                        val isDb = activePageId?.let { db.getBlock(it)?.type == BlockType.DATABASE } == true
                                        val hasPhotoCover = meta?.cover?.startsWith("asset:") == true &&
                                            assetStore.findAssetFile(meta.cover!!.removePrefix("asset:")) != null
                                        if (isDb) {
                                            palette.sheetSurface
                                        } else {
                                            Color(
                                                AdaptiveContrastEngine.resolvePageTopSurfaceRgb(
                                                    tokens = palette.tokens,
                                                    customBackgroundHex = meta?.background,
                                                    coverSpec = meta?.cover,
                                                    isDatabase = false,
                                                    hasUploadedPhotoCover = hasPhotoCover
                                                ).toComposeInt()
                                            )
                                        }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .zIndex(2f)
                                            .fillMaxSize()
                                            .padding(top = sheetTopOffset)
                                            .clip(sheetShape)
                                            .background(activeSheetBg)
                                    ) {
                                        AnimatedContent(
                                            targetState = destination,
                                            transitionSpec = {
                                                fadeIn(tween(200, easing = FastOutSlowInEasing))
                                                    .togetherWith(fadeOut(tween(120)))
                                            },
                                            label = "expandedDestinationSwap"
                                        ) { targetDest ->
                                            destinationContent(targetDest, false)
                                        }
                                    }
                                }
                            }

                            floatingInviteOverlay()
                        }
                    } else {
                        // COMPACT MODE (< 600dp — Smartphone):
                        // - Modal drawer owns navigation while open.
                        // - Floating 24dp 4-corner One UI 9 squircle ContentSheet over ShellBackdrop
                        // - Floating 4-action Glassy Bottom Capsule (Menu, Search, +, Nearby / P2P)
                        val phoneSheetShape = remember { TabletIndexCardGeometry.phoneSheetCorners().toShape() }

                        val drawerVisible = drawerState.isOpen || drawerState.targetValue == DrawerValue.Open ||
                            drawerState.currentOffset > -with(LocalDensity.current) { 312.dp.toPx() } + 1f
                        BackHandler(enabled = drawerVisible) { scope.launch { drawerState.close() } }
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
                                        auraMode = settings.auraMode,
                                        onUpdateAuraMode = { mode ->
                                            updateAndPersistSettings(settings.copy(auraMode = mode))
                                        },
                                        onToggleExpand = { id ->
                                            expandedIdsList = if (expandedIds.contains(id)) {
                                                (expandedIds - id).toList()
                                            } else {
                                                (expandedIds + id).toList()
                                            }
                                        },
                                        onSelectPage = selectPage,
                                        onCreatePage = createPage,
                                        onCreateInkPage = createInkPage,
                                        onDeletePage = deleteLocalPage,
                                        onRenamePage = renameLocalPage,
                                        onDuplicatePage = duplicateLocalPage,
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
                                        },
                                        appIconKey = settings.appIcon
                                    )
                                }
                            }
                        ) {
                        val compactCoverSpec = activePageId?.let { db.getPageMeta(it)?.cover }.orEmpty()
                        val compactAccentHex = settings.activeTheme.colors.firstOrNull()
                            ?: ConceptATokens.DefaultAccent.lightFill.toHex()
                        val compactAuraPal = remember(settings.auraMode, compactCoverSpec, compactAccentHex) {
                            SkaldaRustBridge.resolveAuraPalette(
                                mode = settings.auraMode.name.lowercase(),
                                coverSpec = compactCoverSpec,
                                accentHex = compactAccentHex
                            )
                        }
                        val compactAuraA = Color(compactAuraPal.a.getOrElse(0) { 62 }, compactAuraPal.a.getOrElse(1) { 108 }, compactAuraPal.a.getOrElse(2) { 146 })
                        val compactAuraB = Color(compactAuraPal.b.getOrElse(0) { 104 }, compactAuraPal.b.getOrElse(1) { 150 }, compactAuraPal.b.getOrElse(2) { 184 })
                        val compactAuraC = Color(compactAuraPal.c.getOrElse(0) { 76 }, compactAuraPal.c.getOrElse(1) { 104 }, compactAuraPal.c.getOrElse(2) { 128 })

                        val b5Tabs = remember(openTabs, activePageId, db, dbVersion, palette, untitledStr, untitledDbStr) {
                            openTabs.map { tabId ->
                                val meta = db.getPageMeta(tabId)
                                val isDb = db.getBlock(tabId)?.type == BlockType.DATABASE
                                val title = SkaldaLocaleManager.resolveDisplayTitle(meta?.title, untitledStr, isDb, untitledDbStr)
                                val coverSpec = meta?.cover.orEmpty()
                                val coverFile = if (coverSpec.startsWith("asset:")) {
                                    assetStore.findAssetFile(coverSpec.removePrefix("asset:"))
                                } else null
                                val coverDef = if (coverSpec.startsWith("asset:") || coverSpec.startsWith("color:")) {
                                    null
                                } else {
                                    ConceptACovers.resolveOrFallback(coverSpec)
                                }
                                val tabAura = SkaldaRustBridge.resolveAuraPalette("cover", coverSpec, compactAccentHex)
                                val fallbackTop = if (coverDef != null) Color(coverDef.top.toComposeInt())
                                    else Color(tabAura.a.getOrElse(0) { 62 }, tabAura.a.getOrElse(1) { 108 }, tabAura.a.getOrElse(2) { 146 })
                                val fallbackBottom = if (coverDef != null) Color(coverDef.bottom.toComposeInt())
                                    else Color(tabAura.c.getOrElse(0) { 42 }, tabAura.c.getOrElse(1) { 72 }, tabAura.c.getOrElse(2) { 96 })
                                val isLight = coverDef == null && coverFile == null && !palette.isDark
                                B5CoverCardModel(
                                    pageId = tabId,
                                    title = title,
                                    subtitle = if (coverDef != null) coverDef.slug.replace('-', ' ').replaceFirstChar { it.uppercase() }
                                        else if (isDb) untitledDbStr else untitledStr,
                                    emoji = meta?.icon?.takeIf { it.isNotBlank() && !it.startsWith("asset:") }
                                        ?: if (isDb) "🗂️" else "📄",
                                    coverDef = coverDef,
                                    coverFile = coverFile,
                                    topColor = if (isLight) palette.inactiveTabSpine else fallbackTop,
                                    bottomColor = if (isLight) palette.sheetSurface else fallbackBottom,
                                    dotColor = coverDef?.accentA?.let { Color(it.toComposeInt()) } ?: palette.accentFill,
                                    isActive = tabId == activePageId,
                                    isLightSurface = isLight
                                )
                            }
                        }
                        val activePageMetaCompact = activePageId?.let { db.getPageMeta(it) }
                        val activeIsFavoriteCompact = activePageMetaCompact?.favoriteKey != null
                        val vaultDefaultName = stringResource(DsR.string.vault_default_name)
                        BackHandler(enabled = b5DeckOpen && !drawerVisible) { b5DeckOpen = false }

                        Box(
                            modifier = Modifier.fillMaxSize()
                        ) {
                            AmbientAuraBackdrop(
                                auraMode = settings.auraMode,
                                auraA = compactAuraA,
                                auraB = compactAuraB,
                                auraC = compactAuraC,
                                isDark = palette.isDark,
                                disableTransparency = settings.disableTransparency,
                                modifier = Modifier.fillMaxSize()
                            )

                            AnimatedContent(
                                targetState = destination,
                                transitionSpec = {
                                    (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                                        scaleIn(tween(240, easing = FastOutSlowInEasing), initialScale = 0.975f) +
                                        slideInVertically(tween(240, easing = FastOutSlowInEasing)) { it / 28 })
                                        .togetherWith(fadeOut(tween(130)))
                                },
                                label = "compactDestinationSwap"
                            ) { targetDest ->
                            if (targetDest == MainDestination.EDITOR) {
                                B5PullDownCoverDeck(
                                    tabs = b5Tabs,
                                    vaultLabel = vaultDefaultName,
                                    activeIsFavorite = activeIsFavoriteCompact,
                                    deckOpen = b5DeckOpen && !isImeVisible && !drawerVisible && !inlineFullscreen,
                                    onDeckOpenChange = { b5DeckOpen = it },
                                    onSelectTab = { tabId ->
                                        selectPage(tabId)
                                        b5DeckOpen = false
                                    },
                                    onCloseTab = { tabId ->
                                        val remaining = openTabs - tabId
                                        openTabs = remaining
                                        if (activePageId == tabId) activePageId = remaining.firstOrNull()
                                    },
                                    onNewTab = { createPage(null, false) },
                                    onToggleFavorite = {
                                        val pid = activePageId
                                        val cur = pid?.let { db.getPageMeta(it) }
                                        if (pid != null && cur != null) {
                                            val nextFav = if (cur.favoriteKey == null) "a" else null
                                            db.updatePageMeta(cur.copy(favoriteKey = nextFav))
                                            dbVersion++
                                        }
                                    },
                                    onPickCover = { editorCoverSignal++ },
                                    onOpenPageMenu = { editorMoreSignal++ },
                                    canCloseTabs = openTabs.size > 1,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .statusBarsPadding()
                                        .navigationBarsPadding()
                                        .consumeWindowInsets(WindowInsets.systemBars),
                                    bottomCapsule = { _ ->
                                        if (!isImeVisible && !drawerVisible && !inlineFullscreen) {
                                            val barCutoutColor = palette.glassyPlateColor.copy(alpha = 1f)
                                            OneUiGlassyBottomBar(
                                                disableTransparency = settings.disableTransparency
                                            ) {
                                                // 1. Menu (`☰`)
                                                val menuInt = remember { MutableInteractionSource() }
                                                Box(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(46.dp)
                                                        .b5SpringPress(menuInt, pressedScale = 0.88f)
                                                        .clip(RoundedCornerShape(21.dp))
                                                        .clickable(interactionSource = menuInt, indication = null) {
                                                            scope.launch { drawerState.open() }
                                                        },
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        Icons.Outlined.Menu,
                                                        contentDescription = stringResource(DsR.string.nav_workspace),
                                                        tint = palette.inkPrimary,
                                                        modifier = Modifier.size(21.dp)
                                                    )
                                                }
                                                // 2. Search (`🔍`)
                                                val searchInt = remember { MutableInteractionSource() }
                                                Box(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(46.dp)
                                                        .b5SpringPress(searchInt, pressedScale = 0.88f)
                                                        .clip(RoundedCornerShape(21.dp))
                                                        .clickable(interactionSource = searchInt, indication = null) {
                                                            destination = MainDestination.SEARCH
                                                        },
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        Icons.Outlined.Search,
                                                        contentDescription = stringResource(DsR.string.nav_search),
                                                        tint = palette.inkPrimary,
                                                        modifier = Modifier.size(21.dp)
                                                    )
                                                }
                                                // 3. Create (`+`: wide rounded accent pill with canonical colored glow + top sheen)
                                                val createInt = remember { MutableInteractionSource() }
                                                Box(modifier = Modifier.weight(1.12f).height(46.dp)) {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .b5SpringPress(createInt, pressedScale = 0.91f)
                                                            .skaldaColoredGlow(
                                                                glowColor = palette.accentFill,
                                                                cornerRadius = 21.dp,
                                                                offsetY = 5.dp,
                                                                blurRadius = 15.dp,
                                                                alpha = 0.42f
                                                            )
                                                            .clip(RoundedCornerShape(21.dp))
                                                            .background(palette.accentFill)
                                                            .combinedClickable(
                                                                interactionSource = createInt,
                                                                indication = null,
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
                                                            tint = palette.onAccentFill,
                                                            modifier = Modifier.size(22.dp)
                                                        )
                                                    }
                                                    QuickCreateDropdownMenu(
                                                        expanded = showBottomCreateMenu,
                                                        onDismiss = { showBottomCreateMenu = false },
                                                        onNewPage = {
                                                            showBottomCreateMenu = false
                                                            createPage(null, false)
                                                        },
                                                        onNewInkPage = {
                                                            showBottomCreateMenu = false
                                                            createInkPage(null)
                                                        },
                                                        onNewDatabase = {
                                                            showBottomCreateMenu = false
                                                            createPage(null, true)
                                                        }
                                                    )
                                                }
                                                // 4. Nearby / P2P (with subtle live ready dot when P2P node is running)
                                                val p2pInt = remember { MutableInteractionSource() }
                                                Box(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(46.dp)
                                                        .b5SpringPress(p2pInt, pressedScale = 0.88f)
                                                        .clip(RoundedCornerShape(21.dp))
                                                        .clickable(interactionSource = p2pInt, indication = null) {
                                                            destination = MainDestination.P2P
                                                        },
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        Icons.Outlined.WifiTethering,
                                                        contentDescription = stringResource(DsR.string.nav_p2p),
                                                        tint = if (hasActiveP2P) palette.accentText else palette.inkPrimary,
                                                        modifier = Modifier.size(21.dp)
                                                    )
                                                    if (hasActiveP2P || coordinator.isRunning) {
                                                        P2PActiveStatusDot(cutoutColor = barCutoutColor)
                                                    }
                                                }
                                            }
                                        }
                                    },
                                    content = {
                                        destinationContent(targetDest, !isImeVisible)
                                    }
                                )
                            } else {
                                destinationContent(targetDest, false)
                            }
                            }

                            floatingInviteOverlay()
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

                    // Editor Share Bottom Sheet (2-tap human flow) — always binds strictly to a LOCAL page
                    val currentSharePage = remember(selectedSharePageId, activePageId, dbVersion, allLocalPages) {
                        val preferredId = selectedSharePageId ?: activePageId
                        preferredId?.let { id -> allLocalPages.firstOrNull { it.id == id } }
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
                                    ensureLocalSectionShared(page, access, true)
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
                                        P2PForkService.saveLocalForkWithStages(
                                            destDb = db,
                                            coordinator = coordinator,
                                            sectionPageId = forkRemoteMeta.sectionPageId,
                                            rootPageId = forkPage.id,
                                            includeSubpages = includeSubpages,
                                            targetParentPageId = targetParentId,
                                            onStageProgress = { done, total, stage ->
                                                val localizedStatus = when (stage) {
                                                    ForkProgressStage.RequestingSnapshot ->
                                                        ctx.getString(DsR.string.p2p_fork_requesting)
                                                    is ForkProgressStage.VerifyingAsset ->
                                                        ctx.getString(DsR.string.p2p_fork_verifying_fmt, stage.current, stage.total)
                                                    is ForkProgressStage.DownloadingAsset ->
                                                        ctx.getString(DsR.string.p2p_fork_downloading_fmt, stage.fileName, stage.percent)
                                                    ForkProgressStage.SavingCopy ->
                                                        ctx.getString(DsR.string.p2p_fork_saving)
                                                }
                                                val pct = if (total > 0) (done * 100 / total).coerceIn(0, 100) else -1
                                                P2PForegroundService.start(ctx, localizedStatus, pct)
                                                scope.launch(Dispatchers.Main) { forkProgressText = localizedStatus }
                                            }
                                        )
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
                        val tabSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                        ModalBottomSheet(
                            onDismissRequest = { showTabSwitcherSheet = false },
                            sheetState = tabSheetState,
                            containerColor = palette.elevatedMenuSurface,
                            contentColor = palette.inkPrimary
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = stringResource(DsR.string.nav_tabs_fmt, openTabs.size),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.inkPrimary
                                )
                                LazyColumn(
                                    modifier = Modifier.heightIn(max = 420.dp),
                                    contentPadding = PaddingValues(
                                        bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    items(openTabs, key = { it }) { tabId ->
                                        val meta = db.getPageMeta(tabId)
                                        val isTabDb = db.getBlock(tabId)?.type == BlockType.DATABASE
                                        val isRemote = remotePageIds.contains(tabId)
                                        val isActiveTab = tabId == activePageId
                                        val rowBg = if (isActiveTab) palette.accentContainer else Color.Transparent
                                        val rowInk = if (isActiveTab) palette.onAccentContainer else palette.inkPrimary
                                        val rowMuted = if (isActiveTab) palette.onAccentContainer else palette.inkSecondary
                                        val displayIcon = meta?.icon?.takeIf { it.isNotBlank() && !it.startsWith("asset:") }
                                            ?: if (isTabDb) "🗂️" else "📄"
                                        ListItem(
                                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                            headlineContent = {
                                                Text(
                                                    text = SkaldaLocaleManager.resolveDisplayTitle(
                                                        meta?.title,
                                                        untitledStr,
                                                        isTabDb,
                                                        untitledDbStr
                                                    ),
                                                    color = rowInk,
                                                    fontWeight = if (isActiveTab) FontWeight.Bold else FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            leadingContent = {
                                                if (isRemote) {
                                                    Icon(
                                                        Icons.Outlined.WifiTethering,
                                                        contentDescription = stringResource(DsR.string.p2p_shared_over_network),
                                                        tint = if (isActiveTab) palette.onAccentContainer else palette.accentText
                                                    )
                                                } else {
                                                    Text(displayIcon)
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
                                                            tint = rowMuted
                                                        )
                                                    }
                                                }
                                            },
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(concentricInnerRadius(28.dp, 12.dp)))
                                                .background(rowBg)
                                                .clickable {
                                                    showTabSwitcherSheet = false
                                                    selectPage(tabId)
                                                }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Translates the default starter page & starter blocks live when the user switches languages,
     * without ever overwriting pages or blocks that the user edited or checked.
     */
    private fun localizeUntouchedStarterContent(db: WorkspaceDatabase, localizedCtx: Context): Boolean {
        val knownDefaultTitles = collectKnownLocalizedStrings(localizedCtx, DsR.string.starter_page_title) + "Getting Started"
        val knownWelcomes = collectKnownLocalizedStrings(localizedCtx, DsR.string.starter_callout_welcome) +
            "Welcome to Skalda for Android (One UI 9 + Android 16)."
        val knownSlashes = collectKnownLocalizedStrings(localizedCtx, DsR.string.starter_todo_slash) +
            "Try typing '/' to insert blocks or open LAN P2P to collaborate with Windows." +
            "Tap any line or type / to add blocks, checklists, code, or stylus sketches." +
            "Нажмите на строку или введите «/», чтобы добавить блоки, задачи, код или набросок стилусом."
        val knownP2ps = collectKnownLocalizedStrings(localizedCtx, DsR.string.starter_todo_p2p)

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
                val isChecked = cb.propsJson.contains("\"checked\":true")
                when {
                    cb.propsJson.contains("\"starter_slot\":\"welcome\"") && knownWelcomes.contains(cb.plainText) -> {
                        val target = localizedCtx.getString(DsR.string.starter_callout_welcome)
                        if (cb.plainText != target) {
                            db.updateBlock(cb.id, content = listOf(RichTextSpan(target)), propsJson = """{"starter_slot":"welcome"}""")
                            updated = true
                        }
                    }
                    cb.propsJson.contains("\"starter_slot\":\"slash\"") && !isChecked && knownSlashes.contains(cb.plainText) -> {
                        val target = localizedCtx.getString(DsR.string.starter_todo_slash)
                        if (cb.plainText != target) {
                            db.updateBlock(cb.id, content = listOf(RichTextSpan(target)), propsJson = """{"starter_slot":"slash","checked":false}""")
                            updated = true
                        }
                    }
                    cb.propsJson.contains("\"starter_slot\":\"p2p\"") && !isChecked && knownP2ps.contains(cb.plainText) -> {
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

    private fun collectKnownLocalizedStrings(base: Context, resId: Int): Set<String> {
        val set = HashSet<String>()
        for (loc in SkaldaLocaleManager.SUPPORTED_LOCALES) {
            val c = SkaldaLocaleManager.wrapContext(base, loc.tag)
            set.add(c.getString(resId))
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


internal fun InkDocument.withoutStaleInkMetadata(): InkDocument =
    if (strokes.isEmpty()) copy(previewAsset = null, previewHash = null, recognizedText = "") else this

internal fun stripStarterSlotProp(propsJson: String): String {
    return runCatching {
        val obj = kotlinx.serialization.json.Json.parseToJsonElement(propsJson) as kotlinx.serialization.json.JsonObject
        kotlinx.serialization.json.JsonObject(obj - "starter_slot").toString()
    }.getOrDefault(propsJson)
}
