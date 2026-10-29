package io.github.ptitjes.lava.core.session

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.DocumentSequence
import io.github.ptitjes.lava.core.LavaEngine
import io.github.ptitjes.lava.core.repository.DocumentChangeEvent
import io.github.ptitjes.lava.core.repository.SyncRepository
import io.github.ptitjes.lava.core.repository.TreeRepository
import io.github.ptitjes.lava.core.util.lavaSynchronized
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import us.tractat.kuilt.ext.tree.DurableStore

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
@SingleIn(AppScope::class)
public class DocumentSessionManager(
    public val store: DurableStore,
    public val treeRepository: TreeRepository,
    public val peerId: String = "peer-default",
    public var evictionTimeoutMs: Long = DEFAULT_EVICTION_TIMEOUT_MS,
    public var engine: LavaEngine? = null,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {

    @Inject
    public constructor(
        store: DurableStore,
        treeRepository: TreeRepository,
        peerId: String,
    ) : this(
        store = store,
        treeRepository = treeRepository,
        peerId = peerId,
        evictionTimeoutMs = DEFAULT_EVICTION_TIMEOUT_MS,
    )

    public constructor(
        engine: LavaEngine,
        treeRepository: TreeRepository,
    ) : this(
        store = engine.store,
        treeRepository = treeRepository,
        peerId = engine.peerId,
        evictionTimeoutMs = DEFAULT_EVICTION_TIMEOUT_MS,
        engine = engine,
    )

    public constructor(
        engine: LavaEngine,
        evictionTimeoutMs: Long = DEFAULT_EVICTION_TIMEOUT_MS,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = engine.store,
        treeRepository = engine.treeRepository,
        peerId = engine.peerId,
        evictionTimeoutMs = evictionTimeoutMs,
        engine = engine,
        scope = scope,
        dispatcher = dispatcher,
    )

    public companion object {
        /**
         * Default graceful eviction timer of 30 seconds before tearing down
         * an unreferenced document session.
         */
        public const val DEFAULT_EVICTION_TIMEOUT_MS: Long = 30_000L
    }

    public var onDocumentEvent: ((DocumentChangeEvent) -> Unit)? = null

    internal val openDocuments: MutableMap<String, DocumentSequence> = engine?.openDocuments ?: mutableMapOf()

    internal val syncRepositoryFlow: MutableStateFlow<SyncRepository?> = MutableStateFlow(engine?._syncRepository)
    public var syncRepository: SyncRepository?
        get() = syncRepositoryFlow.value ?: engine?._syncRepository
        set(value) {
            syncRepositoryFlow.value = value
        }

    internal fun getOrCreateOpenDocumentSequence(docId: String): DocumentSequence {
        return lavaSynchronized(openDocuments) {
            openDocuments.getOrPut(docId) { DocumentSequence(replicaId = peerId) }
        }
    }

    internal suspend fun getOrLoadDocumentSequence(docId: String): DocumentSequence {
        lavaSynchronized(openDocuments) {
            openDocuments[docId]?.let { return it }
        }
        val loaded = DocumentSequence.load(store, docId, peerId)
        return lavaSynchronized(openDocuments) {
            val existing = openDocuments[docId]
            if (existing != null) {
                if (loaded != null) {
                    existing.piece(loaded.state)
                }
                existing
            } else {
                val created = loaded ?: DocumentSequence(replicaId = peerId)
                openDocuments[docId] = created
                created
            }
        }
    }

    private val managerJob = SupervisorJob()
    private val managerScope = CoroutineScope(managerJob + dispatcher)

    private val mutex = Mutex()
    internal val sessions = mutableMapOf<String, DocumentSession>()
    private val evictionJobs = mutableMapOf<String, Job>()

    private val _activeSessions = MutableStateFlow<Map<String, DocumentSession>>(emptyMap())
    public val activeSessions: StateFlow<Map<String, DocumentSession>> = _activeSessions.asStateFlow()

    private fun updateActiveSessions() {
        _activeSessions.value = sessions.filterValues { !it.isDisposed }.toMap()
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
    public suspend fun acquireSession(rootId: String, docId: String): DocumentSessionHandle = mutex.withLock {
        // Cancel any pending eviction timer for this document
        evictionJobs.remove(docId)?.cancel()

        var session = sessions[docId]
        if (session != null && !session.isDisposed) {
            session.markActive()
            updateActiveSessions()
            return session.acquire()
        }

        // Load CRDT document sequence from durable store
        val docSeq = getOrLoadDocumentSequence(docId)
        val title = treeRepository.findDocTitle(docId) ?: docId
        session = DocumentSession(
            rootId = rootId,
            docId = docId,
            initialTitle = title,
            documentSequence = docSeq,
            store = store,
            treeRepository = treeRepository,
            peerId = peerId,
            manager = this,
            dispatcher = dispatcher,
            onDocumentEvent = onDocumentEvent,
        )
        session.engine = engine
        sessions[docId] = session
        updateActiveSessions()

        return session.acquire()
    }

    /**
     * Retrieve an active [DocumentSession] if currently managed.
     *
     * @param docId the document identifier
     * @return the active [DocumentSession], or null if none exists
     */
    public fun getSession(docId: String): DocumentSession? {
        return sessions[docId]?.takeIf { !it.isDisposed }
    }

    /**
     * Check whether a session is currently active or in its eviction grace period.
     */
    public fun isSessionActive(docId: String): Boolean {
        val session = sessions[docId] ?: return false
        return !session.isDisposed
    }

    /**
     * Check whether a session is currently in its graceful eviction grace period.
     */
    public fun isEvictionPending(docId: String): Boolean {
        val session = sessions[docId] ?: return false
        return session.isEvicting && evictionJobs.containsKey(docId)
    }

    /**
     * Returns the count of all active or evicting sessions.
     */
    public fun activeSessionCount(): Int {
        return sessions.count { !it.value.isDisposed }
    }

    /**
     * Returns the set of all actively tracked document IDs.
     */
    public fun getActiveDocIds(): Set<String> {
        return sessions.filter { !it.value.isDisposed }.keys.toSet()
    }

    /**
     * Immediately evicts and releases the specified document session without waiting
     * for the graceful eviction timer.
     */
    public suspend fun evictImmediately(docId: String): Unit = mutex.withLock {
        evictionJobs.remove(docId)?.cancel()
        val session = sessions.remove(docId) ?: return
        session.dispose()
        updateActiveSessions()
    }

    /**
     * Immediately evict and dispose all managed sessions.
     */
    public suspend fun evictAll(): Unit = mutex.withLock {
        evictionJobs.values.forEach { it.cancel() }
        evictionJobs.clear()
        val activeList = sessions.values.toList()
        sessions.clear()
        for (session in activeList) {
            session.dispose()
        }
        updateActiveSessions()
    }

    public suspend fun releaseAndEvict(docId: String): Unit = mutex.withLock {
        evictionJobs.remove(docId)?.cancel()
        val session = sessions.remove(docId)
        if (session != null) {
            session.dispose()
        }
        updateActiveSessions()
    }

    internal fun onSessionAcquired(session: DocumentSession) {
        evictionJobs.remove(session.docId)?.cancel()
        updateActiveSessions()
        (syncRepository as? io.github.ptitjes.lava.core.repository.LavaSyncRepository)?.onSessionAcquiredSync(session.rootId, session.docId)
    }

    internal fun onSessionReleased(session: DocumentSession) {
        val docId = session.docId
        if (evictionTimeoutMs <= 0L) {
            (syncRepository as? io.github.ptitjes.lava.core.repository.LavaSyncRepository)?.onSessionReleasedSync(docId)
            managerScope.launch(dispatcher) {
                mutex.withLock {
                    if (session.refCount.value == 0) {
                        session.dispose()
                        sessions.remove(docId)
                        updateActiveSessions()
                    }
                }
            }
            return
        }

        // Schedule graceful eviction after evictionTimeoutMs
        evictionJobs[docId]?.cancel()
        evictionJobs[docId] = managerScope.launch(dispatcher) {
            delay(evictionTimeoutMs)
            mutex.withLock {
                if (session.refCount.value == 0) {
                    session.dispose()
                    sessions.remove(docId)
                    evictionJobs.remove(docId)
                    updateActiveSessions()
                }
            }
        }
    }

    override fun close() {
        managerJob.cancel()
        managerScope.cancel()
        evictionJobs.values.forEach { it.cancel() }
        evictionJobs.clear()
        sessions.values.forEach {
            managerScope.launch { it.dispose() }
        }
        sessions.clear()
        updateActiveSessions()
    }
}
