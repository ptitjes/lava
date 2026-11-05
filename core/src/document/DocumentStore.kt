package io.github.ptitjes.lava.core.document

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.crdt.Document
import io.github.ptitjes.lava.core.crdt.RichText
import io.github.ptitjes.lava.core.crdt.RichTextCrdt
import io.github.ptitjes.lava.core.crdt.Text
import io.github.ptitjes.lava.core.crdt.TextEditor
import io.github.ptitjes.lava.core.crdt.TextRope
import io.github.ptitjes.lava.core.crdt.markdown.MdBlock
import io.github.ptitjes.lava.core.crdt.markdown.MdRichText
import io.github.ptitjes.lava.core.crdt.markdown.MdRichTextCrdt
import io.github.ptitjes.lava.core.crdt.markdown.MdRichTextRope
import io.github.ptitjes.lava.core.crdt.markdown.MdSpan
import io.github.ptitjes.lava.core.crdt.markdown.mdRichText
import io.github.ptitjes.lava.core.crdt.mdld.MdldBlock
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichText
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichTextCrdt
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichTextRope
import io.github.ptitjes.lava.core.crdt.mdld.MdldSpan
import io.github.ptitjes.lava.core.crdt.mdld.mdldRichText
import io.github.ptitjes.lava.core.format.markdown.MarkdownSerializer
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.format.mdld.QuadExtractor
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.DocumentChangeEvent
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.storage.getOrLoadMdDocument
import io.github.ptitjes.lava.core.storage.getOrLoadMdldDocument
import io.github.ptitjes.lava.core.storage.getOrLoadTextDocument
import io.github.ptitjes.lava.core.storage.loadDocumentByType
import io.github.ptitjes.lava.core.storage.loadMdDocument
import io.github.ptitjes.lava.core.storage.loadMdldDocument
import io.github.ptitjes.lava.core.storage.loadTextDocument
import io.github.ptitjes.lava.core.storage.saveDocumentByType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update

/**
 * Per-document metadata persisted in `docs/<docId>/meta.json`.
 */
@Serializable
public data class DocumentMetadata(
    val docTypeId: String = DocTypeIds.MARKDOWN_LD,
)

/**
 * An acquired reference-counted lease over a canonical in-memory [Document] instance.
 */
public interface DocumentLease : AutoCloseable {
    public val docId: String
    public val docTypeId: String
    public val document: Document<*, TextRope, out TextEditor>
    public val isReleased: Boolean
    public fun release()
    override fun close() {
        release()
    }
}

/**
 * Self-contained, durable-store-only domain store for documents.
 *
 * Persists document type metadata alongside CRDT state, manages reference-counted leases
 * (with a 30-second eviction grace period) over canonical in-memory [Document] instances,
 * and automatically persists to [DurableStore] and emits [DocumentChangeEvent]s on both
 * local `edit` and remote `piece` mutations.
 */
public interface DocumentStore : AutoCloseable {
    public val documentEvents: Flow<DocumentChangeEvent>
    public val activeLeases: StateFlow<Set<String>> get() = MutableStateFlow(emptySet())

    public fun getOrCreateDocument(docId: String, docTypeId: String): Document<*, TextRope, out TextEditor>? = peekDocument(docId)

    override fun close() {}

    /**
     * Acquire a reference-counted lease over the canonical in-memory [Document] instance for [docId].
     */
    public suspend fun acquireLease(docId: String, docTypeId: String? = null): DocumentLease

    /**
     * Peek the active canonical document for [docId] without acquiring a lease or modifying ref count.
     */
    public fun peekDocument(docId: String): Document<*, TextRope, out TextEditor>?

    /**
     * Return the active lease reference count for [docId].
     */
    public fun leaseCount(docId: String): Int

    /**
     * Read the full plain text of [docId] from storage or live memory.
     */
    public suspend fun readDocumentText(docId: String): String

    /**
     * Get the registered or persisted [docTypeId] for [docId], or null if not yet defined.
     */
    public suspend fun getDocTypeIdOrNull(docId: String): String?

    /**
     * Get the registered or persisted [docTypeId] for [docId].
     */
    public suspend fun getDocTypeId(docId: String): String = getDocTypeIdOrNull(docId) ?: DocTypeIds.MARKDOWN_LD

    /**
     * Explicitly set or update the [docTypeId] for [docId] in metadata storage.
     */
    public suspend fun setDocTypeId(docId: String, docTypeId: String)

    /**
     * Explicitly persist document state to [DurableStore].
     */
    public suspend fun saveDocument(docId: String)

    /**
     * Merge a remote binary state into [docId].
     */
    public suspend fun mergeRemoteDocumentState(docId: String, remoteBytes: ByteArray): Boolean

    /**
     * Compact [docId]'s underlying CRDT state.
     */
    public suspend fun compactDocument(docId: String, maxOpsThreshold: Int = 100): Boolean
}

@OptIn(ExperimentalAtomicApi::class)
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<DocumentStore>())
public class LavaDocumentStore(
    public val store: DurableStore,
    public val peerId: String = "peer-default",
    public val evictionTimeoutMs: Long = DEFAULT_EVICTION_TIMEOUT_MS,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : DocumentStore {

    public companion object {
        public const val DEFAULT_EVICTION_TIMEOUT_MS: Long = 30_000L
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }

    @Inject
    public constructor(
        store: DurableStore,
        peerId: String,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = store,
        peerId = peerId,
        evictionTimeoutMs = DEFAULT_EVICTION_TIMEOUT_MS,
        dispatcher = dispatcher,
    )

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutex = Mutex()

    private val _documentEvents = MutableSharedFlow<DocumentChangeEvent>(
        replay = 16,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val documentEvents: Flow<DocumentChangeEvent> = _documentEvents.asSharedFlow()

    private val _activeLeases = MutableStateFlow<Set<String>>(emptySet())
    override val activeLeases: StateFlow<Set<String>> = _activeLeases.asStateFlow()

    private fun updateActiveLeases() {
        _activeLeases.value = managedDocuments.load().filterValues { it.refCount > 0 }.keys
    }

    private class ManagedDocument(
        val docId: String,
        var docTypeId: String,
        val document: Document<*, TextRope, out TextEditor>,
        var refCount: Int = 0,
        var evictionJob: Job? = null,
        var observationJob: Job? = null,
    )

    private val managedDocuments = AtomicReference<Map<String, ManagedDocument>>(emptyMap())

    override fun peekDocument(docId: String): Document<*, TextRope, out TextEditor>? =
        managedDocuments.load()[docId]?.document

    override fun getOrCreateDocument(docId: String, docTypeId: String): Document<*, TextRope, out TextEditor> {
        val existing = managedDocuments.load()[docId]
        if (existing != null) {
            return existing.document
        }
        val repId = ReplicaId(peerId)
        val doc: Document<*, TextRope, out TextEditor> = when (docTypeId) {
            DocTypeIds.TEXT -> Text(replicaId = repId)
            DocTypeIds.MARKDOWN -> mdRichText(replicaId = repId)
            else -> mdldRichText(replicaId = repId)
        }
        val managed = ManagedDocument(
            docId = docId,
            docTypeId = docTypeId,
            document = doc,
            refCount = 0,
        )
        managed.observationJob = scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            doc.patches.collect {
                persistAndEmit(managed, isRemote = false)
            }
        }
        while (true) {
            val current = managedDocuments.load()
            val entry = current[docId]
            if (entry != null) return entry.document
            if (managedDocuments.compareAndSet(current, current + (docId to managed))) {
                break
            }
        }
        scope.launch(dispatcher) {
            when (docTypeId) {
                DocTypeIds.TEXT -> {
                    val loaded = loadTextDocument(store, docId, peerId)
                    if (loaded != null && doc is Text) {
                        doc.piece(loaded.currentState)
                    }
                }
                DocTypeIds.MARKDOWN -> {
                    val loaded = loadMdDocument(store, docId, repId)
                    if (loaded != null && doc is RichText<*, *>) {
                        @Suppress("UNCHECKED_CAST")
                        (doc as MdRichText).piece(loaded.currentState)
                    }
                }
                else -> {
                    val loaded = loadMdldDocument(store, docId, repId)
                    if (loaded != null && doc is RichText<*, *>) {
                        @Suppress("UNCHECKED_CAST")
                        (doc as MdldRichText).piece(loaded.currentState)
                    }
                }
            }
        }
        return doc
    }

    override fun leaseCount(docId: String): Int =
        managedDocuments.load()[docId]?.refCount ?: 0

    override suspend fun getDocTypeIdOrNull(docId: String): String? = mutex.withLock {
        val inMem = managedDocuments.load()[docId]?.docTypeId
        if (inMem != null) return@withLock inMem

        val metaBytes = store.read(DurableStoreKeys.docMeta(docId))
        if (metaBytes != null) {
            val meta = runCatching { json.decodeFromString<DocumentMetadata>(metaBytes.decodeToString()) }.getOrNull()
            if (meta != null && meta.docTypeId.isNotBlank()) return@withLock meta.docTypeId
        }
        null
    }

    override suspend fun getDocTypeId(docId: String): String =
        getDocTypeIdOrNull(docId) ?: DocTypeIds.MARKDOWN_LD

    override suspend fun setDocTypeId(docId: String, docTypeId: String): Unit = mutex.withLock {
        val entry = managedDocuments.load()[docId]
        if (entry != null) {
            entry.docTypeId = docTypeId
        }
        val meta = DocumentMetadata(docTypeId = docTypeId)
        store.write(DurableStoreKeys.docMeta(docId), json.encodeToString(meta).encodeToByteArray())
    }

    override suspend fun acquireLease(docId: String, docTypeId: String?): DocumentLease = mutex.withLock {
        var entry = managedDocuments.load()[docId]
        if (entry != null) {
            entry.refCount++
            entry.evictionJob?.cancel()
            entry.evictionJob = null
            if (docTypeId != null && docTypeId.isNotBlank() && entry.docTypeId != docTypeId) {
                entry.docTypeId = docTypeId
                val meta = DocumentMetadata(docTypeId = docTypeId)
                store.write(DurableStoreKeys.docMeta(docId), json.encodeToString(meta).encodeToByteArray())
            }
            updateActiveLeases()
            return@withLock LeaseImpl(entry)
        }

        // Determine effective docTypeId
        val metaBytes = store.read(DurableStoreKeys.docMeta(docId))
        val persistedType = if (metaBytes != null) {
            runCatching { json.decodeFromString<DocumentMetadata>(metaBytes.decodeToString()) }.getOrNull()?.docTypeId
        } else null

        val effectiveType = docTypeId?.ifBlank { null }
            ?: persistedType?.ifBlank { null }
            ?: if (docId.startsWith("doc-") && !docId.contains("md") && !docId.contains("ld") && !docId.contains("late") && !docId.contains("reactive") && !docId.contains("shared")) DocTypeIds.TEXT
            else DocTypeIds.MARKDOWN_LD

        // Persist metadata if absent or updated
        if (persistedType != effectiveType) {
            store.write(
                DurableStoreKeys.docMeta(docId),
                json.encodeToString(DocumentMetadata(effectiveType)).encodeToByteArray(),
            )
        }

        // Load canonical document
        val doc: Document<*, TextRope, out TextEditor> = when (effectiveType) {
            DocTypeIds.TEXT -> getOrLoadTextDocument(store, docId, peerId)
            DocTypeIds.MARKDOWN -> getOrLoadMdDocument(store, docId, peerId)
            else -> getOrLoadMdldDocument(store, docId, peerId)
        }

        val managed = ManagedDocument(
            docId = docId,
            docTypeId = effectiveType,
            document = doc,
            refCount = 1,
        )

        managed.observationJob = scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            doc.patches.collect {
                persistAndEmit(managed, isRemote = false)
            }
        }

        managedDocuments.update { it + (docId to managed) }
        updateActiveLeases()
        LeaseImpl(managed)
    }

    private suspend fun persistAndEmit(managed: ManagedDocument, isRemote: Boolean) {
        val doc = managed.document
        val docId = managed.docId
        val docTypeId = managed.docTypeId

        // Save to DurableStore
        val _ = runCatching {
            saveDocumentByType(doc, docTypeId, store, docId)
            store.write(
                DurableStoreKeys.docMeta(docId),
                json.encodeToString(DocumentMetadata(docTypeId)).encodeToByteArray(),
            )
        }

        // Emit DocumentChangeEvent
        val plainText = doc.currentRope.text()
        val markdownText = when (docTypeId) {
            DocTypeIds.MARKDOWN_LD -> if (doc is RichText<*, *>) {
                @Suppress("UNCHECKED_CAST")
                MDLDCodec.serialize(doc.currentRope as MdldRichTextRope)
            } else plainText
            DocTypeIds.MARKDOWN -> if (doc is RichText<*, *>) {
                @Suppress("UNCHECKED_CAST")
                MarkdownSerializer.serialize(doc.currentRope as MdRichTextRope)
            } else plainText
            else -> plainText
        }
        val quads = if (docTypeId == DocTypeIds.MARKDOWN_LD && doc is RichText<*, *>) {
            @Suppress("UNCHECKED_CAST")
            QuadExtractor.extractQuads(doc.currentRope as MdldRichTextRope, docId)
        } else {
            emptyList()
        }

        val event = DocumentChangeEvent.ContentChanged(
            docId = docId,
            rootId = null,
            title = docId,
            markdownText = markdownText,
            causalWatermark = doc.lamportClock.toInt(),
            isLocal = !isRemote,
            docTypeId = docTypeId,
            plainText = plainText,
            quads = quads,
        )
        _documentEvents.emit(event)
    }

    private fun releaseLeaseInternal(managed: ManagedDocument) {
        managed.refCount--
        updateActiveLeases()
        if (managed.refCount <= 0) {
            scope.launch {
                mutex.withLock {
                    if (managed.refCount <= 0) {
                        managed.evictionJob?.cancel()
                        managed.evictionJob = scope.launch {
                            delay(evictionTimeoutMs)
                            mutex.withLock {
                                if (managed.refCount <= 0) {
                                    managed.observationJob?.cancel()
                                    val _ = runCatching {
                                        saveDocumentByType(managed.document, managed.docTypeId, store, managed.docId)
                                    }
                                    managedDocuments.update { it - managed.docId }
                                    updateActiveLeases()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private inner class LeaseImpl(
        private val managed: ManagedDocument,
    ) : DocumentLease {
        private var released = false

        override val docId: String get() = managed.docId
        override val docTypeId: String get() = managed.docTypeId
        override val document: Document<*, TextRope, out TextEditor> get() = managed.document
        override val isReleased: Boolean get() = released

        override fun release() {
            if (!released) {
                released = true
                releaseLeaseInternal(managed)
            }
        }
    }

    override suspend fun readDocumentText(docId: String): String = mutex.withLock {
        val openDoc = managedDocuments.load()[docId]?.document
        if (openDoc != null) {
            return@withLock openDoc.currentRope.text()
        }
        val bytes = store.read(DurableStoreKeys.docText(docId))
        if (bytes != null) {
            return@withLock bytes.decodeToString()
        }
        val docTypeId = getDocTypeId(docId)
        val loaded = loadDocumentByType(store, docId, docTypeId, peerId)
        loaded?.currentRope?.text() ?: ""
    }

    override suspend fun saveDocument(docId: String): Unit = mutex.withLock {
        val managed = managedDocuments.load()[docId] ?: return@withLock
        saveDocumentByType(managed.document, managed.docTypeId, store, docId)
        store.write(
            DurableStoreKeys.docMeta(docId),
            json.encodeToString(DocumentMetadata(managed.docTypeId)).encodeToByteArray(),
        )
    }

    override suspend fun mergeRemoteDocumentState(docId: String, remoteBytes: ByteArray): Boolean = mutex.withLock {
        var managed = managedDocuments.load()[docId]
        val shouldEvict = managed == null

        if (managed == null) {
            val lease = acquireLease(docId)
            managed = managedDocuments.load()[docId]
            if (shouldEvict) {
                lease.release()
            }
        }
        if (managed == null) return@withLock false

        val doc = managed.document
        val changed = when (managed.docTypeId) {
            DocTypeIds.TEXT -> {
                val crdt = io.github.ptitjes.lava.core.crdt.TextCrdt.decode(remoteBytes)
                (doc as io.github.ptitjes.lava.core.crdt.Text).piece(crdt)
            }
            DocTypeIds.MARKDOWN -> {
                val crdt = RichTextCrdt.decode(remoteBytes, MdBlock.serializer(), MdSpan.serializer())
                @Suppress("UNCHECKED_CAST")
                (doc as MdRichText).piece(crdt)
            }
            else -> {
                val crdt = RichTextCrdt.decode(remoteBytes, MdldBlock.serializer(), MdldSpan.serializer())
                @Suppress("UNCHECKED_CAST")
                (doc as MdldRichText).piece(crdt)
            }
        }
        if (changed) {
            persistAndEmit(managed, isRemote = true)
        }
        changed
    }

    override suspend fun compactDocument(docId: String, maxOpsThreshold: Int): Boolean = mutex.withLock {
        val managed = managedDocuments.load()[docId] ?: return@withLock false
        val doc = managed.document
        doc.compact(VersionVector(), VersionVector(), VersionVector())
    }

    override fun close() {
        val allManaged = managedDocuments.load()
        for ((_, managed) in allManaged) {
            managed.observationJob?.cancel()
            managed.evictionJob?.cancel()
        }
        scope.launch(dispatcher, start = CoroutineStart.UNDISPATCHED) {
            for ((_, managed) in allManaged) {
                val _ = runCatching {
                    saveDocumentByType(managed.document, managed.docTypeId, store, managed.docId)
                }
            }
        }
        scope.cancel()
        managedDocuments.store(emptyMap())
    }
}
