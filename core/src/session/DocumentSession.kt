package io.github.ptitjes.lava.core.session

import io.github.ptitjes.lava.core.coalescing.framePaced
import io.github.ptitjes.lava.core.crdt.Text
import io.github.ptitjes.lava.core.crdt.TextCrdt
import io.github.ptitjes.lava.core.editor.model.CaretAnchor
import io.github.ptitjes.lava.core.repository.DocumentChangeEvent
import io.github.ptitjes.lava.core.repository.DocumentState
import io.github.ptitjes.lava.core.repository.LavaTreeRepository
import io.github.ptitjes.lava.core.repository.PresenceCaret
import io.github.ptitjes.lava.core.repository.PresenceState
import io.github.ptitjes.lava.core.repository.TreeChangeEvent
import io.github.ptitjes.lava.core.repository.TreeRepository
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.save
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
 * Handle representing an acquired reference to a [DocumentSession].
 * Multiple tabs or detached windows viewing the same document acquire independent handles
 * bound to the same underlying [DocumentSession].
 */
public interface DocumentSessionHandle : AutoCloseable {
    public val session: DocumentSession
    public val isReleased: Boolean
    public fun release()
    override fun close() {
        release()
    }
}

/**
 * An active in-memory document session coordinating CRDT synchronization,
 * collaborative presence, and UI state flows for a single document.
 *
 * Multiple tabs or windows viewing the same document share a single underlying
 * [DocumentSession] instance, avoiding duplicate CRDT instances or redundant
 * network channel subscriptions.
 */
public class DocumentSession(
    public val rootId: String,
    public val docId: String,
    initialTitle: String = docId,
    public val document: Text,
    public val store: DurableStore,
    public val treeRepository: TreeRepository,
    public val peerId: String = "peer-default",
    private val manager: DocumentSessionManager,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    parentJob: Job? = null,
    public var onDocumentEvent: ((DocumentChangeEvent) -> Unit)? = null,
) {
    private var _title: String = initialTitle
    public val title: String get() = _title

    private val sessionJob = SupervisorJob(parentJob)
    private val sessionScope = CoroutineScope(sessionJob + dispatcher)

    private val _refCount = MutableStateFlow(0)
    public val refCount: StateFlow<Int> = _refCount.asStateFlow()

    private val _status = MutableStateFlow(DocumentSessionStatus.ACTIVE)
    public val status: StateFlow<DocumentSessionStatus> = _status.asStateFlow()

    public val isEvicting: Boolean get() = _status.value == DocumentSessionStatus.EVICTING
    public val isDisposed: Boolean get() = _status.value == DocumentSessionStatus.DISPOSED

    private val _contentState = MutableStateFlow(
        DocumentState(
            docId = docId,
            rootId = rootId,
            title = _title,
            text = document.text(),
            lamportClock = document.lamportClock,
            isLoaded = true,
            canUndo = document.canUndo(),
            canRedo = document.canRedo(),
        )
    )
    public val contentState: StateFlow<DocumentState> = _contentState.asStateFlow()

    private val _presenceState = MutableStateFlow(
        PresenceState(
            docId = docId,
            localPeerId = peerId,
        )
    )
    public val presenceState: StateFlow<PresenceState> = _presenceState.asStateFlow()
    public val presence: StateFlow<PresenceState> get() = presenceState

    /**
     * 16ms frame-paced stream of collaborator presence updates matching 60fps refresh rate.
     */
    public val framePacedPresence: Flow<PresenceState> = _presenceState.framePaced(16L)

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

    init {
        // Observe mutations from remote peers, local edits, or compactions
        sessionScope.launch(start = CoroutineStart.UNDISPATCHED) {
            document.rope.collect {
                updateContentState()
            }
        }
        treeEventsJob = sessionScope.launch(start = CoroutineStart.UNDISPATCHED) {
            treeRepository.treeEvents.collect { event ->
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
        // Observe presence channels
        observePresenceChannels()
    }

    private fun observePresenceChannels() {
        presenceJob?.cancel()
        presenceJob = sessionScope.launch(start = CoroutineStart.UNDISPATCHED) {
            manager.syncRepositoryFlow.collectLatest { syncRepo ->
                if (syncRepo == null) {
                    collectChannelsPresence(emptyList())
                } else {
                    syncRepo.observePresenceChannels(docId).collectLatest { repoChannels ->
                        collectChannelsPresence(repoChannels)
                    }
                }
            }
        }
    }

    private suspend fun collectChannelsPresence(channels: List<PresenceChannel>) {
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
        if (channels.isEmpty()) {
            _presenceState.value = PresenceState(
                docId = docId,
                localPeerId = peerId,
                remoteCarets = emptyList(),
            )
        } else {
            combine(
                channels.map { it.presence } + listOf(document.rope)
            ) { values ->
                @Suppress("UNCHECKED_CAST")
                val presenceMaps = values.dropLast(1).map { it as Map<String, PeerPresence> }
                val currentRope = values.last() as io.github.ptitjes.lava.core.crdt.TextRope
                val merged = linkedMapOf<String, PeerPresence>()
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
                    val resolvedOffset = it.cursor.anchor?.let { a -> currentRope.resolveCaretAnchor(a) }
                        ?: it.cursor.index
                    val resolvedStart = it.selection?.let { sel ->
                        sel.startAnchor?.let { a -> currentRope.resolveCaretAnchor(a) } ?: sel.start
                    }
                    val resolvedEnd = it.selection?.let { sel ->
                        sel.endAnchor?.let { a -> currentRope.resolveCaretAnchor(a) } ?: sel.end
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
                    localPeerId = peerId,
                    remoteCarets = remote,
                )
            }
        }
    }

    /**
     * Acquire a reference handle to this session for a new tab or window.
     */
    public fun acquire(): DocumentSessionHandle {
        check(!isDisposed) { "Cannot acquire handle for disposed DocumentSession($docId)" }
        _refCount.value += 1
        _status.value = DocumentSessionStatus.ACTIVE
        manager.onSessionAcquired(this)

        return object : DocumentSessionHandle {
            private var released = false
            override val session: DocumentSession get() = this@DocumentSession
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
            manager.onSessionReleased(this)
        }
    }

    /**
     * Reconnect or mark the session active from eviction grace period.
     */
    internal fun markActive() {
        _status.value = DocumentSessionStatus.ACTIVE
    }

    private fun emitDocumentEvent(event: DocumentChangeEvent) {
        val listener = onDocumentEvent ?: manager.onDocumentEvent
        listener?.invoke(event)
    }

    public suspend fun insertText(offset: Int, text: String): Unit = sessionScope.async {
        check(!isDisposed) { "Cannot mutate disposed DocumentSession($docId)" }
        document.edit(coalesce = false) {
            insert(offset, text)
        }
        document.flushActiveGroup()
        document.save(store, docId)
        updateContentState()
        emitDocumentEvent(
            DocumentChangeEvent.ContentChanged(
                docId = docId,
                rootId = rootId,
                title = _title,
                markdownText = document.text(),
                causalWatermark = document.lamportClock.toInt(),
                isLocal = true,
            )
        )
    }.await()

    public suspend fun deleteText(offset: Int, length: Int): Unit = sessionScope.async {
        check(!isDisposed) { "Cannot mutate disposed DocumentSession($docId)" }
        document.edit(coalesce = false) {
            delete(offset..<(offset + length))
        }
        document.flushActiveGroup()
        document.save(store, docId)
        updateContentState()
        emitDocumentEvent(
            DocumentChangeEvent.ContentChanged(
                docId = docId,
                rootId = rootId,
                title = _title,
                markdownText = document.text(),
                causalWatermark = document.lamportClock.toInt(),
                isLocal = true,
            )
        )
    }.await()

    public suspend fun replaceRange(offset: Int, length: Int, replacement: String): Unit = sessionScope.async {
        check(!isDisposed) { "Cannot mutate disposed DocumentSession($docId)" }
        document.edit(coalesce = false) {
            replace(offset..<(offset + length), replacement)
        }
        document.flushActiveGroup()
        document.save(store, docId)
        updateContentState()
        emitDocumentEvent(
            DocumentChangeEvent.ContentChanged(
                docId = docId,
                rootId = rootId,
                title = _title,
                markdownText = document.text(),
                causalWatermark = document.lamportClock.toInt(),
                isLocal = true,
            )
        )
    }.await()

    public suspend fun replaceText(newText: String): Unit = sessionScope.async {
        check(!isDisposed) { "Cannot mutate disposed DocumentSession($docId)" }
        document.edit(coalesce = false) {
            replace(0..<length, newText)
        }
        document.flushActiveGroup()
        document.save(store, docId)
        updateContentState()
        emitDocumentEvent(
            DocumentChangeEvent.ContentChanged(
                docId = docId,
                rootId = rootId,
                title = _title,
                markdownText = document.text(),
                causalWatermark = document.lamportClock.toInt(),
                isLocal = true,
            )
        )
    }.await()

    public suspend fun applyChange(mutation: (Text) -> Unit): Boolean = sessionScope.async {
        check(!isDisposed) { "Cannot mutate disposed DocumentSession($docId)" }
        mutation(document)
        document.flushActiveGroup()
        document.save(store, docId)
        updateContentState()
        emitDocumentEvent(
            DocumentChangeEvent.ContentChanged(
                docId = docId,
                rootId = rootId,
                title = _title,
                markdownText = document.text(),
                causalWatermark = document.lamportClock.toInt(),
                isLocal = true,
            )
        )
        true
    }.await()

    public suspend fun applyPatch(patch: Patch<TextCrdt>): Boolean = sessionScope.async {
        check(!isDisposed) { "Cannot apply patch to disposed DocumentSession($docId)" }
        val success = document.applyPatch(patch)
        if (success) {
            document.save(store, docId)
            manager.syncRepository?.getDocumentReplicators(docId)?.forEach { it.broadcast() }
            updateContentState()
            emitDocumentEvent(
                DocumentChangeEvent.ContentChanged(
                    docId = docId,
                    rootId = rootId,
                    title = _title,
                    markdownText = document.text(),
                    causalWatermark = document.lamportClock.toInt(),
                    isLocal = false,
                )
            )
        }
        success
    }.await()

    public suspend fun undo(): Boolean = sessionScope.async {
        check(!isDisposed) { "Cannot undo disposed DocumentSession($docId)" }
        val success = document.undo()
        if (success) {
            document.save(store, docId)
            manager.syncRepository?.getDocumentReplicators(docId)?.forEach { it.broadcast() }
            updateContentState()
            emitDocumentEvent(
                DocumentChangeEvent.ContentChanged(
                    docId = docId,
                    rootId = rootId,
                    title = _title,
                    markdownText = document.text(),
                    causalWatermark = document.lamportClock.toInt(),
                    isLocal = true,
                )
            )
        }
        success
    }.await()

    public suspend fun redo(): Boolean = sessionScope.async {
        check(!isDisposed) { "Cannot redo disposed DocumentSession($docId)" }
        val success = document.redo()
        if (success) {
            document.save(store, docId)
            manager.syncRepository?.getDocumentReplicators(docId)?.forEach { it.broadcast() }
            updateContentState()
            emitDocumentEvent(
                DocumentChangeEvent.ContentChanged(
                    docId = docId,
                    rootId = rootId,
                    title = _title,
                    markdownText = document.text(),
                    causalWatermark = document.lamportClock.toInt(),
                    isLocal = true,
                )
            )
        }
        success
    }.await()

    public suspend fun mergeRemoteState(remoteBytes: ByteArray): Boolean = sessionScope.async {
        check(!isDisposed) { "Cannot merge into disposed DocumentSession($docId)" }
        val remoteCrdt = TextCrdt.decode(remoteBytes)
        val success = document.piece(remoteCrdt)
        if (success) {
            document.save(store, docId)
            manager.syncRepository?.getDocumentReplicators(docId)?.forEach { it.broadcast() }
            updateContentState()
            emitDocumentEvent(
                DocumentChangeEvent.ContentChanged(
                    docId = docId,
                    rootId = rootId,
                    title = _title,
                    markdownText = document.text(),
                    causalWatermark = document.lamportClock.toInt(),
                    isLocal = false,
                )
            )
        }
        success
    }.await()

    public suspend fun rename(newName: String): Unit = sessionScope.async {
        check(!isDisposed) { "Cannot rename disposed DocumentSession($docId)" }
        _title = newName
        val nodeId = (treeRepository as? LavaTreeRepository)?.getInternalRootForTesting(rootId)?.findDocNode(docId)?.nodeId ?: docId
        treeRepository.renameNode(rootId, nodeId, newName)
        updateContentState()
    }.await()

    public suspend fun save(): Unit = sessionScope.async {
        document.flushActiveGroup()
        document.save(store, docId)
    }.await()

    public fun connectPresence(room: Room): PresenceChannel {
        return manager.syncRepository?.connectPresenceChannel(room, docId)
            ?: PresenceChannel(docId = docId, localPeerId = peerId, room = room, scope = sessionScope)
    }

    public fun disconnectPresence() {
        manager.syncRepository?.disconnectPresenceChannel(docId)
    }

    public suspend fun updateLocalCaret(
        offset: Int,
        selectionStart: Int? = null,
        selectionEnd: Int? = null,
        caretAnchor: CaretAnchor? = null,
        selectionStartAnchor: CaretAnchor? = null,
        selectionEndAnchor: CaretAnchor? = null,
    ): Unit = withContext(dispatcher) {
        val currentRope = document.currentRope
        val effectiveCaretAnchor = caretAnchor ?: currentRope.caretAnchorAt(offset.coerceIn(0, currentRope.length))
        val effectiveStartAnchor = selectionStartAnchor ?: selectionStart?.let {
            currentRope.caretAnchorAt(it.coerceIn(0, currentRope.length))
        }
        val effectiveEndAnchor = selectionEndAnchor ?: selectionEnd?.let {
            currentRope.caretAnchorAt(it.coerceIn(0, currentRope.length))
        }
        localCaret = SavedLocalCaret(
            offset = offset,
            selectionStart = selectionStart,
            selectionEnd = selectionEnd,
            caretAnchor = effectiveCaretAnchor,
            selectionStartAnchor = effectiveStartAnchor,
            selectionEndAnchor = effectiveEndAnchor,
        )
        val channels = manager.syncRepository?.getPresenceChannels(docId).orEmpty()
        for (channel in channels) {
            channel.setCursor(offset, effectiveCaretAnchor)
            if (selectionStart != null && selectionEnd != null) {
                channel.setSelection(selectionStart, selectionEnd, effectiveStartAnchor, effectiveEndAnchor)
            } else {
                channel.clearSelection()
            }
        }
    }

    internal fun updateTitle(newTitle: String) {
        _title = newTitle
        _contentState.value = _contentState.value.copy(title = newTitle)
    }

    internal fun updateContentState(newTitle: String? = null) {
        if (newTitle != null) {
            _title = newTitle
        }
        val text = document.text()
        _contentState.value = DocumentState(
            docId = docId,
            rootId = rootId,
            title = _title,
            text = text,
            lamportClock = document.lamportClock,
            isLoaded = true,
            canUndo = document.canUndo(),
            canRedo = document.canRedo(),
        )
    }

    internal suspend fun dispose(): Unit = withContext(dispatcher + NonCancellable) {
        if (_status.value == DocumentSessionStatus.DISPOSED) return@withContext
        _status.value = DocumentSessionStatus.DISPOSED
        treeEventsJob?.cancel()
        treeEventsJob = null
        document.flushActiveGroup()
        runSuspendCatching { document.save(store, docId) }
        sessionScope.cancel()
    }

    internal fun disposeSync() {
        if (_status.value == DocumentSessionStatus.DISPOSED) return
        _status.value = DocumentSessionStatus.DISPOSED
        treeEventsJob?.cancel()
        treeEventsJob = null
        document.flushActiveGroup()
        sessionScope.launch(dispatcher, start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                runSuspendCatching { document.save(store, docId) }
            }
        }
        sessionScope.cancel()
    }
}
