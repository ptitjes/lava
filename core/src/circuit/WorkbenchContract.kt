package io.github.ptitjes.lava.core.circuit

import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.navigation.DocumentUrlHelper
import io.github.ptitjes.lava.core.navigation.NavPosition
import io.github.ptitjes.lava.core.navigation.NavigationHistoryManager
import io.github.ptitjes.lava.core.repository.BacklinkGroupState
import io.github.ptitjes.lava.core.repository.DocumentRepository
import io.github.ptitjes.lava.core.repository.NetworkSyncState
import io.github.ptitjes.lava.core.repository.OutgoingReferenceState
import io.github.ptitjes.lava.core.repository.PeerMetricsState
import io.github.ptitjes.lava.core.repository.SearchRepository
import io.github.ptitjes.lava.core.repository.SemanticAssertionGroupState
import io.github.ptitjes.lava.core.repository.SyncRepository
import io.github.ptitjes.lava.core.repository.UnlinkedMentionItemState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

public enum class InspectorSection {
    INCOMING_BACKLINKS,
    OUTGOING_REFERENCES,
    SEMANTIC_ASSERTIONS,
    UNLINKED_MENTIONS,
}

@Serializable
public data class WorkbenchScreen(
    val initialRootId: String? = null,
    val initialDocId: String? = null,
) : CircuitScreen

@Serializable
public enum class ActivityItem {
    EXPLORER,
    SEARCH,
    KEYRING,
    BACKLINKS,
    SETTINGS,
}

@Serializable
public enum class InspectorTab {
    METADATA,
    OUTLINE,
    ROSTER,
    BACKLINKS,
}

@Serializable
public enum class SyncStatus {
    CONNECTED,
    CONNECTING,
    SYNCED,
    OFFLINE,
}

@Serializable
public enum class BreadcrumbKind {
    ROOT,
    FOLDER,
    DOCUMENT,
    HEADING,
}

@Serializable
public data class BreadcrumbSibling(
    val id: String,
    val title: String,
    val rootId: String,
    val docId: String? = null,
    val isFolder: Boolean = false,
    val isSelected: Boolean = false,
)

@Serializable
public data class BreadcrumbSegment(
    val id: String,
    val title: String,
    val kind: BreadcrumbKind,
    val rootId: String? = null,
    val docId: String? = null,
    val fragment: String? = null,
    val siblings: List<BreadcrumbSibling> = emptyList(),
)

@Serializable
public data class CursorPosition(
    val line: Int = 1,
    val column: Int = 1,
    val offset: Int = 0,
)

public sealed interface WorkbenchUiEvent : CircuitUiEvent {
    public data class NavigateTo(val screen: CircuitScreen) : WorkbenchUiEvent
    public data class SelectDocument(val rootId: String, val docId: String, val initialFragment: String? = null) : WorkbenchUiEvent
    public data object NavigateBack : WorkbenchUiEvent
    public data object NavigateForward : WorkbenchUiEvent
    public data class RecordNavPosition(val position: NavPosition) : WorkbenchUiEvent
    public data class SelectBreadcrumbSibling(val sibling: BreadcrumbSibling) : WorkbenchUiEvent
    public data class NavigateToBreadcrumb(val segment: BreadcrumbSegment) : WorkbenchUiEvent
    public data class UpdateActiveHeading(val heading: String?) : WorkbenchUiEvent
    public data class CopyCanonicalUrl(val docId: String, val fragment: String? = null) : WorkbenchUiEvent
    public data class CopyPathAlias(val rootId: String, val docId: String, val fragment: String? = null) : WorkbenchUiEvent
    public data object ToggleSidebar : WorkbenchUiEvent
    public data class SetSidebarWidth(val widthDp: Float) : WorkbenchUiEvent
    public data object ToggleInspector : WorkbenchUiEvent
    public data class SetInspectorWidth(val widthDp: Float) : WorkbenchUiEvent
    public data class SelectActivity(val item: ActivityItem) : WorkbenchUiEvent
    public data class SelectInspectorTab(val tab: InspectorTab) : WorkbenchUiEvent
    public data class SetStatus(val text: String) : WorkbenchUiEvent
    public data object TriggerQuickSwitcher : WorkbenchUiEvent
    public data object DismissQuickSwitcher : WorkbenchUiEvent
    public data class SetBreadcrumbs(val breadcrumbs: List<String>) : WorkbenchUiEvent
    public data class SetBreadcrumbSegments(val segments: List<BreadcrumbSegment>) : WorkbenchUiEvent
    public data class SetSyncStatus(val status: SyncStatus) : WorkbenchUiEvent
    public data class UpdateMetrics(
        val networkTopology: String? = null,
        val collaboratorCount: Int? = null,
        val lamportEpoch: Long? = null,
        val cursorPosition: CursorPosition? = null,
        val wordCount: Int? = null,
    ) : WorkbenchUiEvent
    public data class ToggleInspectorSection(val section: InspectorSection) : WorkbenchUiEvent
    public data class ToggleBacklinkGroup(val sourceDocId: String) : WorkbenchUiEvent
    public data class SetBacklinkGroups(val groups: List<BacklinkGroupState>) : WorkbenchUiEvent
    public data class SetOutgoingReferences(val refs: List<OutgoingReferenceState>) : WorkbenchUiEvent
    public data class SetSemanticAssertions(val assertions: List<SemanticAssertionGroupState>) : WorkbenchUiEvent
    public data class SetUnlinkedMentions(val mentions: List<UnlinkedMentionItemState>) : WorkbenchUiEvent
    public data class ConvertUnlinkedMentionToLink(val mention: UnlinkedMentionItemState, val targetDocId: String) : WorkbenchUiEvent
    public data class ConvertUnlinkedMentionToEntity(val mention: UnlinkedMentionItemState, val entityIri: String, val predicate: String? = null) : WorkbenchUiEvent
    public data object ToggleDiagnosticsDrawer : WorkbenchUiEvent
    public data class SetDiagnosticsDrawerOpen(val isOpen: Boolean) : WorkbenchUiEvent
    public data object ForceAntiEntropyResync : WorkbenchUiEvent
    public data object RebuildDerivedProjections : WorkbenchUiEvent
}

public data class WorkbenchUiState(
    val activeScreen: CircuitScreen,
    val activeRootId: String? = null,
    val activeDocId: String? = null,
    val isSidebarVisible: Boolean = true,
    val sidebarWidthDp: Float = 260f,
    val isInspectorVisible: Boolean = false,
    val inspectorWidthDp: Float = 280f,
    val isDiagnosticsDrawerOpen: Boolean = false,
    val isResyncing: Boolean = false,
    val isRebuildingProjections: Boolean = false,
    val lastActionStatus: String? = null,
    val networkSyncState: NetworkSyncState = NetworkSyncState(),
    val peerMetrics: Map<String, PeerMetricsState> = emptyMap(),
    val activeActivity: ActivityItem = ActivityItem.EXPLORER,
    val activeInspectorTab: InspectorTab = InspectorTab.METADATA,
    val breadcrumbs: List<String> = emptyList(),
    val breadcrumbSegments: List<BreadcrumbSegment> = emptyList(),
    val syncStatus: SyncStatus = SyncStatus.SYNCED,
    val isQuickSwitcherOpen: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val activeHeading: String? = null,
    val lastCopiedUrl: String? = null,
    val networkTopology: String = "Mesh (Direct P2P)",
    val collaboratorCount: Int = 1,
    val lamportEpoch: Long = 0L,
    val cursorPosition: CursorPosition? = null,
    val wordCount: Int = 0,
    val statusText: String = "Ready",
    val backlinkGroups: List<BacklinkGroupState> = emptyList(),
    val outgoingReferences: List<OutgoingReferenceState> = emptyList(),
    val semanticAssertions: List<SemanticAssertionGroupState> = emptyList(),
    val unlinkedMentions: List<UnlinkedMentionItemState> = emptyList(),
    val collapsedInspectorSections: Set<InspectorSection> = emptySet(),
    val collapsedBacklinkDocIds: Set<String> = emptySet(),
    val eventSink: (WorkbenchUiEvent) -> Unit,
) : CircuitUiState

public class WorkbenchPresenter @AssistedInject constructor(
    searchRepository: SearchRepository,
    documentRepository: DocumentRepository,
    syncRepository: SyncRepository,
    @Assisted private val initialScreen: CircuitScreen = WorkbenchScreen(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : Presenter<WorkbenchUiState> {

    private val searchRepository: SearchRepository? = if (searchRepository === DummySearchRepository) null else searchRepository
    private val documentRepository: DocumentRepository? = if (documentRepository === DummyDocumentRepository) null else documentRepository
    private val syncRepository: SyncRepository? = if (syncRepository === DummySyncRepository) null else syncRepository

    public constructor(
        initialScreen: CircuitScreen = WorkbenchScreen(),
        searchRepository: SearchRepository? = null,
        documentRepository: DocumentRepository? = null,
        syncRepository: SyncRepository? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        searchRepository = searchRepository ?: DummySearchRepository,
        documentRepository = documentRepository ?: DummyDocumentRepository,
        syncRepository = syncRepository ?: DummySyncRepository,
        initialScreen = initialScreen,
        dispatcher = dispatcher,
    )

    @AssistedFactory
    public fun interface Factory {
        public fun create(initialScreen: CircuitScreen): WorkbenchPresenter
    }

    public val historyManager: NavigationHistoryManager = NavigationHistoryManager()

    override fun present(scope: CoroutineScope): StateFlow<WorkbenchUiState> {
        val initialRoot = (initialScreen as? WorkbenchScreen)?.initialRootId
        val initialDoc = (initialScreen as? WorkbenchScreen)?.initialDocId

        if (initialRoot != null && initialDoc != null) {
            historyManager.recordNavigation(
                NavPosition(
                    rootId = initialRoot,
                    docId = initialDoc,
                )
            )
        }

        lateinit var stateFlow: MutableStateFlow<WorkbenchUiState>

        fun buildSegmentsFromStrings(
            rootId: String?,
            docId: String?,
            strings: List<String>,
            heading: String?,
        ): List<BreadcrumbSegment> {
            val list = mutableListOf<BreadcrumbSegment>()
            if (strings.isNotEmpty()) {
                strings.forEachIndexed { idx, s ->
                    val kind = when {
                        idx == 0 -> BreadcrumbKind.ROOT
                        idx == strings.lastIndex -> BreadcrumbKind.DOCUMENT
                        else -> BreadcrumbKind.FOLDER
                    }
                    list.add(
                        BreadcrumbSegment(
                            id = s,
                            title = s,
                            kind = kind,
                            rootId = rootId,
                            docId = if (kind == BreadcrumbKind.DOCUMENT) docId else null,
                        )
                    )
                }
            } else if (rootId != null || docId != null) {
                if (rootId != null) {
                    list.add(BreadcrumbSegment(id = rootId, title = rootId, kind = BreadcrumbKind.ROOT, rootId = rootId))
                }
                if (docId != null) {
                    list.add(BreadcrumbSegment(id = docId, title = docId, kind = BreadcrumbKind.DOCUMENT, rootId = rootId, docId = docId))
                }
            }
            if (!heading.isNullOrBlank()) {
                list.add(
                    BreadcrumbSegment(
                        id = "heading-${heading}",
                        title = heading,
                        kind = BreadcrumbKind.HEADING,
                        rootId = rootId,
                        docId = docId,
                        fragment = heading,
                    )
                )
            }
            return list
        }

        val eventSink: (WorkbenchUiEvent) -> Unit = { event ->
            scope.launch(dispatcher) {
                stateFlow.update { current ->
                    when (event) {
                        is WorkbenchUiEvent.NavigateTo -> {
                            current.copy(activeScreen = event.screen)
                        }
                        is WorkbenchUiEvent.SelectDocument -> {
                            historyManager.recordNavigation(
                                NavPosition(
                                    rootId = event.rootId,
                                    docId = event.docId,
                                    headingFragment = event.initialFragment,
                                )
                            )
                            val breadcrumbStrings = if (current.breadcrumbs.isEmpty()) {
                                listOfNotNull(event.rootId, event.docId)
                            } else {
                                current.breadcrumbs
                            }
                            val segments = buildSegmentsFromStrings(
                                event.rootId,
                                event.docId,
                                breadcrumbStrings,
                                current.activeHeading,
                            )
                            current.copy(
                                activeRootId = event.rootId,
                                activeDocId = event.docId,
                                activeScreen = DocumentEditorScreen(rootId = event.rootId, docId = event.docId, initialFragment = event.initialFragment),
                                breadcrumbs = breadcrumbStrings,
                                breadcrumbSegments = segments,
                                canGoBack = historyManager.canGoBack,
                                canGoForward = historyManager.canGoForward,
                            )
                        }
                        is WorkbenchUiEvent.NavigateBack -> {
                            val previous = historyManager.goBack()
                            if (previous != null) {
                                val breadcrumbStrings = listOfNotNull(previous.rootId, previous.docId)
                                val segments = buildSegmentsFromStrings(
                                    previous.rootId,
                                    previous.docId,
                                    breadcrumbStrings,
                                    previous.headingFragment,
                                )
                                current.copy(
                                    activeRootId = previous.rootId,
                                    activeDocId = previous.docId,
                                    activeScreen = DocumentEditorScreen(rootId = previous.rootId, docId = previous.docId, initialFragment = previous.headingFragment),
                                    breadcrumbs = breadcrumbStrings,
                                    breadcrumbSegments = segments,
                                    canGoBack = historyManager.canGoBack,
                                    canGoForward = historyManager.canGoForward,
                                    activeHeading = previous.headingFragment,
                                )
                            } else {
                                current
                            }
                        }
                        is WorkbenchUiEvent.NavigateForward -> {
                            val next = historyManager.goForward()
                            if (next != null) {
                                val breadcrumbStrings = listOfNotNull(next.rootId, next.docId)
                                val segments = buildSegmentsFromStrings(
                                    next.rootId,
                                    next.docId,
                                    breadcrumbStrings,
                                    next.headingFragment,
                                )
                                current.copy(
                                    activeRootId = next.rootId,
                                    activeDocId = next.docId,
                                    activeScreen = DocumentEditorScreen(rootId = next.rootId, docId = next.docId, initialFragment = next.headingFragment),
                                    breadcrumbs = breadcrumbStrings,
                                    breadcrumbSegments = segments,
                                    canGoBack = historyManager.canGoBack,
                                    canGoForward = historyManager.canGoForward,
                                    activeHeading = next.headingFragment,
                                )
                            } else {
                                current
                            }
                        }
                        is WorkbenchUiEvent.RecordNavPosition -> {
                            historyManager.recordNavigation(event.position)
                            current.copy(
                                canGoBack = historyManager.canGoBack,
                                canGoForward = historyManager.canGoForward,
                            )
                        }
                        is WorkbenchUiEvent.SelectBreadcrumbSibling -> {
                            val sibling = event.sibling
                            if (sibling.docId != null) {
                                historyManager.recordNavigation(
                                    NavPosition(
                                        rootId = sibling.rootId,
                                        docId = sibling.docId,
                                    )
                                )
                                val breadcrumbStrings = listOfNotNull(sibling.rootId, sibling.docId)
                                val segments = buildSegmentsFromStrings(
                                    sibling.rootId,
                                    sibling.docId,
                                    breadcrumbStrings,
                                    null,
                                )
                                current.copy(
                                    activeRootId = sibling.rootId,
                                    activeDocId = sibling.docId,
                                    activeScreen = DocumentEditorScreen(rootId = sibling.rootId, docId = sibling.docId),
                                    breadcrumbs = breadcrumbStrings,
                                    breadcrumbSegments = segments,
                                    canGoBack = historyManager.canGoBack,
                                    canGoForward = historyManager.canGoForward,
                                )
                            } else {
                                current
                            }
                        }
                        is WorkbenchUiEvent.NavigateToBreadcrumb -> {
                            val segment = event.segment
                            if (segment.docId != null && segment.rootId != null) {
                                historyManager.recordNavigation(
                                    NavPosition(
                                        rootId = segment.rootId,
                                        docId = segment.docId,
                                        headingFragment = segment.fragment,
                                    )
                                )
                                current.copy(
                                    activeRootId = segment.rootId,
                                    activeDocId = segment.docId,
                                    activeScreen = DocumentEditorScreen(rootId = segment.rootId, docId = segment.docId, initialFragment = segment.fragment),
                                    canGoBack = historyManager.canGoBack,
                                    canGoForward = historyManager.canGoForward,
                                )
                            } else {
                                current
                            }
                        }
                        is WorkbenchUiEvent.UpdateActiveHeading -> {
                            val segments = buildSegmentsFromStrings(
                                current.activeRootId,
                                current.activeDocId,
                                current.breadcrumbs,
                                event.heading,
                            )
                            current.copy(
                                activeHeading = event.heading,
                                breadcrumbSegments = segments,
                            )
                        }
                        is WorkbenchUiEvent.CopyCanonicalUrl -> {
                            val url = DocumentUrlHelper.buildCanonicalUrl(event.docId, event.fragment)
                            current.copy(
                                lastCopiedUrl = url,
                                statusText = "Copied canonical URL: $url",
                            )
                        }
                        is WorkbenchUiEvent.CopyPathAlias -> {
                            val url = DocumentUrlHelper.buildPathAlias(event.rootId, listOf(event.docId), event.fragment)
                            current.copy(
                                lastCopiedUrl = url,
                                statusText = "Copied path alias: $url",
                            )
                        }
                        is WorkbenchUiEvent.ToggleSidebar -> {
                            current.copy(isSidebarVisible = !current.isSidebarVisible)
                        }
                        is WorkbenchUiEvent.SetSidebarWidth -> {
                            current.copy(sidebarWidthDp = event.widthDp.coerceIn(160f, 600f))
                        }
                        is WorkbenchUiEvent.ToggleInspector -> {
                            current.copy(isInspectorVisible = !current.isInspectorVisible)
                        }
                        is WorkbenchUiEvent.SetInspectorWidth -> {
                            current.copy(inspectorWidthDp = event.widthDp.coerceIn(180f, 600f))
                        }
                        is WorkbenchUiEvent.SelectActivity -> {
                            current.copy(
                                activeActivity = event.item,
                                isSidebarVisible = true,
                            )
                        }
                        is WorkbenchUiEvent.SelectInspectorTab -> {
                            current.copy(
                                activeInspectorTab = event.tab,
                                isInspectorVisible = true,
                            )
                        }
                        is WorkbenchUiEvent.SetStatus -> {
                            current.copy(statusText = event.text)
                        }
                        is WorkbenchUiEvent.TriggerQuickSwitcher -> {
                            current.copy(isQuickSwitcherOpen = true)
                        }
                        is WorkbenchUiEvent.DismissQuickSwitcher -> {
                            current.copy(isQuickSwitcherOpen = false)
                        }
                        is WorkbenchUiEvent.SetBreadcrumbs -> {
                            val segments = buildSegmentsFromStrings(
                                current.activeRootId,
                                current.activeDocId,
                                event.breadcrumbs,
                                current.activeHeading,
                            )
                            current.copy(
                                breadcrumbs = event.breadcrumbs,
                                breadcrumbSegments = segments,
                            )
                        }
                        is WorkbenchUiEvent.SetBreadcrumbSegments -> {
                            val strings = event.segments.filter { it.kind != BreadcrumbKind.HEADING }.map { it.title }
                            current.copy(
                                breadcrumbSegments = event.segments,
                                breadcrumbs = strings,
                            )
                        }
                        is WorkbenchUiEvent.SetSyncStatus -> {
                            current.copy(syncStatus = event.status)
                        }
                        is WorkbenchUiEvent.UpdateMetrics -> {
                            current.copy(
                                networkTopology = event.networkTopology ?: current.networkTopology,
                                collaboratorCount = event.collaboratorCount ?: current.collaboratorCount,
                                lamportEpoch = event.lamportEpoch ?: current.lamportEpoch,
                                cursorPosition = event.cursorPosition ?: current.cursorPosition,
                                wordCount = event.wordCount ?: current.wordCount,
                            )
                        }
                        is WorkbenchUiEvent.ToggleInspectorSection -> {
                            val updated = if (current.collapsedInspectorSections.contains(event.section)) {
                                current.collapsedInspectorSections - event.section
                            } else {
                                current.collapsedInspectorSections + event.section
                            }
                            current.copy(collapsedInspectorSections = updated)
                        }
                        is WorkbenchUiEvent.ToggleBacklinkGroup -> {
                            val updated = if (current.collapsedBacklinkDocIds.contains(event.sourceDocId)) {
                                current.collapsedBacklinkDocIds - event.sourceDocId
                            } else {
                                current.collapsedBacklinkDocIds + event.sourceDocId
                            }
                            current.copy(collapsedBacklinkDocIds = updated)
                        }
                        is WorkbenchUiEvent.SetBacklinkGroups -> {
                            current.copy(backlinkGroups = event.groups)
                        }
                        is WorkbenchUiEvent.SetOutgoingReferences -> {
                            current.copy(outgoingReferences = event.refs)
                        }
                        is WorkbenchUiEvent.SetSemanticAssertions -> {
                            current.copy(semanticAssertions = event.assertions)
                        }
                        is WorkbenchUiEvent.SetUnlinkedMentions -> {
                            current.copy(unlinkedMentions = event.mentions)
                        }
                        is WorkbenchUiEvent.ConvertUnlinkedMentionToLink -> {
                            val root = current.activeRootId ?: ""
                            val targetDoc = event.targetDocId
                            scope.launch(dispatcher) {
                                searchRepository?.convertUnlinkedMentionToLink(
                                    rootId = root,
                                    sourceDocId = event.mention.sourceDocId,
                                    offset = event.mention.charOffset,
                                    length = event.mention.matchedText.length,
                                    mentionText = event.mention.matchedText,
                                    targetDocId = targetDoc,
                                    docRepo = documentRepository,
                                )
                                if (current.activeDocId != null) {
                                    val backlinks = searchRepository?.getIncomingBacklinkGroups(current.activeDocId) ?: emptyList()
                                    val outgoing = searchRepository?.getOutgoingReferences(current.activeDocId, "") ?: emptyList()
                                    val semantic = searchRepository?.getSemanticAssertionGroups(current.activeDocId) ?: emptyList()
                                    val unlinked = searchRepository?.getUnlinkedMentions(current.activeDocId, current.activeDocId) ?: emptyList()
                                    stateFlow.update { s ->
                                        s.copy(
                                            backlinkGroups = backlinks,
                                            outgoingReferences = outgoing,
                                            semanticAssertions = semantic,
                                            unlinkedMentions = unlinked,
                                        )
                                    }
                                }
                            }
                            current.copy(statusText = "Converted mention to link: [${event.mention.matchedText}]")
                        }
                        is WorkbenchUiEvent.ConvertUnlinkedMentionToEntity -> {
                            val root = current.activeRootId ?: ""
                            scope.launch(dispatcher) {
                                searchRepository?.convertUnlinkedMentionToEntity(
                                    rootId = root,
                                    sourceDocId = event.mention.sourceDocId,
                                    offset = event.mention.charOffset,
                                    length = event.mention.matchedText.length,
                                    mentionText = event.mention.matchedText,
                                    entityIri = event.entityIri,
                                    predicate = event.predicate,
                                    docRepo = documentRepository,
                                )
                                if (current.activeDocId != null) {
                                    val backlinks = searchRepository?.getIncomingBacklinkGroups(current.activeDocId) ?: emptyList()
                                    val outgoing = searchRepository?.getOutgoingReferences(current.activeDocId, "") ?: emptyList()
                                    val semantic = searchRepository?.getSemanticAssertionGroups(current.activeDocId) ?: emptyList()
                                    val unlinked = searchRepository?.getUnlinkedMentions(current.activeDocId, current.activeDocId) ?: emptyList()
                                    stateFlow.update { s ->
                                        s.copy(
                                            backlinkGroups = backlinks,
                                            outgoingReferences = outgoing,
                                            semanticAssertions = semantic,
                                            unlinkedMentions = unlinked,
                                        )
                                    }
                                }
                            }
                            current.copy(statusText = "Converted mention to entity: {=${event.entityIri}}")
                        }
                        is WorkbenchUiEvent.ToggleDiagnosticsDrawer -> {
                            current.copy(isDiagnosticsDrawerOpen = !current.isDiagnosticsDrawerOpen)
                        }
                        is WorkbenchUiEvent.SetDiagnosticsDrawerOpen -> {
                            current.copy(isDiagnosticsDrawerOpen = event.isOpen)
                        }
                        is WorkbenchUiEvent.ForceAntiEntropyResync -> {
                            scope.launch(dispatcher) {
                                stateFlow.update { it.copy(isResyncing = true, lastActionStatus = "Executing Merkle anti-entropy resync...") }
                                try {
                                    val root = stateFlow.value.activeRootId ?: "default"
                                    syncRepository?.forceResync(root)
                                    stateFlow.update { it.copy(lastActionStatus = "Anti-entropy resync completed successfully for $root") }
                                } catch (e: Exception) {
                                    stateFlow.update { it.copy(lastActionStatus = "Resync failed: ${e.message}") }
                                } finally {
                                    stateFlow.update { it.copy(isResyncing = false) }
                                }
                            }
                            current
                        }
                        is WorkbenchUiEvent.RebuildDerivedProjections -> {
                            scope.launch(dispatcher) {
                                stateFlow.update { it.copy(isRebuildingProjections = true, lastActionStatus = "Reconstructing SQLite indices from authoritative snapshots...") }
                                try {
                                    syncRepository?.rebuildProjections()
                                    stateFlow.update { it.copy(lastActionStatus = "SQLite derived projections rebuilt successfully from Durable Store") }
                                } catch (e: Exception) {
                                    stateFlow.update { it.copy(lastActionStatus = "Projection rebuild failed: ${e.message}") }
                                } finally {
                                    stateFlow.update { it.copy(isRebuildingProjections = false) }
                                }
                            }
                            current
                        }
                    }
                }
            }
        }

        val initialBreadcrumbs = listOfNotNull(initialRoot, initialDoc)
        val initialSegments = buildSegmentsFromStrings(initialRoot, initialDoc, initialBreadcrumbs, null)

        stateFlow = MutableStateFlow(
            WorkbenchUiState(
                activeScreen = initialScreen,
                activeRootId = initialRoot,
                activeDocId = initialDoc,
                isSidebarVisible = true,
                sidebarWidthDp = 260f,
                isInspectorVisible = false,
                inspectorWidthDp = 280f,
                isDiagnosticsDrawerOpen = false,
                isResyncing = false,
                isRebuildingProjections = false,
                lastActionStatus = null,
                activeActivity = ActivityItem.EXPLORER,
                activeInspectorTab = InspectorTab.METADATA,
                breadcrumbs = initialBreadcrumbs,
                breadcrumbSegments = initialSegments,
                syncStatus = SyncStatus.SYNCED,
                isQuickSwitcherOpen = false,
                canGoBack = historyManager.canGoBack,
                canGoForward = historyManager.canGoForward,
                activeHeading = null,
                lastCopiedUrl = null,
                networkTopology = "Mesh (Direct P2P)",
                collaboratorCount = 1,
                lamportEpoch = 0L,
                cursorPosition = null,
                wordCount = 0,
                statusText = "Ready",
                eventSink = eventSink,
            )
        )

        if (syncRepository != null) {
            scope.launch(dispatcher) {
                syncRepository.syncState.collect { syncState ->
                    stateFlow.update { s ->
                        val topo = when (syncState.transportMode) {
                            io.github.ptitjes.lava.core.repository.NetworkTransportMode.DirectP2P -> "Mesh (Direct P2P)"
                            io.github.ptitjes.lava.core.repository.NetworkTransportMode.Relay -> "Relay Fallback"
                            io.github.ptitjes.lava.core.repository.NetworkTransportMode.Offline -> "Offline"
                        }
                        val status = if (syncState.isConnected) SyncStatus.SYNCED else SyncStatus.OFFLINE
                        s.copy(
                            networkSyncState = syncState,
                            networkTopology = topo,
                            syncStatus = status,
                            collaboratorCount = (syncState.connectedPeerCount + 1).coerceAtLeast(1),
                        )
                    }
                }
            }
            scope.launch(dispatcher) {
                syncRepository.peerMetrics.collect { metrics ->
                    stateFlow.update { s ->
                        s.copy(peerMetrics = metrics)
                    }
                }
            }
        }

        return stateFlow.asStateFlow()
    }
}

private object DummySearchRepository : SearchRepository {
    override fun observeSearch(query: String) = kotlinx.coroutines.flow.emptyFlow<List<io.github.ptitjes.lava.core.repository.SearchResultItemState>>()
    override fun observeSearch(query: String, debounceMs: Long) = kotlinx.coroutines.flow.emptyFlow<List<io.github.ptitjes.lava.core.repository.SearchResultItemState>>()
    override fun observeSearch(queryFlow: kotlinx.coroutines.flow.Flow<String>, debounceMs: Long) = kotlinx.coroutines.flow.emptyFlow<List<io.github.ptitjes.lava.core.repository.SearchResultItemState>>()
    override fun observeBacklinks(objectIri: String) = kotlinx.coroutines.flow.emptyFlow<List<io.github.ptitjes.lava.core.repository.BacklinkItemState>>()
    override fun observeBacklinks(objectIri: String, debounceMs: Long) = kotlinx.coroutines.flow.emptyFlow<List<io.github.ptitjes.lava.core.repository.BacklinkItemState>>()
    override fun observeBacklinks(objectIriFlow: kotlinx.coroutines.flow.Flow<String>, debounceMs: Long) = kotlinx.coroutines.flow.emptyFlow<List<io.github.ptitjes.lava.core.repository.BacklinkItemState>>()
    override fun observeForwardConnections(subjectIri: String) = kotlinx.coroutines.flow.emptyFlow<List<io.github.ptitjes.lava.core.repository.ForwardConnectionState>>()
    override fun observeForwardConnections(subjectIri: String, debounceMs: Long) = kotlinx.coroutines.flow.emptyFlow<List<io.github.ptitjes.lava.core.repository.ForwardConnectionState>>()
    override fun observeForwardConnections(subjectIriFlow: kotlinx.coroutines.flow.Flow<String>, debounceMs: Long) = kotlinx.coroutines.flow.emptyFlow<List<io.github.ptitjes.lava.core.repository.ForwardConnectionState>>()
    override fun observeTypedRelationships(subjectIri: String) = kotlinx.coroutines.flow.emptyFlow<List<io.github.ptitjes.lava.core.repository.TypedRelationshipState>>()
    override fun observeTypedRelationships(subjectIri: String, debounceMs: Long) = kotlinx.coroutines.flow.emptyFlow<List<io.github.ptitjes.lava.core.repository.TypedRelationshipState>>()
    override fun observeTypedRelationships(subjectIriFlow: kotlinx.coroutines.flow.Flow<String>, debounceMs: Long) = kotlinx.coroutines.flow.emptyFlow<List<io.github.ptitjes.lava.core.repository.TypedRelationshipState>>()
    override suspend fun search(query: String) = emptyList<io.github.ptitjes.lava.core.repository.SearchResultItemState>()
    override suspend fun searchComposite(query: String, now: Long) = emptyList<io.github.ptitjes.lava.core.repository.SearchResultItemState>()
    override fun registerDocumentMetadata(metadata: io.github.ptitjes.lava.core.repository.SearchDocumentMetadata) {}
    override fun unregisterDocumentMetadata(docId: String) {}
    override suspend fun getBacklinks(objectIri: String) = emptyList<io.github.ptitjes.lava.core.repository.BacklinkItemState>()
    override suspend fun getForwardConnections(subjectIri: String) = emptyList<io.github.ptitjes.lava.core.repository.ForwardConnectionState>()
    override suspend fun getTypedRelationships(subjectIri: String) = emptyList<io.github.ptitjes.lava.core.repository.TypedRelationshipState>()
    override fun observeIncomingBacklinkGroups(docId: String, entityIris: List<String>) = kotlinx.coroutines.flow.emptyFlow<List<BacklinkGroupState>>()
    override fun observeOutgoingReferences(docId: String, content: String) = kotlinx.coroutines.flow.emptyFlow<List<OutgoingReferenceState>>()
    override fun observeSemanticAssertionGroups(docId: String, entityIris: List<String>) = kotlinx.coroutines.flow.emptyFlow<List<SemanticAssertionGroupState>>()
    override fun observeUnlinkedMentions(activeDocId: String, activeDocTitle: String, aliases: List<String>) = kotlinx.coroutines.flow.emptyFlow<List<UnlinkedMentionItemState>>()
    override suspend fun getIncomingBacklinkGroups(docId: String, entityIris: List<String>) = emptyList<BacklinkGroupState>()
    override suspend fun getOutgoingReferences(docId: String, content: String) = emptyList<OutgoingReferenceState>()
    override suspend fun getSemanticAssertionGroups(docId: String, entityIris: List<String>) = emptyList<SemanticAssertionGroupState>()
    override suspend fun getUnlinkedMentions(activeDocId: String, activeDocTitle: String, aliases: List<String>) = emptyList<UnlinkedMentionItemState>()
    override suspend fun convertUnlinkedMentionToLink(rootId: String, sourceDocId: String, offset: Int, length: Int, mentionText: String, targetDocId: String, docRepo: DocumentRepository?) = false
    override suspend fun convertUnlinkedMentionToEntity(rootId: String, sourceDocId: String, offset: Int, length: Int, mentionText: String, entityIri: String, predicate: String?, docRepo: DocumentRepository?) = false
}

private object DummyDocumentRepository : DocumentRepository {
    override fun observeDocument(rootId: String, docId: String) = kotlinx.coroutines.flow.MutableStateFlow(io.github.ptitjes.lava.core.repository.DocumentState(rootId = rootId, docId = docId, title = docId, text = ""))
    override suspend fun insertText(rootId: String, docId: String, offset: Int, text: String) {}
    override suspend fun deleteText(rootId: String, docId: String, offset: Int, length: Int) {}
    override suspend fun undo(rootId: String, docId: String) = false
    override suspend fun redo(rootId: String, docId: String) = false
    override suspend fun saveDocument(rootId: String, docId: String) {}
    override fun observePresence(docId: String) = kotlinx.coroutines.flow.MutableStateFlow(io.github.ptitjes.lava.core.repository.PresenceState(docId = docId, localPeerId = "local-peer"))
    override fun observePresenceFramePaced(docId: String, frameDurationMs: Long) = kotlinx.coroutines.flow.emptyFlow<io.github.ptitjes.lava.core.repository.PresenceState>()
    override suspend fun updateLocalCaret(docId: String, offset: Int, selectionStart: Int?, selectionEnd: Int?) {}
    override suspend fun acquireSession(rootId: String, docId: String) = throw UnsupportedOperationException()
}

private object DummySyncRepository : SyncRepository {
    override val syncState = kotlinx.coroutines.flow.MutableStateFlow(NetworkSyncState())
    override val peerMetrics = kotlinx.coroutines.flow.MutableStateFlow<Map<String, PeerMetricsState>>(emptyMap())
    override suspend fun connectRoom(roomId: String, room: us.tractat.kuilt.session.Room) {}
    override suspend fun disconnectRoom(roomId: String) {}
    override suspend fun connectSharedRootRoom(rootId: String, room: us.tractat.kuilt.session.Room) {}
    override suspend fun disconnectSharedRootRoom(rootId: String) {}
    override suspend fun forceResync(rootId: String) {}
    override suspend fun rebuildProjections() {}
    override suspend fun updatePeerMetrics(peerId: String, metrics: PeerMetricsState) {}
    override suspend fun updateChannelMetrics(channelMetrics: List<io.github.ptitjes.lava.core.repository.ChannelSyncMetricsState>) {}
}
