package io.github.ptitjes.lava.core.session

import io.github.ptitjes.lava.core.DocumentReplicator
import io.github.ptitjes.lava.core.DocumentSequence
import io.github.ptitjes.lava.core.PresenceChannel
import io.github.ptitjes.lava.core.coalescing.framePaced
import io.github.ptitjes.lava.core.repository.DocumentChangeEvent
import io.github.ptitjes.lava.core.repository.DocumentState
import io.github.ptitjes.lava.core.repository.LavaTreeRepository
import io.github.ptitjes.lava.core.repository.PresenceCaret
import io.github.ptitjes.lava.core.repository.PresenceState
import io.github.ptitjes.lava.core.repository.TreeChangeEvent
import io.github.ptitjes.lava.core.repository.TreeRepository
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
import us.tractat.kuilt.ext.tree.DurableStore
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
    public val documentSequence: DocumentSequence,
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
            text = documentSequence.text(),
            lamportClock = documentSequence.lamportClock,
            isLoaded = true,
            canUndo = documentSequence.undoManager.canUndo(),
            canRedo = documentSequence.undoManager.canRedo(),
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

    private var replicator: DocumentReplicator? = null
    private var presenceChannel: PresenceChannel? = null
    private val localPresenceChannelFlow = MutableStateFlow<PresenceChannel?>(null)
    private var localCaret: Triple<Int, Int?, Int?>? = null
    private var presenceJob: Job? = null
    private var treeEventsJob: Job? = null

    init {
        // Observe mutations from remote peers or local compactions
        documentSequence.addMutationListener {
            updateContentState()
        }
        treeEventsJob = sessionScope.launch(dispatcher) {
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
        observePresenceChannels()
    }

    private fun observePresenceChannels() {
        presenceJob?.cancel()
        presenceJob = sessionScope.launch {
            combine(manager.syncRepositoryFlow, localPresenceChannelFlow) { syncRepo, localCh ->
                syncRepo to localCh
            }.collectLatest { (syncRepo, localCh) ->
                if (syncRepo == null) {
                    val channels = listOfNotNull(localCh)
                    collectChannelsPresence(channels)
                } else {
                    syncRepo.observePresenceChannels(docId).collectLatest { repoChannels ->
                        val channels = (repoChannels + listOfNotNull(localCh)).distinct()
                        collectChannelsPresence(channels)
                    }
                }
            }
        }
    }

    private suspend fun collectChannelsPresence(channels: List<PresenceChannel>) {
        val savedCaret = localCaret
        if (savedCaret != null) {
            for (ch in channels) {
                ch.setCursor(savedCaret.first)
                if (savedCaret.second != null && savedCaret.third != null) {
                    ch.setSelection(savedCaret.second!!, savedCaret.third!!)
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
            documentSequence.flushActiveGroup()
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
        for (i in text.indices) {
            documentSequence.insertAt(offset + i, text[i])
        }
        documentSequence.flushActiveGroup()
        documentSequence.save(store, docId)
        manager.syncRepository?.getDocumentReplicators(docId)?.forEach { it.broadcast() }
        updateContentState()
        emitDocumentEvent(
            DocumentChangeEvent.ContentChanged(
                docId = docId,
                rootId = rootId,
                title = _title,
                markdownText = documentSequence.text(),
                causalWatermark = documentSequence.lamportClock.toInt(),
                isLocal = true,
            )
        )
    }.await()

    public suspend fun deleteText(offset: Int, length: Int): Unit = sessionScope.async {
        check(!isDisposed) { "Cannot mutate disposed DocumentSession($docId)" }
        repeat(length) {
            documentSequence.removeAt(offset)
        }
        documentSequence.flushActiveGroup()
        documentSequence.save(store, docId)
        manager.syncRepository?.getDocumentReplicators(docId)?.forEach { it.broadcast() }
        updateContentState()
        emitDocumentEvent(
            DocumentChangeEvent.ContentChanged(
                docId = docId,
                rootId = rootId,
                title = _title,
                markdownText = documentSequence.text(),
                causalWatermark = documentSequence.lamportClock.toInt(),
                isLocal = true,
            )
        )
    }.await()

    public suspend fun replaceRange(offset: Int, length: Int, replacement: String): Unit = sessionScope.async {
        check(!isDisposed) { "Cannot mutate disposed DocumentSession($docId)" }
        documentSequence.replaceRange(offset, length, replacement)
        documentSequence.flushActiveGroup()
        documentSequence.save(store, docId)
        manager.syncRepository?.getDocumentReplicators(docId)?.forEach { it.broadcast() }
        updateContentState()
        emitDocumentEvent(
            DocumentChangeEvent.ContentChanged(
                docId = docId,
                rootId = rootId,
                title = _title,
                markdownText = documentSequence.text(),
                causalWatermark = documentSequence.lamportClock.toInt(),
                isLocal = true,
            )
        )
    }.await()

    public suspend fun replaceText(newText: String): Unit = sessionScope.async {
        check(!isDisposed) { "Cannot mutate disposed DocumentSession($docId)" }
        documentSequence.replaceRange(0, documentSequence.length(), newText)
        documentSequence.flushActiveGroup()
        documentSequence.save(store, docId)
        manager.syncRepository?.getDocumentReplicators(docId)?.forEach { it.broadcast() }
        updateContentState()
        emitDocumentEvent(
            DocumentChangeEvent.ContentChanged(
                docId = docId,
                rootId = rootId,
                title = _title,
                markdownText = documentSequence.text(),
                causalWatermark = documentSequence.lamportClock.toInt(),
                isLocal = true,
            )
        )
    }.await()

    public suspend fun undo(): Boolean = sessionScope.async {
        check(!isDisposed) { "Cannot undo disposed DocumentSession($docId)" }
        val success = documentSequence.undo()
        if (success) {
            documentSequence.save(store, docId)
            manager.syncRepository?.getDocumentReplicators(docId)?.forEach { it.broadcast() }
            updateContentState()
            emitDocumentEvent(
                DocumentChangeEvent.ContentChanged(
                    docId = docId,
                    rootId = rootId,
                    title = _title,
                    markdownText = documentSequence.text(),
                    causalWatermark = documentSequence.lamportClock.toInt(),
                    isLocal = true,
                )
            )
        }
        success
    }.await()

    public suspend fun redo(): Boolean = sessionScope.async {
        check(!isDisposed) { "Cannot redo disposed DocumentSession($docId)" }
        val success = documentSequence.redo()
        if (success) {
            documentSequence.save(store, docId)
            manager.syncRepository?.getDocumentReplicators(docId)?.forEach { it.broadcast() }
            updateContentState()
            emitDocumentEvent(
                DocumentChangeEvent.ContentChanged(
                    docId = docId,
                    rootId = rootId,
                    title = _title,
                    markdownText = documentSequence.text(),
                    causalWatermark = documentSequence.lamportClock.toInt(),
                    isLocal = true,
                )
            )
        }
        success
    }.await()

    public suspend fun mergeRemoteState(remoteBytes: ByteArray): Boolean = sessionScope.async {
        check(!isDisposed) { "Cannot merge into disposed DocumentSession($docId)" }
        val success = documentSequence.merge(remoteBytes)
        if (success) {
            documentSequence.save(store, docId)
            manager.syncRepository?.getDocumentReplicators(docId)?.forEach { it.broadcast() }
            updateContentState()
            emitDocumentEvent(
                DocumentChangeEvent.ContentChanged(
                    docId = docId,
                    rootId = rootId,
                    title = _title,
                    markdownText = documentSequence.text(),
                    causalWatermark = documentSequence.lamportClock.toInt(),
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
        documentSequence.flushActiveGroup()
        documentSequence.save(store, docId)
    }.await()

    public fun connectReplicator(room: Room): DocumentReplicator {
        replicator?.let { return it }
        val rep = manager.syncRepository?.connectDocumentChannel(room, docId)
            ?: DocumentReplicator(docId = docId, documentSequence = documentSequence, room = room, scope = sessionScope)
        replicator = rep
        return rep
    }

    public fun disconnectReplicator() {
        replicator?.close()
        replicator = null
        manager.syncRepository?.disconnectDocumentChannel(docId)
    }

    public fun connectPresence(room: Room): PresenceChannel {
        presenceChannel?.let { return it }
        val channel = manager.syncRepository?.connectPresenceChannel(room, docId)
            ?: PresenceChannel(docId = docId, localPeerId = peerId, room = room, scope = sessionScope)
        presenceChannel = channel
        localPresenceChannelFlow.value = channel
        return channel
    }

    public fun disconnectPresence() {
        presenceChannel?.close()
        presenceChannel = null
        localPresenceChannelFlow.value = null
        manager.syncRepository?.disconnectPresenceChannel(docId)
    }

    public suspend fun updateLocalCaret(
        offset: Int,
        selectionStart: Int? = null,
        selectionEnd: Int? = null,
    ): Unit = withContext(dispatcher) {
        localCaret = Triple(offset, selectionStart, selectionEnd)
        val channels = ((manager.syncRepository?.getPresenceChannels(docId).orEmpty()) + listOfNotNull(presenceChannel)).distinct()
        for (channel in channels) {
            channel.setCursor(offset)
            if (selectionStart != null && selectionEnd != null) {
                channel.setSelection(selectionStart, selectionEnd)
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
        val text = documentSequence.text()
        _contentState.value = DocumentState(
            docId = docId,
            rootId = rootId,
            title = _title,
            text = text,
            lamportClock = documentSequence.lamportClock,
            isLoaded = true,
            canUndo = documentSequence.undoManager.canUndo(),
            canRedo = documentSequence.undoManager.canRedo(),
        )
    }

    internal suspend fun dispose(): Unit = withContext(dispatcher + NonCancellable) {
        if (_status.value == DocumentSessionStatus.DISPOSED) return@withContext
        _status.value = DocumentSessionStatus.DISPOSED
        treeEventsJob?.cancel()
        treeEventsJob = null
        documentSequence.flushActiveGroup()
        runSuspendCatching { documentSequence.save(store, docId) }
        replicator = null
        presenceChannel?.close()
        presenceChannel = null
        localPresenceChannelFlow.value = null
        sessionScope.cancel()
    }

    internal fun disposeSync() {
        if (_status.value == DocumentSessionStatus.DISPOSED) return
        _status.value = DocumentSessionStatus.DISPOSED
        treeEventsJob?.cancel()
        treeEventsJob = null
        documentSequence.flushActiveGroup()
        sessionScope.launch(dispatcher, start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                runSuspendCatching { documentSequence.save(store, docId) }
            }
        }
        replicator = null
        presenceChannel?.close()
        presenceChannel = null
        localPresenceChannelFlow.value = null
        sessionScope.cancel()
    }
}
