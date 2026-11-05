package io.github.ptitjes.lava.core.session

import io.github.ptitjes.lava.core.coalescing.framePaced
import io.github.ptitjes.lava.core.crdt.Document
import io.github.ptitjes.lava.core.crdt.DocumentCrdt
import io.github.ptitjes.lava.core.crdt.RichText
import io.github.ptitjes.lava.core.crdt.RichTextCrdt
import io.github.ptitjes.lava.core.crdt.Text
import io.github.ptitjes.lava.core.crdt.TextCrdt
import io.github.ptitjes.lava.core.crdt.TextEditor
import io.github.ptitjes.lava.core.crdt.TextRope
import io.github.ptitjes.lava.core.document.DocumentLease
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.presence.PresenceService
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.core.crdt.markdown.MdBlock
import io.github.ptitjes.lava.core.crdt.markdown.MdRichText
import io.github.ptitjes.lava.core.crdt.markdown.MdRichTextCrdt
import io.github.ptitjes.lava.core.crdt.markdown.MdRichTextEditor
import io.github.ptitjes.lava.core.crdt.markdown.MdRichTextRope
import io.github.ptitjes.lava.core.crdt.markdown.MdSpan
import io.github.ptitjes.lava.core.crdt.mdld.MdldBlock
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichText
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichTextCrdt
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichTextEditor
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichTextRope
import io.github.ptitjes.lava.core.crdt.mdld.MdldSpan
import io.github.ptitjes.lava.core.editor.model.CaretAnchor
import io.github.ptitjes.lava.core.format.markdown.MarkdownSerializer
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.format.mdld.QuadExtractor
import io.github.ptitjes.lava.core.format.mdld.insertMdld
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.DocumentChangeEvent
import io.github.ptitjes.lava.core.repository.DocumentState
import io.github.ptitjes.lava.core.repository.LavaTreeRepository
import io.github.ptitjes.lava.core.repository.PresenceCaret
import io.github.ptitjes.lava.core.repository.PresenceState
import io.github.ptitjes.lava.core.repository.TreeChangeEvent
import io.github.ptitjes.lava.core.repository.TreeRepository
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.save
import io.github.ptitjes.lava.core.storage.saveMd
import io.github.ptitjes.lava.core.storage.saveMdld
import io.github.ptitjes.lava.core.sync.PeerPresence
import io.github.ptitjes.lava.core.sync.PresenceChannel
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.session.Room

/**
 * Status lifecycle of a [DocumentSession].
 */
public enum class DocumentSessionStatus {
    /** Session is active with one or more open viewers (tabs/windows). */
    ACTIVE,

    /** All viewers have closed; session is in its 30-second graceful eviction grace period. */
    EVICTING,

    /** Session has been evicted and its network channels and resources disposed. */
    DISPOSED,
}

/**
 * Handle representing an acquired reference to an [AnyDocumentSession].
 * Multiple tabs or detached windows viewing the same document acquire independent handles
 * bound to the same underlying session.
 */
public interface DocumentSessionHandle : AutoCloseable {
    public val session: AnyDocumentSession
    public val isReleased: Boolean
    public fun release()
    override fun close() {
        release()
    }
}

/**
 * Sealed type-erased interface over heterogeneous active [DocumentSession] instances
 * (`TextDocumentSession`, `MdDocumentSession`, `MdldDocumentSession`).
 */
public sealed interface AnyDocumentSession {
    public val rootId: String
    public val docId: String
    public val docTypeId: String
    public val title: String
    public val document: Document<*, TextRope, out TextEditor>
    public val rope: StateFlow<TextRope>
    public val contentState: StateFlow<DocumentState>
    public val presenceState: StateFlow<PresenceState>
    public val presence: StateFlow<PresenceState>
    public val framePacedPresence: Flow<PresenceState>
    public val status: StateFlow<DocumentSessionStatus>
    public val refCount: StateFlow<Int>
    public val isEvicting: Boolean
    public val isDisposed: Boolean

    public fun acquire(): DocumentSessionHandle
    public suspend fun insertText(offset: Int, text: String)
    public suspend fun deleteText(offset: Int, length: Int)
    public suspend fun replaceRange(offset: Int, length: Int, replacement: String)
    public suspend fun replaceText(newText: String)
    public suspend fun undo(): Boolean
    public suspend fun redo(): Boolean
    public suspend fun rename(newName: String)
    public suspend fun save()
    public suspend fun mergeRemoteState(remoteBytes: ByteArray): Boolean
    public fun encodeCurrentState(): ByteArray
    public fun serializedText(): String
    public fun connectPresence(room: Room): PresenceChannel
    public fun disconnectPresence()
    public suspend fun updateLocalCaret(
        offset: Int,
        selectionStart: Int? = null,
        selectionEnd: Int? = null,
        caretAnchor: CaretAnchor? = null,
        selectionStartAnchor: CaretAnchor? = null,
        selectionEndAnchor: CaretAnchor? = null,
    )
    public suspend fun convertUnlinkedMentionToLink(
        offset: Int,
        length: Int,
        mentionText: String,
        targetDocId: String,
    ): Boolean
    public suspend fun convertUnlinkedMentionToEntity(
        offset: Int,
        length: Int,
        mentionText: String,
        entityIri: String,
        predicate: String? = null,
    ): Boolean
}

/**
 * Sealed generic document session coordinating CRDT synchronization, collaborative presence,
 * and UI state flows for a single document of type `(S, R, E)`.
 */
public sealed class DocumentSession<S : DocumentCrdt<S>, out R : TextRope, E : TextEditor>(
    override val rootId: String,
    override val docId: String,
    override val docTypeId: String,
    initialTitle: String = docId,
    abstractDocument: Document<S, R, E>,
    public val store: DurableStore,
    public val treeRepository: TreeRepository? = null,
    public val peerId: String = "peer-default",
    protected val manager: DocumentSessionManager? = null,
    protected val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    parentJob: Job? = null,
    public var onDocumentEvent: ((DocumentChangeEvent) -> Unit)? = null,
    public val lease: DocumentLease? = null,
    public val presenceService: PresenceService? = null,
    public val treeStore: TreeStore? = null,
) : AnyDocumentSession {

    abstract override val document: Document<S, R, E>
    override val rope: StateFlow<R> get() = document.rope

    private var _title: String = initialTitle
    override val title: String get() = _title

    protected val sessionJob: Job = SupervisorJob(parentJob)
    protected val sessionScope: CoroutineScope = CoroutineScope(sessionJob + dispatcher)

    private val _refCount = MutableStateFlow(0)
    override val refCount: StateFlow<Int> = _refCount.asStateFlow()

    private val _status = MutableStateFlow(DocumentSessionStatus.ACTIVE)
    override val status: StateFlow<DocumentSessionStatus> = _status.asStateFlow()

    override val isEvicting: Boolean get() = _status.value == DocumentSessionStatus.EVICTING
    override val isDisposed: Boolean get() = _status.value == DocumentSessionStatus.DISPOSED

    private val _contentState = MutableStateFlow(
        DocumentState(
            docId = docId,
            rootId = rootId,
            title = _title,
            text = serializeDocumentText(abstractDocument),
            lamportClock = abstractDocument.lamportClock,
            isLoaded = true,
            canUndo = abstractDocument.canUndo(),
            canRedo = abstractDocument.canRedo(),
            docTypeId = docTypeId,
        ),
    )
    override val contentState: StateFlow<DocumentState> = _contentState.asStateFlow()

    private val _presenceState = MutableStateFlow(
        PresenceState(
            docId = docId,
            localPeerId = peerId,
        ),
    )
    override val presenceState: StateFlow<PresenceState> = _presenceState.asStateFlow()
    override val presence: StateFlow<PresenceState> get() = presenceState
    override val framePacedPresence: Flow<PresenceState> = _presenceState.framePaced(16L)

    private data class SavedLocalCaret(
        val offset: Int,
        val selectionStart: Int?,
        val selectionEnd: Int?,
        val caretAnchor: CaretAnchor?,
        val selectionStartAnchor: CaretAnchor?,
        val selectionEndAnchor: CaretAnchor?,
    )

    private var localCaret: SavedLocalCaret? = null
    private var presenceJob: Job? = null
    private var treeEventsJob: Job? = null
    private var initializedObservation: Boolean = false

    protected fun startSessionObservations() {
        if (initializedObservation) return
        initializedObservation = true
        sessionScope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            var isFirstEmission = true
            document.rope.collect {
                updateContentState()
                if (isFirstEmission) {
                    isFirstEmission = false
                } else {
                    emitDocumentEvent(buildContentChangedEvent(isLocal = true))
                }
            }
        }
        val eventsFlow = treeStore?.treeEvents ?: treeRepository?.treeEvents
        if (eventsFlow != null) {
            treeEventsJob = sessionScope.launch(start = CoroutineStart.UNDISPATCHED) {
                eventsFlow.collect { event ->
                    when (event) {
                        is TreeChangeEvent.NodeMutated -> {
                            if (event.docId == docId && event.title != null) {
                                updateTitle(event.title)
                            }
                        }
                        is TreeChangeEvent.DocRefCreated -> {
                            if (event.docId == docId) {
                                updateTitle(event.title)
                            }
                        }
                        else -> {}
                    }
                }
            }
        }
        observePresenceChannels()
    }

    public fun <T> edit(coalesce: Boolean = true, block: E.() -> T): T =
        document.edit(coalesce = coalesce, block = block)

    protected abstract suspend fun saveToStore()
    protected abstract fun decodeRemoteState(remoteBytes: ByteArray): S
    internal abstract fun buildContentChangedEvent(isLocal: Boolean): DocumentChangeEvent.ContentChanged

    private fun observePresenceChannels() {
        presenceJob?.cancel()
        val ps = presenceService ?: manager?.presenceService
        presenceJob = sessionScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val syncFlow = manager?.syncRepositoryFlow
            if (syncFlow == null) {
                collectChannelsPresence(emptyList(), ps)
            } else {
                syncFlow.collectLatest { syncRepo ->
                    if (syncRepo == null) {
                        collectChannelsPresence(emptyList(), ps)
                    } else {
                        syncRepo.observePresenceChannels(docId).collectLatest { repoChannels ->
                            collectChannelsPresence(repoChannels, ps)
                        }
                    }
                }
            }
        }
    }

    private suspend fun collectChannelsPresence(channels: List<PresenceChannel>, ps: PresenceService?) {
        val savedCaret = localCaret
        if (savedCaret != null) {
            for (ch in channels) {
                ch.setCursor(savedCaret.offset, savedCaret.caretAnchor)
                if (savedCaret.selectionStart != null && savedCaret.selectionEnd != null) {
                    ch.setSelection(
                        savedCaret.selectionStart,
                        savedCaret.selectionEnd,
                        savedCaret.selectionStartAnchor,
                        savedCaret.selectionEndAnchor,
                    )
                }
            }
        }

        val presenceFlows = channels.map { it.presence } + listOfNotNull(ps?.observePresence(docId))
        val localEffectivePeerId = ps?.localPeerId ?: peerId

        if (presenceFlows.isEmpty()) {
            _presenceState.value = PresenceState(
                docId = docId,
                localPeerId = localEffectivePeerId,
                remoteCarets = emptyList(),
            )
        } else {
            combine(
                presenceFlows + listOf(document.rope),
            ) { values ->
                @Suppress("UNCHECKED_CAST")
                val presenceMaps = values.dropLast(1).map { it as Map<String, PeerPresence> }
                val currentRope = values.last() as TextRope
                val merged = linkedMapOf<String, PeerPresence>()
                for (map in presenceMaps) {
                    for ((peer, p) in map) {
                        if (peer != localEffectivePeerId) {
                            val prev = merged[peer]
                            if (prev == null || p.updatedAt >= prev.updatedAt) {
                                merged[peer] = p
                            }
                        }
                    }
                }
                merged.values.map {
                    val resolvedOffset = it.cursor.anchor?.let { a -> currentRope.resolveCaretAnchorOrNull(a) }
                        ?: it.cursor.index.coerceIn(0, currentRope.length)
                    val resolvedStart = it.selection?.let { sel ->
                        sel.startAnchor?.let { a -> currentRope.resolveCaretAnchorOrNull(a) } ?: sel.start.coerceIn(0, currentRope.length)
                    }
                    val resolvedEnd = it.selection?.let { sel ->
                        sel.endAnchor?.let { a -> currentRope.resolveCaretAnchorOrNull(a) } ?: sel.end.coerceIn(0, currentRope.length)
                    }
                    PresenceCaret(
                        peerId = it.peerId,
                        displayName = it.peerId,
                        offset = resolvedOffset,
                        selectionStart = resolvedStart,
                        selectionEnd = resolvedEnd,
                        colorIndex = it.peerId.hashCode().mod(12),
                        lastActiveTimestamp = it.updatedAt,
                        caretAnchor = it.cursor.anchor,
                        selectionStartAnchor = it.selection?.startAnchor,
                        selectionEndAnchor = it.selection?.endAnchor,
                    )
                }
            }.collect { remote ->
                _presenceState.value = PresenceState(
                    docId = docId,
                    localPeerId = localEffectivePeerId,
                    remoteCarets = remote,
                )
            }
        }
    }

    override fun acquire(): DocumentSessionHandle {
        check(!isDisposed) { "Cannot acquire handle for disposed DocumentSession($docId)" }
        _refCount.value += 1
        _status.value = DocumentSessionStatus.ACTIVE
        manager?.onSessionAcquired(this)

        return object : DocumentSessionHandle {
            private var released = false
            override val session: DocumentSession<S, R, E> get() = this@DocumentSession
            override val isReleased: Boolean get() = released

            override fun release() {
                if (!released) {
                    released = true
                    internalRelease()
                }
            }
        }
    }

    private fun internalRelease() {
        if (_refCount.value > 0) {
            _refCount.value -= 1
        }
        if (_refCount.value == 0 && !isDisposed) {
            document.flushActiveGroup()
            _status.value = DocumentSessionStatus.EVICTING
            lease?.release()
            manager?.onSessionReleased(this)
        }
    }

    internal fun markActive() {
        _status.value = DocumentSessionStatus.ACTIVE
    }

    internal fun emitDocumentEvent(event: DocumentChangeEvent) {
        val listener = onDocumentEvent ?: manager?.onDocumentEvent
        listener?.invoke(event)
    }

    override suspend fun insertText(offset: Int, text: String): Unit = sessionScope.async {
        check(!isDisposed) { "Cannot mutate disposed DocumentSession($docId)" }
        document.edit(coalesce = false) {
            insert(offset, text)
        }
        document.flushActiveGroup()
        saveToStore()
        updateContentState()
    }.await()

    override suspend fun deleteText(offset: Int, length: Int): Unit = sessionScope.async {
        check(!isDisposed) { "Cannot mutate disposed DocumentSession($docId)" }
        document.edit(coalesce = false) {
            delete(offset..<(offset + length))
        }
        document.flushActiveGroup()
        saveToStore()
        updateContentState()
    }.await()

    override suspend fun replaceRange(offset: Int, length: Int, replacement: String): Unit = sessionScope.async {
        check(!isDisposed) { "Cannot mutate disposed DocumentSession($docId)" }
        document.edit(coalesce = false) {
            replace(offset..<(offset + length), replacement)
        }
        document.flushActiveGroup()
        saveToStore()
        updateContentState()
    }.await()

    override suspend fun replaceText(newText: String): Unit = sessionScope.async {
        check(!isDisposed) { "Cannot mutate disposed DocumentSession($docId)" }
        document.edit(coalesce = false) {
            replace(0..<length, newText)
        }
        document.flushActiveGroup()
        saveToStore()
        updateContentState()
    }.await()

    public suspend fun applyChange(mutation: (Document<S, R, E>) -> Unit): Boolean = sessionScope.async {
        check(!isDisposed) { "Cannot mutate disposed DocumentSession($docId)" }
        mutation(document)
        document.flushActiveGroup()
        saveToStore()
        updateContentState()
        true
    }.await()

    public suspend fun applyPatch(patch: Patch<S>): Boolean = sessionScope.async {
        check(!isDisposed) { "Cannot apply patch to disposed DocumentSession($docId)" }
        val success = document.applyPatch(patch)
        if (success) {
            saveToStore()
            manager?.syncRepository?.getDocumentReplicators(docId)?.forEach { it.broadcast() }
            updateContentState()
        }
        success
    }.await()

    override suspend fun undo(): Boolean = sessionScope.async {
        check(!isDisposed) { "Cannot undo disposed DocumentSession($docId)" }
        val success = document.undo()
        if (success) {
            saveToStore()
            manager?.syncRepository?.getDocumentReplicators(docId)?.forEach { it.broadcast() }
            updateContentState()
        }
        success
    }.await()

    override suspend fun redo(): Boolean = sessionScope.async {
        check(!isDisposed) { "Cannot redo disposed DocumentSession($docId)" }
        val success = document.redo()
        if (success) {
            saveToStore()
            manager?.syncRepository?.getDocumentReplicators(docId)?.forEach { it.broadcast() }
            updateContentState()
        }
        success
    }.await()

    override suspend fun mergeRemoteState(remoteBytes: ByteArray): Boolean = sessionScope.async {
        check(!isDisposed) { "Cannot merge into disposed DocumentSession($docId)" }
        val remoteCrdt = decodeRemoteState(remoteBytes)
        val success = document.piece(remoteCrdt)
        if (success) {
            saveToStore()
            manager?.syncRepository?.getDocumentReplicators(docId)?.forEach { it.broadcast() }
            updateContentState()
        }
        success
    }.await()

    override suspend fun rename(newName: String): Unit = sessionScope.async {
        check(!isDisposed) { "Cannot rename disposed DocumentSession($docId)" }
        _title = newName
        val nodeId = (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)?.findDocNode(docId)?.nodeId ?: docId
        if (treeStore != null) {
            treeStore.renameNode(rootId, nodeId, newName)
        } else {
            treeRepository?.renameNode(rootId, nodeId, newName)
        }
        updateContentState()
    }.await()

    override suspend fun save(): Unit = sessionScope.async {
        document.flushActiveGroup()
        saveToStore()
    }.await()

    override fun connectPresence(room: Room): PresenceChannel {
        return manager?.syncRepository?.connectPresenceChannel(room, docId)
            ?: PresenceChannel(docId = docId, localPeerId = peerId, room = room, scope = sessionScope)
    }

    override fun disconnectPresence() {
        manager?.syncRepository?.disconnectPresenceChannel(docId)
    }

    override suspend fun updateLocalCaret(
        offset: Int,
        selectionStart: Int?,
        selectionEnd: Int?,
        caretAnchor: CaretAnchor?,
        selectionStartAnchor: CaretAnchor?,
        selectionEndAnchor: CaretAnchor?,
    ): Unit = withContext(dispatcher) {
        val currentRope = document.currentRope
        val effectiveCaretAnchor = caretAnchor ?: runCatching {
            currentRope.caretAnchorAt(offset.coerceIn(0, currentRope.length))
        }.getOrNull()
        val effectiveStartAnchor = selectionStartAnchor ?: selectionStart?.let {
            runCatching { currentRope.caretAnchorAt(it.coerceIn(0, currentRope.length)) }.getOrNull()
        }
        val effectiveEndAnchor = selectionEndAnchor ?: selectionEnd?.let {
            runCatching { currentRope.caretAnchorAt(it.coerceIn(0, currentRope.length)) }.getOrNull()
        }

        val ps = presenceService ?: manager?.presenceService
        if (ps != null) {
            ps.updateLocalCaret(
                docId = docId,
                offset = offset,
                anchor = effectiveCaretAnchor,
                selectionStart = selectionStart,
                selectionEnd = selectionEnd,
                selectionStartAnchor = effectiveStartAnchor,
                selectionEndAnchor = effectiveEndAnchor,
            )
        }

        localCaret = SavedLocalCaret(
            offset = offset,
            selectionStart = selectionStart,
            selectionEnd = selectionEnd,
            caretAnchor = effectiveCaretAnchor,
            selectionStartAnchor = effectiveStartAnchor,
            selectionEndAnchor = effectiveEndAnchor,
        )
        val channels = manager?.syncRepository?.getPresenceChannels(docId).orEmpty()
        for (channel in channels) {
            channel.setCursor(offset, effectiveCaretAnchor)
            if (selectionStart != null && selectionEnd != null) {
                channel.setSelection(selectionStart, selectionEnd, effectiveStartAnchor, effectiveEndAnchor)
            } else {
                channel.clearSelection()
            }
        }
    }

    override suspend fun convertUnlinkedMentionToLink(
        offset: Int,
        length: Int,
        mentionText: String,
        targetDocId: String,
    ): Boolean {
        val replacement = "[$mentionText](lava:doc:$targetDocId)"
        replaceRange(offset, length, replacement)
        return true
    }

    override suspend fun convertUnlinkedMentionToEntity(
        offset: Int,
        length: Int,
        mentionText: String,
        entityIri: String,
        predicate: String?,
    ): Boolean {
        val predicatePart = if (predicate != null) " {+$predicate}" else ""
        val replacement = "{=$entityIri$predicatePart}$mentionText{/}"
        replaceRange(offset, length, replacement)
        return true
    }

    internal fun updateTitle(newTitle: String) {
        _title = newTitle
        _contentState.value = _contentState.value.copy(title = newTitle)
    }

    internal fun updateContentState(newTitle: String? = null) {
        if (newTitle != null) {
            _title = newTitle
        }
        val text = serializedText()
        _contentState.value = DocumentState(
            docId = docId,
            rootId = rootId,
            title = _title,
            text = text,
            lamportClock = document.lamportClock,
            isLoaded = true,
            canUndo = document.canUndo(),
            canRedo = document.canRedo(),
            docTypeId = docTypeId,
        )
    }

    internal suspend fun dispose(): Unit = withContext(dispatcher + NonCancellable) {
        if (_status.value == DocumentSessionStatus.DISPOSED) return@withContext
        _status.value = DocumentSessionStatus.DISPOSED
        treeEventsJob?.cancel()
        treeEventsJob = null
        document.flushActiveGroup()
        lease?.release()
        runSuspendCatching { saveToStore() }
        sessionScope.cancel()
    }

    internal fun disposeSync() {
        if (_status.value == DocumentSessionStatus.DISPOSED) return
        _status.value = DocumentSessionStatus.DISPOSED
        treeEventsJob?.cancel()
        treeEventsJob = null
        document.flushActiveGroup()
        lease?.release()
        sessionScope.launch(dispatcher, start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                runSuspendCatching { saveToStore() }
            }
        }
        sessionScope.cancel()
    }

    public companion object {
        internal fun serializeDocumentText(doc: Document<*, TextRope, out TextEditor>): String =
            when (doc) {
                is Text -> doc.text()
                is RichText<*, *> -> {
                    val r = doc.currentRope
                    @Suppress("UNCHECKED_CAST")
                    when (r.blocks.firstOrNull()?.attributes) {
                        is io.github.ptitjes.lava.core.crdt.mdld.MdldBlock -> MDLDCodec.serialize(r as MdldRichTextRope)
                        is MdBlock -> MarkdownSerializer.serialize(r as MdRichTextRope)
                        else -> {
                            // If empty or undetermined, check spans
                            if (r.spans.firstOrNull()?.payload is io.github.ptitjes.lava.core.crdt.mdld.MdldSpan) {
                                MDLDCodec.serialize(r as MdldRichTextRope)
                            } else {
                                MarkdownSerializer.serialize(r as MdRichTextRope)
                            }
                        }
                    }
                }
                else -> doc.text()
            }

        /**
         * Backwards-compatible factory creating a [TextDocumentSession].
         */
        public operator fun invoke(
            rootId: String,
            docId: String,
            initialTitle: String = docId,
            document: Text,
            store: DurableStore,
            treeRepository: TreeRepository? = null,
            peerId: String = "peer-default",
            manager: DocumentSessionManager? = null,
            dispatcher: CoroutineDispatcher = Dispatchers.Default,
            parentJob: Job? = null,
            onDocumentEvent: ((DocumentChangeEvent) -> Unit)? = null,
            lease: DocumentLease? = null,
            presenceService: PresenceService? = null,
            treeStore: TreeStore? = null,
        ): TextDocumentSession = TextDocumentSession(
            rootId = rootId,
            docId = docId,
            initialTitle = initialTitle,
            document = document,
            store = store,
            treeRepository = treeRepository,
            peerId = peerId,
            manager = manager,
            dispatcher = dispatcher,
            parentJob = parentJob,
            onDocumentEvent = onDocumentEvent,
            lease = lease,
            presenceService = presenceService,
            treeStore = treeStore,
        )
    }
}

/**
 * Stage 1 (`lava:type:text`) Document Session backed by [Text].
 */
public class TextDocumentSession(
    rootId: String,
    docId: String,
    initialTitle: String = docId,
    override val document: Text,
    store: DurableStore,
    treeRepository: TreeRepository? = null,
    peerId: String = "peer-default",
    manager: DocumentSessionManager? = null,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    parentJob: Job? = null,
    onDocumentEvent: ((DocumentChangeEvent) -> Unit)? = null,
    lease: DocumentLease? = null,
    presenceService: PresenceService? = null,
    treeStore: TreeStore? = null,
) : DocumentSession<TextCrdt, TextRope, TextEditor>(
    rootId = rootId,
    docId = docId,
    docTypeId = DocTypeIds.TEXT,
    initialTitle = initialTitle,
    abstractDocument = document,
    store = store,
    treeRepository = treeRepository,
    peerId = peerId,
    manager = manager,
    dispatcher = dispatcher,
    parentJob = parentJob,
    onDocumentEvent = onDocumentEvent,
    lease = lease,
    presenceService = presenceService,
    treeStore = treeStore,
) {
    init {
        startSessionObservations()
    }

    override suspend fun saveToStore() {
        document.save(store, docId)
    }

    override fun decodeRemoteState(remoteBytes: ByteArray): TextCrdt =
        TextCrdt.decode(remoteBytes)

    override fun encodeCurrentState(): ByteArray =
        TextCrdt.encode(document.currentState)

    override fun serializedText(): String = document.text()

    override fun buildContentChangedEvent(isLocal: Boolean): DocumentChangeEvent.ContentChanged {
        val plain = document.text()
        return DocumentChangeEvent.ContentChanged(
            docId = docId,
            rootId = rootId,
            title = title,
            markdownText = plain,
            causalWatermark = document.lamportClock.toInt(),
            isLocal = isLocal,
            docTypeId = DocTypeIds.TEXT,
            plainText = plain,
            quads = emptyList(),
        )
    }
}

/**
 * Stage 2 (`lava:type:markdown`) Document Session backed by [MdRichText].
 */
public class MdDocumentSession(
    rootId: String,
    docId: String,
    initialTitle: String = docId,
    override val document: MdRichText,
    store: DurableStore,
    treeRepository: TreeRepository? = null,
    peerId: String = "peer-default",
    manager: DocumentSessionManager? = null,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    parentJob: Job? = null,
    onDocumentEvent: ((DocumentChangeEvent) -> Unit)? = null,
    lease: DocumentLease? = null,
    presenceService: PresenceService? = null,
    treeStore: TreeStore? = null,
) : DocumentSession<MdRichTextCrdt, MdRichTextRope, MdRichTextEditor>(
    rootId = rootId,
    docId = docId,
    docTypeId = DocTypeIds.MARKDOWN,
    initialTitle = initialTitle,
    abstractDocument = document,
    store = store,
    treeRepository = treeRepository,
    peerId = peerId,
    manager = manager,
    dispatcher = dispatcher,
    parentJob = parentJob,
    onDocumentEvent = onDocumentEvent,
    lease = lease,
    presenceService = presenceService,
    treeStore = treeStore,
) {
    init {
        startSessionObservations()
    }

    override suspend fun saveToStore() {
        document.saveMd(store, docId)
    }

    override fun decodeRemoteState(remoteBytes: ByteArray): MdRichTextCrdt =
        RichTextCrdt.decode(remoteBytes, MdBlock.serializer(), MdSpan.serializer())

    override fun encodeCurrentState(): ByteArray =
        RichTextCrdt.encode(document.currentState, MdBlock.serializer(), MdSpan.serializer())

    override fun serializedText(): String =
        MarkdownSerializer.serialize(document.currentRope)

    override fun buildContentChangedEvent(isLocal: Boolean): DocumentChangeEvent.ContentChanged {
        val ropeSnap = document.currentRope
        val plain = ropeSnap.text()
        val md = MarkdownSerializer.serialize(ropeSnap)
        return DocumentChangeEvent.ContentChanged(
            docId = docId,
            rootId = rootId,
            title = title,
            markdownText = md,
            causalWatermark = document.lamportClock.toInt(),
            isLocal = isLocal,
            docTypeId = DocTypeIds.MARKDOWN,
            plainText = plain,
            quads = emptyList(),
        )
    }
}

/**
 * Stage 3 (`lava:type:markdown-ld`) Document Session backed by [MdldRichText].
 */
public class MdldDocumentSession(
    rootId: String,
    docId: String,
    initialTitle: String = docId,
    override val document: MdldRichText,
    store: DurableStore,
    treeRepository: TreeRepository? = null,
    peerId: String = "peer-default",
    manager: DocumentSessionManager? = null,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    parentJob: Job? = null,
    onDocumentEvent: ((DocumentChangeEvent) -> Unit)? = null,
    lease: DocumentLease? = null,
    presenceService: PresenceService? = null,
    treeStore: TreeStore? = null,
) : DocumentSession<MdldRichTextCrdt, MdldRichTextRope, MdldRichTextEditor>(
    rootId = rootId,
    docId = docId,
    docTypeId = DocTypeIds.MARKDOWN_LD,
    initialTitle = initialTitle,
    abstractDocument = document,
    store = store,
    treeRepository = treeRepository,
    peerId = peerId,
    manager = manager,
    dispatcher = dispatcher,
    parentJob = parentJob,
    onDocumentEvent = onDocumentEvent,
    lease = lease,
    presenceService = presenceService,
    treeStore = treeStore,
) {
    init {
        startSessionObservations()
    }

    override suspend fun insertText(offset: Int, text: String): Unit = sessionScope.async {
        if (containsMdldOrMarkdownMarkup(text)) {
            check(!isDisposed) { "Cannot mutate disposed DocumentSession($docId)" }
            document.edit(coalesce = false) {
                insertMdld(offset, text)
            }
            document.flushActiveGroup()
            saveToStore()
            updateContentState()
        } else {
            check(!isDisposed) { "Cannot mutate disposed DocumentSession($docId)" }
            document.edit(coalesce = false) {
                insert(offset, text)
            }
            document.flushActiveGroup()
            saveToStore()
            updateContentState()
        }
    }.await()

    override suspend fun replaceRange(offset: Int, length: Int, replacement: String): Unit = sessionScope.async {
        if (containsMdldOrMarkdownMarkup(replacement)) {
            check(!isDisposed) { "Cannot mutate disposed DocumentSession($docId)" }
            document.edit(coalesce = false) {
                if (length > 0) {
                    delete(offset..<(offset + length))
                }
                insertMdld(offset, replacement)
            }
            document.flushActiveGroup()
            saveToStore()
            updateContentState()
        } else {
            check(!isDisposed) { "Cannot mutate disposed DocumentSession($docId)" }
            document.edit(coalesce = false) {
                replace(offset..<(offset + length), replacement)
            }
            document.flushActiveGroup()
            saveToStore()
            updateContentState()
        }
    }.await()

    override suspend fun replaceText(newText: String): Unit = sessionScope.async {
        if (containsMdldOrMarkdownMarkup(newText)) {
            check(!isDisposed) { "Cannot mutate disposed DocumentSession($docId)" }
            document.edit(coalesce = false) {
                if (length > 0) delete(0..<length)
                insertMdld(0, newText)
            }
            document.flushActiveGroup()
            saveToStore()
            updateContentState()
        } else {
            check(!isDisposed) { "Cannot mutate disposed DocumentSession($docId)" }
            document.edit(coalesce = false) {
                replace(0..<length, newText)
            }
            document.flushActiveGroup()
            saveToStore()
            updateContentState()
        }
    }.await()

    private fun containsMdldOrMarkdownMarkup(text: String): Boolean =
        (text.contains('{') && text.contains('}')) ||
            text.startsWith("#") ||
            text.contains("\n#") ||
            (text.startsWith("[") && text.contains("] <"))

    override suspend fun saveToStore() {
        document.saveMdld(store, docId)
    }

    override fun decodeRemoteState(remoteBytes: ByteArray): MdldRichTextCrdt =
        RichTextCrdt.decode(remoteBytes, MdldBlock.serializer(), MdldSpan.serializer())

    override fun encodeCurrentState(): ByteArray =
        RichTextCrdt.encode(document.currentState, MdldBlock.serializer(), MdldSpan.serializer())

    override fun serializedText(): String =
        MDLDCodec.serialize(document.currentRope)

    override fun buildContentChangedEvent(isLocal: Boolean): DocumentChangeEvent.ContentChanged {
        val ropeSnap = document.currentRope
        val plain = ropeSnap.text()
        val mdld = MDLDCodec.serialize(ropeSnap)
        val quads = QuadExtractor.extractQuads(ropeSnap, docId)
        return DocumentChangeEvent.ContentChanged(
            docId = docId,
            rootId = rootId,
            title = title,
            markdownText = mdld,
            causalWatermark = document.lamportClock.toInt(),
            isLocal = isLocal,
            docTypeId = DocTypeIds.MARKDOWN_LD,
            plainText = plain,
            quads = quads,
        )
    }
}
