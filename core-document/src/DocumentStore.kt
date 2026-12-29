package io.github.ptitjes.lava.core.document

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.di.CoreConfig
import io.github.ptitjes.lava.core.foundation.di.CoreLifecycle
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.storage.write
import io.github.ptitjes.lava.core.foundation.util.fnv1a64
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.text.Document
import io.github.ptitjes.lava.core.text.TextEditor
import io.github.ptitjes.lava.core.text.TextRope
import kotlin.concurrent.atomics.AtomicBoolean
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.store.DurableStore

/** An acquired reference-counted lease over a canonical in-memory [Document] instance. */
public interface DocumentLease : AutoCloseable {
    public val docId: DocId
    public val docTypeId: DocTypeId
    public val document: Document<*, *, *>
    public val isReleased: Boolean

    public fun release()

    override fun close() {
        release()
    }
}

/**
 * Self-contained, durable-store-only domain store for documents.
 *
 * Persists document type metadata alongside CRDT state, manages reference-counted leases (with a
 * 30-second eviction grace period) over canonical in-memory [Document] instances, and automatically
 * persists to [DurableStore] and emits [DocumentChangeEvent]s on both local `edit` and remote
 * `piece` mutations.
 */
@Suppress("TooManyFunctions")
public interface DocumentStore {
    public val documentEvents: Flow<DocumentChangeEvent>
    public val activeLeases: StateFlow<Set<DocId>>
        get() = MutableStateFlow(emptySet())

    public fun getOrCreateDocument(
        docId: DocId,
        docTypeId: DocTypeId,
    ): Document<*, *, *>? = peekDocument(docId)

    public suspend fun close() {}

    /**
     * Acquire a reference-counted lease over the canonical in-memory [Document] instance for
     * [docId].
     */
    public suspend fun acquireLease(docId: DocId, docTypeId: DocTypeId? = null): DocumentLease

    /**
     * Peek the active canonical document for [docId] without acquiring a lease or modifying ref
     * count.
     */
    public fun peekDocument(docId: DocId): Document<*, *, *>?

    /** Non-suspending peek at an active in-memory document's [DocTypeIds]. */
    public fun peekDocTypeId(docId: DocId): DocTypeId? = null

    /** Return the active lease reference count for [docId]. */
    public fun leaseCount(docId: DocId): Int

    /** Read the full plain text of [docId] from storage or live memory. */
    public suspend fun readDocumentText(docId: DocId): String

    /** Get the registered or persisted [docTypeId] for [docId], or null if not yet defined. */
    public suspend fun getDocTypeIdOrNull(docId: DocId): DocTypeId?

    /** Get the registered or persisted [docTypeId] for [docId]. */
    public suspend fun getDocTypeId(docId: DocId): DocTypeId =
        getDocTypeIdOrNull(docId) ?: DocTypeIds.MarkdownLd

    /** Explicitly set or update the [docTypeId] for [docId] in metadata storage. */
    public suspend fun setDocTypeId(docId: DocId, docTypeId: DocTypeId)

    /** Explicitly persist document state to [DurableStore]. */
    public suspend fun saveDocument(docId: DocId)

    /**
     * Immediately flush any pending debounced persistence or quad extraction for [docId] or all
     * documents.
     */
    public suspend fun flush(docId: DocId? = null) {}

    /**
     * Execute [block] with an acquired [DocumentLease] for [docId], releasing the lease on
     * completion.
     */
    public suspend fun <T> withDocument(
        docId: DocId,
        docTypeId: DocTypeId? = null,
        block: suspend (DocumentLease) -> T,
    ): T {
        val lease = acquireLease(docId, docTypeId)
        return try {
            block(lease)
        } finally {
            lease.release()
        }
    }

    /**
     * Execute [block] with an acquired [DocumentLease] for [docId] marked as a remote merge so
     * emitted [DocumentChangeEvent.ContentChanged] events preserve `isLocal = false`.
     */
    public suspend fun <T> withRemoteMerge(
        docId: DocId,
        docTypeId: DocTypeId? = null,
        block: suspend (DocumentLease) -> T,
    ): T =
        withDocument(docId, docTypeId) { lease ->
            val result = block(lease)
            scheduleRemotePersistence(docId)
            result
        }

    /** Schedule debounced persistence for a remote merge on [docId]. */
    public fun scheduleRemotePersistence(docId: DocId) {}

    /**
     * Return the [DocSyncSummary] for [docId], serving hot leased documents over the cold index.
     */
    public suspend fun getSyncSummary(docId: DocId): DocSyncSummary? = null

    /** Return [DocSyncSummary] entries for [docIds], with hot leased documents overlaid. */
    public suspend fun listSyncSummaries(docIds: Iterable<DocId>): Map<DocId, DocSyncSummary> =
        emptyMap()

    /**
     * Merge remote binary CRDT patch or snapshot bytes into the canonical in-memory document and
     * persist.
     */
    public suspend fun mergeRemoteDocumentState(docId: DocId, remoteBytes: ByteArray): Boolean

    /** Force a full causal compaction pass over [docId]. */
    public suspend fun compactDocument(docId: DocId, maxOpsThreshold: Int = 100): Boolean

    /** Observe reactive [DocumentState] emissions for [docId]. */
    public fun observeDocument(docId: DocId, rootId: RootId? = null): Flow<DocumentState>

    /** Insert [text] at [offset] in [docId]. */
    public suspend fun insertText(docId: DocId, offset: Int, text: String, rootId: RootId? = null)

    /** Delete [length] characters starting at [offset] in [docId]. */
    public suspend fun deleteText(docId: DocId, offset: Int, length: Int, rootId: RootId? = null)

    /** Replace [length] characters at [offset] with [replacement] in [docId]. */
    public suspend fun replaceRange(
        docId: DocId,
        offset: Int,
        length: Int,
        replacement: String,
        rootId: RootId? = null,
    ) {
        deleteText(docId, offset, length, rootId)
        insertText(docId, offset, replacement, rootId)
    }

    /** Replace all text in [docId] with [newText]. */
    public suspend fun replaceText(docId: DocId, newText: String, rootId: RootId? = null)

    /** Undo the last change in [docId]. */
    public suspend fun undo(docId: DocId): Boolean

    /** Redo the last undone change in [docId]. */
    public suspend fun redo(docId: DocId): Boolean
}

@Suppress("TooManyFunctions")
@OptIn(ExperimentalAtomicApi::class)
@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<DocumentStore>())
public class LavaDocumentStore(
    public val store: DurableStore,
    public val peerId: ReplicaId = ReplicaId("peer-default"),
    public val evictionTimeoutMs: Long = DEFAULT_EVICTION_TIMEOUT_MS,
    public val debounceTimeoutMs: Long = DEFAULT_DEBOUNCE_TIMEOUT_MS,
    private val typeRegistry: DocumentTypeRegistry = DocumentTypeRegistry.INSTANCE,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    lifecycle: CoreLifecycle = CoreLifecycle(),
) : DocumentStore {

    init {
        lifecycle.registerCloseable { close() }
    }

    public companion object {
        public const val DEFAULT_EVICTION_TIMEOUT_MS: Long = 30_000L
        public const val DEFAULT_DEBOUNCE_TIMEOUT_MS: Long = 150L
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }

    private val closed = AtomicBoolean(false)

    @Inject
    public constructor(
        store: DurableStore,
        peerId: ReplicaId,
        typeRegistry: DocumentTypeRegistry,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        config: CoreConfig = CoreConfig(),
        lifecycle: CoreLifecycle = CoreLifecycle(),
    ) : this(
        store = store,
        peerId = peerId,
        evictionTimeoutMs = config.documentEvictionTimeoutMs,
        debounceTimeoutMs = config.documentDebounceTimeoutMs,
        typeRegistry = typeRegistry,
        dispatcher = dispatcher,
        lifecycle = lifecycle,
    )

    public constructor(
        store: DurableStore,
        peerId: ReplicaId,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = store,
        peerId = peerId,
        evictionTimeoutMs = DEFAULT_EVICTION_TIMEOUT_MS,
        debounceTimeoutMs = DEFAULT_DEBOUNCE_TIMEOUT_MS,
        typeRegistry = DocumentTypeRegistry.INSTANCE,
        dispatcher = dispatcher,
    )

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val coldSummaryCache = AtomicReference<Map<DocId, DocSyncSummary>>(emptyMap())

    private class MemoizedHotSummary(
        val state: Any,
        val summary: DocSyncSummary,
    )

    private val hotSummaryCache = AtomicReference<Map<DocId, MemoizedHotSummary>>(emptyMap())

    private val metadataAndOfflineResolver =
        DocumentMetadataAndOfflineResolver(
            store = store,
            peerId = peerId,
            typeRegistry = typeRegistry,
            json = json,
        )
    private val persister =
        DocumentPersister(
            store = store,
            metadataResolver = metadataAndOfflineResolver,
            typeRegistry = typeRegistry,
            debounceTimeoutMs = debounceTimeoutMs,
            dispatcher = dispatcher,
            onSummaryPersisted = { docId, summary ->
                coldSummaryCache.update { it + (docId to summary) }
            },
        )
    private val leaseManager =
        DocumentLeaseManager(
            store = store,
            metadataResolver = metadataAndOfflineResolver,
            persister = persister,
            peerId = peerId,
            evictionTimeoutMs = evictionTimeoutMs,
            typeRegistry = typeRegistry,
            dispatcher = dispatcher,
        )

    override val documentEvents: Flow<DocumentChangeEvent> = persister.documentEvents

    override val activeLeases: StateFlow<Set<DocId>> = leaseManager.activeLeases

    override fun peekDocument(docId: DocId): Document<*, *, *>? = leaseManager.peekDocument(docId)

    override fun peekDocTypeId(docId: DocId): DocTypeId? = leaseManager.peekDocTypeId(docId)

    override fun getOrCreateDocument(
        docId: DocId,
        docTypeId: DocTypeId,
    ): Document<*, *, *> = leaseManager.getOrCreateDocument(docId, docTypeId)

    override fun leaseCount(docId: DocId): Int = leaseManager.leaseCount(docId)

    override suspend fun getDocTypeIdOrNull(docId: DocId): DocTypeId? =
        leaseManager.peekDocTypeId(docId)
            ?: metadataAndOfflineResolver.resolvePersistedDocTypeIdOrNull(docId)

    override suspend fun getDocTypeId(docId: DocId): DocTypeId =
        getDocTypeIdOrNull(docId) ?: DocTypeIds.MarkdownLd

    override suspend fun setDocTypeId(docId: DocId, docTypeId: DocTypeId) {
        leaseManager.updateDocTypeId(docId, docTypeId)
        metadataAndOfflineResolver.writeDocTypeId(docId, docTypeId)
    }

    override suspend fun acquireLease(docId: DocId, docTypeId: DocTypeId?): DocumentLease =
        leaseManager.acquireLease(docId, docTypeId)

    override suspend fun readDocumentText(docId: DocId): String =
        withContext(dispatcher) {
            persister.readDocumentText(docId)
                ?: metadataAndOfflineResolver.readOfflineDocumentText(docId)
        }

    override suspend fun saveDocument(docId: DocId): Unit =
        scope
            .async {
                persister.flush(docId, force = true)
            }
            .await()

    override suspend fun flush(docId: DocId?): Unit =
        scope
            .async {
                persister.flush(docId, force = true)
            }
            .await()

    override suspend fun <T> withRemoteMerge(
        docId: DocId,
        docTypeId: DocTypeId?,
        block: suspend (DocumentLease) -> T,
    ): T =
        withDocument(docId, docTypeId) { lease ->
            persister.beginRemoteMerge(docId)
            try {
                block(lease)
            } finally {
                persister.endRemoteMerge(docId)
            }
        }

    override fun scheduleRemotePersistence(docId: DocId) {
        persister.scheduleDebouncedPersistence(docId, isRemote = true, overrideLocal = true)
    }

    override suspend fun getSyncSummary(docId: DocId): DocSyncSummary? {
        val hotDoc = peekDocument(docId)
        if (hotDoc != null) {
            return computeHotSummary(docId, hotDoc)
        }
        return getColdSyncSummary(docId)
    }

    override suspend fun listSyncSummaries(docIds: Iterable<DocId>): Map<DocId, DocSyncSummary> {
        val result = LinkedHashMap<DocId, DocSyncSummary>()
        for (docId in docIds) {
            val summary = getSyncSummary(docId) ?: continue
            result[docId] = summary
        }
        return result
    }

    @Suppress("UNCHECKED_CAST")
    private fun computeHotSummary(docId: DocId, doc: Document<*, *, *>): DocSyncSummary {
        val state = doc.currentState
        val cached = hotSummaryCache.load()[docId]
        if (cached != null && cached.state === state) {
            return cached.summary
        }
        val docTypeId = peekDocTypeId(docId) ?: DocTypeIds.MarkdownLd
        val handler = typeRegistry.handlerFor(docTypeId) as DocumentTypeHandler<Document<*, *, *>>
        val summary = handler.computeSyncSummary(doc)
        hotSummaryCache.update { it + (docId to MemoizedHotSummary(state, summary)) }
        return summary
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Suppress("UNCHECKED_CAST")
    private suspend fun getColdSyncSummary(docId: DocId): DocSyncSummary? {
        coldSummaryCache.load()[docId]?.let {
            return it
        }
        val rawContentBytes = store.read(DurableStoreKeys.docContent(docId))
        val decoded = runSuspendCatching {
            store.read(DurableStoreKeys.docSyncSummary(docId))
        }
            .getOrNull()
        if (
            decoded != null &&
                rawContentBytes != null &&
                decoded.digestVersion == DocSyncSummary.CURRENT_DIGEST_VERSION
        ) {
            val actualSize = rawContentBytes.size.toLong()
            val actualHash = fnv1a64(rawContentBytes)
            if (decoded.contentByteSize == actualSize && decoded.contentHash == actualHash) {
                coldSummaryCache.update { it + (docId to decoded) }
                return decoded
            }
        }
        // Missing, stale, or corrupted sidecar — reload document, recompute summary, and persist
        // sidecar
        val docTypeId =
            metadataAndOfflineResolver.resolvePersistedDocTypeIdOrNull(docId) ?: DocTypeIds.Text
        val handler = typeRegistry.handlerFor(docTypeId) as DocumentTypeHandler<Document<*, *, *>>
        val loaded = handler.loadDocument(store, docId, peerId) ?: return null
        val currentContentBytes = rawContentBytes ?: store.read(DurableStoreKeys.docContent(docId))
        val summary =
            handler
                .computeSyncSummary(loaded)
                .copy(
                    contentByteSize = currentContentBytes?.size?.toLong() ?: 0L,
                    contentHash = currentContentBytes?.let { fnv1a64(it) } ?: 0L,
                    digestVersion = DocSyncSummary.CURRENT_DIGEST_VERSION,
                )
        store.write(DurableStoreKeys.docSyncSummary(docId), summary)
        coldSummaryCache.update { current ->
            if (current.containsKey(docId)) current else current + (docId to summary)
        }
        return summary
    }

    override suspend fun mergeRemoteDocumentState(docId: DocId, remoteBytes: ByteArray): Boolean {
        val lease = acquireLease(docId)
        return try {
            val doc = lease.document
            @Suppress("UNCHECKED_CAST")
            val handler =
                typeRegistry.handlerFor(lease.docTypeId) as DocumentTypeHandler<Document<*, *, *>>
            val changed = handler.applyRemotePatch(doc, remoteBytes)
            if (changed) {
                persister.flush(docId, force = true, forceRemote = true)
            }
            changed
        } finally {
            lease.release()
        }
    }

    override suspend fun compactDocument(docId: DocId, maxOpsThreshold: Int): Boolean {
        val lease = acquireLease(docId)
        return try {
            val doc = lease.document
            val cut = VersionVector(mapOf(peerId to doc.lamportClock))
            val compacted = doc.compact(cut, cut, cut)
            if (compacted) {
                persister.flush(docId, force = true)
            }
            compacted
        } finally {
            lease.release()
        }
    }

    override fun observeDocument(docId: DocId, rootId: RootId?): Flow<DocumentState> = flow {
        val lease = acquireLease(docId)
        try {
            val doc = lease.document
            emit(
                DocumentState(
                    docId = docId,
                    rootId = rootId ?: RootId(""),
                    title = docId.value,
                    text = (doc.currentView as? TextRope<*>)?.text() ?: "",
                    lamportClock = doc.lamportClock,
                    isLoaded = true,
                    canUndo = doc.canUndo(),
                    canRedo = doc.canRedo(),
                    docTypeId = lease.docTypeId,
                ),
            )
            doc.view.collect { r ->
                emit(
                    DocumentState(
                        docId = docId,
                        rootId = rootId ?: RootId(""),
                        title = docId.value,
                        text = (r as? TextRope<*>)?.text() ?: "",
                        lamportClock = doc.lamportClock,
                        isLoaded = true,
                        canUndo = doc.canUndo(),
                        canRedo = doc.canRedo(),
                        docTypeId = lease.docTypeId,
                    ),
                )
            }
        } finally {
            lease.release()
        }
    }

    override suspend fun insertText(
        docId: DocId,
        offset: Int,
        text: String,
        rootId: RootId?,
    ): Unit =
        scope
            .async {
                val lease = acquireLease(docId)
                try {
                    val doc = lease.document
                    @Suppress("UNCHECKED_CAST")
                    val handler =
                        typeRegistry.handlerFor(lease.docTypeId)
                            as DocumentTypeHandler<Document<*, *, *>>
                    handler.insertText(doc, offset, text)
                    doc.flushActiveGroup()
                    saveDocument(docId)
                } finally {
                    lease.release()
                }
            }
            .await()

    override suspend fun deleteText(
        docId: DocId,
        offset: Int,
        length: Int,
        rootId: RootId?,
    ): Unit =
        scope
            .async {
                val lease = acquireLease(docId)
                try {
                    val doc = lease.document
                    @Suppress("UNCHECKED_CAST")
                    (doc as Document<*, *, TextEditor<*>>).edit(coalesce = false) {
                        delete(offset..<(offset + length))
                    }
                    doc.flushActiveGroup()
                    saveDocument(docId)
                } finally {
                    lease.release()
                }
            }
            .await()

    override suspend fun replaceText(docId: DocId, newText: String, rootId: RootId?): Unit =
        scope
            .async {
                val lease = acquireLease(docId)
                try {
                    val doc = lease.document
                    val len = (doc.currentView as? TextRope<*>)?.length ?: 0
                    @Suppress("UNCHECKED_CAST")
                    val handler =
                        typeRegistry.handlerFor(lease.docTypeId)
                            as DocumentTypeHandler<Document<*, *, *>>
                    handler.replaceText(doc, 0, len, newText)
                    doc.flushActiveGroup()
                    saveDocument(docId)
                } finally {
                    lease.release()
                }
            }
            .await()

    override suspend fun undo(docId: DocId): Boolean =
        scope
            .async {
                val lease = acquireLease(docId)
                try {
                    val success = lease.document.undo()
                    if (success) {
                        saveDocument(docId)
                    }
                    success
                } finally {
                    lease.release()
                }
            }
            .await()

    override suspend fun redo(docId: DocId): Boolean =
        scope
            .async {
                val lease = acquireLease(docId)
                try {
                    val success = lease.document.redo()
                    if (success) {
                        saveDocument(docId)
                    }
                    success
                } finally {
                    lease.release()
                }
            }
            .await()

    override suspend fun close(): Unit =
        withContext(NonCancellable) {
            if (!closed.compareAndSet(false, true)) {
                return@withContext
            }
            leaseManager.close()
            persister.close()
            scope.cancel()
        }
}
