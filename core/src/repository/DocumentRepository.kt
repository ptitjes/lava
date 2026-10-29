package io.github.ptitjes.lava.core.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.DocumentSequence
import io.github.ptitjes.lava.core.coalescing.framePaced
import io.github.ptitjes.lava.core.editor.EditorSpan
import io.github.ptitjes.lava.core.session.DocumentSession
import io.github.ptitjes.lava.core.session.DocumentSessionHandle
import io.github.ptitjes.lava.core.session.DocumentSessionManager
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.tractat.kuilt.ext.tree.DurableStore
import us.tractat.kuilt.ext.tree.DurableStoreKeys

public sealed interface DocumentChangeEvent {
    public val docId: String
    public val rootId: String?

    public data class ContentChanged(
        override val docId: String,
        override val rootId: String?,
        val title: String,
        val markdownText: String,
        val causalWatermark: Int,
        val isLocal: Boolean = true,
    ) : DocumentChangeEvent

    public data class TitleChanged(
        override val docId: String,
        override val rootId: String?,
        val newTitle: String,
        val markdownText: String,
    ) : DocumentChangeEvent
}

public interface DocumentRepository : AutoCloseable {
    override fun close() {}
    public val activeSessions: StateFlow<Map<String, DocumentSession>> get() = MutableStateFlow(emptyMap())
    public val documentEvents: Flow<DocumentChangeEvent> get() = emptyFlow()

    public fun observeDocument(rootId: String, docId: String): StateFlow<DocumentState>
    public suspend fun insertText(rootId: String, docId: String, offset: Int, text: String)
    public suspend fun deleteText(rootId: String, docId: String, offset: Int, length: Int)
    public suspend fun replaceRange(rootId: String, docId: String, offset: Int, length: Int, replacement: String) {
        deleteText(rootId, docId, offset, length)
        insertText(rootId, docId, offset, replacement)
    }
    public suspend fun replaceText(rootId: String, docId: String, newText: String) {
        val currentLength = observeDocument(rootId, docId).value.text.length
        replaceRange(rootId, docId, 0, currentLength, newText)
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
    public suspend fun releaseSession(docId: String) {}

    public suspend fun applyChange(
        docId: String,
        rootId: String? = null,
        mutation: (DocumentSequence) -> Unit,
    ): Boolean = false

    public suspend fun readDocumentText(docId: String, rootId: String? = null): String = ""
    public suspend fun encodeDocumentState(docId: String): ByteArray? = null
    public suspend fun mergeRemoteDocumentState(docId: String, rootId: String? = null, remoteBytes: ByteArray): Boolean = false
    public suspend fun compactDocument(docId: String, maxOpsThreshold: Int = 100): Boolean = false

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

@OptIn(ExperimentalAtomicApi::class)
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
public class LavaDocumentRepository(
    public val store: DurableStore,
    public val treeRepository: TreeRepository,
    public val peerId: String = "peer-default",
    public val sessionManager: DocumentSessionManager = DocumentSessionManager(
        store = store,
        treeRepository = treeRepository,
        peerId = peerId,
    ),
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : DocumentRepository {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val _syncRepositoryFlow = MutableStateFlow<SyncRepository?>(null)
    public var syncRepository: SyncRepository?
        get() = _syncRepositoryFlow.value
        set(value) {
            _syncRepositoryFlow.update { value }
            sessionManager.syncRepository = value
        }
    internal val openDocuments: Map<String, DocumentSequence>
        get() = sessionManager.openDocuments
    private val documentFlows = AtomicReference<Map<String, MutableStateFlow<DocumentState>>>(emptyMap())
    private val presenceFlows = AtomicReference<Map<String, MutableStateFlow<PresenceState>>>(emptyMap())
    private val documentSpans = AtomicReference<Map<String, List<EditorSpan>>>(emptyMap())
    private val boundSessionFlows = AtomicReference<Set<String>>(emptySet())
    private val localCarets = AtomicReference<Map<String, Triple<Int, Int?, Int?>>>(emptyMap())

    private val _documentEvents = MutableSharedFlow<DocumentChangeEvent>(
        replay = 16,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val documentEvents: Flow<DocumentChangeEvent> = _documentEvents.asSharedFlow()
    override val activeSessions: StateFlow<Map<String, DocumentSession>> = sessionManager.activeSessions

    private val documentEventListeners = AtomicReference<List<(DocumentChangeEvent) -> Unit>>(emptyList())
    private val docMutationListeners = AtomicReference<List<(docId: String, rootId: String, text: String) -> Unit>>(emptyList())

    public fun addDocMutationListener(listener: (docId: String, rootId: String, text: String) -> Unit): AutoCloseable {
        docMutationListeners.update { it + listener }
        return AutoCloseable {
            docMutationListeners.update { it - listener }
        }
    }

    public fun addDocumentEventListener(listener: (DocumentChangeEvent) -> Unit): AutoCloseable {
        documentEventListeners.update { it + listener }
        return AutoCloseable {
            documentEventListeners.update { it - listener }
        }
    }

    private fun notifyDocumentEvent(event: DocumentChangeEvent) {
        for (listener in documentEventListeners.load()) {
            listener(event)
        }
    }

    init {
        sessionManager.onDocumentEvent = { event ->
            _documentEvents.tryEmit(event)
            notifyDocumentEvent(event)
        }
        addDocMutationListener { dId, _, text ->
            val flow = documentFlows.load()[dId]
            if (flow != null && flow.value.text != text) {
                flow.update {
                    it.copy(
                        text = text,
                        isLoaded = true,
                    )
                }
            }
        }
        (treeRepository as? LavaTreeRepository)?.addTitleListener { docId, rootId, newTitle ->
            handleTitleChanged(docId, rootId, newTitle)
        }
        scope.launch(dispatcher) {
            treeRepository.treeEvents.collect { event ->
                when (event) {
                    is TreeChangeEvent.NodeMutated -> {
                        val dId = event.docId
                        val title = event.title
                        if (dId != null && title != null) {
                            handleTitleChanged(dId, event.rootId, title)
                        }
                    }
                    is TreeChangeEvent.DocRefCreated -> {
                        handleTitleChanged(event.docId, event.rootId, event.title)
                    }
                    else -> {}
                }
            }
        }
    }

    override fun close() {
        scope.cancel()
    }

    public suspend fun compactDocument(
        docId: String,
        fugueCut: us.tractat.kuilt.crdt.VersionVector,
        spanCut: us.tractat.kuilt.crdt.VersionVector,
        clockCut: us.tractat.kuilt.crdt.VersionVector,
    ): Boolean = withContext(dispatcher) {
        val session = sessionManager.getSession(docId)
        val doc = if (session != null && !session.isDisposed) {
            session.documentSequence
        } else {
            DocumentSequence.load(store, docId, peerId) ?: return@withContext false
        }
        doc.compact(fugueCut, spanCut, clockCut)
        doc.save(store, docId)
        true
    }

    public fun peekDocumentText(docId: String): String? {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            return existingSession.documentSequence.text()
        }
        openDocuments[docId]?.let { return it.text() }
        documentFlows.load()[docId]?.value?.takeIf { it.isLoaded }?.let { return it.text }
        return null
    }

    private fun handleTitleChanged(docId: String, rootId: String, newTitle: String) {
        val session = sessionManager.getSession(docId)
        session?.updateTitle(newTitle)
        val flow = documentFlows.load()[docId]
        if (flow != null) {
            flow.update { it.copy(title = newTitle) }
        }
        val syncText = peekDocumentText(docId)
        if (syncText != null) {
            val event = DocumentChangeEvent.TitleChanged(
                docId = docId,
                rootId = rootId,
                newTitle = newTitle,
                markdownText = syncText,
            )
            _documentEvents.tryEmit(event)
            notifyDocumentEvent(event)
        } else {
            scope.launch(dispatcher) {
                val text = peekDocumentText(docId)
                    ?: runSuspendCatching { DocumentSequence.load(store, docId, peerId)?.text() }.getOrNull()
                    ?: ""
                val event = DocumentChangeEvent.TitleChanged(
                    docId = docId,
                    rootId = rootId,
                    newTitle = newTitle,
                    markdownText = text,
                )
                _documentEvents.emit(event)
                notifyDocumentEvent(event)
            }
        }
    }

    override fun getDocumentSpans(docId: String): List<EditorSpan> {
        return documentSpans.load()[docId] ?: emptyList()
    }

    override fun setDocumentSpans(docId: String, spans: List<EditorSpan>) {
        documentSpans.update { it + (docId to spans) }
        val flow = documentFlows.load()[docId]
        if (flow != null) {
            flow.update { it.copy(lamportClock = it.lamportClock + 1L) }
        }
    }

    private val boundSequences = AtomicReference<Set<DocumentSequence>>(emptySet())

    private fun bindSequenceListener(rootId: String, docId: String, docSeq: DocumentSequence) {
        var added = false
        boundSequences.update { current ->
            if (docSeq in current) {
                added = false
                current
            } else {
                added = true
                current + docSeq
            }
        }
        if (added) {
            docSeq.addMutationListener {
                val existingSession = sessionManager.getSession(docId)
                val title = existingSession?.title
                    ?: documentFlows.load()[docId]?.value?.title?.takeIf { it.isNotBlank() && it != docId }
                    ?: (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)?.findDocNode(docId)?.name
                    ?: docId
                existingSession?.updateContentState(title)
                val (flow, _) = getOrCreateDocumentFlow(docId, rootId, isLoaded = true)
                val text = docSeq.text()
                flow.update {
                    DocumentState(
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
            }
        }
    }

    override suspend fun acquireSession(rootId: String, docId: String): DocumentSessionHandle {
        val handle = sessionManager.acquireSession(rootId, docId)
        bindSequenceListener(rootId, docId, handle.session.documentSequence)
        bindSessionState(docId, handle.session.contentState)
        return handle
    }

    override suspend fun releaseSession(docId: String): Unit = scope.async {
        val session = sessionManager.getSession(docId)
        if (session != null) {
            session.documentSequence.flushActiveGroup()
            session.documentSequence.save(store, docId)
            sessionManager.releaseAndEvict(docId)
        }
    }.await()

    private fun bindSessionState(docId: String, sessionStateFlow: StateFlow<DocumentState>) {
        var added = false
        boundSessionFlows.update { current ->
            if (docId in current) {
                added = false
                current
            } else {
                added = true
                current + docId
            }
        }
        if (added) {
            scope.launch(dispatcher) {
                sessionStateFlow.collect { state ->
                    val (flow, _) = getOrCreateDocumentFlow(docId, state.rootId, isLoaded = state.isLoaded)
                    flow.update { state }
                }
            }
        }
    }

    override fun observeDocument(rootId: String, docId: String): StateFlow<DocumentState> {
        val (documentFlow, created) = getOrCreateDocumentFlow(docId, rootId, false)

        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            bindSequenceListener(rootId, docId, existingSession.documentSequence)
            bindSessionState(docId, existingSession.contentState)
            documentFlow.update { existingSession.contentState.value }
        }

        if (created) {
            scope.launch(dispatcher) {
                val docSeq = existingSession?.documentSequence
                    ?: sessionManager.getOrLoadDocumentSequence(docId)

                bindSequenceListener(rootId, docId, docSeq)
                val currentTitle = sessionManager.getSession(docId)?.title
                    ?: documentFlows.load()[docId]?.value?.title?.takeIf { it.isNotBlank() && it != docId }
                    ?: treeRepository.findDocTitle(docId)
                    ?: docId
                val text = docSeq.text()
                documentFlow.update {
                    DocumentState(
                        docId = docId,
                        rootId = rootId,
                        title = currentTitle,
                        text = text,
                        lamportClock = docSeq.lamportClock,
                        isLoaded = true,
                        canUndo = docSeq.undoManager.canUndo(),
                        canRedo = docSeq.undoManager.canRedo(),
                    )
                }
                existingSession?.updateContentState(currentTitle)
            }
        }

        return documentFlow.asStateFlow()
    }

    override suspend fun insertText(rootId: String, docId: String, offset: Int, text: String): Unit = scope.async {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.insertText(offset, text)
            updateDocumentFlow(docId, rootId, existingSession.contentState.value)
        } else {
            applyChange(docId = docId, rootId = rootId) { docSeq ->
                for (i in text.indices) {
                    docSeq.insertAt(offset + i, text[i])
                }
            }
            Unit
        }
    }.await()

    override suspend fun deleteText(rootId: String, docId: String, offset: Int, length: Int): Unit = scope.async {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.deleteText(offset, length)
            updateDocumentFlow(docId, rootId, existingSession.contentState.value)
        } else {
            applyChange(docId = docId, rootId = rootId) { docSeq ->
                repeat(length) {
                    docSeq.removeAt(offset)
                }
            }
            Unit
        }
    }.await()

    override suspend fun replaceRange(rootId: String, docId: String, offset: Int, length: Int, replacement: String): Unit = scope.async {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.replaceRange(offset, length, replacement)
            updateDocumentFlow(docId, rootId, existingSession.contentState.value)
        } else {
            applyChange(docId = docId, rootId = rootId) { docSeq ->
                docSeq.replaceRange(offset, length, replacement)
            }
            Unit
        }
    }.await()

    override suspend fun replaceText(rootId: String, docId: String, newText: String): Unit = scope.async {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.replaceText(newText)
            updateDocumentFlow(docId, rootId, existingSession.contentState.value)
        } else {
            applyChange(docId = docId, rootId = rootId) { docSeq ->
                docSeq.replaceRange(0, docSeq.length(), newText)
            }
            Unit
        }
    }.await()

    override suspend fun undo(rootId: String, docId: String): Boolean = scope.async {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            val res = existingSession.undo()
            updateDocumentFlow(docId, rootId, existingSession.contentState.value)
            res
        } else {
            val docSeq = DocumentSequence.load(store, docId, peerId) ?: return@async false
            val success = docSeq.undo()
            if (success) {
                docSeq.save(store, docId)
                val title = treeRepository.findDocTitle(docId) ?: docId
                val text = docSeq.text()
                _documentEvents.emit(
                    DocumentChangeEvent.ContentChanged(
                        docId = docId,
                        rootId = rootId,
                        title = title,
                        markdownText = text,
                        causalWatermark = docSeq.lamportClock.toInt(),
                        isLocal = true,
                    )
                )
                val flow = getDocumentFlow(docId, rootId, isLoaded = true)
                flow.update {
                    DocumentState(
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
            }
            success
        }
    }.await()

    override suspend fun redo(rootId: String, docId: String): Boolean = scope.async {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            val res = existingSession.redo()
            updateDocumentFlow(docId, rootId, existingSession.contentState.value)
            res
        } else {
            val docSeq = DocumentSequence.load(store, docId, peerId) ?: return@async false
            val success = docSeq.redo()
            if (success) {
                docSeq.save(store, docId)
                val title = treeRepository.findDocTitle(docId) ?: docId
                val text = docSeq.text()
                _documentEvents.emit(
                    DocumentChangeEvent.ContentChanged(
                        docId = docId,
                        rootId = rootId,
                        title = title,
                        markdownText = text,
                        causalWatermark = docSeq.lamportClock.toInt(),
                        isLocal = true,
                    )
                )
                val flow = getDocumentFlow(docId, rootId, isLoaded = true)
                flow.update {
                    DocumentState(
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
            }
            success
        }
    }.await()

    override suspend fun renameDocument(rootId: String, docId: String, newName: String): Boolean = scope.async {
        val existingSession = sessionManager.getSession(docId)
        val success = if (existingSession != null && !existingSession.isDisposed) {
            existingSession.rename(newName)
            true
        } else {
            val root = (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)
            val nodeId = root?.findDocNode(docId)?.nodeId ?: docId
            treeRepository.renameNode(rootId, nodeId, newName)
        }
        if (success) {
            handleTitleChanged(docId, rootId, newName)
        }
        success
    }.await()

    override suspend fun saveDocument(rootId: String, docId: String): Unit = scope.async {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.save()
        }
    }.await()

    override suspend fun applyChange(
        docId: String,
        rootId: String?,
        mutation: (DocumentSequence) -> Unit,
    ): Boolean = scope.async {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            mutation(existingSession.documentSequence)
            existingSession.documentSequence.flushActiveGroup()
            existingSession.documentSequence.save(store, docId)
            broadcastDocumentMutation(docId)
            existingSession.updateContentState()
            val event = DocumentChangeEvent.ContentChanged(
                docId = docId,
                rootId = rootId ?: existingSession.rootId,
                title = existingSession.title,
                markdownText = existingSession.documentSequence.text(),
                causalWatermark = existingSession.documentSequence.lamportClock.toInt(),
                isLocal = true,
            )
            _documentEvents.emit(event)
            notifyDocumentEvent(event)
            updateDocumentFlow(docId, rootId ?: existingSession.rootId, existingSession.contentState.value)
            true
        } else {
            val docSeq = sessionManager.getOrLoadDocumentSequence(docId)
            mutation(docSeq)
            docSeq.flushActiveGroup()
            docSeq.save(store, docId)
            val effectiveRootId = rootId ?: ""
            val title = treeRepository.findDocTitle(docId) ?: docId
            broadcastDocumentMutation(docId)
            val text = docSeq.text()
            val event = DocumentChangeEvent.ContentChanged(
                docId = docId,
                rootId = effectiveRootId,
                title = title,
                markdownText = text,
                causalWatermark = docSeq.lamportClock.toInt(),
                isLocal = true,
            )
            _documentEvents.emit(event)
            notifyDocumentEvent(event)
            val flow = getDocumentFlow(docId, effectiveRootId, isLoaded = true)
            flow.update {
                DocumentState(
                    docId = docId,
                    rootId = effectiveRootId,
                    title = title,
                    text = text,
                    lamportClock = docSeq.lamportClock,
                    isLoaded = true,
                    canUndo = docSeq.undoManager.canUndo(),
                    canRedo = docSeq.undoManager.canRedo(),
                )
            }
            true
        }
    }.await()

    private suspend fun broadcastDocumentMutation(docId: String) {
        val reps = syncRepository?.getDocumentReplicators(docId).orEmpty()
        reps.forEach { it.broadcast() }
    }

    override suspend fun readDocumentText(docId: String, rootId: String?): String = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.documentSequence.text()
        } else {
            val docSeq = DocumentSequence.load(store, docId, peerId)
            docSeq?.text() ?: store.read(DurableStoreKeys.docText(docId))?.decodeToString() ?: ""
        }
    }

    override suspend fun encodeDocumentState(docId: String): ByteArray? = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.documentSequence.encode()
        } else {
            val docSeq = DocumentSequence.load(store, docId, peerId)
            docSeq?.encode() ?: store.read(DurableStoreKeys.docContent(docId))
        }
    }

    override suspend fun mergeRemoteDocumentState(
        docId: String,
        rootId: String?,
        remoteBytes: ByteArray,
    ): Boolean = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            val res = existingSession.mergeRemoteState(remoteBytes)
            updateDocumentFlow(docId, rootId ?: existingSession.rootId, existingSession.contentState.value)
            res
        } else {
            val docSeq = DocumentSequence.load(store, docId, peerId) ?: DocumentSequence(replicaId = peerId)
            val success = docSeq.merge(remoteBytes)
            if (success) {
                docSeq.save(store, docId)
                val effectiveRootId = rootId ?: ""
                val title = treeRepository.findDocTitle(docId) ?: docId
                val text = docSeq.text()
                val event = DocumentChangeEvent.ContentChanged(
                    docId = docId,
                    rootId = effectiveRootId,
                    title = title,
                    markdownText = text,
                    causalWatermark = docSeq.lamportClock.toInt(),
                    isLocal = false,
                )
                _documentEvents.emit(event)
                notifyDocumentEvent(event)
                val flow = getDocumentFlow(docId, effectiveRootId, isLoaded = true)
                flow.update {
                    DocumentState(
                        docId = docId,
                        rootId = effectiveRootId,
                        title = title,
                        text = text,
                        lamportClock = docSeq.lamportClock,
                        isLoaded = true,
                        canUndo = docSeq.undoManager.canUndo(),
                        canRedo = docSeq.undoManager.canRedo(),
                    )
                }
            }
            success
        }
    }

    override suspend fun compactDocument(docId: String, maxOpsThreshold: Int): Boolean = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            val compacted = existingSession.documentSequence.compact(maxOpsThreshold)
            if (compacted) {
                existingSession.documentSequence.save(store, docId)
                existingSession.updateContentState()
                updateDocumentFlow(docId, existingSession.rootId, existingSession.contentState.value)
            }
            compacted
        } else {
            val docSeq = DocumentSequence.load(store, docId, peerId) ?: return@withContext false
            val compacted = docSeq.compact(maxOpsThreshold)
            if (compacted) {
                docSeq.save(store, docId)
            }
            compacted
        }
    }

    private fun updateDocumentFlow(docId: String, rootId: String, state: DocumentState) {
        val flow = getDocumentFlow(docId, rootId, isLoaded = state.isLoaded)
        flow.update { state }
    }

    private fun getOrCreateDocumentFlow(
        docId: String,
        rootId: String,
        isLoaded: Boolean,
    ): Pair<MutableStateFlow<DocumentState>, Boolean> {
        var created = false
        var flow = documentFlows.load()[docId]
        if (flow == null) {
            val existing = sessionManager.getSession(docId)
            val existingSeq = existing?.documentSequence ?: openDocuments[docId]
            val initialText = existingSeq?.text() ?: ""
            val initialLamport = existingSeq?.lamportClock ?: 0L
            val initialTitle = existing?.title ?: (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)?.findDocNode(docId)?.name ?: docId
            val candidate = MutableStateFlow(
                DocumentState(
                    docId = docId,
                    rootId = rootId,
                    title = initialTitle,
                    text = initialText,
                    lamportClock = initialLamport,
                    isLoaded = isLoaded || initialText.isNotEmpty(),
                )
            )
            while (true) {
                val current = documentFlows.load()
                val found = current[docId]
                if (found != null) {
                    flow = found
                    created = false
                    break
                }
                if (documentFlows.compareAndSet(current, current + (docId to candidate))) {
                    flow = candidate
                    created = true
                    break
                }
            }
        }
        val existingSeq = sessionManager.getSession(docId)?.takeIf { !it.isDisposed }?.documentSequence
            ?: openDocuments[docId]
        if (existingSeq != null) {
            val text = existingSeq.text()
            if (text.isNotEmpty() && flow.value.text.isEmpty()) {
                flow.update {
                    it.copy(
                        text = text,
                        lamportClock = existingSeq.lamportClock,
                        isLoaded = true,
                    )
                }
            }
        }
        return flow to created
    }

    internal fun getDocumentFlow(
        docId: String,
        rootId: String,
        isLoaded: Boolean,
    ): MutableStateFlow<DocumentState> = getOrCreateDocumentFlow(docId, rootId, isLoaded).first

    public fun handleRemoteDocumentMerged(docId: String, rootId: String, docSeq: DocumentSequence) {
        val existingSession = sessionManager.getSession(docId)
        val title = existingSession?.title
            ?: documentFlows.load()[docId]?.value?.title?.takeIf { it.isNotBlank() && it != docId }
            ?: (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)?.findDocNode(docId)?.name
            ?: docId
        existingSession?.updateContentState(title)
        val flow = getDocumentFlow(docId, rootId, isLoaded = true)
        val text = docSeq.text()
        flow.update {
            DocumentState(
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
        val event = DocumentChangeEvent.ContentChanged(
            docId = docId,
            rootId = rootId,
            title = title,
            markdownText = text,
            causalWatermark = docSeq.lamportClock.toInt(),
            isLocal = false,
        )
        _documentEvents.tryEmit(event)
        notifyDocumentEvent(event)
        for (listener in docMutationListeners.load()) {
            listener(docId, rootId, text)
        }
    }

    private fun getOrCreatePresenceFlow(docId: String): Pair<MutableStateFlow<PresenceState>, Boolean> {
        presenceFlows.load()[docId]?.let { return it to false }
        val candidate = MutableStateFlow(PresenceState(docId = docId, localPeerId = peerId))
        while (true) {
            val current = presenceFlows.load()
            current[docId]?.let { return it to false }
            if (presenceFlows.compareAndSet(current, current + (docId to candidate))) {
                return candidate to true
            }
        }
    }

    override fun observePresence(docId: String): StateFlow<PresenceState> {
        val (flow, created) = getOrCreatePresenceFlow(docId)
        if (created) {
            scope.launch(dispatcher) {
                _syncRepositoryFlow.collectLatest { syncRepo ->
                    val presenceFlowSource = syncRepo?.observePresenceChannels(docId)
                    if (presenceFlowSource != null) {
                        presenceFlowSource.collectLatest { channels ->
                            val savedCaret = localCarets.load()[docId]
                            if (savedCaret != null) {
                                for (ch in channels) {
                                    ch.setCursor(savedCaret.first)
                                    if (savedCaret.second != null && savedCaret.third != null) {
                                        ch.setSelection(savedCaret.second!!, savedCaret.third!!)
                                    }
                                }
                            }
                            if (channels.isEmpty()) {
                                flow.update {
                                    PresenceState(
                                        docId = docId,
                                        localPeerId = peerId,
                                        remoteCarets = emptyList(),
                                    )
                                }
                            } else {
                                combine(channels.map { it.presence }) { presenceMaps ->
                                    val merged = linkedMapOf<String, io.github.ptitjes.lava.core.PeerPresence>()
                                    for (map in presenceMaps) {
                                        for ((peer, p) in map) {
                                            if (peer != peerId) {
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
                                    flow.update {
                                        PresenceState(
                                            docId = docId,
                                            localPeerId = peerId,
                                            remoteCarets = remote,
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        flow.update {
                            PresenceState(
                                docId = docId,
                                localPeerId = peerId,
                                remoteCarets = emptyList(),
                            )
                        }
                    }
                }
            }
        }
        return flow.asStateFlow()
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
        localCarets.update { it + (docId to Triple(offset, selectionStart, selectionEnd)) }
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.updateLocalCaret(offset, selectionStart, selectionEnd)
            return@withContext
        }

        val channels = syncRepository?.getPresenceChannels(docId).orEmpty()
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
