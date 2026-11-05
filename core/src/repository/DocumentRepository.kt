package io.github.ptitjes.lava.core.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.coalescing.framePaced
import io.github.ptitjes.lava.core.crdt.Document
import io.github.ptitjes.lava.core.crdt.RichText
import io.github.ptitjes.lava.core.crdt.RichTextCrdt
import io.github.ptitjes.lava.core.crdt.Text
import io.github.ptitjes.lava.core.crdt.TextCrdt
import io.github.ptitjes.lava.core.crdt.TextEditor
import io.github.ptitjes.lava.core.crdt.TextRope
import io.github.ptitjes.lava.core.crdt.markdown.MdBlock
import io.github.ptitjes.lava.core.crdt.markdown.MdRichText
import io.github.ptitjes.lava.core.crdt.markdown.MdSpan
import io.github.ptitjes.lava.core.crdt.mdld.MdldBlock
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichText
import io.github.ptitjes.lava.core.crdt.mdld.MdldSpan
import io.github.ptitjes.lava.core.format.markdown.MarkdownSerializer
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.format.mdld.QuadExtractor
import io.github.ptitjes.lava.core.session.AnyDocumentSession
import io.github.ptitjes.lava.core.session.DocumentSessionHandle
import io.github.ptitjes.lava.core.session.DocumentSessionManager
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.storage.getOrLoadMdDocument
import io.github.ptitjes.lava.core.storage.getOrLoadMdldDocument
import io.github.ptitjes.lava.core.storage.getOrLoadTextDocument
import io.github.ptitjes.lava.core.storage.loadDocumentByType
import io.github.ptitjes.lava.core.storage.saveDocumentByType
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update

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
        val docTypeId: String = DocTypeIds.MARKDOWN_LD,
        val plainText: String = markdownText,
        val quads: List<Quad> = emptyList(),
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
    public val activeSessions: StateFlow<Map<String, AnyDocumentSession>> get() = MutableStateFlow(emptyMap())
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
        selectionEnd: Int? = null,
    )

    public suspend fun acquireSession(rootId: String, docId: String): DocumentSessionHandle
    public suspend fun releaseSession(docId: String) {}

    public suspend fun applyChange(
        docId: String,
        rootId: String? = null,
        mutation: (Text) -> Unit,
    ): Boolean = false

    public suspend fun readDocumentText(docId: String, rootId: String? = null): String = ""
    public suspend fun encodeDocumentState(docId: String): ByteArray? = null
    public suspend fun mergeRemoteDocumentState(docId: String, rootId: String? = null, remoteBytes: ByteArray): Boolean = false
    public suspend fun compactDocument(docId: String, maxOpsThreshold: Int = 100): Boolean = false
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

    private val _documentEvents = MutableSharedFlow<DocumentChangeEvent>(
        replay = 16,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val documentEvents: Flow<DocumentChangeEvent> = _documentEvents.asSharedFlow()
    override val activeSessions: StateFlow<Map<String, AnyDocumentSession>> = sessionManager.activeSessions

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
        val docTypeId = session?.docTypeId ?: sessionManager.resolveDocTypeId(findRootIdForDoc(docId), docId)
        val doc = if (session != null && !session.isDisposed) {
            session.document
        } else {
            loadDocumentByType(store, docId, docTypeId, peerId) ?: return@withContext false
        }
        doc.compact(fugueCut, spanCut, clockCut)
        saveDocumentByType(doc, docTypeId, store, docId)
        if (session != null && !session.isDisposed) {
            session.updateContentState()
        }
        true
    }

    public fun peekDocumentText(docId: String): String? {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            return existingSession.serializedText()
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
                val docTypeId = sessionManager.resolveDocTypeId(rootId, docId)
                val text = peekDocumentText(docId)
                    ?: runSuspendCatching {
                        loadDocumentByType(store, docId, docTypeId, peerId)?.text()
                    }.getOrNull()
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

    override suspend fun acquireSession(rootId: String, docId: String): DocumentSessionHandle {
        return sessionManager.acquireSession(rootId, docId)
    }

    override suspend fun releaseSession(docId: String): Unit = scope.async {
        val session = sessionManager.getSession(docId)
        if (session != null) {
            session.document.flushActiveGroup()
            session.save()
            sessionManager.releaseAndEvict(docId)
        }
    }.await()

    override fun observeDocument(rootId: String, docId: String): StateFlow<DocumentState> {
        return sessionManager.observeDocument(rootId, docId)
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun mutateWithoutAcquiringHandle(
        rootId: String,
        docId: String,
        isLocal: Boolean = true,
        mutateBlock: suspend (Document<*, TextRope, out TextEditor>, String) -> Boolean,
    ): Boolean {
        val docTypeId = sessionManager.resolveDocTypeId(rootId, docId)
        val repDoc = syncRepository?.getDocumentReplicators(docId)?.firstOrNull()?.document
        val openDoc = sessionManager.openDocuments[docId]
        val doc: Document<*, TextRope, out TextEditor> = when (docTypeId) {
            DocTypeIds.TEXT -> (repDoc as? Text) ?: (openDoc as? Text) ?: getOrLoadTextDocument(store, docId, peerId)
            DocTypeIds.MARKDOWN -> (repDoc as? MdRichText) ?: (openDoc as? MdRichText) ?: getOrLoadMdDocument(store, docId, peerId)
            else -> (repDoc as? MdldRichText) ?: (openDoc as? MdldRichText) ?: getOrLoadMdldDocument(store, docId, peerId)
        }
        sessionManager.openDocumentsRef.update { it + (docId to doc) }
        val changed = mutateBlock(doc, docTypeId)
        if (changed) {
            doc.flushActiveGroup()
            saveDocumentByType(doc, docTypeId, store, docId)
            val title = treeRepository.findDocTitle(docId) ?: docId
            val plainText = doc.text()
            val serializedText = when (docTypeId) {
                DocTypeIds.MARKDOWN_LD -> (doc as? MdldRichText)?.let { MDLDCodec.serialize(it.currentRope) } ?: plainText
                DocTypeIds.MARKDOWN -> (doc as? MdRichText)?.let { MarkdownSerializer.serialize(it.currentRope) } ?: plainText
                else -> plainText
            }
            val quads = if (docTypeId == DocTypeIds.MARKDOWN_LD && doc is RichText<*, *>) {
                @Suppress("UNCHECKED_CAST")
                QuadExtractor.extractQuads((doc as MdldRichText).currentRope, docId)
            } else {
                emptyList()
            }
            val event = DocumentChangeEvent.ContentChanged(
                docId = docId,
                rootId = rootId,
                title = title,
                markdownText = serializedText,
                causalWatermark = doc.lamportClock.toInt(),
                isLocal = isLocal,
                docTypeId = docTypeId,
                plainText = plainText,
                quads = quads,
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
            mutateWithoutAcquiringHandle(rootId, docId) { doc, _ ->
                doc.edit(coalesce = false) {
                    insert(offset, text)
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
            mutateWithoutAcquiringHandle(rootId, docId) { doc, _ ->
                doc.edit(coalesce = false) {
                    delete(offset..<(offset + length))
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
            mutateWithoutAcquiringHandle(rootId, docId) { doc, _ ->
                doc.edit(coalesce = false) {
                    replace(offset..<(offset + length), replacement)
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
            mutateWithoutAcquiringHandle(rootId, docId) { doc, _ ->
                doc.edit(coalesce = false) {
                    replace(0..<length, newText)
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
            mutateWithoutAcquiringHandle(rootId, docId) { doc, _ ->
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
            mutateWithoutAcquiringHandle(rootId, docId) { doc, _ ->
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
        if (existingSession != null && !existingSession.isDisposed && existingSession.document is Text) {
            val textDoc = existingSession.document as Text
            mutation(textDoc)
            textDoc.flushActiveGroup()
            existingSession.save()
            existingSession.updateContentState()
            true
        } else {
            val textDoc = getOrLoadTextDocument(store, docId, peerId)
            sessionManager.openDocumentsRef.update { it + (docId to textDoc) }
            mutation(textDoc)
            textDoc.flushActiveGroup()
            saveDocumentByType(textDoc, DocTypeIds.TEXT, store, docId)
            val title = treeRepository.findDocTitle(docId) ?: docId
            val event = DocumentChangeEvent.ContentChanged(
                docId = docId,
                rootId = effectiveRootId,
                title = title,
                markdownText = textDoc.text(),
                causalWatermark = textDoc.lamportClock.toInt(),
                isLocal = true,
                docTypeId = DocTypeIds.TEXT,
                plainText = textDoc.text(),
            )
            _documentEvents.tryEmit(event)
            notifyDocumentEvent(event)
            true
        }
    }.await()

    override suspend fun readDocumentText(docId: String, rootId: String?): String = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.serializedText()
        } else {
            store.read(DurableStoreKeys.docText(docId))?.decodeToString() ?: ""
        }
    }

    override suspend fun encodeDocumentState(docId: String): ByteArray? = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.encodeCurrentState()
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
            mutateWithoutAcquiringHandle(effectiveRootId, docId, isLocal = false) { doc, docTypeId ->
                    val success = when {
                        doc is Text -> {
                            val remoteCrdt = TextCrdt.decode(remoteBytes)
                            doc.piece(remoteCrdt)
                        }
                        docTypeId == DocTypeIds.MARKDOWN && doc is RichText<*, *> -> {
                            val remoteCrdt = runCatching {
                                RichText.decode(remoteBytes, MdBlock.serializer(), MdSpan.serializer())
                            }.getOrNull()
                            if (remoteCrdt != null) {
                                @Suppress("UNCHECKED_CAST")
                                (doc as MdRichText).piece(remoteCrdt)
                            } else {
                                false
                            }
                        }
                        docTypeId == DocTypeIds.MARKDOWN_LD && doc is RichText<*, *> -> {
                            val remoteCrdt = runCatching {
                                RichText.decode(remoteBytes, MdldBlock.serializer(), MdldSpan.serializer())
                            }.getOrNull()
                            if (remoteCrdt != null) {
                                @Suppress("UNCHECKED_CAST")
                                (doc as MdldRichText).piece(remoteCrdt)
                            } else {
                                false
                            }
                        }
                        else -> false
                    }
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
            existingSession.save()
            existingSession.updateContentState()
            true
        } else {
            val docTypeId = sessionManager.resolveDocTypeId(findRootIdForDoc(docId), docId)
            val doc = loadDocumentByType(store, docId, docTypeId, peerId) ?: return@withContext false
            saveDocumentByType(doc, docTypeId, store, docId)
            true
        }
    }

    public fun handleRemoteDocumentMerged(docId: String, rootId: String, text: String, lamportClock: Long) {
        val existingSession = sessionManager.getSession(docId)
        val title = existingSession?.title
            ?: (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)?.findDocNode(docId)?.name
            ?: docId
        existingSession?.updateContentState(title)
        val event = if (existingSession != null) {
            existingSession.buildContentChangedEvent(isLocal = false)
        } else {
            DocumentChangeEvent.ContentChanged(
                docId = docId,
                rootId = rootId,
                title = title,
                markdownText = text,
                causalWatermark = lamportClock.toInt(),
                isLocal = false,
            )
        }
        _documentEvents.tryEmit(event)
        notifyDocumentEvent(event)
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
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.updateLocalCaret(offset, selectionStart, selectionEnd)
        } else {
            val rootId = findRootIdForDoc(docId)
            val handle = sessionManager.acquireSession(rootId, docId)
            try {
                handle.session.updateLocalCaret(offset, selectionStart, selectionEnd)
            } finally {
                handle.release()
            }
        }
    }

    private fun findRootIdForDoc(docId: String): String {
        return treeRepository.roots.value.firstOrNull { root ->
            (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(root.rootId)?.findDocNode(docId) != null
        }?.rootId ?: ""
    }
}
