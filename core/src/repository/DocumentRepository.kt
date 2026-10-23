package io.github.ptitjes.lava.core.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.DocumentSequence
import io.github.ptitjes.lava.core.LavaEngine
import io.github.ptitjes.lava.core.coalescing.framePaced
import io.github.ptitjes.lava.core.editor.EditorSpan
import io.github.ptitjes.lava.core.session.DocumentSessionHandle
import io.github.ptitjes.lava.core.session.DocumentSessionManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

public interface DocumentRepository {
    public fun observeDocument(rootId: String, docId: String): StateFlow<DocumentState>
    public suspend fun insertText(rootId: String, docId: String, offset: Int, text: String)
    public suspend fun deleteText(rootId: String, docId: String, offset: Int, length: Int)
    public suspend fun replaceRange(rootId: String, docId: String, offset: Int, length: Int, replacement: String) {
        deleteText(rootId, docId, offset, length)
        insertText(rootId, docId, offset, replacement)
    }
    public suspend fun undo(rootId: String, docId: String): Boolean
    public suspend fun redo(rootId: String, docId: String): Boolean
    public suspend fun renameDocument(rootId: String, docId: String, newName: String): Boolean
    public suspend fun saveDocument(rootId: String, docId: String)
    public fun observePresence(docId: String): StateFlow<PresenceState>
    public fun observePresenceFramePaced(docId: String, frameDurationMs: Long = 16L): Flow<PresenceState>
    public suspend fun updateLocalCaret(
        docId: String,
        offset: Int,
        selectionStart: Int? = null,
        selectionEnd: Int? = null
    )

    public suspend fun acquireSession(rootId: String, docId: String): DocumentSessionHandle
    public fun getDocumentSpans(docId: String): List<EditorSpan> = emptyList()
    public fun setDocumentSpans(docId: String, spans: List<EditorSpan>) {}
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
public class LavaDocumentRepository(
    private val engine: LavaEngine,
    public val sessionManager: DocumentSessionManager = engine.sessionManager,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : DocumentRepository {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val documentFlows = mutableMapOf<String, MutableStateFlow<DocumentState>>()
    private val presenceFlows = mutableMapOf<String, MutableStateFlow<PresenceState>>()
    private val documentSpans = mutableMapOf<String, List<EditorSpan>>()

    init {
        engine.addTitleListener { docId, _, newTitle ->
            val flow = documentFlows[docId]
            if (flow != null) {
                flow.value = flow.value.copy(title = newTitle)
            }
        }
    }

    override fun getDocumentSpans(docId: String): List<EditorSpan> {
        return documentSpans[docId] ?: emptyList()
    }

    override fun setDocumentSpans(docId: String, spans: List<EditorSpan>) {
        documentSpans[docId] = spans
    }

    override suspend fun acquireSession(rootId: String, docId: String): DocumentSessionHandle {
        return sessionManager.acquireSession(rootId, docId)
    }

    override fun observeDocument(rootId: String, docId: String): StateFlow<DocumentState> {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            return existingSession.contentState
        }

        val documentFlow = getDocumentFlow(docId, rootId, false)

        scope.launch(dispatcher) {
            val docSeq = engine.openDocument(docId, rootId)
            val title = engine.getDocumentTitle(rootId, docId)
            val text = docSeq.text()
            documentFlow.value = DocumentState(
                docId = docId,
                rootId = rootId,
                title = title,
                text = text,
                lamportClock = docSeq.lamportClock,
                isLoaded = true,
                canUndo = docSeq.undoManager.canUndo(),
                canRedo = docSeq.undoManager.canRedo(),
            )
        }

        return documentFlow.asStateFlow()
    }

    override suspend fun insertText(rootId: String, docId: String, offset: Int, text: String): Unit =
        applyChange(rootId, docId) { docSeq ->
            for (i in text.indices) {
                docSeq.insertAt(offset + i, text[i])
            }
        }

    override suspend fun deleteText(rootId: String, docId: String, offset: Int, length: Int): Unit =
        applyChange(rootId, docId) { docSeq ->
            repeat(length) {
                docSeq.removeAt(offset)
            }
        }

    override suspend fun replaceRange(rootId: String, docId: String, offset: Int, length: Int, replacement: String): Unit =
        applyChange(rootId, docId) { docSeq ->
            docSeq.replaceRange(offset, length, replacement)
        }

    override suspend fun undo(rootId: String, docId: String): Boolean =
        applyChange(rootId, docId, flush = false) { docSeq ->
            docSeq.undo()
        }

    override suspend fun redo(rootId: String, docId: String): Boolean =
        applyChange(rootId, docId, flush = false) { docSeq ->
            docSeq.redo()
        }

    override suspend fun renameDocument(rootId: String, docId: String, newName: String): Boolean = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        val success = if (existingSession != null && !existingSession.isDisposed) {
            existingSession.rename(newName)
            true
        } else {
            val root = engine.openRoot(rootId)
            val renamed = root?.renameDocument(docId, newName) ?: false
            if (renamed) {
                engine.indexDocumentText(docId, rootId, newName)
            }
            renamed
        }
        val flow = documentFlows[docId]
        if (flow != null) {
            flow.value = flow.value.copy(title = newName)
        }
        success
    }

    override suspend fun saveDocument(rootId: String, docId: String): Unit = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        val docSeq = if (existingSession != null && !existingSession.isDisposed) {
            existingSession.documentSequence
        } else {
            engine.openDocument(docId, rootId)
        }
        docSeq.save(engine.store, docId)
    }

    private suspend fun <T> applyChange(
        rootId: String,
        docId: String,
        flush: Boolean = true,
        block: (DocumentSequence) -> T,
    ): T = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        val docSeq = if (existingSession != null && !existingSession.isDisposed) {
            existingSession.documentSequence
        } else {
            engine.openDocument(docId, rootId)
        }

        val result = block(docSeq)
        if (result != false) {
            if (flush) {
                docSeq.flushActiveGroup()
            }
            val title = existingSession?.title ?: engine.getDocumentTitle(rootId, docId)
            engine.indexDocumentText(docId, rootId, title)
            existingSession?.updateContentState()

            val flow = getDocumentFlow(docId, rootId, isLoaded = true)

            flow.value = DocumentState(
                docId = docId,
                rootId = rootId,
                title = title,
                text = docSeq.text(),
                lamportClock = docSeq.lamportClock,
                isLoaded = true,
                canUndo = docSeq.undoManager.canUndo(),
                canRedo = docSeq.undoManager.canRedo(),
            )
        }
        result
    }

    private fun getDocumentFlow(
        docId: String,
        rootId: String,
        isLoaded: Boolean
    ): MutableStateFlow<DocumentState> = documentFlows.getOrPut(docId) {
        MutableStateFlow(DocumentState(docId = docId, rootId = rootId, title = docId, text = "", isLoaded = isLoaded))
    }

    override fun observePresence(docId: String): StateFlow<PresenceState> {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            return existingSession.presenceState
        }

        return presenceFlows.getOrPut(docId) {
            val initial = PresenceState(docId = docId, localPeerId = engine.peerId)
            val flow = MutableStateFlow(initial)
            val channel = engine.getPresenceChannel(docId)
            if (channel != null) {
                scope.launch(dispatcher) {
                    channel.presence.collect { presenceMap ->
                        val remote = presenceMap.values.filter { it.peerId != engine.peerId }.map {
                            PresenceCaret(
                                peerId = it.peerId,
                                displayName = it.peerId,
                                offset = it.cursor.index,
                                selectionStart = it.selection?.start,
                                selectionEnd = it.selection?.end,
                                colorIndex = it.peerId.hashCode().mod(12),
                                lastActiveTimestamp = it.updatedAt,
                            )
                        }
                        flow.value = PresenceState(
                            docId = docId,
                            localPeerId = engine.peerId,
                            remoteCarets = remote,
                        )
                    }
                }
            }
            flow
        }.asStateFlow()
    }

    override fun observePresenceFramePaced(docId: String, frameDurationMs: Long): Flow<PresenceState> {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            return existingSession.presenceState.framePaced(frameDurationMs)
        }
        return observePresence(docId).framePaced(frameDurationMs)
    }

    override suspend fun updateLocalCaret(
        docId: String,
        offset: Int,
        selectionStart: Int?,
        selectionEnd: Int?,
    ): Unit = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.updateLocalCaret(offset, selectionStart, selectionEnd)
            return@withContext
        }

        val channel = engine.getPresenceChannel(docId) ?: return@withContext
        channel.setCursor(offset)
        if (selectionStart != null && selectionEnd != null) {
            channel.setSelection(selectionStart, selectionEnd)
        } else {
            channel.clearSelection()
        }
    }
}
