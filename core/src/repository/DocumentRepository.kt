package io.github.ptitjes.lava.core.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.coalescing.framePaced
import io.github.ptitjes.lava.core.editor.EditorSpan
import io.github.ptitjes.lava.core.persistence.getOrLoadTextDocument
import io.github.ptitjes.lava.core.persistence.loadTextDocument
import io.github.ptitjes.lava.core.persistence.save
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
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.tractat.kuilt.ext.richtext.Text
import us.tractat.kuilt.ext.richtext.TextCrdt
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
        mutation: (us.tractat.kuilt.ext.richtext.Text) -> Unit,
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
    private val documentSpans = AtomicReference<Map<String, List<EditorSpan>>>(emptyMap())

    private val _documentEvents = MutableSharedFlow<DocumentChangeEvent>(
        replay = 16,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val documentEvents: Flow<DocumentChangeEvent> = _documentEvents.asSharedFlow()
    override val activeSessions: StateFlow<Map<String, DocumentSession>> = sessionManager.activeSessions

    private val documentEventListeners = AtomicReference<List<(DocumentChangeEvent) -> Unit>>(emptyList())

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
            session.document
        } else {
            loadTextDocument(store, docId, peerId) ?: return@withContext false
        }
        doc.compact(fugueCut, spanCut, clockCut)
        doc.save(store, docId)
        if (session != null && !session.isDisposed) {
            session.updateContentState()
        }
        true
    }

    public fun peekDocumentText(docId: String): String? {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            return existingSession.document.text()
        }
        return null
    }

    private fun handleTitleChanged(docId: String, rootId: String, newTitle: String) {
        val session = sessionManager.getSession(docId)
        session?.updateTitle(newTitle)
        val syncText = peekDocumentText(docId)
        if (syncText != null) {
            val event = DocumentChangeEvent.TitleChanged(
                docId = docId,
                rootId = rootId,
                newTitle = newTitle,
                markdownText = syncText,
            )
            _documentEvents.tryEmit(event)
        } else {
            scope.launch(dispatcher) {
                val text = peekDocumentText(docId)
                    ?: runSuspendCatching { loadTextDocument(store, docId, peerId)?.text() }.getOrNull()
                    ?: ""
                val event = DocumentChangeEvent.TitleChanged(
                    docId = docId,
                    rootId = rootId,
                    newTitle = newTitle,
                    markdownText = text,
                )
                _documentEvents.emit(event)
            }
        }
    }

    override fun getDocumentSpans(docId: String): List<EditorSpan> {
        return documentSpans.load()[docId] ?: emptyList()
    }

    override fun setDocumentSpans(docId: String, spans: List<EditorSpan>) {
        documentSpans.update { it + (docId to spans) }
    }

    override suspend fun acquireSession(rootId: String, docId: String): DocumentSessionHandle {
        return sessionManager.acquireSession(rootId, docId)
    }

    override suspend fun releaseSession(docId: String): Unit = scope.async {
        val session = sessionManager.getSession(docId)
        if (session != null) {
            session.document.flushActiveGroup()
            session.document.save(store, docId)
            sessionManager.releaseAndEvict(docId)
        }
    }.await()

    override fun observeDocument(rootId: String, docId: String): StateFlow<DocumentState> {
        return sessionManager.observeDocument(rootId, docId)
    }

    private suspend fun mutateWithoutAcquiringHandle(
        rootId: String,
        docId: String,
        isLocal: Boolean = true,
        mutateBlock: suspend (Text) -> Boolean,
    ): Boolean {
        val doc = (syncRepository?.getDocumentReplicators(docId)?.firstOrNull()?.document as? Text)
            ?: sessionManager.openDocuments[docId]
            ?: getOrLoadTextDocument(store, docId, peerId)
        sessionManager.openDocumentsRef.update { it + (docId to doc) }
        val changed = mutateBlock(doc)
        if (changed) {
            doc.flushActiveGroup()
            doc.save(store, docId)
            val title = treeRepository.findDocTitle(docId) ?: docId
            val event = DocumentChangeEvent.ContentChanged(
                docId = docId,
                rootId = rootId,
                title = title,
                markdownText = doc.text(),
                causalWatermark = doc.lamportClock.toInt(),
                isLocal = isLocal,
            )
            _documentEvents.tryEmit(event)
            notifyDocumentEvent(event)
            if (isLocal) {
                val syncRepo = syncRepository
                if (syncRepo != null) {
                    val rooms = (syncRepo as? LavaSyncRepository)?.getActiveRootRooms(rootId).orEmpty()
                    for (room in rooms) {
                        syncRepo.connectDocumentChannel(room, docId)
                    }
                    for (rep in syncRepo.getDocumentReplicators(docId)) {
                        runSuspendCatching { rep.broadcast() }
                    }
                }
            }
        }
        return changed
    }

    override suspend fun insertText(rootId: String, docId: String, offset: Int, text: String): Unit = scope.async {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.insertText(offset, text)
        } else {
            mutateWithoutAcquiringHandle(rootId, docId) { doc ->
                doc.transact {
                    for (i in text.indices) {
                        doc.insertAt(offset + i, text[i])
                    }
                }
                true
            }
            Unit
        }
    }.await()

    override suspend fun deleteText(rootId: String, docId: String, offset: Int, length: Int): Unit = scope.async {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.deleteText(offset, length)
        } else {
            mutateWithoutAcquiringHandle(rootId, docId) { doc ->
                doc.transact {
                    repeat(length) {
                        doc.removeAt(offset)
                    }
                }
                true
            }
            Unit
        }
    }.await()

    override suspend fun replaceRange(rootId: String, docId: String, offset: Int, length: Int, replacement: String): Unit = scope.async {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.replaceRange(offset, length, replacement)
        } else {
            mutateWithoutAcquiringHandle(rootId, docId) { doc ->
                doc.transact {
                    doc.deleteRange(offset, offset + length)
                    for (i in replacement.indices) {
                        doc.insertAt(offset + i, replacement[i])
                    }
                }
                true
            }
            Unit
        }
    }.await()

    override suspend fun replaceText(rootId: String, docId: String, newText: String): Unit = scope.async {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.replaceText(newText)
        } else {
            mutateWithoutAcquiringHandle(rootId, docId) { doc ->
                doc.transact {
                    doc.deleteRange(0, doc.length)
                    for (i in newText.indices) {
                        doc.insertAt(i, newText[i])
                    }
                }
                true
            }
            Unit
        }
    }.await()

    override suspend fun undo(rootId: String, docId: String): Boolean = scope.async {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.undo()
        } else {
            mutateWithoutAcquiringHandle(rootId, docId) { doc ->
                val success = doc.undo()
                if (success) {
                    syncRepository?.getDocumentReplicators(docId)?.forEach { it.broadcast() }
                }
                success
            }
        }
    }.await()

    override suspend fun redo(rootId: String, docId: String): Boolean = scope.async {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.redo()
        } else {
            mutateWithoutAcquiringHandle(rootId, docId) { doc ->
                val success = doc.redo()
                if (success) {
                    syncRepository?.getDocumentReplicators(docId)?.forEach { it.broadcast() }
                }
                success
            }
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
        mutation: (Text) -> Unit,
    ): Boolean = scope.async {
        val effectiveRootId = rootId ?: findRootIdForDoc(docId)
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.applyChange(mutation)
        } else {
            mutateWithoutAcquiringHandle(effectiveRootId, docId) { doc ->
                mutation(doc)
                true
            }
        }
    }.await()


    override suspend fun readDocumentText(docId: String, rootId: String?): String = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.document.text()
        } else {
            store.read(DurableStoreKeys.docText(docId))?.decodeToString() ?: ""
        }
    }

    override suspend fun encodeDocumentState(docId: String): ByteArray? = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            TextCrdt.encode(existingSession.document.state)
        } else {
            store.read(DurableStoreKeys.docContent(docId))
        }
    }

    override suspend fun mergeRemoteDocumentState(
        docId: String,
        rootId: String?,
        remoteBytes: ByteArray,
    ): Boolean = withContext(dispatcher) {
        val effectiveRootId = rootId ?: findRootIdForDoc(docId)
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.mergeRemoteState(remoteBytes)
        } else {
            mutateWithoutAcquiringHandle(effectiveRootId, docId, isLocal = false) { doc ->
                val remoteCrdt = TextCrdt.decode(remoteBytes)
                val success = doc.piece(remoteCrdt)
                if (success) {
                    syncRepository?.getDocumentReplicators(docId)?.forEach { it.broadcast() }
                }
                success
            }
        }
    }

    override suspend fun compactDocument(docId: String, maxOpsThreshold: Int): Boolean = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.document.flushActiveGroup()
            existingSession.document.save(store, docId)
            existingSession.updateContentState()
            true
        } else {
            val doc = loadTextDocument(store, docId, peerId) ?: return@withContext false
            doc.save(store, docId)
            true
        }
    }

    public fun handleRemoteDocumentMerged(docId: String, rootId: String, text: String, lamportClock: Long) {
        val existingSession = sessionManager.getSession(docId)
        val title = existingSession?.title
            ?: (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)?.findDocNode(docId)?.name
            ?: docId
        existingSession?.updateContentState(title)
        val event = DocumentChangeEvent.ContentChanged(
            docId = docId,
            rootId = rootId,
            title = title,
            markdownText = text,
            causalWatermark = lamportClock.toInt(),
            isLocal = false,
        )
        _documentEvents.tryEmit(event)
    }

    override fun observePresence(docId: String): StateFlow<PresenceState> {
        val rootId = findRootIdForDoc(docId)
        return sessionManager.observePresence(rootId, docId)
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
        val rootId = findRootIdForDoc(docId)
        val handle = sessionManager.acquireSession(rootId, docId)
        try {
            handle.session.updateLocalCaret(offset, selectionStart, selectionEnd)
        } finally {
            handle.release()
        }
    }

    private fun findRootIdForDoc(docId: String): String {
        return treeRepository.roots.value.firstOrNull { root ->
            (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(root.rootId)?.findDocNode(docId) != null
        }?.rootId ?: ""
    }
}
