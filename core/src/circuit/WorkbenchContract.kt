package io.github.ptitjes.lava.core.circuit

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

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
public data class CursorPosition(
    val line: Int = 1,
    val column: Int = 1,
    val offset: Int = 0,
)

public sealed interface WorkbenchUiEvent : CircuitUiEvent {
    public data class NavigateTo(val screen: CircuitScreen) : WorkbenchUiEvent
    public data class SelectDocument(val rootId: String, val docId: String) : WorkbenchUiEvent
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
    public data class SetSyncStatus(val status: SyncStatus) : WorkbenchUiEvent
    public data class UpdateMetrics(
        val networkTopology: String? = null,
        val collaboratorCount: Int? = null,
        val lamportEpoch: Long? = null,
        val cursorPosition: CursorPosition? = null,
        val wordCount: Int? = null,
    ) : WorkbenchUiEvent
}

public data class WorkbenchUiState(
    val activeScreen: CircuitScreen,
    val activeRootId: String? = null,
    val activeDocId: String? = null,
    val isSidebarVisible: Boolean = true,
    val sidebarWidthDp: Float = 260f,
    val isInspectorVisible: Boolean = false,
    val inspectorWidthDp: Float = 280f,
    val activeActivity: ActivityItem = ActivityItem.EXPLORER,
    val activeInspectorTab: InspectorTab = InspectorTab.METADATA,
    val breadcrumbs: List<String> = emptyList(),
    val syncStatus: SyncStatus = SyncStatus.SYNCED,
    val isQuickSwitcherOpen: Boolean = false,
    val networkTopology: String = "Mesh (Direct P2P)",
    val collaboratorCount: Int = 1,
    val lamportEpoch: Long = 0L,
    val cursorPosition: CursorPosition? = null,
    val wordCount: Int = 0,
    val statusText: String = "Ready",
    val eventSink: (WorkbenchUiEvent) -> Unit,
) : CircuitUiState

public class WorkbenchPresenter(
    private val initialScreen: CircuitScreen = WorkbenchScreen(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : Presenter<WorkbenchUiState> {

    override fun present(scope: CoroutineScope): StateFlow<WorkbenchUiState> {
        val initialRoot = (initialScreen as? WorkbenchScreen)?.initialRootId
        val initialDoc = (initialScreen as? WorkbenchScreen)?.initialDocId

        lateinit var stateFlow: MutableStateFlow<WorkbenchUiState>

        val eventSink: (WorkbenchUiEvent) -> Unit = { event ->
            scope.launch(dispatcher) {
                stateFlow.update { current ->
                    when (event) {
                        is WorkbenchUiEvent.NavigateTo -> {
                            current.copy(activeScreen = event.screen)
                        }
                        is WorkbenchUiEvent.SelectDocument -> {
                            val breadcrumbs = if (current.breadcrumbs.isEmpty()) {
                                listOfNotNull(event.rootId, event.docId)
                            } else {
                                current.breadcrumbs
                            }
                            current.copy(
                                activeRootId = event.rootId,
                                activeDocId = event.docId,
                                activeScreen = DocumentEditorScreen(rootId = event.rootId, docId = event.docId),
                                breadcrumbs = breadcrumbs,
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
                            current.copy(breadcrumbs = event.breadcrumbs)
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
                    }
                }
            }
        }

        val initialBreadcrumbs = listOfNotNull(initialRoot, initialDoc)

        stateFlow = MutableStateFlow(
            WorkbenchUiState(
                activeScreen = initialScreen,
                activeRootId = initialRoot,
                activeDocId = initialDoc,
                isSidebarVisible = true,
                sidebarWidthDp = 260f,
                isInspectorVisible = false,
                inspectorWidthDp = 280f,
                activeActivity = ActivityItem.EXPLORER,
                activeInspectorTab = InspectorTab.METADATA,
                breadcrumbs = initialBreadcrumbs,
                syncStatus = SyncStatus.SYNCED,
                isQuickSwitcherOpen = false,
                networkTopology = "Mesh (Direct P2P)",
                collaboratorCount = 1,
                lamportEpoch = 0L,
                cursorPosition = null,
                wordCount = 0,
                statusText = "Ready",
                eventSink = eventSink,
            )
        )

        return stateFlow.asStateFlow()
    }
}
