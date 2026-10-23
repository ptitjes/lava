package io.github.ptitjes.lava.core.session

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.LavaEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
@Inject
public class DocumentSessionManager(
    public val engine: LavaEngine,
    public var evictionTimeoutMs: Long = DEFAULT_EVICTION_TIMEOUT_MS,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {

    public companion object {
        /**
         * Default graceful eviction timer of 30 seconds before tearing down
         * an unreferenced document session.
         */
        public const val DEFAULT_EVICTION_TIMEOUT_MS: Long = 30_000L
    }

    private val managerJob = SupervisorJob()
    private val managerScope = CoroutineScope(managerJob + dispatcher)

    private val mutex = Mutex()
    private val sessions = mutableMapOf<String, DocumentSession>()
    private val evictionJobs = mutableMapOf<String, Job>()

    /**
     * Acquire a reference-counted [DocumentSessionHandle] for the specified document.
     *
     * If an active session already exists (or is in its graceful eviction grace period),
     * the existing session is reused and any pending eviction timer is aborted.
     * Otherwise, a new [DocumentSession] is initialized and opened via [LavaEngine].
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
            for (room in engine.getActiveRootRooms(rootId)) {
                engine.connectDocumentChannel(room, docId)
                engine.connectPresenceChannel(room, docId)
            }
            return session.acquire()
        }

        // Open or load CRDT document sequence from engine
        val docSeq = engine.openDocument(docId, rootId)
        val title = engine.getDocumentTitle(rootId, docId)
        session = DocumentSession(
            rootId = rootId,
            docId = docId,
            initialTitle = title,
            documentSequence = docSeq,
            engine = engine,
            manager = this,
            dispatcher = dispatcher,
        )
        sessions[docId] = session
        for (room in engine.getActiveRootRooms(rootId)) {
            engine.connectDocumentChannel(room, docId)
            engine.connectPresenceChannel(room, docId)
        }
        return session.acquire()
    }

    /**
     * Retrieve an active [DocumentSession] if currently managed.
     *
     * @param docId the document identifier
     * @return the active [DocumentSession], or null if none exists
     */
    public fun getSession(docId: String): DocumentSession? {
        return sessions[docId]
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
    }

    internal fun onSessionAcquired(session: DocumentSession) {
        evictionJobs.remove(session.docId)?.cancel()
    }

    internal fun onSessionReleased(session: DocumentSession) {
        val docId = session.docId
        if (evictionTimeoutMs <= 0L) {
            managerScope.launch(dispatcher) {
                mutex.withLock {
                    if (session.refCount.value == 0) {
                        session.dispose()
                        sessions.remove(docId)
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
    }
}
