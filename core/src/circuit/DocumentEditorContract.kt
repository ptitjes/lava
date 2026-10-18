package io.github.ptitjes.lava.core.circuit

import io.github.ptitjes.lava.core.repository.DocumentRepository
import io.github.ptitjes.lava.core.repository.PresenceCaret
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
public data class DocumentEditorScreen(
    val rootId: String,
    val docId: String,
) : CircuitScreen

public sealed interface DocumentEditorUiEvent : CircuitUiEvent {
    public data class InsertText(val offset: Int, val text: String) : DocumentEditorUiEvent
    public data class DeleteText(val offset: Int, val length: Int) : DocumentEditorUiEvent
    public data class UpdateCaret(val offset: Int, val selectionStart: Int? = null, val selectionEnd: Int? = null) : DocumentEditorUiEvent
    public data object Undo : DocumentEditorUiEvent
    public data object Redo : DocumentEditorUiEvent
    public data object Save : DocumentEditorUiEvent
}

public data class DocumentEditorUiState(
    val docId: String,
    val rootId: String,
    val title: String,
    val text: String,
    val lamportClock: Long = 0L,
    val isLoaded: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val remoteCarets: List<PresenceCaret> = emptyList(),
    val eventSink: (DocumentEditorUiEvent) -> Unit,
) : CircuitUiState

public class DocumentEditorPresenter(
    private val repository: DocumentRepository,
    private val screen: DocumentEditorScreen,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : Presenter<DocumentEditorUiState> {

    override fun present(scope: CoroutineScope): StateFlow<DocumentEditorUiState> {
        val eventSink: (DocumentEditorUiEvent) -> Unit = { event ->
            scope.launch(dispatcher) {
                when (event) {
                    is DocumentEditorUiEvent.InsertText -> {
                        repository.insertText(screen.rootId, screen.docId, event.offset, event.text)
                    }
                    is DocumentEditorUiEvent.DeleteText -> {
                        repository.deleteText(screen.rootId, screen.docId, event.offset, event.length)
                    }
                    is DocumentEditorUiEvent.UpdateCaret -> {
                        repository.updateLocalCaret(screen.docId, event.offset, event.selectionStart, event.selectionEnd)
                    }
                    is DocumentEditorUiEvent.Undo -> {
                        repository.undo(screen.rootId, screen.docId)
                    }
                    is DocumentEditorUiEvent.Redo -> {
                        repository.redo(screen.rootId, screen.docId)
                    }
                    is DocumentEditorUiEvent.Save -> {
                        repository.saveDocument(screen.rootId, screen.docId)
                    }
                }
            }
        }

        val docFlow = repository.observeDocument(screen.rootId, screen.docId)
        val presenceFlow = repository.observePresence(screen.docId)

        val stateFlow = MutableStateFlow(
            DocumentEditorUiState(
                docId = screen.docId,
                rootId = screen.rootId,
                title = screen.docId,
                text = "",
                isLoaded = false,
                eventSink = eventSink,
            )
        )

        scope.launch(dispatcher) {
            combine(docFlow, presenceFlow) { doc, presence ->
                DocumentEditorUiState(
                    docId = screen.docId,
                    rootId = screen.rootId,
                    title = doc.title,
                    text = doc.text,
                    lamportClock = doc.lamportClock,
                    isLoaded = doc.isLoaded,
                    canUndo = doc.canUndo,
                    canRedo = doc.canRedo,
                    remoteCarets = presence.remoteCarets,
                    eventSink = eventSink,
                )
            }.collect { state ->
                stateFlow.value = state
            }
        }

        return stateFlow.asStateFlow()
    }
}
