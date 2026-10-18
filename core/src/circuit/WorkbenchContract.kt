package io.github.ptitjes.lava.core.circuit

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
public data class WorkbenchScreen(
    val initialRootId: String? = null,
    val initialDocId: String? = null,
) : CircuitScreen

public sealed interface WorkbenchUiEvent : CircuitUiEvent {
    public data class NavigateTo(val screen: CircuitScreen) : WorkbenchUiEvent
    public data class SelectDocument(val rootId: String, val docId: String) : WorkbenchUiEvent
    public data object ToggleSidebar : WorkbenchUiEvent
    public data object ToggleInspector : WorkbenchUiEvent
    public data class SetStatus(val text: String) : WorkbenchUiEvent
}

public data class WorkbenchUiState(
    val activeScreen: CircuitScreen,
    val activeRootId: String? = null,
    val activeDocId: String? = null,
    val isSidebarVisible: Boolean = true,
    val isInspectorVisible: Boolean = false,
    val statusText: String = "Ready",
    val eventSink: (WorkbenchUiEvent) -> Unit,
) : CircuitUiState

public class WorkbenchPresenter(
    private val initialScreen: CircuitScreen = WorkbenchScreen(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : Presenter<WorkbenchUiState> {

    override fun present(scope: CoroutineScope): StateFlow<WorkbenchUiState> {
        val activeScreenFlow = MutableStateFlow(initialScreen)
        val activeRootFlow = MutableStateFlow<String?>(
            (initialScreen as? WorkbenchScreen)?.initialRootId
        )
        val activeDocFlow = MutableStateFlow<String?>(
            (initialScreen as? WorkbenchScreen)?.initialDocId
        )
        val isSidebarVisibleFlow = MutableStateFlow(true)
        val isInspectorVisibleFlow = MutableStateFlow(false)
        val statusTextFlow = MutableStateFlow("Ready")

        val eventSink: (WorkbenchUiEvent) -> Unit = { event ->
            scope.launch(dispatcher) {
                when (event) {
                    is WorkbenchUiEvent.NavigateTo -> {
                        activeScreenFlow.value = event.screen
                    }
                    is WorkbenchUiEvent.SelectDocument -> {
                        activeRootFlow.value = event.rootId
                        activeDocFlow.value = event.docId
                        activeScreenFlow.value = DocumentEditorScreen(rootId = event.rootId, docId = event.docId)
                    }
                    is WorkbenchUiEvent.ToggleSidebar -> {
                        isSidebarVisibleFlow.value = !isSidebarVisibleFlow.value
                    }
                    is WorkbenchUiEvent.ToggleInspector -> {
                        isInspectorVisibleFlow.value = !isInspectorVisibleFlow.value
                    }
                    is WorkbenchUiEvent.SetStatus -> {
                        statusTextFlow.value = event.text
                    }
                }
            }
        }

        val stateFlow = MutableStateFlow(
            WorkbenchUiState(
                activeScreen = initialScreen,
                activeRootId = activeRootFlow.value,
                activeDocId = activeDocFlow.value,
                isSidebarVisible = isSidebarVisibleFlow.value,
                isInspectorVisible = isInspectorVisibleFlow.value,
                statusText = statusTextFlow.value,
                eventSink = eventSink,
            )
        )

        scope.launch(dispatcher) {
            combine(
                activeScreenFlow,
                activeRootFlow,
                activeDocFlow,
                combine(isSidebarVisibleFlow, isInspectorVisibleFlow, statusTextFlow) { isSidebar, isInspector, status ->
                    Triple(isSidebar, isInspector, status)
                },
            ) { activeScreen, activeRoot, activeDoc, (isSidebar, isInspector, status) ->
                WorkbenchUiState(
                    activeScreen = activeScreen,
                    activeRootId = activeRoot,
                    activeDocId = activeDoc,
                    isSidebarVisible = isSidebar,
                    isInspectorVisible = isInspector,
                    statusText = status,
                    eventSink = eventSink,
                )
            }.collect { state ->
                stateFlow.value = state
            }
        }

        return stateFlow.asStateFlow()
    }
}
