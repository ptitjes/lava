package io.github.ptitjes.lava.core.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.DocumentSequence
import io.github.ptitjes.lava.core.LavaEngine
import io.github.ptitjes.lava.core.coalescing.framePaced
import io.github.ptitjes.lava.core.editor.EditorSpan
import io.github.ptitjes.lava.core.session.DocumentSession
import io.github.ptitjes.lava.core.session.DocumentSessionHandle
import io.github.ptitjes.lava.core.session.DocumentSessionManager
import io.github.ptitjes.lava.core.util.lavaSynchronized
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
public class LavaDocumentRepository(
    public val store: DurableStore,
    public val treeRepository: TreeRepository,
    public val peerId: String = "peer-default",
    public var engine: LavaEngine? = null,
    public val sessionManager: DocumentSessionManager = engine?.sessionManager ?: DocumentSessionManager(
        store = store,
        treeRepository = treeRepository,
        peerId = peerId,
        engine = engine,
    ),
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : DocumentRepository {

    @Inject
    public constructor(
        store: DurableStore,
        treeRepository: TreeRepository,
        sessionManager: DocumentSessionManager,
        peerId: String,
    ) : this(
        store = store,
        treeRepository = treeRepository,
        peerId = peerId,
        engine = null,
        sessionManager = sessionManager,
        dispatcher = Dispatchers.Default,
    )

    public constructor(
        engine: LavaEngine,
        treeRepository: TreeRepository,
        sessionManager: DocumentSessionManager,
    ) : this(
        store = engine.store,
        treeRepository = treeRepository,
        peerId = engine.peerId,
        engine = engine,
        sessionManager = sessionManager,
    )

    public constructor(
        engine: LavaEngine,
        sessionManager: DocumentSessionManager = engine.sessionManager,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = engine.store,
        treeRepository = engine.treeRepository,
        peerId = engine.peerId,
        engine = engine,
        sessionManager = sessionManager,
        dispatcher = dispatcher,
    )

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val _syncRepositoryFlow = MutableStateFlow<SyncRepository?>(engine?._syncRepository)
    public var syncRepository: SyncRepository?
        get() = _syncRepositoryFlow.value ?: engine?._syncRepository
        set(value) {
            _syncRepositoryFlow.value = value
            sessionManager.syncRepository = value
        }
    internal val openDocuments: MutableMap<String, DocumentSequence>
        get() = sessionManager.openDocuments
    private val documentFlows = mutableMapOf<String, MutableStateFlow<DocumentState>>()
    private val presenceFlows = mutableMapOf<String, MutableStateFlow<PresenceState>>()
    private val documentSpans = mutableMapOf<String, List<EditorSpan>>()
    private val boundSessionFlows = mutableSetOf<String>()
    private val localCarets = mutableMapOf<String, Triple<Int, Int?, Int?>>()

    private val _documentEvents = MutableSharedFlow<DocumentChangeEvent>(
        replay = 16,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val documentEvents: Flow<DocumentChangeEvent> = _documentEvents.asSharedFlow()
    override val activeSessions: StateFlow<Map<String, DocumentSession>> = sessionManager.activeSessions

    private val documentEventListeners = mutableListOf<(DocumentChangeEvent) -> Unit>()
    private val localDocMutationListeners = mutableListOf<(docId: String, rootId: String, text: String) -> Unit>()
    private val docMutationListeners: MutableList<(docId: String, rootId: String, text: String) -> Unit>
        get() = engine?.docMutationListeners ?: localDocMutationListeners

    public fun addDocMutationListener(listener: (docId: String, rootId: String, text: String) -> Unit): AutoCloseable {
        val list = docMutationListeners
        lavaSynchronized(list) {
            list.add(listener)
        }
        return AutoCloseable {
            lavaSynchronized(list) {
                list.remove(listener)
            }
        }
    }

    public fun addDocumentEventListener(listener: (DocumentChangeEvent) -> Unit): AutoCloseable {
        lavaSynchronized(documentEventListeners) {
            documentEventListeners.add(listener)
        }
        return AutoCloseable {
            lavaSynchronized(documentEventListeners) {
                documentEventListeners.remove(listener)
            }
        }
    }

    private fun notifyDocumentEvent(event: DocumentChangeEvent) {
        val listeners = lavaSynchronized(documentEventListeners) { documentEventListeners.toList() }
        listeners.forEach { it(event) }
    }

    init {
        val eng = engine
        if (eng != null) {
            eng._documentRepository = this
            eng.sessionManager = sessionManager
            val existingSync = eng.syncRepository
            if (existingSync != null) {
                this.syncRepository = existingSync
                if (existingSync is LavaSyncRepository) {
                    existingSync.attachDocumentRepository(this)
                }
            }
            eng.addCloseListener {
                scope.cancel()
            }
        }
        sessionManager.onDocumentEvent = { event ->
            _documentEvents.tryEmit(event)
            notifyDocumentEvent(event)
        }
        val closeable = addDocMutationListener { dId, _, text ->
            val flow = documentFlows[dId]
            if (flow != null && flow.value.text != text) {
                flow.value = flow.value.copy(
                    text = text,
                    isLoaded = true,
                )
            }
        }
        engine?.addCloseListener {
            closeable.close()
        }
        val titleCloseable = (treeRepository as? LavaTreeRepository)?.addTitleListener { docId, rootId, newTitle ->
            handleTitleChanged(docId, rootId, newTitle)
        }
        engine?.addCloseListener {
            titleCloseable?.close()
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
        engine?.addTitleListener { docId, rootId, newTitle ->
            handleTitleChanged(docId, rootId, newTitle)
        }
    }

    override fun close() {
        scope.cancel()
    }

    public fun peekDocumentText(docId: String): String? {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            return existingSession.documentSequence.text()
        }
        openDocuments[docId]?.let { return it.text() }
        engine?.openDocuments?.get(docId)?.let { return it.text() }
        documentFlows[docId]?.value?.takeIf { it.isLoaded }?.let { return it.text }
        return null
    }

    private fun handleTitleChanged(docId: String, rootId: String, newTitle: String) {
        val session = sessionManager.getSession(docId)
        session?.updateTitle(newTitle)
        val flow = documentFlows[docId]
        if (flow != null) {
            flow.value = flow.value.copy(title = newTitle)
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
                    ?: DocumentSequence.load(store, docId, peerId)?.text()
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
        return documentSpans[docId] ?: emptyList()
    }

    override fun setDocumentSpans(docId: String, spans: List<EditorSpan>) {
        documentSpans[docId] = spans
        val flow = documentFlows[docId]
        if (flow != null) {
            flow.value = flow.value.copy(lamportClock = flow.value.lamportClock + 1L)
        }
    }

    private val boundSequences = mutableSetOf<DocumentSequence>()

    private fun bindSequenceListener(rootId: String, docId: String, docSeq: DocumentSequence) {
        if (boundSequences.add(docSeq)) {
            docSeq.addMutationListener {
                val existingSession = sessionManager.getSession(docId)
                val title = existingSession?.title
                    ?: documentFlows[docId]?.value?.title?.takeIf { it.isNotBlank() && it != docId }
                    ?: (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)?.findDocNode(docId)?.name
                    ?: engine?.peekDocumentTitle(rootId, docId)
                    ?: docId
                existingSession?.updateContentState(title)
                val flow = getDocumentFlow(docId, rootId, isLoaded = true)
                val text = docSeq.text()
                flow.value = DocumentState(
                    docId = docId,
                    rootId = rootId,
                    title = title,
                    text = text,
                    lamportClock = docSeq.lamportClock,
                    isLoaded = true,
                    canUndo = docSeq.undoManager.canUndo(),
                    canRedo = docSeq.undoManager.canRedo(),
                )
                _documentEvents.tryEmit(
                    DocumentChangeEvent.ContentChanged(
                        docId = docId,
                        rootId = rootId,
                        title = title,
                        markdownText = text,
                        causalWatermark = docSeq.lamportClock.toInt(),
                    )
                )
            }
        }
    }

    override suspend fun acquireSession(rootId: String, docId: String): DocumentSessionHandle {
        val handle = sessionManager.acquireSession(rootId, docId)
        bindSequenceListener(rootId, docId, handle.session.documentSequence)
        bindSessionState(docId, handle.session.contentState)
        return handle
    }

    override suspend fun releaseSession(docId: String): Unit = withContext(dispatcher) {
        val session = sessionManager.getSession(docId)
        if (session != null) {
            session.documentSequence.flushActiveGroup()
            session.documentSequence.save(store, docId)
            sessionManager.releaseAndEvict(docId)
        }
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

    override fun observeDocument(rootId: String, docId: String): StateFlow<DocumentState> {
        val documentFlow = getDocumentFlow(docId, rootId, false)

        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            bindSequenceListener(rootId, docId, existingSession.documentSequence)
            bindSessionState(docId, existingSession.contentState)
            documentFlow.value = existingSession.contentState.value
        }

        val eng = engine
        scope.launch(dispatcher) {
            val docSeq = existingSession?.documentSequence
                ?: (if (eng != null) eng.openDocument(docId, rootId) else null)
                ?: lavaSynchronized(openDocuments) { openDocuments[docId] }
                ?: (DocumentSequence.load(store, docId, peerId) ?: DocumentSequence(replicaId = peerId)).also {
                    lavaSynchronized(openDocuments) { openDocuments[docId] = it }
                }

            bindSequenceListener(rootId, docId, docSeq)
            val currentTitle = sessionManager.getSession(docId)?.title
                ?: documentFlows[docId]?.value?.title?.takeIf { it.isNotBlank() && it != docId }
                ?: treeRepository.findDocTitle(docId)
                ?: engine?.peekDocumentTitle(rootId, docId)
                ?: docId
            val text = docSeq.text()
            documentFlow.value = DocumentState(
                docId = docId,
                rootId = rootId,
                title = currentTitle,
                text = text,
                lamportClock = docSeq.lamportClock,
                isLoaded = true,
                canUndo = docSeq.undoManager.canUndo(),
                canRedo = docSeq.undoManager.canRedo(),
            )
            existingSession?.updateContentState(currentTitle)
        }

        return documentFlow.asStateFlow()
    }

    override suspend fun insertText(rootId: String, docId: String, offset: Int, text: String): Unit = withContext(dispatcher) {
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
        }
    }

    override suspend fun deleteText(rootId: String, docId: String, offset: Int, length: Int): Unit = withContext(dispatcher) {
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
        }
    }

    override suspend fun replaceRange(rootId: String, docId: String, offset: Int, length: Int, replacement: String): Unit = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.replaceRange(offset, length, replacement)
            updateDocumentFlow(docId, rootId, existingSession.contentState.value)
        } else {
            applyChange(docId = docId, rootId = rootId) { docSeq ->
                docSeq.replaceRange(offset, length, replacement)
            }
        }
    }

    override suspend fun undo(rootId: String, docId: String): Boolean = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            val res = existingSession.undo()
            updateDocumentFlow(docId, rootId, existingSession.contentState.value)
            res
        } else {
            val docSeq = DocumentSequence.load(store, docId, peerId) ?: return@withContext false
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
                flow.value = DocumentState(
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
            success
        }
    }

    override suspend fun redo(rootId: String, docId: String): Boolean = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            val res = existingSession.redo()
            updateDocumentFlow(docId, rootId, existingSession.contentState.value)
            res
        } else {
            val docSeq = DocumentSequence.load(store, docId, peerId) ?: return@withContext false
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
                flow.value = DocumentState(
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
            success
        }
    }

    override suspend fun renameDocument(rootId: String, docId: String, newName: String): Boolean = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        val success = if (existingSession != null && !existingSession.isDisposed) {
            existingSession.rename(newName)
            true
        } else {
            val root = (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)
                ?: engine?.openRoot(rootId)
            val renamed = root?.renameDocument(docId, newName) ?: treeRepository.renameNode(rootId, docId, newName)
            if (renamed) {
                engine?.indexDocumentText(docId, rootId, newName)
                engine?.notifyTitleChanged(docId, rootId, newName)
            }
            renamed
        }
        if (success) {
            handleTitleChanged(docId, rootId, newName)
        }
        success
    }

    override suspend fun saveDocument(rootId: String, docId: String): Unit = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.save()
        }
    }

    override suspend fun applyChange(
        docId: String,
        rootId: String?,
        mutation: (DocumentSequence) -> Unit,
    ): Boolean = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            mutation(existingSession.documentSequence)
            existingSession.documentSequence.flushActiveGroup()
            existingSession.documentSequence.save(store, docId)
            engine?.indexDocumentText(docId, existingSession.rootId, existingSession.title)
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
            val docSeq = engine?.getOrLoadDocumentSequence(docId)
                ?: lavaSynchronized(openDocuments) { openDocuments[docId] }
                ?: (DocumentSequence.load(store, docId, peerId) ?: DocumentSequence(replicaId = peerId)).also {
                    lavaSynchronized(openDocuments) { openDocuments[docId] = it }
                }
            mutation(docSeq)
            docSeq.flushActiveGroup()
            docSeq.save(store, docId)
            val effectiveRootId = rootId ?: ""
            val title = treeRepository.findDocTitle(docId) ?: docId
            engine?.indexDocumentText(docId, effectiveRootId, title)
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
            flow.value = DocumentState(
                docId = docId,
                rootId = effectiveRootId,
                title = title,
                text = text,
                lamportClock = docSeq.lamportClock,
                isLoaded = true,
                canUndo = docSeq.undoManager.canUndo(),
                canRedo = docSeq.undoManager.canRedo(),
            )
            true
        }
    }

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
                flow.value = DocumentState(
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
        flow.value = state
    }

    internal fun getDocumentFlow(
        docId: String,
        rootId: String,
        isLoaded: Boolean
    ): MutableStateFlow<DocumentState> {
        val flow = documentFlows.getOrPut(docId) {
            val existing = sessionManager.getSession(docId)
            val existingSeq = existing?.documentSequence ?: lavaSynchronized(openDocuments) { openDocuments[docId] }
            val initialText = existingSeq?.text() ?: ""
            val initialLamport = existingSeq?.lamportClock ?: 0L
            val initialTitle = existing?.title ?: (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)?.findDocNode(docId)?.name ?: docId
            MutableStateFlow(
                DocumentState(
                    docId = docId,
                    rootId = rootId,
                    title = initialTitle,
                    text = initialText,
                    lamportClock = initialLamport,
                    isLoaded = isLoaded || initialText.isNotEmpty(),
                )
            )
        }
        val existingSeq = sessionManager.getSession(docId)?.takeIf { !it.isDisposed }?.documentSequence
            ?: lavaSynchronized(openDocuments) { openDocuments[docId] }
        if (existingSeq != null) {
            val text = existingSeq.text()
            if (text.isNotEmpty() && flow.value.text.isEmpty()) {
                flow.value = flow.value.copy(
                    text = text,
                    lamportClock = existingSeq.lamportClock,
                    isLoaded = true,
                )
            }
        }
        return flow
    }

    public fun handleRemoteDocumentMerged(docId: String, rootId: String, docSeq: DocumentSequence) {
        val existingSession = sessionManager.getSession(docId)
        val title = existingSession?.title
            ?: documentFlows[docId]?.value?.title?.takeIf { it.isNotBlank() && it != docId }
            ?: (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)?.findDocNode(docId)?.name
            ?: engine?.peekDocumentTitle(rootId, docId)
            ?: docId
        existingSession?.updateContentState(title)
        val flow = getDocumentFlow(docId, rootId, isLoaded = true)
        val text = docSeq.text()
        flow.value = DocumentState(
            docId = docId,
            rootId = rootId,
            title = title,
            text = text,
            lamportClock = docSeq.lamportClock,
            isLoaded = true,
            canUndo = docSeq.undoManager.canUndo(),
            canRedo = docSeq.undoManager.canRedo(),
        )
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
        val list = docMutationListeners
        val listeners = lavaSynchronized(list) { list.toList() }
        listeners.forEach { listener -> listener(docId, rootId, text) }
    }

    override fun observePresence(docId: String): StateFlow<PresenceState> {
        return presenceFlows.getOrPut(docId) {
            val initial = PresenceState(docId = docId, localPeerId = peerId)
            val flow = MutableStateFlow(initial)
            scope.launch(dispatcher) {
                _syncRepositoryFlow.collectLatest { syncRepo ->
                    val effectiveSync = syncRepo ?: engine?._syncRepository
                    val presenceFlowSource = effectiveSync?.observePresenceChannels(docId)
                    if (presenceFlowSource != null) {
                        presenceFlowSource.collectLatest { channels ->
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
                                    localPeerId = peerId,
                                    remoteCarets = emptyList(),
                                )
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
                                    flow.value = PresenceState(
                                        docId = docId,
                                        localPeerId = peerId,
                                        remoteCarets = remote,
                                    )
                                }
                            }
                        }
                    } else {
                        flow.value = PresenceState(
                            docId = docId,
                            localPeerId = peerId,
                            remoteCarets = emptyList(),
                        )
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
