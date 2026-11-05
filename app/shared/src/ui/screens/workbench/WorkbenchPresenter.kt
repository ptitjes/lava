package io.github.ptitjes.lava.ui.screens.workbench

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.retained.collectAsRetainedState
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.navigation.NavPosition
import io.github.ptitjes.lava.core.navigation.NavigationHistoryManager
import io.github.ptitjes.lava.core.repository.DocumentRepository
import io.github.ptitjes.lava.core.repository.SearchRepository
import io.github.ptitjes.lava.core.repository.SyncRepository
import io.github.ptitjes.lava.core.repository.TreeRepository
import io.github.ptitjes.lava.core.sync.NetworkDiagnosticsService
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

@AssistedInject
public class WorkbenchPresenter(
    private val treeRepository: TreeRepository,
    private val documentRepository: DocumentRepository,
    private val searchRepository: SearchRepository,
    private val networkDiagnosticsService: NetworkDiagnosticsService,
    @Assisted private val screen: WorkbenchScreen,
) : Presenter<WorkbenchScreen.State> {

    public constructor(
        treeRepository: TreeRepository,
        documentRepository: DocumentRepository,
        searchRepository: SearchRepository,
        syncRepository: SyncRepository,
        screen: WorkbenchScreen,
    ) : this(
        treeRepository = treeRepository,
        documentRepository = documentRepository,
        searchRepository = searchRepository,
        networkDiagnosticsService = object : NetworkDiagnosticsService {
            override val syncState = syncRepository.syncState
            override val peerMetrics = syncRepository.peerMetrics
            override suspend fun forceResync(rootId: String?) = syncRepository.forceResync(rootId ?: "")
            override suspend fun triggerAntiEntropyResync(rootId: String) = syncRepository.forceResync(rootId)
            override suspend fun updatePeerMetrics(peerId: String, metrics: io.github.ptitjes.lava.core.repository.PeerMetricsState) = syncRepository.updatePeerMetrics(peerId, metrics)
            override suspend fun removePeerMetrics(peerId: String) {}
            override suspend fun updateChannelMetrics(channelMetrics: List<io.github.ptitjes.lava.core.repository.ChannelSyncMetricsState>) = syncRepository.updateChannelMetrics(channelMetrics)
        },
        screen = screen,
    )

    @CircuitInject(WorkbenchScreen::class, AppScope::class)
    @AssistedFactory
    public fun interface Factory {
        public fun create(
            screen: WorkbenchScreen,
        ): WorkbenchPresenter
    }

    public val historyManager: NavigationHistoryManager = NavigationHistoryManager()

    @Composable
    override fun present(): WorkbenchScreen.State {
        val scope = rememberStableCoroutineScope()
        val history = retain {
            historyManager.apply {
                if (screen.initialRootId != null && screen.initialDocId != null) {
                    recordNavigation(
                        NavPosition(
                            rootId = screen.initialRootId,
                            docId = screen.initialDocId,
                        )
                    )
                }
            }
        }

        var historyVersion by retain { mutableStateOf(0) }
        var activeRootId by retain { mutableStateOf(screen.initialRootId) }
        var activeDocId by retain { mutableStateOf(screen.initialDocId) }
        var activeHeading by retain { mutableStateOf<String?>(null) }

        var activeActivity by retain { mutableStateOf(ActivityItem.EXPLORER) }
        var isSidebarVisible by retain { mutableStateOf(true) }
        var sidebarWidthDp by retain { mutableStateOf(240f) }
        var isInspectorVisible by retain { mutableStateOf(false) }
        var activeInspectorTab by retain { mutableStateOf(InspectorTab.METADATA) }
        var inspectorWidthDp by retain { mutableStateOf(280f) }
        var isQuickSwitcherOpen by retain { mutableStateOf(false) }
        var isDiagnosticsDrawerOpen by retain { mutableStateOf(false) }
        var activeShareRootId by retain { mutableStateOf<String?>(null) }
        var expandedSections by retain {
            mutableStateOf(
                setOf(
                    InspectorSection.INCOMING_BACKLINKS,
                    InspectorSection.OUTGOING_REFERENCES,
                    InspectorSection.SEMANTIC_ASSERTIONS,
                )
            )
        }
        var cursorPosition by retain { mutableStateOf<CursorPosition?>(null) }
        var wordCount by retain { mutableStateOf(0) }
        var statusText by retain { mutableStateOf("Ready") }

        // Reactive repository data
        val roots by treeRepository.roots.collectAsRetainedState(initial = emptyList())

        // Idempotent default workspace bootstrapping
        LaunchedEffect(roots) {
            if (roots.isEmpty()) {
                treeRepository.createRoot("MainWorkspace", rootId = "MainWorkspace")
                treeRepository.refreshRoots()
                treeRepository.createDocRef(
                    rootId = "MainWorkspace",
                    docId = "Welcome.md",
                    name = "Welcome.md",
                )
                documentRepository.insertText(
                    rootId = "MainWorkspace",
                    docId = "Welcome.md",
                    offset = 0,
                    text = "# Welcome to Lava\n\nLava is a local-first, peer-to-peer collaborative workspace.",
                )
            }
        }

        val activeDocState by remember(activeRootId, activeDocId) {
            val root = activeRootId
            val doc = activeDocId
            if (root != null && doc != null) {
                documentRepository.observeDocument(root, doc)
            } else {
                flowOf(null)
            }
        }.collectAsRetainedState(initial = null)

        val syncState by networkDiagnosticsService.syncState.collectAsRetainedState(initial = null)

        // Breadcrumbs calculation
        val breadcrumbSegments = remember(activeRootId, activeDocId, activeHeading, roots, activeDocState) {
            val segments = mutableListOf<BreadcrumbSegment>()
            val currentRoot = activeRootId
            if (currentRoot != null) {
                val rootItem = roots.firstOrNull { it.rootId == currentRoot }
                val rootTitle = rootItem?.name ?: currentRoot
                val rootSiblings = roots.map { r ->
                    BreadcrumbSibling(
                        id = r.rootId,
                        title = r.name,
                        rootId = r.rootId,
                        isSelected = r.rootId == currentRoot,
                    )
                }
                segments.add(
                    BreadcrumbSegment(
                        id = currentRoot,
                        title = rootTitle,
                        kind = BreadcrumbKind.ROOT,
                        rootId = currentRoot,
                        siblings = rootSiblings,
                    )
                )

                val currentDoc = activeDocId
                if (currentDoc != null) {
                    val docTitle = activeDocState?.title?.ifBlank { currentDoc } ?: currentDoc
                    segments.add(
                        BreadcrumbSegment(
                            id = currentDoc,
                            title = docTitle,
                            kind = BreadcrumbKind.DOCUMENT,
                            rootId = currentRoot,
                            docId = currentDoc,
                        )
                    )

                    val heading = activeHeading
                    if (!heading.isNullOrBlank()) {
                        segments.add(
                            BreadcrumbSegment(
                                id = "$currentDoc#$heading",
                                title = heading,
                                kind = BreadcrumbKind.HEADING,
                                rootId = currentRoot,
                                docId = currentDoc,
                                fragment = heading,
                            )
                        )
                    }
                }
            }
            segments
        }

        // Secondary Inspector data
        val currentDocId = activeDocId
        val incomingBacklinks by remember(currentDocId) {
            if (currentDocId != null) {
                searchRepository.observeIncomingBacklinkGroups(currentDocId, emptyList())
            } else {
                flowOf(emptyList())
            }
        }.collectAsRetainedState(initial = emptyList())

        val outgoingReferences by remember(currentDocId, activeDocState?.text) {
            val text = activeDocState?.text
            if (currentDocId != null && text != null) {
                searchRepository.observeOutgoingReferences(currentDocId, text)
            } else {
                flowOf(emptyList())
            }
        }.collectAsRetainedState(initial = emptyList())

        val semanticAssertions by remember(currentDocId) {
            if (currentDocId != null) {
                searchRepository.observeSemanticAssertionGroups(currentDocId, emptyList())
            } else {
                flowOf(emptyList())
            }
        }.collectAsRetainedState(initial = emptyList())

        val unlinkedMentions by remember(currentDocId, activeDocState?.title) {
            val title = activeDocState?.title
            if (currentDocId != null && title != null) {
                searchRepository.observeUnlinkedMentions(currentDocId, title, emptyList())
            } else {
                flowOf(emptyList())
            }
        }.collectAsRetainedState(initial = emptyList())

        val activeDocumentTitle = activeDocState?.title?.ifBlank { activeDocId ?: "Untitled" } ?: (activeDocId ?: "Untitled")

        @Suppress("UNUSED_VARIABLE")
        val v = historyVersion
        val canGoBack = history.canGoBack
        val canGoForward = history.canGoForward

        return WorkbenchScreen.State(
            activeRootId = activeRootId,
            activeDocId = activeDocId,
            activeDocumentTitle = activeDocumentTitle,
            activeHeading = activeHeading,
            breadcrumbSegments = breadcrumbSegments,
            canGoBack = canGoBack,
            canGoForward = canGoForward,
            activeActivity = activeActivity,
            isSidebarVisible = isSidebarVisible,
            sidebarWidthDp = sidebarWidthDp,
            isInspectorVisible = isInspectorVisible,
            activeInspectorTab = activeInspectorTab,
            inspectorWidthDp = inspectorWidthDp,
            isQuickSwitcherOpen = isQuickSwitcherOpen,
            isDiagnosticsDrawerOpen = isDiagnosticsDrawerOpen,
            activeShareRootId = activeShareRootId,
            syncStatus = if (syncState?.isConnected == true) SyncStatus.SYNCED else SyncStatus.OFFLINE,
            networkTopology = syncState?.transportMode?.name ?: "P2P Mesh",
            collaboratorCount = syncState?.connectedPeerCount ?: 1,
            lamportEpoch = activeDocState?.lamportClock ?: 0L,
            cursorPosition = cursorPosition,
            wordCount = wordCount,
            statusText = statusText,
            incomingBacklinks = incomingBacklinks,
            outgoingReferences = outgoingReferences,
            semanticAssertions = semanticAssertions,
            unlinkedMentions = unlinkedMentions,
            expandedInspectorSections = expandedSections,
            eventSink = { event ->
                when (event) {
                    is WorkbenchScreen.Event.NavigateTo -> {
                        val target = event.screen
                        if (target is DocumentEditorScreen) {
                            activeRootId = target.rootId
                            activeDocId = target.docId
                            history.recordNavigation(NavPosition(rootId = target.rootId, docId = target.docId))
                            historyVersion++
                        }
                    }
                    is WorkbenchScreen.Event.SelectDocument -> {
                        activeRootId = event.rootId
                        activeDocId = event.docId
                        history.recordNavigation(NavPosition(rootId = event.rootId, docId = event.docId, headingFragment = event.initialFragment))
                        historyVersion++
                    }
                    is WorkbenchScreen.Event.NavigateBack -> {
                        val pos = history.goBack()
                        if (pos != null) {
                            activeRootId = pos.rootId
                            activeDocId = pos.docId
                            activeHeading = pos.headingFragment
                        }
                        historyVersion++
                    }
                    is WorkbenchScreen.Event.NavigateForward -> {
                        val pos = history.goForward()
                        if (pos != null) {
                            activeRootId = pos.rootId
                            activeDocId = pos.docId
                            activeHeading = pos.headingFragment
                        }
                        historyVersion++
                    }
                    is WorkbenchScreen.Event.RecordNavPosition -> {
                        history.recordNavigation(event.position)
                        historyVersion++
                    }
                    is WorkbenchScreen.Event.SelectBreadcrumbSibling -> {
                        activeRootId = event.sibling.rootId
                        if (event.sibling.docId != null) {
                            activeDocId = event.sibling.docId
                            history.recordNavigation(NavPosition(rootId = event.sibling.rootId, docId = event.sibling.docId))
                        }
                        historyVersion++
                    }
                    is WorkbenchScreen.Event.NavigateToBreadcrumb -> {
                        if (event.segment.rootId != null) {
                            activeRootId = event.segment.rootId
                        }
                        if (event.segment.docId != null) {
                            activeDocId = event.segment.docId
                        }
                        activeHeading = event.segment.fragment
                    }
                    is WorkbenchScreen.Event.UpdateActiveHeading -> {
                        activeHeading = event.heading
                    }
                    is WorkbenchScreen.Event.CopyCanonicalUrl -> {}
                    is WorkbenchScreen.Event.CopyPathAlias -> {}
                    is WorkbenchScreen.Event.SelectActivity -> {
                        if (activeActivity == event.activity && isSidebarVisible) {
                            isSidebarVisible = false
                        } else {
                            activeActivity = event.activity
                            isSidebarVisible = true
                        }
                    }
                    is WorkbenchScreen.Event.ToggleSidebar -> {
                        isSidebarVisible = !isSidebarVisible
                    }
                    is WorkbenchScreen.Event.SetSidebarWidth -> {
                        sidebarWidthDp = event.widthDp.coerceIn(160f, 600f)
                    }
                    is WorkbenchScreen.Event.ToggleInspector -> {
                        isInspectorVisible = !isInspectorVisible
                    }
                    is WorkbenchScreen.Event.SelectInspectorTab -> {
                        activeInspectorTab = event.tab
                        isInspectorVisible = true
                    }
                    is WorkbenchScreen.Event.ToggleInspectorSection -> {
                        expandedSections = if (event.section in expandedSections) {
                            expandedSections - event.section
                        } else {
                            expandedSections + event.section
                        }
                    }
                    is WorkbenchScreen.Event.SetInspectorWidth -> {
                        inspectorWidthDp = event.widthDp.coerceIn(200f, 600f)
                    }
                    is WorkbenchScreen.Event.TriggerQuickSwitcher -> {
                        isQuickSwitcherOpen = true
                    }
                    is WorkbenchScreen.Event.DismissQuickSwitcher -> {
                        isQuickSwitcherOpen = false
                    }
                    is WorkbenchScreen.Event.ToggleDiagnosticsDrawer -> {
                        isDiagnosticsDrawerOpen = !isDiagnosticsDrawerOpen
                    }
                    is WorkbenchScreen.Event.SetDiagnosticsDrawerOpen -> {
                        isDiagnosticsDrawerOpen = event.isOpen
                    }
                    is WorkbenchScreen.Event.OpenShareRoot -> {
                        scope.launch {
                            treeRepository.setRootShared(event.rootId, true)
                        }
                        activeShareRootId = event.rootId
                    }
                    is WorkbenchScreen.Event.DismissShareRoot -> {
                        activeShareRootId = null
                    }
                    is WorkbenchScreen.Event.UpdateCursorPosition -> {
                        cursorPosition = event.position
                    }
                    is WorkbenchScreen.Event.UpdateWordCount -> {
                        wordCount = event.count
                    }
                }
            },
        )
    }
}
