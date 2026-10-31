package io.github.ptitjes.lava.core.session

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.persistence.getOrLoadTextDocument
import io.github.ptitjes.lava.core.persistence.loadTextDocument
import io.github.ptitjes.lava.core.persistence.save
import io.github.ptitjes.lava.core.repository.DocumentChangeEvent
import io.github.ptitjes.lava.core.repository.SyncRepository
import io.github.ptitjes.lava.core.repository.TreeRepository
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import io.github.ptitjes.lava.core.richtext.Text
import io.github.ptitjes.lava.core.tree.DurableStore

/**
 * Centralized reference-counted lifecycle manager for [DocumentSession] instances.
 *
 * Coordinates active document sessions across multiple tabs, split panes, or separate
 * detached desktop windows. Multiple viewers of the same document share a single
 * underlying [DocumentSession] (single CRDT instance and sync channel subscription).
 *
 * When the last tab viewing a document is closed, a 30-second graceful eviction timer
 * runs before releasing the session, eliminating reconnection and reload churn during
 * rapid tab switching.
 */
@OptIn(ExperimentalAtomicApi::class)
@SingleIn(AppScope::class)
public class DocumentSessionManager(
    public val store: DurableStore,
    public val treeRepository: TreeRepository,
    public val peerId: String = "peer-default",
    public var evictionTimeoutMs: Long = DEFAULT_EVICTION_TIMEOUT_MS,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher),
) : AutoCloseable {

    @Inject
    public constructor(
        store: DurableStore,
        treeRepository: TreeRepository,
        peerId: String,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = store,
        treeRepository = treeRepository,
        peerId = peerId,
        evictionTimeoutMs = DEFAULT_EVICTION_TIMEOUT_MS,
        dispatcher = dispatcher,
    )

    public companion object {
        /**
         * Default graceful eviction timer of 30 seconds before tearing down
         * an unreferenced document session.
         */
        public const val DEFAULT_EVICTION_TIMEOUT_MS: Long = 30_000L
    }

    internal val openDocumentsRef = AtomicReference<Map<String, Text>>(emptyMap())
    internal val openDocuments: Map<String, Text>
        get() = openDocumentsRef.load()

    internal fun getOrCreateOpenDocument(docId: String): Text {
        openDocumentsRef.load()[docId]?.let { return it }
        val candidate = Text(replicaId = us.tractat.kuilt.crdt.ReplicaId(peerId))
        var won = false
        while (true) {
            val current = openDocumentsRef.load()
            current[docId]?.let { return it }
            if (openDocumentsRef.compareAndSet(current, current + (docId to candidate))) {
                won = true
                break
            }
        }
        if (won) {
            managerScope.launch(dispatcher) {
                val loaded = loadTextDocument(store, docId, peerId)
                if (loaded != null) {
                    candidate.piece(loaded.state)
                }
            }
        }
        return candidate
    }

    public var onDocumentEvent: ((DocumentChangeEvent) -> Unit)? = null

    internal val syncRepositoryFlow: MutableStateFlow<SyncRepository?> = MutableStateFlow(null)
    public var syncRepository: SyncRepository?
        get() = syncRepositoryFlow.value
        set(value) {
            syncRepositoryFlow.update { value }
        }

    private val managerJob = SupervisorJob(scope.coroutineContext[Job])
    private val managerScope = CoroutineScope(scope.coroutineContext + dispatcher + managerJob)

    private val mutex = Mutex()
    internal val sessionsRef = AtomicReference<Map<String, DocumentSession>>(emptyMap())
    internal val sessions: Map<String, DocumentSession>
        get() = sessionsRef.load()
    private val evictionJobsRef = AtomicReference<Map<String, Job>>(emptyMap())

    private val _activeSessions = MutableStateFlow<Map<String, DocumentSession>>(emptyMap())
    public val activeSessions: StateFlow<Map<String, DocumentSession>> = _activeSessions.asStateFlow()

    private fun updateActiveSessions() {
        val activeMap = sessionsRef.load().filterValues { !it.isDisposed && !it.isEvicting }
        _activeSessions.update { activeMap }
    }

    /**
     * Acquire a reference-counted [DocumentSessionHandle] for the specified document.
     *
     * If an active session already exists (or is in its graceful eviction grace period),
     * the existing session is reused and any pending eviction timer is aborted.
     * Otherwise, a new [DocumentSession] is initialized and opened.
     *
     * @param rootId the Root owning the document
     * @param docId the immutable document identifier
     * @return an acquired [DocumentSessionHandle]
     */
    public suspend fun acquireSession(rootId: String, docId: String): DocumentSessionHandle = managerScope.async {
        mutex.withLock {
            // Cancel any pending eviction timer for this document
            cancelEvictionJob(docId)

            var session = sessionsRef.load()[docId]
            if (session != null && !session.isDisposed) {
                session.markActive()
                updateActiveSessions()
                onSessionAcquired(session)
                return@withLock session.acquire()
            }

            // Load CRDT document from active replicator, open documents, durable store, or initialize empty
            val doc = (syncRepository?.getDocumentReplicators(docId)?.firstOrNull()?.document as? Text)
                ?: openDocumentsRef.load()[docId]
                ?: getOrLoadTextDocument(store, docId, peerId)
            openDocumentsRef.update { it + (docId to doc) }
            val title = (treeRepository as? io.github.ptitjes.lava.core.repository.LavaTreeRepository)
                ?.getInternalRootForTesting(rootId)?.findDocNode(docId)?.name
                ?: treeRepository.findDocTitle(docId)
                ?: docId
            session = DocumentSession(
                rootId = rootId,
                docId = docId,
                initialTitle = title,
                document = doc,
                store = store,
                treeRepository = treeRepository,
                peerId = peerId,
                manager = this@DocumentSessionManager,
                dispatcher = dispatcher,
                parentJob = managerJob,
                onDocumentEvent = onDocumentEvent,
            )
            sessionsRef.update { it + (docId to session) }
            updateActiveSessions()
            onSessionAcquired(session)

            session.acquire()
        }
    }.await()

    private fun cancelEvictionJob(docId: String) {
        var oldJob: Job? = null
        evictionJobsRef.update { current ->
            oldJob = current[docId]
            if (oldJob != null) current - docId else current
        }
        oldJob?.cancel()
    }

    /**
     * Retrieve an active [DocumentSession] if currently managed.
     *
     * @param docId the document identifier
     * @return the active [DocumentSession], or null if none exists
     */
    public fun getSession(docId: String): DocumentSession? {
        return sessionsRef.load()[docId]?.takeIf { !it.isDisposed }
    }

    /**
     * Get or create a [DocumentSession] synchronously. If newly created, begins asynchronous
     * loading from [store] while immediately returning the active session.
     */
    public fun getOrCreateSessionSync(rootId: String, docId: String): DocumentSession {
        cancelEvictionJob(docId)
        val existing = sessionsRef.load()[docId]
        if (existing != null && !existing.isDisposed) {
            existing.markActive()
            updateActiveSessions()
            return existing
        }
        val doc = (syncRepository?.getDocumentReplicators(docId)?.firstOrNull()?.document as? Text)
            ?: openDocumentsRef.load()[docId]
            ?: Text(replicaId = us.tractat.kuilt.crdt.ReplicaId(peerId))
        openDocumentsRef.update { it + (docId to doc) }
        val initialTitle = (treeRepository as? io.github.ptitjes.lava.core.repository.LavaTreeRepository)
            ?.getInternalRootForTesting(rootId)?.findDocNode(docId)?.name
            ?: docId
        val session = DocumentSession(
            rootId = rootId,
            docId = docId,
            initialTitle = initialTitle,
            document = doc,
            store = store,
            treeRepository = treeRepository,
            peerId = peerId,
            manager = this@DocumentSessionManager,
            dispatcher = dispatcher,
            parentJob = managerJob,
            onDocumentEvent = onDocumentEvent,
        )
        var winner = session
        sessionsRef.update { current ->
            val found = current[docId]
            if (found != null && !found.isDisposed) {
                winner = found
                current
            } else {
                winner = session
                current + (docId to session)
            }
        }
        updateActiveSessions()
        onSessionAcquired(winner)
        if (winner === session) {
            managerScope.launch(dispatcher, start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                val title = treeRepository.findDocTitle(docId)
                if (title != null) {
                    session.updateTitle(title)
                }
                val loaded = loadTextDocument(store, docId, peerId)
                if (loaded != null) {
                    doc.piece(loaded.state)
                    session.updateContentState()
                }
            }
        } else {
            managerScope.launch(dispatcher, start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                val loaded = loadTextDocument(store, docId, peerId)
                if (loaded != null) {
                    winner.document.piece(loaded.state)
                    winner.updateContentState()
                }
            }
        }
        return winner
    }

    /**
     * Observe a document's content state reactively through its managed [DocumentSession].
     */
    public fun observeDocument(rootId: String, docId: String): StateFlow<io.github.ptitjes.lava.core.repository.DocumentState> {
        return getOrCreateSessionSync(rootId, docId).contentState
    }

    /**
     * Observe a document's presence state reactively through its managed [DocumentSession].
     */
    public fun observePresence(rootId: String, docId: String): StateFlow<io.github.ptitjes.lava.core.repository.PresenceState> {
        return getOrCreateSessionSync(rootId, docId).presenceState
    }

    public fun updateSessionContentFromRemote(docId: String, remoteState: io.github.ptitjes.lava.core.richtext.TextCrdt) {
        val session = sessionsRef.load()[docId]
        if (session != null && !session.isDisposed) {
            session.document.piece(remoteState)
            session.updateContentState()
        }
    }

    /**
     * Check whether a session is currently active or in its eviction grace period.
     */
    public fun isSessionActive(docId: String): Boolean {
        val session = sessionsRef.load()[docId] ?: return false
        return !session.isDisposed
    }

    /**
     * Check whether a session is currently in its graceful eviction grace period.
     */
    public fun isEvictionPending(docId: String): Boolean {
        val session = sessionsRef.load()[docId] ?: return false
        return session.isEvicting && evictionJobsRef.load().containsKey(docId)
    }

    /**
     * Returns the count of all active or evicting sessions.
     */
    public fun activeSessionCount(): Int {
        return sessionsRef.load().count { !it.value.isDisposed }
    }

    /**
     * Returns the set of all actively tracked document IDs.
     */
    public fun getActiveDocIds(): Set<String> {
        return sessionsRef.load().filter { !it.value.isDisposed }.keys.toSet()
    }

    /**
     * Immediately evicts and releases the specified document session without waiting
     * for the graceful eviction timer.
     */
    public suspend fun evictImmediately(docId: String): Unit = managerScope.async {
        mutex.withLock {
            cancelEvictionJob(docId)
            var removedSession: DocumentSession? = null
            sessionsRef.update { current ->
                removedSession = current[docId]
                if (removedSession != null) current - docId else current
            }
            val session = removedSession ?: return@withLock
            session.dispose()
            updateActiveSessions()
        }
    }.await()

    /**
     * Immediately evict and dispose all managed sessions.
     */
    public suspend fun evictAll(): Unit = managerScope.async {
        mutex.withLock {
            val jobs = evictionJobsRef.exchange(emptyMap())
            jobs.values.forEach { it.cancel() }
            val activeList = sessionsRef.exchange(emptyMap()).values.toList()
            for (session in activeList) {
                session.dispose()
            }
            updateActiveSessions()
        }
    }.await()

    public suspend fun releaseAndEvict(docId: String): Unit = managerScope.async {
        mutex.withLock {
            cancelEvictionJob(docId)
            var removedSession: DocumentSession? = null
            sessionsRef.update { current ->
                removedSession = current[docId]
                if (removedSession != null) current - docId else current
            }
            if (removedSession != null) {
                removedSession.dispose()
            }
            updateActiveSessions()
        }
    }.await()

    internal fun onSessionAcquired(session: DocumentSession) {
        cancelEvictionJob(session.docId)
        updateActiveSessions()
        (syncRepository as? io.github.ptitjes.lava.core.repository.LavaSyncRepository)?.onSessionAcquiredSync(session.rootId, session.docId)
        // If replicators already exist for docId, sync state between replicator and session
        val reps = syncRepository?.getDocumentReplicators(session.docId).orEmpty()
        for (rep in reps) {
            val repDoc = rep.document
            if (repDoc !== session.document && repDoc is Text) {
                repDoc.piece(session.document.state)
                session.document.piece(repDoc.state)
            }
        }
    }

    internal fun onSessionReleased(session: DocumentSession) {
        val docId = session.docId
        if (evictionTimeoutMs <= 0L) {
            updateActiveSessions()
            (syncRepository as? io.github.ptitjes.lava.core.repository.LavaSyncRepository)?.onSessionReleasedSync(docId)
            managerScope.launch(dispatcher, start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                session.document.flushActiveGroup()
                runSuspendCatching { session.document.save(store, docId) }
                mutex.withLock {
                    if (session.refCount.value == 0) {
                        session.dispose()
                        sessionsRef.update { current ->
                            if (current[docId] === session) current - docId else current
                        }
                        updateActiveSessions()
                    }
                }
            }
            return
        }

        // Schedule graceful eviction after evictionTimeoutMs
        cancelEvictionJob(docId)
        updateActiveSessions()
        (syncRepository as? io.github.ptitjes.lava.core.repository.LavaSyncRepository)?.onSessionReleasedSync(docId)
        managerScope.launch(dispatcher) {
            session.document.flushActiveGroup()
            runSuspendCatching { session.document.save(store, docId) }
        }
        val newEvictionJob = managerScope.launch(dispatcher) {
            delay(evictionTimeoutMs)
            mutex.withLock {
                if (session.refCount.value == 0) {
                    session.dispose()
                    sessionsRef.update { current ->
                        if (current[docId] === session) current - docId else current
                    }
                    evictionJobsRef.update { it - docId }
                    updateActiveSessions()
                }
            }
        }
        var prevJob: Job? = null
        evictionJobsRef.update { current ->
            prevJob = current[docId]
            current + (docId to newEvictionJob)
        }
        prevJob?.cancel()
    }

    override fun close() {
        val jobs = evictionJobsRef.exchange(emptyMap())
        jobs.values.forEach { it.cancel() }
        val sessionsToDispose = sessionsRef.exchange(emptyMap()).values.toList()
        updateActiveSessions()
        for (session in sessionsToDispose) {
            session.disposeSync()
        }
        managerJob.cancel()
        managerScope.cancel()
    }
}
