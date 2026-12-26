package io.github.ptitjes.lava.ui.workbench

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
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.editor.model.EditorSelection
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.isDefaultPersonal
import io.github.ptitjes.lava.core.foundation.toDocId
import io.github.ptitjes.lava.core.foundation.toDocTypeId
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.settings.SettingsScope
import io.github.ptitjes.lava.core.settings.SettingsStore
import io.github.ptitjes.lava.core.settings.UserProfileSettings
import io.github.ptitjes.lava.core.sync.NetworkDiagnosticsService
import io.github.ptitjes.lava.core.sync.NetworkTransportMode
import io.github.ptitjes.lava.core.sync.SyncCoordinator
import io.github.ptitjes.lava.core.text.TextRope
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.tree.TreeChangeEvent
import io.github.ptitjes.lava.core.tree.TreeNodeItemState
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.core.tree.navigation.NavigationHistoryManager
import io.github.ptitjes.lava.core.tree.projection.SearchQueryService
import io.github.ptitjes.lava.ui.contracts.ActivityItem
import io.github.ptitjes.lava.ui.contracts.CollaboratorPresenceStateProducer
import io.github.ptitjes.lava.ui.contracts.CursorPosition
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen
import io.github.ptitjes.lava.ui.contracts.DocumentModeRegistry
import io.github.ptitjes.lava.ui.contracts.DocumentOutlineRegistry
import io.github.ptitjes.lava.ui.contracts.DocumentStageRegistry
import io.github.ptitjes.lava.ui.contracts.EditorTab
import io.github.ptitjes.lava.ui.contracts.InMemoryWorkbenchWindowCoordinator
import io.github.ptitjes.lava.ui.contracts.PersonaAnomalyBannerItem
import io.github.ptitjes.lava.ui.contracts.SecondaryInspectorEvent
import io.github.ptitjes.lava.ui.contracts.WorkbenchOverlay
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.contracts.WorkbenchWindowCoordinator
import io.github.ptitjes.lava.ui.contracts.allLeaves
import io.github.ptitjes.lava.ui.contracts.allTabs
import io.github.ptitjes.lava.ui.contracts.findLeaf
import io.github.ptitjes.lava.ui.contracts.findLeafContainingTab
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

@Suppress("LargeClass")
public class WorkbenchPresenter(
    private val treeStore: TreeStore,
    private val documentStore: DocumentStore,
    private val networkDiagnosticsService: NetworkDiagnosticsService,
    private val secondaryInspectorPresenter: SecondaryInspectorPresenter,
    private val breadcrumbProducer: BreadcrumbStateProducer,
    private val defaultBootstrapper: DefaultWorkbenchBootstrapper,
    private val identityStore: IdentityStore? = null,
    private val settingsStore: SettingsStore? = null,
    private val coordinator: WorkbenchWindowCoordinator,
    private val stageRegistry: DocumentStageRegistry = DocumentStageRegistry(),
    private val modeRegistry: DocumentModeRegistry = DocumentModeRegistry(),
    private val screen: WorkbenchScreen,
) : Presenter<WorkbenchScreen.State> {

    @AssistedInject
    public constructor(
        @Assisted screen: WorkbenchScreen,
        treeStore: TreeStore,
        documentStore: DocumentStore,
        networkDiagnosticsService: NetworkDiagnosticsService,
        secondaryInspectorPresenter: SecondaryInspectorPresenter,
        breadcrumbProducer: BreadcrumbStateProducer,
        defaultBootstrapper: DefaultWorkbenchBootstrapper,
        identityStore: IdentityStore,
        settingsStore: SettingsStore,
        coordinator: WorkbenchWindowCoordinator,
        stageRegistry: DocumentStageRegistry,
        modeRegistry: DocumentModeRegistry,
    ) : this(
        treeStore,
        documentStore,
        networkDiagnosticsService,
        secondaryInspectorPresenter,
        breadcrumbProducer,
        defaultBootstrapper,
        identityStore,
        settingsStore,
        coordinator,
        stageRegistry,
        modeRegistry,
        screen,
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
        val navHistory =
            rememberNavigationHistoryState(
                historyManager = historyManager,
                initialRootId = screen.initialRootId,
                initialDocId = screen.initialDocId,
            )

        var activeActivity by retain { mutableStateOf(ActivityItem.EXPLORER) }
        var isSidebarVisible by retain { mutableStateOf(true) }
        var sidebarWidthDp by retain { mutableStateOf(240f) }
        var isInspectorVisible by retain { mutableStateOf(false) }
        var inspectorWidthDp by retain { mutableStateOf(280f) }
        var overlay by retain { mutableStateOf<WorkbenchOverlay?>(null) }
        var cursorPosition by retain { mutableStateOf<CursorPosition?>(null) }
        var wordCount by retain { mutableStateOf(0) }
        var statusText by retain { mutableStateOf("Ready") }
        var isUsageTourPromptVisible by retain { mutableStateOf(false) }
        var isUsageTourPromptDismissed by retain { mutableStateOf(false) }
        var isUsageTourActive by retain { mutableStateOf(false) }

        // Reactive repository data
        val roots by treeStore.roots.collectAsRetainedState(initial = emptyList())
        var hasBootstrapped by retain { mutableStateOf(false) }

        LaunchedEffect(treeStore) {
            observeDeletedDocuments(treeStore, coordinator, navHistory)
        }

        // Default workspace bootstrapping
        LaunchedEffect(roots) {
            if (!hasBootstrapped) {
                hasBootstrapped = true
                if (navHistory.activeDocId == null && screen.initialDocId == null) {
                    val coords =
                        defaultBootstrapper.bootstrapIfNeeded(
                            activeRootId = navHistory.activeRootId,
                            activeDocId = navHistory.activeDocId,
                        )
                    if (coords != null) {
                        navHistory.recordNavigation(coords.rootId, coords.docId)
                    }
                }
                if (screen.showUsageTourPrompt && !isUsageTourPromptDismissed) {
                    isUsageTourPromptVisible = true
                }
            }
        }

        val activeDocState by
            remember(navHistory.activeRootId, navHistory.activeDocId) {
                    val root = navHistory.activeRootId
                    val doc = navHistory.activeDocId
                    if (!root.isNullOrBlank() && !doc.isNullOrBlank()) {
                        documentStore.observeDocument(doc.toDocId(), root.toRootId())
                    } else {
                        flowOf(null)
                    }
                }
                .collectAsRetainedState(initial = null)

        val syncState by
            networkDiagnosticsService.syncState.collectAsRetainedState(
                initial = networkDiagnosticsService.syncState.value,
            )
        val userProfileSlice =
            remember(settingsStore) {
                settingsStore?.slice(UserProfileSettings.Key, SettingsScope.User)
            }
        val userProfile by
            remember(userProfileSlice) {
                    userProfileSlice?.state ?: flowOf(UserProfileSettings())
                }
                .collectAsRetainedState(
                    initial = userProfileSlice?.state?.value ?: UserProfileSettings(),
                )
        val localUsername = userProfile.displayName.trim()
        val rawAnomalies by
            remember(identityStore) { identityStore?.personaAnomalies ?: flowOf(emptyList()) }
                .collectAsRetainedState(initial = emptyList())
        val personaAnomalies =
            remember(rawAnomalies) {
                rawAnomalies.map { record ->
                    PersonaAnomalyBannerItem(
                        id = record.id,
                        kind = record.kind,
                        deviceDidKey = record.deviceDidKey,
                        proposerDidKey = record.proposerDidKey,
                        statementHashHex = record.statementHashHex,
                        secondStatementHashHex = record.secondStatementHashHex,
                        detectedAtMillis = record.detectedAtMillis,
                    )
                }
            }

        val activeTreeNodes by
            remember(navHistory.activeRootId) {
                    val root = navHistory.activeRootId
                    if (!root.isNullOrBlank()) {
                        treeStore.observeTree(root.toRootId())
                    } else {
                        flowOf(emptyList())
                    }
                }
                .collectAsRetainedState(initial = emptyList())

        val activeTreeDocName =
            remember(activeTreeNodes, navHistory.activeDocId) {
                activeTreeNodes
                    .filterIsInstance<TreeNodeItemState.DocRef>()
                    .firstOrNull { it.docId.value == navHistory.activeDocId }
                    ?.name
                    ?: activeTreeNodes
                        .filterIsInstance<TreeNodeItemState.DocAlias>()
                        .firstOrNull { it.docId.value == navHistory.activeDocId }
                        ?.name
            }

        val activeDocumentTitle =
            activeDocState?.title?.takeIf {
                it.isNotBlank() && it != navHistory.activeDocId
            }
                ?: activeTreeDocName
                ?: activeDocState?.title?.ifBlank { null }
                ?: (navHistory.activeDocId ?: "")

        val activeEditorMode by
            remember(navHistory.activeDocId, modeRegistry) {
                    val docId = navHistory.activeDocId
                    if (docId != null) {
                        modeRegistry.observeMode(docId.toDocId())
                    } else {
                        flowOf(EditorMode.Edit)
                    }
                }
                .collectAsRetainedState(initial = EditorMode.Edit)

        // Secondary Inspector data
        val inspectorState =
            secondaryInspectorPresenter(
                currentDocId = navHistory.activeDocId,
                currentDocTitle = activeDocState?.title,
                currentDocText = activeDocState?.text,
                isInspectorVisible = isInspectorVisible,
                isPresenceActive = navHistory.activeDocId != null,
            )
        val effectiveActiveHeading =
            inspectorState.activeTocEntry?.title ?: navHistory.activeHeading

        // Breadcrumbs calculation
        val breadcrumbSegments =
            breadcrumbProducer(
                activeRootId = navHistory.activeRootId,
                activeDocId = navHistory.activeDocId,
                activeDocumentTitle = activeDocumentTitle,
                activeHeading = effectiveActiveHeading,
            )

        val windowGeometry by coordinator.geometry.collectAsRetainedState()
        val openTabs =
            resolveOpenTabs(
                rawTabs =
                    windowGeometry.rootPane.allTabs() +
                        windowGeometry.detachedWindows.flatMap { it.rootPane.allTabs() },
                treeStore = treeStore,
                activeRootId = navHistory.activeRootId,
                activeDocId = navHistory.activeDocId,
                activeTreeDocName = activeTreeDocName,
                activeDocTypeId = activeDocState?.docTypeId?.value,
            )
        val activeTabId =
            windowGeometry.activeLeafId?.let {
                windowGeometry.rootPane.findLeaf(it)?.activeTabId
            }
        val activeDocTypeId =
            resolveActiveDocTypeId(
                activeDocTypeId = activeDocState?.docTypeId?.value,
                activeRootId = navHistory.activeRootId,
                activeDocId = navHistory.activeDocId,
                treeStore = treeStore,
            )
        val openDocumentCount =
            if (openTabs.isNotEmpty()) openTabs.size
            else (if (navHistory.activeDocId != null) 1 else 0)

        val openDocIds =
            remember(openTabs, navHistory.activeDocId) {
                (openTabs.map { it.docId } +
                        listOfNotNull(
                            navHistory.activeDocId?.takeIf { it.isNotBlank() }?.toDocId(),
                        ))
                    .distinct()
            }
        var loadedPreviews by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
        val previewTracker = remember { ActivePreviewTracker() }
        LaunchedEffect(openDocIds) {
            val next = LinkedHashMap<String, String>()
            for (docId in openDocIds) {
                val text = runSuspendCatching { documentStore.readDocumentText(docId) }.getOrNull()
                if (!text.isNullOrBlank()) {
                    next[docId.value] = text
                }
            }
            if (loadedPreviews != next) {
                loadedPreviews = next
            }
        }
        LaunchedEffect(navHistory.activeDocId, activeDocState?.lamportClock, activeDocState?.text) {
            val activeId = navHistory.activeDocId?.takeIf { it.isNotBlank() }
            val previousDocId = previewTracker.activeDocId
            val isSameActiveDoc = activeId != null && previousDocId == activeId
            if (!isSameActiveDoc) {
                val pendingPrev = previewTracker.pendingDocId
                previewTracker.pendingDocId = null
                previewTracker.activeDocId = activeId
                if (pendingPrev != null && pendingPrev.value != activeId) {
                    val prevText = runSuspendCatching {
                        documentStore.readDocumentText(pendingPrev)
                    }
                        .getOrNull()
                    if (prevText != null) {
                        loadedPreviews =
                            updatePreviewEntry(loadedPreviews, pendingPrev.value, prevText)
                    }
                }
            }
            if (activeId == null) return@LaunchedEffect
            val state = activeDocState ?: return@LaunchedEffect
            if (state.docId.value != activeId) return@LaunchedEffect
            if (isSameActiveDoc) {
                previewTracker.pendingDocId = activeId.toDocId()
                delay(ACTIVE_DOC_PREVIEW_DEBOUNCE_MS)
            }
            val text =
                runSuspendCatching { documentStore.readDocumentText(activeId.toDocId()) }
                    .getOrNull() ?: return@LaunchedEffect
            previewTracker.pendingDocId = null
            loadedPreviews = updatePreviewEntry(loadedPreviews, activeId, text)
        }
        val tabContentPreviews = loadedPreviews

        return WorkbenchScreen.State(
            activeRootId = navHistory.activeRootId,
            activeDocId = navHistory.activeDocId,
            activeDocTypeId = activeDocTypeId,
            activeEditorMode = activeEditorMode,
            activeDocumentTitle = activeDocumentTitle,
            openDocumentCount = openDocumentCount,
            openTabs = openTabs,
            activeTabId = activeTabId,
            tabContentPreviews = tabContentPreviews,
            stageAdapters = stageRegistry.all,
            activeHeading = effectiveActiveHeading,
            breadcrumbSegments = breadcrumbSegments,
            canGoBack = navHistory.canGoBack,
            canGoForward = navHistory.canGoForward,
            activeActivity = activeActivity,
            isSidebarVisible = isSidebarVisible,
            sidebarWidthDp = sidebarWidthDp,
            isInspectorVisible = isInspectorVisible,
            inspectorWidthDp = inspectorWidthDp,
            overlay = overlay,
            syncStatus = resolveSyncStatus(syncState),
            localUsername = localUsername,
            networkTopology =
                when (syncState.transportMode) {
                    NetworkTransportMode.DirectP2P -> "Direct P2P Mesh"
                    NetworkTransportMode.Relay -> "Relay Fallback"
                    NetworkTransportMode.Offline -> "Offline"
                },
            collaboratorCount =
                maxOf(syncState.connectedPeerCount, inspectorState.collaborators.size),
            lamportEpoch = activeDocState?.lamportClock ?: 0L,
            cursorPosition = cursorPosition,
            wordCount = wordCount,
            statusText = statusText,
            inspectorState = inspectorState,
            isUsageTourPromptVisible = isUsageTourPromptVisible,
            isUsageTourActive = isUsageTourActive,
            personaAnomalies = personaAnomalies,
            eventSink = { event ->
                when (event) {
                    is WorkbenchScreen.Event.NavigateTo -> {
                        val target = event.screen
                        if (target is DocumentEditorScreen) {
                            if (target.rootId.value.isBlank() || target.docId.value.isBlank()) {
                                navHistory.clearActiveDocument()
                            } else {
                                navHistory.recordNavigation(
                                    rootId = target.rootId.value,
                                    docId = target.docId.value,
                                )
                            }
                        }
                    }
                    is WorkbenchScreen.Event.SelectDocument -> {
                        val rootId = event.rootId
                        val docId = event.docId
                        if (rootId != null && docId != null) {
                            navHistory.recordNavigation(
                                rootId = rootId,
                                docId = docId,
                                headingFragment = event.initialFragment,
                            )
                            val targetTab = openTabs.firstOrNull {
                                it.rootId.value == rootId && it.docId.value == docId
                            }
                            if (targetTab != null) {
                                val targetLeafId =
                                    windowGeometry.rootPane.findLeafContainingTab(targetTab.id)?.id
                                if (targetLeafId != null) {
                                    coordinator.selectTab(targetTab.id, targetLeafId)
                                }
                            } else {
                                val resolvedTitle =
                                    treeStore
                                        .peekDocumentTitle(rootId.toRootId(), docId.toDocId())
                                        .ifBlank { docId }
                                val resolvedDocTypeId =
                                    treeStore
                                        .peekDocumentTypeId(rootId.toRootId(), docId.toDocId())
                                        ?.value
                                coordinator.openTab(
                                    rootId = rootId.toRootId(),
                                    docId = docId.toDocId(),
                                    title = resolvedTitle,
                                    docTypeId = resolvedDocTypeId,
                                )
                            }
                        } else if (docId == null) {
                            navHistory.clearActiveDocument()
                        }
                    }
                    is WorkbenchScreen.Event.NavigateBack -> {
                        navHistory.goBack()
                    }
                    is WorkbenchScreen.Event.NavigateForward -> {
                        navHistory.goForward()
                    }
                    is WorkbenchScreen.Event.RecordNavPosition -> {
                        navHistory.recordNavPosition(event.position)
                    }
                    is WorkbenchScreen.Event.SelectBreadcrumbSibling -> {
                        val siblingDocId = event.sibling.docId
                        if (siblingDocId != null) {
                            navHistory.recordNavigation(
                                rootId = event.sibling.rootId,
                                docId = siblingDocId,
                            )
                        } else {
                            navHistory.recordNavigation(
                                rootId = event.sibling.rootId,
                                docId = navHistory.activeDocId ?: "",
                            )
                        }
                    }
                    is WorkbenchScreen.Event.NavigateToBreadcrumb -> {
                        val segmentRootId = event.segment.rootId
                        val segmentDocId = event.segment.docId
                        if (segmentDocId != null && segmentRootId != null) {
                            navHistory.recordNavigation(
                                rootId = segmentRootId,
                                docId = segmentDocId,
                                headingFragment = event.segment.fragment,
                            )
                        } else if (segmentRootId != null) {
                            navHistory.recordNavigation(
                                rootId = segmentRootId,
                                docId = navHistory.activeDocId ?: "",
                                headingFragment = event.segment.fragment,
                            )
                        } else if (event.segment.fragment != null) {
                            navHistory.updateActiveHeading(event.segment.fragment)
                        }
                    }
                    is WorkbenchScreen.Event.UpdateActiveHeading -> {
                        navHistory.updateActiveHeading(event.heading)
                    }
                    is WorkbenchScreen.Event.RevealHeading -> {
                        inspectorState.eventSink(
                            SecondaryInspectorEvent.RevealHeading(event.blockId),
                        )
                        val targetTitle =
                            inspectorState.toc.firstOrNull { it.blockId == event.blockId }?.title
                        if (targetTitle != null) {
                            navHistory.updateActiveHeading(targetTitle)
                        }
                    }
                    is WorkbenchScreen.Event.SetEditorMode -> {
                        val docId = navHistory.activeDocId?.toDocId()
                        if (docId != null) {
                            modeRegistry.setMode(docId, event.mode)
                        }
                    }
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
                        inspectorState.eventSink(
                            SecondaryInspectorEvent.SelectTab(event.tab),
                        )
                        isInspectorVisible = true
                    }
                    is WorkbenchScreen.Event.ToggleInspectorSection -> {
                        inspectorState.eventSink(
                            SecondaryInspectorEvent.ToggleSection(event.section),
                        )
                    }
                    is WorkbenchScreen.Event.SetInspectorWidth -> {
                        inspectorWidthDp = event.widthDp.coerceIn(200f, 600f)
                    }
                    is WorkbenchScreen.Event.TriggerQuickSwitcher -> {
                        overlay = WorkbenchOverlay.QuickSwitcher
                    }
                    is WorkbenchScreen.Event.DismissQuickSwitcher -> {
                        if (overlay is WorkbenchOverlay.QuickSwitcher) {
                            overlay = null
                        }
                    }
                    is WorkbenchScreen.Event.ToggleDiagnosticsDrawer -> {
                        overlay =
                            if (overlay is WorkbenchOverlay.DiagnosticsDrawer) {
                                null
                            } else {
                                WorkbenchOverlay.DiagnosticsDrawer
                            }
                    }
                    is WorkbenchScreen.Event.SetDiagnosticsDrawerOpen -> {
                        overlay =
                            if (event.isOpen) {
                                WorkbenchOverlay.DiagnosticsDrawer
                            } else if (overlay is WorkbenchOverlay.DiagnosticsDrawer) {
                                null
                            } else {
                                overlay
                            }
                    }
                    is WorkbenchScreen.Event.OpenShareRoot -> {
                        val rootId = event.rootId.toRootId()
                        if (!rootId.isDefaultPersonal()) {
                            scope.launch {
                                treeStore.setRootShared(rootId, true)
                            }
                            overlay = WorkbenchOverlay.ShareRoot(event.rootId)
                        }
                    }
                    is WorkbenchScreen.Event.DismissShareRoot -> {
                        if (overlay is WorkbenchOverlay.ShareRoot) {
                            overlay = null
                        }
                    }
                    is WorkbenchScreen.Event.OpenSettings -> {
                        overlay = WorkbenchOverlay.Settings
                    }
                    is WorkbenchScreen.Event.OpenDeviceManagement -> {
                        overlay = WorkbenchOverlay.DeviceManagement
                    }
                    is WorkbenchScreen.Event.AcknowledgePersonaAnomaly -> {
                        scope.launch {
                            identityStore?.acknowledgePersonaAnomaly(event.anomalyId)
                        }
                    }
                    is WorkbenchScreen.Event.ShowOverlay -> {
                        overlay = event.overlay
                    }
                    is WorkbenchScreen.Event.DismissOverlay -> {
                        overlay = null
                    }
                    is WorkbenchScreen.Event.UpdateCursorPosition -> {
                        cursorPosition = event.position
                    }
                    is WorkbenchScreen.Event.UpdateWordCount -> {
                        wordCount = event.count
                    }
                    is WorkbenchScreen.Event.StartUsageTour -> {
                        isUsageTourPromptVisible = false
                        isUsageTourPromptDismissed = true
                        isUsageTourActive = true
                    }
                    is WorkbenchScreen.Event.SkipUsageTour -> {
                        isUsageTourPromptVisible = false
                        isUsageTourPromptDismissed = true
                        isUsageTourActive = false
                    }
                    is WorkbenchScreen.Event.CloseTab -> {
                        coordinator.closeTab(event.tabId)
                        val nextActive =
                            coordinator.geometry.value.activeLeafId?.let {
                                coordinator.geometry.value.rootPane.findLeaf(it)?.activeTab
                            }
                        if (nextActive != null) {
                            navHistory.recordNavigation(
                                rootId = nextActive.rootId.value,
                                docId = nextActive.docId.value,
                            )
                        } else if (openTabs.size <= 1) {
                            navHistory.clearActiveDocument()
                        }
                    }
                    is WorkbenchScreen.Event.PinTab -> {
                        val geom = coordinator.geometry.value
                        val inMain = geom.rootPane.allTabs().any { it.id == event.tabId }
                        val detachedWindow =
                            if (!inMain) {
                                geom.detachedWindows.firstOrNull { win ->
                                    win.rootPane.allTabs().any { it.id == event.tabId }
                                }
                            } else null
                        when {
                            inMain -> coordinator.pinTab(event.tabId)
                            detachedWindow != null ->
                                coordinator.pinTab(event.tabId, windowId = detachedWindow.id)
                            else -> {
                                val activeRoot = navHistory.activeRootId
                                val activeDoc = navHistory.activeDocId
                                if (activeRoot != null && activeDoc != null) {
                                    val resolvedTitle =
                                        treeStore
                                            .peekDocumentTitle(
                                                activeRoot.toRootId(),
                                                activeDoc.toDocId(),
                                            )
                                            .takeIf { it.isNotBlank() && it != activeDoc }
                                            ?: activeDocumentTitle.ifBlank { activeDoc }
                                    val resolvedDocTypeId =
                                        treeStore
                                            .peekDocumentTypeId(
                                                activeRoot.toRootId(),
                                                activeDoc.toDocId(),
                                            )
                                            ?.value ?: activeDocState?.docTypeId?.value
                                    coordinator.openTab(
                                        rootId = activeRoot.toRootId(),
                                        docId = activeDoc.toDocId(),
                                        title = resolvedTitle,
                                        isPinned = true,
                                        docTypeId = resolvedDocTypeId,
                                    )
                                }
                            }
                        }
                    }
                    is WorkbenchScreen.Event.UnpinTab -> {
                        val geom = coordinator.geometry.value
                        val detachedWindow =
                            geom.detachedWindows.firstOrNull { win ->
                                win.rootPane.allTabs().any { it.id == event.tabId }
                            }
                        if (detachedWindow != null) {
                            coordinator.unpinTab(event.tabId, windowId = detachedWindow.id)
                        } else {
                            coordinator.unpinTab(event.tabId)
                        }
                    }
                    is WorkbenchScreen.Event.CloseOtherTabs -> {
                        coordinator.closeOtherTabs(event.keepTabId)
                    }
                    is WorkbenchScreen.Event.CloseAllTabs -> {
                        coordinator.closeAllTabs()
                        navHistory.clearActiveDocument()
                    }
                    is WorkbenchScreen.Event.CreateNewDocument -> {
                        scope.launch {
                            val rootId =
                                navHistory.activeRootId?.takeIf { it.isNotBlank() }?.toRootId()
                                    ?: treeStore.roots.value.firstOrNull()?.rootId
                                    ?: treeStore
                                        .createRoot("Personal", rootId = RootId.DEFAULT_PERSONAL)
                                        .rootId
                            val docId = DocId.random()
                            val title = "Untitled"
                            val newDoc =
                                treeStore.createDocRef(
                                    rootId = rootId,
                                    docId = docId,
                                    name = title,
                                    docTypeId = DocTypeIds.Text,
                                )
                            coordinator.openTab(
                                rootId = rootId,
                                docId = newDoc.docId,
                                title = title,
                                docTypeId = DocTypeIds.Text.value,
                            )
                            navHistory.recordNavigation(
                                rootId = rootId.value,
                                docId = newDoc.docId.value,
                            )
                        }
                    }
                    is WorkbenchScreen.Event.CreateDocument -> {
                        scope.launch {
                            val rootId =
                                navHistory.activeRootId?.takeIf { it.isNotBlank() }?.toRootId()
                                    ?: treeStore.roots.value.firstOrNull()?.rootId
                                    ?: treeStore
                                        .createRoot("Personal", rootId = RootId.DEFAULT_PERSONAL)
                                        .rootId
                            val docId = DocId.random()
                            val effectiveAdapter = stageRegistry.adapterForOrNull(event.docTypeId)
                            val effectiveTitle =
                                event.title.ifBlank {
                                    effectiveAdapter?.defaultUntitledName ?: "Untitled"
                                }
                            val newDoc =
                                treeStore.createDocRef(
                                    rootId = rootId,
                                    docId = docId,
                                    name = effectiveTitle,
                                    docTypeId = event.docTypeId.toDocTypeId(),
                                )
                            coordinator.openTab(
                                rootId = rootId,
                                docId = newDoc.docId,
                                title = effectiveTitle,
                                docTypeId = event.docTypeId,
                            )
                            navHistory.recordNavigation(
                                rootId = rootId.value,
                                docId = newDoc.docId.value,
                            )
                        }
                    }
                    is WorkbenchScreen.Event.SetPresenceDensity -> {
                        inspectorState.eventSink(
                            SecondaryInspectorEvent.SetPresenceDensity(event.density),
                        )
                    }
                    is WorkbenchScreen.Event.ToggleIncognito -> {
                        inspectorState.eventSink(
                            SecondaryInspectorEvent.ToggleIncognito(event.enabled),
                        )
                    }
                }
            },
        )
    }
}

public fun WorkbenchPresenter(
    treeStore: TreeStore,
    documentStore: DocumentStore,
    searchQueryService: SearchQueryService,
    networkDiagnosticsService: NetworkDiagnosticsService,
    screen: WorkbenchScreen = WorkbenchScreen(),
    collaboratorPresenceProducer: CollaboratorPresenceStateProducer =
        object : CollaboratorPresenceStateProducer {
            @Composable
            override fun produce(
                docId: DocId,
                rope: TextRope<*>?,
                onRevealBlock: ((BlockId) -> Unit)?,
                getCurrentSelection: (() -> EditorSelection)?,
            ): CollaboratorPresenceStateProducer.State = CollaboratorPresenceStateProducer.State()
        },
    identityStore: IdentityStore? = null,
    settingsStore: SettingsStore? = null,
    syncCoordinator: SyncCoordinator? = null,
    coordinator: WorkbenchWindowCoordinator? = null,
    stageRegistry: DocumentStageRegistry = DocumentStageRegistry(),
    outlineRegistry: DocumentOutlineRegistry = DocumentOutlineRegistry(),
    modeRegistry: DocumentModeRegistry = DocumentModeRegistry(),
): WorkbenchPresenter =
    WorkbenchPresenter(
        treeStore = treeStore,
        documentStore = documentStore,
        networkDiagnosticsService = networkDiagnosticsService,
        secondaryInspectorPresenter =
            SecondaryInspectorPresenter(
                searchQueryService = searchQueryService,
                collaboratorPresenceProducer = collaboratorPresenceProducer,
                syncCoordinator = syncCoordinator,
                outlineRegistry = outlineRegistry,
            ),
        breadcrumbProducer = BreadcrumbStateProducer(treeStore),
        defaultBootstrapper = DefaultWorkbenchBootstrapper(treeStore),
        identityStore = identityStore,
        settingsStore = settingsStore,
        coordinator = coordinator ?: InMemoryWorkbenchWindowCoordinator(),
        stageRegistry = stageRegistry,
        modeRegistry = modeRegistry,
        screen = screen,
    )

private const val ACTIVE_DOC_PREVIEW_DEBOUNCE_MS = 250L

private class ActivePreviewTracker(
    var activeDocId: String? = null,
    var pendingDocId: DocId? = null,
)

private fun updatePreviewEntry(
    previews: Map<String, String>,
    docId: String,
    text: String,
): Map<String, String> {
    val preview = text.takeIf { it.isNotBlank() }
    return if (preview != null) {
        if (previews[docId] == preview) previews else previews + (docId to preview)
    } else {
        if (docId in previews) previews - docId else previews
    }
}

private fun resolveOpenTabs(
    rawTabs: List<EditorTab>,
    treeStore: TreeStore,
    activeRootId: String?,
    activeDocId: String?,
    activeTreeDocName: String?,
    activeDocTypeId: String?,
): List<EditorTab> = rawTabs.map { tab ->
    val isActive = tab.rootId.value == activeRootId && tab.docId.value == activeDocId
    val resolvedTitle =
        if (tab.title.isBlank() || tab.title == tab.docId.value) {
            treeStore.peekDocumentTitle(tab.rootId, tab.docId).takeIf {
                it.isNotBlank() && it != tab.docId.value
            } ?: if (isActive) activeTreeDocName else null
        } else {
            null
        }
    val resolvedDocTypeId =
        if (tab.docTypeId == null) {
            treeStore.peekDocumentTypeId(tab.rootId, tab.docId)?.value
                ?: if (isActive) activeDocTypeId else null
        } else {
            null
        }
    if (resolvedTitle != null || resolvedDocTypeId != null) {
        tab.copy(
            title = resolvedTitle ?: tab.title,
            docTypeId = resolvedDocTypeId ?: tab.docTypeId,
        )
    } else {
        tab
    }
}

private fun resolveActiveDocTypeId(
    activeDocTypeId: String?,
    activeRootId: String?,
    activeDocId: String?,
    treeStore: TreeStore,
): String? =
    activeDocTypeId
        ?: activeRootId?.let { r ->
            activeDocId?.let { d ->
                treeStore.peekDocumentTypeId(r.toRootId(), d.toDocId())?.value
            }
        }

private suspend fun observeDeletedDocuments(
    treeStore: TreeStore,
    coordinator: WorkbenchWindowCoordinator,
    navHistory: NavigationHistoryState,
) {
    treeStore.treeEvents.collect { event ->
        if (event is TreeChangeEvent.NodeDeleted) {
            val deletedDocId = event.docId ?: return@collect
            val matchesActive =
                navHistory.activeRootId == event.rootId.value &&
                    navHistory.activeDocId == deletedDocId.value
            coordinator.closeTabsForDoc(event.rootId, deletedDocId)
            if (matchesActive) {
                val geom = coordinator.geometry.value
                val nextActive =
                    geom.activeLeafId?.let { geom.rootPane.findLeaf(it)?.activeTab }
                        ?: geom.rootPane.allLeaves().firstOrNull()?.activeTab
                if (nextActive != null) {
                    navHistory.recordNavigation(
                        rootId = nextActive.rootId.value,
                        docId = nextActive.docId.value,
                    )
                } else {
                    navHistory.clearActiveDocument()
                }
            }
        }
    }
}
