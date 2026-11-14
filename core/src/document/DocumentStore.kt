package io.github.ptitjes.lava.core.document

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.document.text.TextEditor
import io.github.ptitjes.lava.core.document.text.TextRope
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.DocumentChangeEvent
import io.github.ptitjes.lava.core.repository.DocumentState
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.repository.toDocTypeId
import io.github.ptitjes.lava.core.repository.toRootId
import io.github.ptitjes.lava.core.storage.DurableStore
import kotlin.jvm.JvmName
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/** Per-document metadata persisted in `docs/<docId>/meta.json`. */
@Serializable
public data class DocumentMetadata(
    val docTypeId: String = DocTypeIds.MARKDOWN_LD,
)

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
public interface DocumentStore : AutoCloseable {
    public val documentEvents: Flow<DocumentChangeEvent>
    public val activeLeases: StateFlow<Set<DocId>>
        get() = MutableStateFlow(emptySet())

    public fun getOrCreateDocument(
        docId: DocId,
        docTypeId: DocTypeId,
    ): Document<*, *, *>? = peekDocument(docId)

    override fun close() {}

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

    /** Merge a remote binary state into [docId]. */
    public suspend fun mergeRemoteDocumentState(docId: DocId, remoteBytes: ByteArray): Boolean

    /** Compact [docId]'s underlying CRDT state. */
    public suspend fun compactDocument(docId: DocId, maxOpsThreshold: Int = 100): Boolean

    /** Observe the high-level [DocumentState] for [docId]. */
    public fun observeDocument(docId: DocId, rootId: RootId? = null): Flow<DocumentState>

    /** Insert text at [offset] into [docId]. */
    public suspend fun insertText(docId: DocId, offset: Int, text: String, rootId: RootId? = null)

    /** Delete [length] characters starting from [offset] in [docId]. */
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

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<DocumentStore>())
public class LavaDocumentStore(
    public val store: DurableStore,
    public val peerId: String = "peer-default",
    public val evictionTimeoutMs: Long = DEFAULT_EVICTION_TIMEOUT_MS,
    public val debounceTimeoutMs: Long = DEFAULT_DEBOUNCE_TIMEOUT_MS,
    private val typeRegistry: DocumentTypeRegistry = DocumentTypeRegistry.INSTANCE,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : DocumentStore {

    public companion object {
        public const val DEFAULT_EVICTION_TIMEOUT_MS: Long = 30_000L
        public const val DEFAULT_DEBOUNCE_TIMEOUT_MS: Long = 150L
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }

    @Inject
    public constructor(
        store: DurableStore,
        peerId: String,
        typeRegistry: DocumentTypeRegistry,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = store,
        peerId = peerId,
        evictionTimeoutMs = DEFAULT_EVICTION_TIMEOUT_MS,
        debounceTimeoutMs = DEFAULT_DEBOUNCE_TIMEOUT_MS,
        typeRegistry = typeRegistry,
        dispatcher = dispatcher,
    )

    public constructor(
        store: DurableStore,
        peerId: String,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = store,
        peerId = peerId,
        evictionTimeoutMs = DEFAULT_EVICTION_TIMEOUT_MS,
        debounceTimeoutMs = DEFAULT_DEBOUNCE_TIMEOUT_MS,
        typeRegistry = DocumentTypeRegistry.INSTANCE,
        dispatcher = dispatcher,
    )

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
        persister.readDocumentText(docId)
            ?: metadataAndOfflineResolver.readOfflineDocumentText(docId)

    override suspend fun saveDocument(docId: DocId) {
        persister.flush(docId, force = true)
    }

    override suspend fun flush(docId: DocId?) {
        persister.flush(docId, force = true)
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
            val cut = VersionVector(mapOf(ReplicaId(peerId) to doc.lamportClock))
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

    override suspend fun insertText(docId: DocId, offset: Int, text: String, rootId: RootId?) {
        val lease = acquireLease(docId)
        try {
            val doc = lease.document
            @Suppress("UNCHECKED_CAST")
            val handler =
                typeRegistry.handlerFor(lease.docTypeId) as DocumentTypeHandler<Document<*, *, *>>
            handler.insertText(doc, offset, text)
            doc.flushActiveGroup()
            saveDocument(docId)
        } finally {
            lease.release()
        }
    }

    override suspend fun deleteText(docId: DocId, offset: Int, length: Int, rootId: RootId?) {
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

    override suspend fun replaceText(docId: DocId, newText: String, rootId: RootId?) {
        val lease = acquireLease(docId)
        try {
            val doc = lease.document
            val len = (doc.currentView as? TextRope<*>)?.length ?: 0
            @Suppress("UNCHECKED_CAST")
            val handler =
                typeRegistry.handlerFor(lease.docTypeId) as DocumentTypeHandler<Document<*, *, *>>
            handler.replaceText(doc, 0, len, newText)
            doc.flushActiveGroup()
            saveDocument(docId)
        } finally {
            lease.release()
        }
    }

    override suspend fun undo(docId: DocId): Boolean {
        val lease = acquireLease(docId)
        return try {
            val success = lease.document.undo()
            if (success) {
                saveDocument(docId)
            }
            success
        } finally {
            lease.release()
        }
    }

    override suspend fun redo(docId: DocId): Boolean {
        val lease = acquireLease(docId)
        return try {
            val success = lease.document.redo()
            if (success) {
                saveDocument(docId)
            }
            success
        } finally {
            lease.release()
        }
    }

    override fun close() {
        leaseManager.close()
        persister.close()
    }

    @JvmName("getOrCreateDocumentByStringMember")
    public fun getOrCreateDocument(
        docId: String,
        docTypeId: String,
    ): Document<*, *, *>? = getOrCreateDocument(docId.toDocId(), docTypeId.toDocTypeId())

    @JvmName("acquireLeaseByStringMember")
    public suspend fun acquireLease(
        docId: String,
        docTypeId: String? = null,
    ): DocumentLease = acquireLease(docId.toDocId(), docTypeId?.toDocTypeId())

    @JvmName("peekDocumentByStringMember")
    public fun peekDocument(docId: String): Document<*, *, *>? = peekDocument(docId.toDocId())

    @JvmName("peekDocTypeIdByStringMember")
    public fun peekDocTypeId(docId: String): String? = peekDocTypeId(docId.toDocId())?.value

    @JvmName("leaseCountByStringMember")
    public fun leaseCount(docId: String): Int = leaseCount(docId.toDocId())

    @JvmName("readDocumentTextByStringMember")
    public suspend fun readDocumentText(docId: String): String = readDocumentText(docId.toDocId())

    @JvmName("getDocTypeIdOrNullByStringMember")
    public suspend fun getDocTypeIdOrNull(docId: String): String? =
        getDocTypeIdOrNull(docId.toDocId())?.value

    @JvmName("getDocTypeIdByStringMember")
    public suspend fun getDocTypeId(docId: String): String = getDocTypeId(docId.toDocId()).value

    @JvmName("setDocTypeIdByStringMember")
    public suspend fun setDocTypeId(docId: String, docTypeId: String): Unit =
        setDocTypeId(docId.toDocId(), docTypeId.toDocTypeId())

    @JvmName("saveDocumentByStringMember")
    public suspend fun saveDocument(docId: String): Unit = saveDocument(docId.toDocId())

    @JvmName("flushStringMember")
    public suspend fun flush(docId: String?): Unit = flush(docId?.toDocId())

    @JvmName("mergeRemoteDocumentStateByStringMember")
    public suspend fun mergeRemoteDocumentState(
        docId: String,
        remoteBytes: ByteArray,
    ): Boolean = mergeRemoteDocumentState(docId.toDocId(), remoteBytes)

    @JvmName("compactDocumentByStringMember")
    public suspend fun compactDocument(
        docId: String,
        maxOpsThreshold: Int = 100,
    ): Boolean = compactDocument(docId.toDocId(), maxOpsThreshold)

    @JvmName("observeDocumentByStringMember")
    public fun observeDocument(
        docId: String,
        rootId: String = "",
    ): Flow<DocumentState> =
        observeDocument(docId.toDocId(), if (rootId.isEmpty()) null else rootId.toRootId())

    @JvmName("insertTextByStringMember")
    public suspend fun insertText(
        docId: String,
        offset: Int,
        text: String,
        rootId: String = "",
    ): Unit =
        insertText(docId.toDocId(), offset, text, if (rootId.isEmpty()) null else rootId.toRootId())

    @JvmName("deleteTextByStringMember")
    public suspend fun deleteText(
        docId: String,
        offset: Int,
        length: Int,
        rootId: String = "",
    ): Unit =
        deleteText(
            docId.toDocId(),
            offset,
            length,
            if (rootId.isEmpty()) null else rootId.toRootId(),
        )

    @JvmName("replaceRangeByStringMember")
    public suspend fun replaceRange(
        docId: String,
        offset: Int,
        length: Int,
        replacement: String,
        rootId: String = "",
    ): Unit =
        replaceRange(
            docId.toDocId(),
            offset,
            length,
            replacement,
            if (rootId.isEmpty()) null else rootId.toRootId(),
        )

    @JvmName("replaceTextByStringMember")
    public suspend fun replaceText(
        docId: String,
        newText: String,
        rootId: String = "",
    ): Unit =
        replaceText(docId.toDocId(), newText, if (rootId.isEmpty()) null else rootId.toRootId())

    @JvmName("undoByStringMember")
    public suspend fun undo(docId: String): Boolean = undo(docId.toDocId())

    @JvmName("redoByStringMember")
    public suspend fun redo(docId: String): Boolean = redo(docId.toDocId())
}

// --- DocumentStore String Bridges ---

@JvmName("getOrCreateDocumentString")
public fun DocumentStore.getOrCreateDocument(
    docId: String,
    docTypeId: String,
): Document<*, *, *>? = getOrCreateDocument(docId.toDocId(), docTypeId.toDocTypeId())

@JvmName("acquireLeaseString")
public suspend fun DocumentStore.acquireLease(
    docId: String,
    docTypeId: String? = null,
): DocumentLease = acquireLease(docId.toDocId(), docTypeId?.toDocTypeId())

@JvmName("peekDocumentString")
public fun DocumentStore.peekDocument(docId: String): Document<*, *, *>? =
    peekDocument(docId.toDocId())

@JvmName("peekDocTypeIdString")
public fun DocumentStore.peekDocTypeId(docId: String): String? =
    peekDocTypeId(docId.toDocId())?.value

@JvmName("leaseCountString")
public fun DocumentStore.leaseCount(docId: String): Int = leaseCount(docId.toDocId())

@JvmName("readDocumentTextString")
public suspend fun DocumentStore.readDocumentText(docId: String): String =
    readDocumentText(docId.toDocId())

@JvmName("getDocTypeIdOrNullString")
public suspend fun DocumentStore.getDocTypeIdOrNull(docId: String): String? =
    getDocTypeIdOrNull(docId.toDocId())?.value

@JvmName("getDocTypeIdString")
public suspend fun DocumentStore.getDocTypeId(docId: String): String =
    getDocTypeId(docId.toDocId()).value

@JvmName("setDocTypeIdString")
public suspend fun DocumentStore.setDocTypeId(docId: String, docTypeId: String): Unit =
    setDocTypeId(docId.toDocId(), docTypeId.toDocTypeId())

@JvmName("saveDocumentString")
public suspend fun DocumentStore.saveDocument(docId: String): Unit = saveDocument(docId.toDocId())

@JvmName("flushString")
public suspend fun DocumentStore.flush(docId: String?): Unit = flush(docId?.toDocId())

@JvmName("mergeRemoteDocumentStateString")
public suspend fun DocumentStore.mergeRemoteDocumentState(
    docId: String,
    remoteBytes: ByteArray,
): Boolean = mergeRemoteDocumentState(docId.toDocId(), remoteBytes)

@JvmName("compactDocumentString")
public suspend fun DocumentStore.compactDocument(
    docId: String,
    maxOpsThreshold: Int = 100,
): Boolean = compactDocument(docId.toDocId(), maxOpsThreshold)

@JvmName("observeDocumentString")
public fun DocumentStore.observeDocument(
    docId: String,
    rootId: String = "",
): Flow<DocumentState> =
    observeDocument(docId.toDocId(), if (rootId.isEmpty()) null else rootId.toRootId())

@JvmName("insertTextString")
public suspend fun DocumentStore.insertText(
    docId: String,
    offset: Int,
    text: String,
    rootId: String = "",
): Unit =
    insertText(docId.toDocId(), offset, text, if (rootId.isEmpty()) null else rootId.toRootId())

@JvmName("deleteTextString")
public suspend fun DocumentStore.deleteText(
    docId: String,
    offset: Int,
    length: Int,
    rootId: String = "",
): Unit =
    deleteText(docId.toDocId(), offset, length, if (rootId.isEmpty()) null else rootId.toRootId())

@JvmName("replaceRangeString")
public suspend fun DocumentStore.replaceRange(
    docId: String,
    offset: Int,
    length: Int,
    replacement: String,
    rootId: String = "",
): Unit =
    replaceRange(
        docId.toDocId(),
        offset,
        length,
        replacement,
        if (rootId.isEmpty()) null else rootId.toRootId(),
    )

@JvmName("replaceTextString")
public suspend fun DocumentStore.replaceText(
    docId: String,
    newText: String,
    rootId: String = "",
): Unit = replaceText(docId.toDocId(), newText, if (rootId.isEmpty()) null else rootId.toRootId())

@JvmName("undoString")
public suspend fun DocumentStore.undo(docId: String): Boolean = undo(docId.toDocId())

@JvmName("redoString")
public suspend fun DocumentStore.redo(docId: String): Boolean = redo(docId.toDocId())
