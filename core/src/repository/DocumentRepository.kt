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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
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
    public fun setFormatting(rootId: String, docId: String, span: EditorSpan) {
        val current = getDocumentSpans(docId).filter { it.spanId != span.spanId }
        setDocumentSpans(docId, current + span)
    }
    public fun removeFormatting(rootId: String, docId: String, spanId: String) {
        setDocumentSpans(docId, getDocumentSpans(docId).filter { it.spanId != spanId })
    }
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
    private val boundSequences = mutableSetOf<DocumentSequence>()
    private val boundSessionFlows = mutableSetOf<String>()
    private val localCarets = mutableMapOf<String, Triple<Int, Int?, Int?>>()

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
        val flow = documentFlows[docId]
        if (flow != null) {
            flow.value = flow.value.copy(lamportClock = flow.value.lamportClock + 1L)
        }
    }

    override suspend fun acquireSession(rootId: String, docId: String): DocumentSessionHandle {
        val handle = sessionManager.acquireSession(rootId, docId)
        val docSeq = handle.session.documentSequence
        bindSequenceListener(rootId, docId, docSeq)
        bindSessionState(docId, handle.session.contentState)
        return handle
    }

    private fun bindSessionState(docId: String, sessionStateFlow: StateFlow<DocumentState>) {
        if (boundSessionFlows.add(docId)) {
            scope.launch(dispatcher) {
                sessionStateFlow.collect { state ->
                    val flow = getDocumentFlow(docId, state.rootId, isLoaded = state.isLoaded)
                    flow.value = state
                }
            }
        }
    }

    private fun bindSequenceListener(rootId: String, docId: String, docSeq: DocumentSequence) {
        if (boundSequences.add(docSeq)) {
            docSeq.addMutationListener {
                val effectiveRootId = engine.docRootIds[docId] ?: rootId
                val existingSession = sessionManager.getSession(docId)
                val title = existingSession?.title
                    ?: documentFlows[docId]?.value?.title?.takeIf { it.isNotBlank() && it != docId }
                    ?: engine.peekDocumentTitle(effectiveRootId, docId)
                existingSession?.updateContentState()
                val flow = getDocumentFlow(docId, effectiveRootId, isLoaded = true)
                flow.value = DocumentState(
                    docId = docId,
                    rootId = effectiveRootId,
                    title = title,
                    text = docSeq.text(),
                    lamportClock = docSeq.lamportClock,
                    isLoaded = true,
                    canUndo = docSeq.undoManager.canUndo(),
                    canRedo = docSeq.undoManager.canRedo(),
                )
            }
        }
    }

    override fun observeDocument(rootId: String, docId: String): StateFlow<DocumentState> {
        val documentFlow = getDocumentFlow(docId, rootId, false)

        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            bindSequenceListener(rootId, docId, existingSession.documentSequence)
            bindSessionState(docId, existingSession.contentState)
            documentFlow.value = existingSession.contentState.value
        } else {
            val openSeq = engine.openDocuments[docId]
            if (openSeq != null) {
                bindSequenceListener(rootId, docId, openSeq)
                val title = engine.peekDocumentTitle(rootId, docId)
                documentFlow.value = DocumentState(
                    docId = docId,
                    rootId = rootId,
                    title = title,
                    text = openSeq.text(),
                    lamportClock = openSeq.lamportClock,
                    isLoaded = true,
                    canUndo = openSeq.undoManager.canUndo(),
                    canRedo = openSeq.undoManager.canRedo(),
                )
            }
        }

        scope.launch(dispatcher) {
            val docSeq = engine.openDocument(docId, rootId)
            bindSequenceListener(rootId, docId, docSeq)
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
            sessionManager.getSession(docId)?.updateContentState(title)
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
                engine.notifyTitleChanged(docId, rootId, newName)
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
        bindSequenceListener(rootId, docId, docSeq)

        val result = block(docSeq)
        if (result != false) {
            if (flush) {
                docSeq.flushActiveGroup()
            }
            val title = existingSession?.title ?: engine.getDocumentTitle(rootId, docId)
            docSeq.save(engine.store, docId)
            engine.indexDocumentText(docId, rootId, title)
            engine.getDocumentReplicators(docId).forEach { it.broadcast() }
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

    internal fun getDocumentFlow(
        docId: String,
        rootId: String,
        isLoaded: Boolean
    ): MutableStateFlow<DocumentState> {
        val flow = documentFlows.getOrPut(docId) {
            val openSeq = engine.openDocuments[docId]
            val initialText = openSeq?.text() ?: ""
            val initialLamport = openSeq?.lamportClock ?: 0L
            val initialTitle = engine.peekDocumentTitle(rootId, docId)
            val created = MutableStateFlow(
                DocumentState(
                    docId = docId,
                    rootId = rootId,
                    title = initialTitle,
                    text = initialText,
                    lamportClock = initialLamport,
                    isLoaded = isLoaded || initialText.isNotEmpty(),
                )
            )
            if (openSeq != null) {
                bindSequenceListener(rootId, docId, openSeq)
            }
            created
        }
        val openSeq = engine.openDocuments[docId]
        if (openSeq != null) {
            bindSequenceListener(rootId, docId, openSeq)
            if (openSeq.text().isNotEmpty() && flow.value.text.isEmpty()) {
                flow.value = flow.value.copy(
                    text = openSeq.text(),
                    lamportClock = openSeq.lamportClock,
                    isLoaded = true,
                )
            }
        }
        return flow
    }

    override fun observePresence(docId: String): StateFlow<PresenceState> {
        return presenceFlows.getOrPut(docId) {
            val initial = PresenceState(docId = docId, localPeerId = engine.peerId)
            val flow = MutableStateFlow(initial)
            scope.launch(dispatcher) {
                engine.observePresenceChannels(docId).collectLatest { channels ->
                    val savedCaret = localCarets[docId]
                    if (savedCaret != null) {
                        for (ch in channels) {
                            ch.setCursor(savedCaret.first)
                            if (savedCaret.second != null && savedCaret.third != null) {
                                ch.setSelection(savedCaret.second!!, savedCaret.third!!)
                            }
                        }
                    }
                    if (channels.isEmpty()) {
                        flow.value = PresenceState(
                            docId = docId,
                            localPeerId = engine.peerId,
                            remoteCarets = emptyList(),
                        )
                    } else {
                        combine(channels.map { it.presence }) { presenceMaps ->
                            val merged = linkedMapOf<String, io.github.ptitjes.lava.core.PeerPresence>()
                            for (map in presenceMaps) {
                                for ((peer, p) in map) {
                                    if (peer != engine.peerId) {
                                        val prev = merged[peer]
                                        if (prev == null || p.updatedAt >= prev.updatedAt) {
                                            merged[peer] = p
                                        }
                                    }
                                }
                            }
                            merged.values.map {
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
                        }.collect { remote ->
                            flow.value = PresenceState(
                                docId = docId,
                                localPeerId = engine.peerId,
                                remoteCarets = remote,
                            )
                        }
                    }
                }
            }
            flow
        }.asStateFlow()
    }

    override fun observePresenceFramePaced(docId: String, frameDurationMs: Long): Flow<PresenceState> {
        return observePresence(docId).framePaced(frameDurationMs)
    }

    override suspend fun updateLocalCaret(
        docId: String,
        offset: Int,
        selectionStart: Int?,
        selectionEnd: Int?,
    ): Unit = withContext(dispatcher) {
        localCarets[docId] = Triple(offset, selectionStart, selectionEnd)
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.updateLocalCaret(offset, selectionStart, selectionEnd)
            return@withContext
        }

        val channels = engine.getPresenceChannels(docId)
        for (channel in channels) {
            channel.setCursor(offset)
            if (selectionStart != null && selectionEnd != null) {
                channel.setSelection(selectionStart, selectionEnd)
            } else {
                channel.clearSelection()
            }
        }
    }
}
