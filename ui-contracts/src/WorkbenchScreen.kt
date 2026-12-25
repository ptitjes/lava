package io.github.ptitjes.lava.ui.contracts

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.format.markdown.TocEntry
import io.github.ptitjes.lava.core.format.markdown.TocNode
import io.github.ptitjes.lava.core.identity.PersonaAnomalyKind
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.sync.CommitAttribution
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.tree.BacklinkGroupState
import io.github.ptitjes.lava.core.tree.OutgoingReferenceState
import io.github.ptitjes.lava.core.tree.SemanticAssertionGroupState
import io.github.ptitjes.lava.core.tree.UnlinkedMentionItemState
import io.github.ptitjes.lava.core.tree.navigation.NavPosition
import kotlinx.serialization.Serializable

@Serializable
public enum class InspectorSection {
    INCOMING_BACKLINKS,
    OUTGOING_REFERENCES,
    SEMANTIC_ASSERTIONS,
    UNLINKED_MENTIONS,
}

@Serializable
public enum class ActivityItem {
    EXPLORER,
    SEARCH,
    KEYRING,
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

@Serializable
public data class PersonaAnomalyBannerItem(
    public val id: String,
    public val kind: PersonaAnomalyKind,
    public val deviceDidKey: String,
    public val proposerDidKey: String? = null,
    public val statementHashHex: String,
    public val secondStatementHashHex: String? = null,
    public val detectedAtMillis: Long = 0L,
)

public sealed interface SecondaryInspectorEvent : CircuitUiEvent {
    public data class SelectTab(val tab: InspectorTab) : SecondaryInspectorEvent

    public data class ToggleSection(val section: InspectorSection) : SecondaryInspectorEvent

    public data class SetPresenceDensity(val density: PresenceDensity) : SecondaryInspectorEvent

    public data class ToggleIncognito(val enabled: Boolean) : SecondaryInspectorEvent

    public data class RevealHeading(val blockId: BlockId) : SecondaryInspectorEvent
}

public data class SecondaryInspectorState(
    val activeTab: InspectorTab = InspectorTab.METADATA,
    val expandedSections: Set<InspectorSection> =
        setOf(
            InspectorSection.INCOMING_BACKLINKS,
            InspectorSection.OUTGOING_REFERENCES,
            InspectorSection.SEMANTIC_ASSERTIONS,
        ),
    val incomingBacklinks: List<BacklinkGroupState> = emptyList(),
    val outgoingReferences: List<OutgoingReferenceState> = emptyList(),
    val semanticAssertions: List<SemanticAssertionGroupState> = emptyList(),
    val unlinkedMentions: List<UnlinkedMentionItemState> = emptyList(),
    val collaborators: List<CollaboratorRosterItem> = emptyList(),
    val presenceDensity: PresenceDensity = PresenceDensity.FullAwareness,
    val isIncognito: Boolean = false,
    val latestCommitAttribution: CommitAttribution? = null,
    val toc: List<TocEntry> = emptyList(),
    val tocTree: List<TocNode> = emptyList(),
    val activeTocEntry: TocEntry? = null,
    val eventSink: (SecondaryInspectorEvent) -> Unit = {},
) : CircuitUiState

@CircuitSerializable(AppScope::class)
public data class WorkbenchScreen(
    val initialRootId: String? = null,
    val initialDocId: String? = null,
    val showUsageTourPrompt: Boolean = false,
) : Screen {

    public sealed interface Event : CircuitUiEvent {
        public data class NavigateTo(val screen: Screen) : Event

        public data class SelectDocument(
            val rootId: String?,
            val docId: String?,
            val initialFragment: String? = null,
        ) : Event

        public data object NavigateBack : Event

        public data object NavigateForward : Event

        public data class RecordNavPosition(val position: NavPosition) : Event

        public data class SelectBreadcrumbSibling(val sibling: BreadcrumbSibling) : Event

        public data class NavigateToBreadcrumb(val segment: BreadcrumbSegment) : Event

        public data class UpdateActiveHeading(val heading: String?) : Event

        public data class RevealHeading(val blockId: BlockId) : Event

        public data class SelectActivity(val activity: ActivityItem) : Event

        public data object ToggleSidebar : Event

        public data class SetSidebarWidth(val widthDp: Float) : Event

        public data object ToggleInspector : Event

        public data class SelectInspectorTab(val tab: InspectorTab) : Event

        public data class ToggleInspectorSection(val section: InspectorSection) : Event

        public data class SetInspectorWidth(val widthDp: Float) : Event

        public data object TriggerQuickSwitcher : Event

        public data object DismissQuickSwitcher : Event

        public data object ToggleDiagnosticsDrawer : Event

        public data class SetDiagnosticsDrawerOpen(val isOpen: Boolean) : Event

        public data class OpenShareRoot(val rootId: String) : Event

        public data object DismissShareRoot : Event

        public data object OpenSettings : Event

        public data object OpenDeviceManagement : Event

        public data class AcknowledgePersonaAnomaly(val anomalyId: String) : Event

        public data class ShowOverlay(val overlay: WorkbenchOverlay) : Event

        public data object DismissOverlay : Event

        public data class UpdateCursorPosition(val position: CursorPosition?) : Event

        public data class UpdateWordCount(val count: Int) : Event

        public data object StartUsageTour : Event

        public data object SkipUsageTour : Event

        public data class CloseTab(val tabId: String) : Event

        public data class PinTab(val tabId: String) : Event

        public data class UnpinTab(val tabId: String) : Event

        public data class CloseOtherTabs(val keepTabId: String) : Event

        public data object CloseAllTabs : Event

        public data object CreateNewDocument : Event

        public data class CreateDocument(
            val title: String,
            val docTypeId: String,
        ) : Event

        public data class SetPresenceDensity(val density: PresenceDensity) : Event

        public data class ToggleIncognito(val enabled: Boolean) : Event

        public data class SetEditorMode(val mode: EditorMode) : Event
    }

    public data class State(
        val activeRootId: String? = null,
        val activeDocId: String? = null,
        val activeDocTypeId: String? = null,
        val activeEditorMode: EditorMode = EditorMode.Edit,
        val activeDocumentTitle: String = "Untitled",
        val openDocumentCount: Int = 1,
        val openTabs: List<EditorTab> = emptyList(),
        val activeTabId: String? = null,
        val tabContentPreviews: Map<String, String> = emptyMap(),
        val stageAdapters: List<DocumentStageAdapter> = emptyList(),
        val activeHeading: String? = null,
        val breadcrumbSegments: List<BreadcrumbSegment> = emptyList(),
        val canGoBack: Boolean = false,
        val canGoForward: Boolean = false,
        val activeActivity: ActivityItem = ActivityItem.EXPLORER,
        val isSidebarVisible: Boolean = true,
        val sidebarWidthDp: Float = 240f,
        val isInspectorVisible: Boolean = false,
        val inspectorWidthDp: Float = 280f,
        val overlay: WorkbenchOverlay? = null,
        val syncStatus: SyncStatus = SyncStatus.SYNCED,
        val localUsername: String = "",
        val networkTopology: String = "P2P Mesh",
        val collaboratorCount: Int = 1,
        val lamportEpoch: Long = 0L,
        val cursorPosition: CursorPosition? = null,
        val wordCount: Int = 0,
        val statusText: String = "Ready",
        val inspectorState: SecondaryInspectorState = SecondaryInspectorState(),
        val activeInspectorTab: InspectorTab = inspectorState.activeTab,
        val expandedInspectorSections: Set<InspectorSection> = inspectorState.expandedSections,
        val incomingBacklinks: List<BacklinkGroupState> = inspectorState.incomingBacklinks,
        val outgoingReferences: List<OutgoingReferenceState> = inspectorState.outgoingReferences,
        val semanticAssertions: List<SemanticAssertionGroupState> =
            inspectorState.semanticAssertions,
        val unlinkedMentions: List<UnlinkedMentionItemState> = inspectorState.unlinkedMentions,
        val collaborators: List<CollaboratorRosterItem> = inspectorState.collaborators,
        val presenceDensity: PresenceDensity = inspectorState.presenceDensity,
        val isIncognito: Boolean = inspectorState.isIncognito,
        val latestCommitAttribution: CommitAttribution? = inspectorState.latestCommitAttribution,
        val toc: List<TocEntry> = inspectorState.toc,
        val tocTree: List<TocNode> = inspectorState.tocTree,
        val activeTocEntry: TocEntry? = inspectorState.activeTocEntry,
        val isUsageTourPromptVisible: Boolean = false,
        val isUsageTourActive: Boolean = false,
        val personaAnomalies: List<PersonaAnomalyBannerItem> = emptyList(),
        val eventSink: (Event) -> Unit = {},
    ) : CircuitUiState {
        public val isQuickSwitcherOpen: Boolean
            get() = overlay is WorkbenchOverlay.QuickSwitcher

        public val isDiagnosticsDrawerOpen: Boolean
            get() = overlay is WorkbenchOverlay.DiagnosticsDrawer

        public val isSettingsOpen: Boolean
            get() = overlay is WorkbenchOverlay.Settings

        public val isDeviceManagementOpen: Boolean
            get() = overlay is WorkbenchOverlay.DeviceManagement

        public val activeShareRootId: String?
            get() = (overlay as? WorkbenchOverlay.ShareRoot)?.rootId

        public val breadcrumbs: List<String>
            get() = breadcrumbSegments.map { it.title }
    }
}
