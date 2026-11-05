package io.github.ptitjes.lava.core.session

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.crdt.Document
import io.github.ptitjes.lava.core.crdt.RichText
import io.github.ptitjes.lava.core.crdt.Text
import io.github.ptitjes.lava.core.crdt.TextCrdt
import io.github.ptitjes.lava.core.crdt.TextEditor
import io.github.ptitjes.lava.core.crdt.TextRope
import io.github.ptitjes.lava.core.document.DocumentLease
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.presence.PresenceService
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.core.crdt.markdown.MdRichText
import io.github.ptitjes.lava.core.crdt.markdown.mdRichText
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichText
import io.github.ptitjes.lava.core.crdt.mdld.mdldRichText
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.DocumentChangeEvent
import io.github.ptitjes.lava.core.repository.LavaTreeRepository
import io.github.ptitjes.lava.core.repository.SyncRepository
import io.github.ptitjes.lava.core.repository.TreeRepository
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.getOrLoadMdDocument
import io.github.ptitjes.lava.core.storage.getOrLoadMdldDocument
import io.github.ptitjes.lava.core.storage.getOrLoadTextDocument
import io.github.ptitjes.lava.core.storage.loadMdDocument
import io.github.ptitjes.lava.core.storage.loadMdldDocument
import io.github.ptitjes.lava.core.storage.loadTextDocument
import io.github.ptitjes.lava.core.storage.saveDocumentByType
import io.github.ptitjes.lava.core.tree.LavaTreeNode
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update

/**
 * Centralized reference-counted lifecycle manager for [AnyDocumentSession] instances
 * (`TextDocumentSession`, `MdDocumentSession`, `MdldDocumentSession`).
 */
@OptIn(ExperimentalAtomicApi::class)
@SingleIn(AppScope::class)
public class DocumentSessionManager(
    public val store: DurableStore,
    public val treeRepository: TreeRepository? = null,
    public val peerId: String = "peer-default",
    public var evictionTimeoutMs: Long = DEFAULT_EVICTION_TIMEOUT_MS,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher),
    public var documentStore: DocumentStore? = null,
    public var presenceService: PresenceService? = null,
    public var treeStore: TreeStore? = null,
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
        public const val DEFAULT_EVICTION_TIMEOUT_MS: Long = 30_000L
    }

    internal val openDocumentsRef =
        AtomicReference<Map<String, Document<*, TextRope, out TextEditor>>>(emptyMap())
    internal val openDocuments: Map<String, Document<*, TextRope, out TextEditor>>
        get() = openDocumentsRef.load()

    public fun resolveDocTypeId(rootId: String, docId: String): String {
        val treeRepo = treeRepository as? LavaTreeRepository
        if (treeRepo != null) {
            if (rootId.isNotEmpty()) {
                val node = treeRepo.getInternalRootForTesting(rootId)?.findDocNode(docId)
                when (node) {
                    is LavaTreeNode.DocRefNode -> return node.docTypeId
                    is LavaTreeNode.DocAliasNode -> return node.docTypeId
                    else -> {}
                }
            }
            for (r in treeRepo.roots.value) {
                val node = treeRepo.getInternalRootForTesting(r.rootId)?.findDocNode(docId)
                when (node) {
                    is LavaTreeNode.DocRefNode -> return node.docTypeId
                    is LavaTreeNode.DocAliasNode -> return node.docTypeId
                    else -> {}
                }
            }
        }
        val fromExt = when {
            docId.endsWith(".txt") -> DocTypeIds.TEXT
            docId.endsWith(".mdld") -> DocTypeIds.MARKDOWN_LD
            docId.endsWith(".md") -> DocTypeIds.MARKDOWN
            docId.startsWith("doc-") && !docId.contains("md") && !docId.contains("ld") && !docId.contains("late") && !docId.contains("reactive") && !docId.contains("shared") -> DocTypeIds.TEXT
            else -> null
        }
        if (fromExt != null) return fromExt
        return DocTypeIds.MARKDOWN_LD
    }

    internal fun getOrCreateOpenTextDocument(docId: String): Text {
        val peeked = (documentStore?.peekDocument(docId) ?: documentStore?.getOrCreateDocument(docId, DocTypeIds.TEXT)) as? Text
        if (peeked != null) {
            openDocumentsRef.update { it + (docId to peeked) }
            return peeked
        }
        (openDocumentsRef.load()[docId] as? Text)?.let { return it }
        val candidate = Text(replicaId = ReplicaId(peerId))
        var won = false
        while (true) {
            val current = openDocumentsRef.load()
            (current[docId] as? Text)?.let { return it }
            if (openDocumentsRef.compareAndSet(current, current + (docId to candidate))) {
                won = true
                break
            }
        }
        if (won) {
            managerScope.launch(dispatcher) {
                val loaded = loadTextDocument(store, docId, peerId)
                if (loaded != null) {
                    candidate.piece(loaded.currentState)
                }
            }
        }
        return candidate
    }

    internal fun getOrCreateOpenDocumentByType(docId: String, docTypeId: String): Document<*, TextRope, out TextEditor> {
        val peeked = documentStore?.peekDocument(docId) ?: documentStore?.getOrCreateDocument(docId, docTypeId)
        if (peeked != null) {
            openDocumentsRef.update { it + (docId to peeked) }
            return peeked
        }
        openDocumentsRef.load()[docId]?.let { existing ->
            val matches = when (docTypeId) {
                DocTypeIds.TEXT -> existing is Text
                else -> existing is RichText<*, *>
            }
            if (matches) return existing
        }
        val repId = ReplicaId(peerId)
        val candidate: Document<*, TextRope, out TextEditor> = when (docTypeId) {
            DocTypeIds.TEXT -> Text(replicaId = repId)
            DocTypeIds.MARKDOWN -> mdRichText(replicaId = repId)
            else -> mdldRichText(replicaId = repId)
        }
        var won = false
        while (true) {
            val current = openDocumentsRef.load()
            val existing = current[docId]
            if (existing != null) {
                val matches = when (docTypeId) {
                    DocTypeIds.TEXT -> existing is Text
                    else -> existing is RichText<*, *>
                }
                if (matches) return existing
            }
            if (openDocumentsRef.compareAndSet(current, current + (docId to candidate))) {
                won = true
                break
            }
        }
        if (won) {
            managerScope.launch(dispatcher) {
                when {
                    candidate is Text -> {
                        val loaded = loadTextDocument(store, docId, peerId)
                        if (loaded != null) candidate.piece(loaded.currentState)
                    }
                    docTypeId == DocTypeIds.MARKDOWN && candidate is RichText<*, *> -> {
                        val loaded = loadMdDocument(store, docId, repId)
                        if (loaded != null) {
                            @Suppress("UNCHECKED_CAST")
                            (candidate as MdRichText).piece(loaded.currentState)
                        }
                    }
                    docTypeId == DocTypeIds.MARKDOWN_LD && candidate is RichText<*, *> -> {
                        val loaded = loadMdldDocument(store, docId, repId)
                        if (loaded != null) {
                            @Suppress("UNCHECKED_CAST")
                            (candidate as MdldRichText).piece(loaded.currentState)
                        }
                    }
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
    internal val sessionsRef = AtomicReference<Map<String, DocumentSession<*, *, *>>>(emptyMap())
    internal val sessions: Map<String, DocumentSession<*, *, *>>
        get() = sessionsRef.load()
    private val evictionJobsRef = AtomicReference<Map<String, Job>>(emptyMap())

    private val _activeSessions = MutableStateFlow<Map<String, AnyDocumentSession>>(emptyMap())
    public val activeSessions: StateFlow<Map<String, AnyDocumentSession>> = _activeSessions.asStateFlow()

    private fun updateActiveSessions() {
        val activeMap = sessionsRef.load().filterValues { !it.isDisposed && !it.isEvicting }
        _activeSessions.update { activeMap }
    }

    public suspend fun acquireSession(
        rootId: String,
        docId: String,
        explicitDocTypeId: String? = null,
    ): DocumentSessionHandle = managerScope.async {
        mutex.withLock {
            cancelEvictionJob(docId)

            val existing = sessionsRef.load()[docId]
            if (existing != null && !existing.isDisposed && (explicitDocTypeId == null || existing.docTypeId == explicitDocTypeId)) {
                existing.markActive()
                updateActiveSessions()
                onSessionAcquired(existing)
                return@withLock existing.acquire()
            }

            val docTypeId = explicitDocTypeId
                ?: documentStore?.getDocTypeIdOrNull(docId)
                ?: resolveDocTypeId(rootId, docId)

            val title = (treeRepository as? LavaTreeRepository)
                ?.getInternalRootForTesting(rootId)?.findDocNode(docId)?.name
                ?: treeRepository?.findDocTitle(docId)
                ?: treeStore?.findDocTitle(docId)
                ?: docId

            val session: DocumentSession<*, *, *> = createLoadedSession(rootId, docId, docTypeId, title)
            sessionsRef.update { it + (docId to session) }
            updateActiveSessions()
            onSessionAcquired(session)

            session.acquire()
        }
    }.await()

    private suspend fun createLoadedSession(
        rootId: String,
        docId: String,
        docTypeId: String,
        title: String,
    ): DocumentSession<*, *, *> {
        val lease = documentStore?.acquireLease(docId, docTypeId)
        val repDoc = syncRepository?.getDocumentReplicators(docId)?.firstOrNull()?.document
        val openDoc = openDocumentsRef.load()[docId]

        return when (docTypeId) {
            DocTypeIds.TEXT -> {
                val doc = (lease?.document as? Text)
                    ?: (repDoc as? Text)
                    ?: (openDoc as? Text)
                    ?: getOrLoadTextDocument(store, docId, peerId)
                openDocumentsRef.update { it + (docId to doc) }
                TextDocumentSession(
                    rootId = rootId,
                    docId = docId,
                    initialTitle = title,
                    document = doc,
                    store = store,
                    treeRepository = treeRepository,
                    peerId = peerId,
                    manager = this,
                    dispatcher = dispatcher,
                    parentJob = managerJob,
                    onDocumentEvent = onDocumentEvent,
                    lease = lease,
                    presenceService = presenceService,
                    treeStore = treeStore,
                )
            }
            DocTypeIds.MARKDOWN -> {
                val doc = run {
                    @Suppress("UNCHECKED_CAST")
                    (lease?.document as? MdRichText) ?: (repDoc as? MdRichText) ?: (openDoc as? MdRichText)
                } ?: getOrLoadMdDocument(store, docId, peerId)
                openDocumentsRef.update { it + (docId to doc) }
                MdDocumentSession(
                    rootId = rootId,
                    docId = docId,
                    initialTitle = title,
                    document = doc,
                    store = store,
                    treeRepository = treeRepository,
                    peerId = peerId,
                    manager = this,
                    dispatcher = dispatcher,
                    parentJob = managerJob,
                    onDocumentEvent = onDocumentEvent,
                    lease = lease,
                    presenceService = presenceService,
                    treeStore = treeStore,
                )
            }
            else -> {
                val doc = run {
                    @Suppress("UNCHECKED_CAST")
                    (lease?.document as? MdldRichText) ?: (repDoc as? MdldRichText) ?: (openDoc as? MdldRichText)
                } ?: getOrLoadMdldDocument(store, docId, peerId)
                openDocumentsRef.update { it + (docId to doc) }
                MdldDocumentSession(
                    rootId = rootId,
                    docId = docId,
                    initialTitle = title,
                    document = doc,
                    store = store,
                    treeRepository = treeRepository,
                    peerId = peerId,
                    manager = this,
                    dispatcher = dispatcher,
                    parentJob = managerJob,
                    onDocumentEvent = onDocumentEvent,
                    lease = lease,
                    presenceService = presenceService,
                    treeStore = treeStore,
                )
            }
        }
    }

    private fun cancelEvictionJob(docId: String) {
        var oldJob: Job? = null
        evictionJobsRef.update { current ->
            oldJob = current[docId]
            if (oldJob != null) current - docId else current
        }
        oldJob?.cancel()
    }

    public fun getSession(docId: String): DocumentSession<*, *, *>? {
        return sessionsRef.load()[docId]?.takeIf { !it.isDisposed }
    }

    public fun getOrCreateSessionSync(rootId: String, docId: String): DocumentSession<*, *, *> {
        cancelEvictionJob(docId)
        val existing = sessionsRef.load()[docId]
        if (existing != null && !existing.isDisposed) {
            existing.markActive()
            updateActiveSessions()
            return existing
        }
        val docTypeId = resolveDocTypeId(rootId, docId)

        val initialTitle = (treeRepository as? LavaTreeRepository)
            ?.getInternalRootForTesting(rootId)?.findDocNode(docId)?.name
            ?: docId
        val repDoc = syncRepository?.getDocumentReplicators(docId)?.firstOrNull()?.document
        val openDoc = openDocumentsRef.load()[docId]
        val repId = ReplicaId(peerId)

        val session: DocumentSession<*, *, *> = when (docTypeId) {
            DocTypeIds.TEXT -> {
                val doc = (repDoc as? Text) ?: (openDoc as? Text) ?: Text(replicaId = repId)
                openDocumentsRef.update { it + (docId to doc) }
                TextDocumentSession(
                    rootId = rootId,
                    docId = docId,
                    initialTitle = initialTitle,
                    document = doc,
                    store = store,
                    treeRepository = treeRepository,
                    peerId = peerId,
                    manager = this,
                    dispatcher = dispatcher,
                    parentJob = managerJob,
                    onDocumentEvent = onDocumentEvent,
                )
            }
            DocTypeIds.MARKDOWN -> {
                val doc = run {
                    @Suppress("UNCHECKED_CAST")
                    (repDoc as? MdRichText) ?: (openDoc as? MdRichText)
                } ?: mdRichText(replicaId = repId)
                openDocumentsRef.update { it + (docId to doc) }
                MdDocumentSession(
                    rootId = rootId,
                    docId = docId,
                    initialTitle = initialTitle,
                    document = doc,
                    store = store,
                    treeRepository = treeRepository,
                    peerId = peerId,
                    manager = this,
                    dispatcher = dispatcher,
                    parentJob = managerJob,
                    onDocumentEvent = onDocumentEvent,
                )
            }
            else -> {
                val doc = run {
                    @Suppress("UNCHECKED_CAST")
                    (repDoc as? MdldRichText) ?: (openDoc as? MdldRichText)
                } ?: mdldRichText(replicaId = repId)
                openDocumentsRef.update { it + (docId to doc) }
                MdldDocumentSession(
                    rootId = rootId,
                    docId = docId,
                    initialTitle = initialTitle,
                    document = doc,
                    store = store,
                    treeRepository = treeRepository,
                    peerId = peerId,
                    manager = this,
                    dispatcher = dispatcher,
                    parentJob = managerJob,
                    onDocumentEvent = onDocumentEvent,
                )
            }
        }

        var winner: DocumentSession<*, *, *> = session
        sessionsRef.update { current ->
            val found = current[docId]
            if (found != null && !found.isDisposed && found.docTypeId == docTypeId) {
                winner = found
                current
            } else {
                winner = session
                current + (docId to session)
            }
        }
        updateActiveSessions()
        onSessionAcquired(winner)

        managerScope.launch(dispatcher, start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            val title = treeRepository?.findDocTitle(docId) ?: treeStore?.findDocTitle(docId)
            if (title != null) {
                winner.updateTitle(title)
            }
            when (val w = winner) {
                is TextDocumentSession -> {
                    val loaded = loadTextDocument(store, docId, peerId)
                    if (loaded != null) {
                        w.document.piece(loaded.currentState)
                        w.updateContentState()
                    }
                }
                is MdDocumentSession -> {
                    val loaded = loadMdDocument(store, docId, repId)
                    if (loaded != null) {
                        w.document.piece(loaded.currentState)
                        w.updateContentState()
                    }
                }
                is MdldDocumentSession -> {
                    val loaded = loadMdldDocument(store, docId, repId)
                    if (loaded != null) {
                        w.document.piece(loaded.currentState)
                        w.updateContentState()
                    }
                }
            }
        }
        return winner
    }

    public fun observeDocument(rootId: String, docId: String): StateFlow<io.github.ptitjes.lava.core.repository.DocumentState> {
        return getOrCreateSessionSync(rootId, docId).contentState
    }

    public fun observePresence(rootId: String, docId: String): StateFlow<io.github.ptitjes.lava.core.repository.PresenceState> {
        return getOrCreateSessionSync(rootId, docId).presenceState
    }

    public fun updateSessionContentFromRemote(docId: String, remoteState: TextCrdt) {
        val session = sessionsRef.load()[docId] as? TextDocumentSession
        if (session != null && !session.isDisposed) {
            session.document.piece(remoteState)
            session.updateContentState()
        }
    }

    public fun isSessionActive(docId: String): Boolean {
        val session = sessionsRef.load()[docId] ?: return false
        return !session.isDisposed
    }

    public fun isEvictionPending(docId: String): Boolean {
        val session = sessionsRef.load()[docId] ?: return false
        return session.isEvicting && evictionJobsRef.load().containsKey(docId)
    }

    public fun activeSessionCount(): Int {
        return sessionsRef.load().count { !it.value.isDisposed }
    }

    public fun getActiveDocIds(): Set<String> {
        return sessionsRef.load().filter { !it.value.isDisposed }.keys.toSet()
    }

    public suspend fun evictImmediately(docId: String): Unit = managerScope.async {
        mutex.withLock {
            cancelEvictionJob(docId)
            var removedSession: DocumentSession<*, *, *>? = null
            sessionsRef.update { current ->
                removedSession = current[docId]
                if (removedSession != null) current - docId else current
            }
            val session = removedSession ?: return@withLock
            session.dispose()
            updateActiveSessions()
        }
    }.await()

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
            var removedSession: DocumentSession<*, *, *>? = null
            sessionsRef.update { current ->
                removedSession = current[docId]
                if (removedSession != null) current - docId else current
            }
            removedSession?.dispose()
            updateActiveSessions()
        }
    }.await()

    internal fun onSessionAcquired(session: DocumentSession<*, *, *>) {
        cancelEvictionJob(session.docId)
        updateActiveSessions()
        (syncRepository as? io.github.ptitjes.lava.core.repository.LavaSyncRepository)
            ?.onSessionAcquiredSync(session.rootId, session.docId)

        val reps = syncRepository?.getDocumentReplicators(session.docId).orEmpty()
        for (rep in reps) {
            val repDoc = rep.document
            when {
                session is TextDocumentSession && repDoc is Text && repDoc !== session.document -> {
                    repDoc.piece(session.document.currentState)
                    session.document.piece(repDoc.currentState)
                }
                session is MdDocumentSession && repDoc is RichText<*, *> && repDoc !== session.document -> {
                    @Suppress("UNCHECKED_CAST")
                    val mdRepDoc = repDoc as MdRichText
                    mdRepDoc.piece(session.document.currentState)
                    session.document.piece(mdRepDoc.currentState)
                }
                session is MdldDocumentSession && repDoc is RichText<*, *> && repDoc !== session.document -> {
                    @Suppress("UNCHECKED_CAST")
                    val mdldRepDoc = repDoc as MdldRichText
                    mdldRepDoc.piece(session.document.currentState)
                    session.document.piece(mdldRepDoc.currentState)
                }
            }
        }
    }

    internal fun onSessionReleased(session: DocumentSession<*, *, *>) {
        val docId = session.docId
        if (evictionTimeoutMs <= 0L) {
            updateActiveSessions()
            (syncRepository as? io.github.ptitjes.lava.core.repository.LavaSyncRepository)?.onSessionReleasedSync(docId)
            managerScope.launch(dispatcher, start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                session.document.flushActiveGroup()
                runSuspendCatching { saveDocumentByType(session.document, session.docTypeId, store, docId) }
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

        cancelEvictionJob(docId)
        updateActiveSessions()
        (syncRepository as? io.github.ptitjes.lava.core.repository.LavaSyncRepository)?.onSessionReleasedSync(docId)
        managerScope.launch(dispatcher) {
            session.document.flushActiveGroup()
            runSuspendCatching { saveDocumentByType(session.document, session.docTypeId, store, docId) }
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
