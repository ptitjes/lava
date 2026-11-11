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
import io.github.ptitjes.lava.core.crdt.markdown.MdRichTextRope
import io.github.ptitjes.lava.core.crdt.markdown.MdSpan
import io.github.ptitjes.lava.core.crdt.markdown.mdRichText
import io.github.ptitjes.lava.core.crdt.mdld.MdldBlock
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichText
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichTextRope
import io.github.ptitjes.lava.core.crdt.mdld.MdldSpan
import io.github.ptitjes.lava.core.crdt.mdld.mdldRichText
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.format.mdld.QuadExtractor
import io.github.ptitjes.lava.core.format.mdld.insertMdld
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.DocumentChangeEvent
import io.github.ptitjes.lava.core.repository.DocumentState
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.storage.PersistedDocumentSnapshot
import io.github.ptitjes.lava.core.storage.getOrLoadMdDocument
import io.github.ptitjes.lava.core.storage.getOrLoadMdldDocument
import io.github.ptitjes.lava.core.storage.getOrLoadTextDocument
import io.github.ptitjes.lava.core.storage.loadDocumentByType
import io.github.ptitjes.lava.core.storage.loadMdDocument
import io.github.ptitjes.lava.core.storage.loadMdldDocument
import io.github.ptitjes.lava.core.storage.loadTextDocument
import io.github.ptitjes.lava.core.storage.saveDocumentByType
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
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
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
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
 * Persists document type metadata alongside CRDT state, manages reference-counted leases (with a
 * 30-second eviction grace period) over canonical in-memory [Document] instances, and automatically
 * persists to [DurableStore] and emits [DocumentChangeEvent]s on both local `edit` and remote
 * `piece` mutations.
 */
public interface DocumentStore : AutoCloseable {
    public val documentEvents: Flow<DocumentChangeEvent>
    public val activeLeases: StateFlow<Set<String>>
        get() = MutableStateFlow(emptySet())

    public fun getOrCreateDocument(
        docId: String,
        docTypeId: String,
    ): Document<*, TextRope, out TextEditor>? = peekDocument(docId)

    override fun close() {}

    /**
     * Acquire a reference-counted lease over the canonical in-memory [Document] instance for
     * [docId].
     */
    public suspend fun acquireLease(docId: String, docTypeId: String? = null): DocumentLease

    /**
     * Peek the active canonical document for [docId] without acquiring a lease or modifying ref
     * count.
     */
    public fun peekDocument(docId: String): Document<*, TextRope, out TextEditor>?

    /** Non-suspending peek at an active in-memory document's [DocTypeIds]. */
    public fun peekDocTypeId(docId: String): String? = null

    /** Return the active lease reference count for [docId]. */
    public fun leaseCount(docId: String): Int

    /** Read the full plain text of [docId] from storage or live memory. */
    public suspend fun readDocumentText(docId: String): String

    /** Get the registered or persisted [docTypeId] for [docId], or null if not yet defined. */
    public suspend fun getDocTypeIdOrNull(docId: String): String?

    /** Get the registered or persisted [docTypeId] for [docId]. */
    public suspend fun getDocTypeId(docId: String): String =
        getDocTypeIdOrNull(docId) ?: DocTypeIds.MARKDOWN_LD

    /** Explicitly set or update the [docTypeId] for [docId] in metadata storage. */
    public suspend fun setDocTypeId(docId: String, docTypeId: String)

    /** Explicitly persist document state to [DurableStore]. */
    public suspend fun saveDocument(docId: String)

    /**
     * Immediately flush any pending debounced persistence or quad extraction for [docId] or all
     * documents.
     */
    public suspend fun flush(docId: String? = null) {}

    /** Merge a remote binary state into [docId]. */
    public suspend fun mergeRemoteDocumentState(docId: String, remoteBytes: ByteArray): Boolean

    /** Compact [docId]'s underlying CRDT state. */
    public suspend fun compactDocument(docId: String, maxOpsThreshold: Int = 100): Boolean

    /** Observe the high-level [DocumentState] for [docId]. */
    public fun observeDocument(docId: String, rootId: String = ""): Flow<DocumentState>

    /** Insert text at [offset] into [docId]. */
    public suspend fun insertText(docId: String, offset: Int, text: String, rootId: String = "")

    /** Delete [length] characters starting from [offset] in [docId]. */
    public suspend fun deleteText(docId: String, offset: Int, length: Int, rootId: String = "")

    /** Replace [length] characters at [offset] with [replacement] in [docId]. */
    public suspend fun replaceRange(
        docId: String,
        offset: Int,
        length: Int,
        replacement: String,
        rootId: String = "",
    ) {
        deleteText(docId, offset, length, rootId)
        insertText(docId, offset, replacement, rootId)
    }

    /** Replace all text in [docId] with [newText]. */
    public suspend fun replaceText(docId: String, newText: String, rootId: String = "")

    /** Undo the last change in [docId]. */
    public suspend fun undo(docId: String): Boolean

    /** Redo the last undone change in [docId]. */
    public suspend fun redo(docId: String): Boolean
}

@OptIn(ExperimentalAtomicApi::class)
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<DocumentStore>())
public class LavaDocumentStore(
    public val store: DurableStore,
    public val peerId: String = "peer-default",
    public val evictionTimeoutMs: Long = DEFAULT_EVICTION_TIMEOUT_MS,
    public val debounceTimeoutMs: Long = DEFAULT_DEBOUNCE_TIMEOUT_MS,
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
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = store,
        peerId = peerId,
        evictionTimeoutMs = DEFAULT_EVICTION_TIMEOUT_MS,
        debounceTimeoutMs = DEFAULT_DEBOUNCE_TIMEOUT_MS,
        dispatcher = dispatcher,
    )

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutex = Mutex()

    private val _documentEvents =
        MutableSharedFlow<DocumentChangeEvent>(
            replay = 16,
            extraBufferCapacity = 256,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    override val documentEvents: Flow<DocumentChangeEvent> = _documentEvents.asSharedFlow()

    private val _activeLeases = MutableStateFlow<Set<String>>(emptySet())
    override val activeLeases: StateFlow<Set<String>> = _activeLeases.asStateFlow()

    private fun updateActiveLeases() {
        _activeLeases.value = managedDocuments.load().keys
    }

    private class ManagedDocument(
        val docId: String,
        var docTypeId: String,
        val document: Document<*, TextRope, out TextEditor>,
        val refCount: AtomicReference<Int> = AtomicReference(0),
        var evictionJob: Job? = null,
        var observationJob: Job? = null,
        var debounceJob: Job? = null,
        val hasPendingPersistence: AtomicReference<Boolean> = AtomicReference(false),
        val hasPendingRemoteChange: AtomicReference<Boolean> = AtomicReference(false),
        val lastPersistedLamportClock: AtomicReference<Long> = AtomicReference(-1L),
    )

    private val managedDocuments = AtomicReference<Map<String, ManagedDocument>>(emptyMap())

    override fun peekDocument(docId: String): Document<*, TextRope, out TextEditor>? =
        managedDocuments.load()[docId]?.document

    override fun peekDocTypeId(docId: String): String? = managedDocuments.load()[docId]?.docTypeId

    override fun getOrCreateDocument(
        docId: String,
        docTypeId: String,
    ): Document<*, TextRope, out TextEditor> {
        val existing = managedDocuments.load()[docId]
        if (existing != null) {
            return existing.document
        }
        val repId = ReplicaId(peerId)
        val doc: Document<*, TextRope, out TextEditor> =
            when (docTypeId) {
                DocTypeIds.TEXT -> Text(replicaId = repId)
                DocTypeIds.MARKDOWN -> mdRichText(replicaId = repId)
                else -> mdldRichText(replicaId = repId)
            }
        val managed =
            ManagedDocument(
                docId = docId,
                docTypeId = docTypeId,
                document = doc,
                refCount = AtomicReference(0),
            )
        managed.lastPersistedLamportClock.store(doc.lamportClock)
        managed.observationJob =
            scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                doc.rope.collect {
                    scheduleDebouncedPersistence(managed, isRemote = false)
                }
            }
        while (true) {
            val current = managedDocuments.load()
            val entry = current[docId]
            if (entry != null) return entry.document
            if (managedDocuments.compareAndSet(current, current + (docId to managed))) {
                updateActiveLeases()
                break
            }
        }
        scope.launch(dispatcher) {
            when (docTypeId) {
                DocTypeIds.TEXT -> {
                    val loaded = loadTextDocument(store, docId, peerId)
                    if (loaded != null && doc is Text) {
                        doc.piece(loaded.currentState)
                        managed.lastPersistedLamportClock.store(doc.lamportClock)
                    }
                }
                DocTypeIds.MARKDOWN -> {
                    val loaded = loadMdDocument(store, docId, repId)
                    if (loaded != null && doc is RichText<*, *>) {
                        @Suppress("UNCHECKED_CAST") (doc as MdRichText).piece(loaded.currentState)
                        managed.lastPersistedLamportClock.store(doc.lamportClock)
                    }
                }
                else -> {
                    val loaded = loadMdldDocument(store, docId, repId)
                    if (loaded != null && doc is RichText<*, *>) {
                        @Suppress("UNCHECKED_CAST") (doc as MdldRichText).piece(loaded.currentState)
                        managed.lastPersistedLamportClock.store(doc.lamportClock)
                    }
                }
            }
        }
        return doc
    }

    override fun leaseCount(docId: String): Int =
        managedDocuments.load()[docId]?.refCount?.load() ?: 0

    override suspend fun getDocTypeIdOrNull(docId: String): String? = mutex.withLock {
        getDocTypeIdOrNullInternal(docId)
    }

    private suspend fun getDocTypeIdOrNullInternal(docId: String): String? {
        val inMem = managedDocuments.load()[docId]?.docTypeId
        if (inMem != null) return inMem

        val metaBytes = store.read(DurableStoreKeys.docMeta(docId))
        if (metaBytes != null) {
            val meta = runCatching {
                json.decodeFromString<DocumentMetadata>(metaBytes.decodeToString())
            }
                .getOrNull()
            if (meta != null && meta.docTypeId.isNotBlank()) return meta.docTypeId
        }

        val contentBytes = store.read(DurableStoreKeys.docContent(docId))
        if (contentBytes != null) {
            val isText = runCatching {
                io.github.ptitjes.lava.core.crdt.TextCrdt.decode(contentBytes)
            }
                .isSuccess
            if (isText) return DocTypeIds.TEXT
        }

        return null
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

    override suspend fun acquireLease(docId: String, docTypeId: String?): DocumentLease =
        mutex.withLock {
            acquireLeaseInternal(docId, docTypeId)
        }

    private suspend fun acquireLeaseInternal(docId: String, docTypeId: String?): DocumentLease {
        var entry = managedDocuments.load()[docId]
        if (entry != null) {
            entry.refCount.update { it + 1 }
            entry.evictionJob?.cancel()
            entry.evictionJob = null
            if (docTypeId != null && docTypeId.isNotBlank() && entry.docTypeId != docTypeId) {
                entry.docTypeId = docTypeId
                val meta = DocumentMetadata(docTypeId = docTypeId)
                store.write(
                    DurableStoreKeys.docMeta(docId),
                    json.encodeToString(meta).encodeToByteArray(),
                )
            }
            updateActiveLeases()
            return LeaseImpl(entry)
        }

        // Determine effective docTypeId
        val metaBytes = store.read(DurableStoreKeys.docMeta(docId))
        val persistedType =
            if (metaBytes != null) {
                runCatching {
                    json.decodeFromString<DocumentMetadata>(metaBytes.decodeToString())
                }
                    .getOrNull()
                    ?.docTypeId
            } else null

        val effectiveType =
            docTypeId?.ifBlank { null }
                ?: persistedType?.ifBlank { null }
                ?: getDocTypeIdOrNullInternal(docId)
                ?: DocTypeIds.MARKDOWN_LD

        // Persist metadata if explicitly supplied or already persisted and changed
        if (docTypeId != null && docTypeId.isNotBlank() && persistedType != effectiveType) {
            store.write(
                DurableStoreKeys.docMeta(docId),
                json.encodeToString(DocumentMetadata(effectiveType)).encodeToByteArray(),
            )
        }

        // Load canonical document
        val doc: Document<*, TextRope, out TextEditor> =
            when (effectiveType) {
                DocTypeIds.TEXT -> getOrLoadTextDocument(store, docId, peerId)
                DocTypeIds.MARKDOWN -> getOrLoadMdDocument(store, docId, peerId)
                else -> getOrLoadMdldDocument(store, docId, peerId)
            }

        val managed =
            ManagedDocument(
                docId = docId,
                docTypeId = effectiveType,
                document = doc,
                refCount = AtomicReference(1),
            )
        managed.lastPersistedLamportClock.store(doc.lamportClock)

        managed.observationJob =
            scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                doc.rope.collect {
                    scheduleDebouncedPersistence(managed, isRemote = false)
                }
            }

        managedDocuments.update { it + (docId to managed) }
        updateActiveLeases()
        return LeaseImpl(managed)
    }

    private fun scheduleDebouncedPersistence(managed: ManagedDocument, isRemote: Boolean) {
        managed.hasPendingPersistence.store(true)
        if (isRemote) {
            managed.hasPendingRemoteChange.store(true)
        }
        if (debounceTimeoutMs <= 0L) {
            scope.launch(dispatcher) {
                flushPendingPersistence(managed)
            }
            return
        }
        managed.debounceJob?.cancel()
        managed.debounceJob =
            scope.launch(dispatcher) {
                delay(debounceTimeoutMs)
                flushPendingPersistence(managed)
            }
    }

    private suspend fun flushPendingPersistence(
        managed: ManagedDocument,
        force: Boolean = false,
        forceRemote: Boolean? = null,
    ) {
        managed.debounceJob?.cancel()
        managed.debounceJob = null
        val isRemote = forceRemote ?: managed.hasPendingRemoteChange.exchange(false)
        if (!managed.hasPendingPersistence.exchange(false) && !force && forceRemote == null) {
            return
        }
        val doc = managed.document
        val docId = managed.docId
        val docTypeId = managed.docTypeId

        // Save to DurableStore with single serialization pass
        val snapshot = runCatching {
            val snap = saveDocumentByType(doc, docTypeId, store, docId)
            store.writeAtomically(
                DurableStoreKeys.docMeta(docId),
                json.encodeToString(DocumentMetadata(docTypeId)).encodeToByteArray(),
            )
            snap
        }
            .getOrElse {
                val txt = doc.currentRope.text()
                PersistedDocumentSnapshot(txt, txt)
            }

        managed.lastPersistedLamportClock.store(doc.lamportClock)

        val quads =
            if (docTypeId == DocTypeIds.MARKDOWN_LD && doc is RichText<*, *>) {
                @Suppress("UNCHECKED_CAST")
                QuadExtractor.extractQuads(doc.currentRope as MdldRichTextRope, docId)
            } else {
                emptyList()
            }

        val event =
            DocumentChangeEvent.ContentChanged(
                docId = docId,
                rootId = null,
                title = docId,
                markdownText = snapshot.formattedText,
                plainText = snapshot.plainText,
                causalWatermark = doc.lamportClock.toInt(),
                isLocal = !isRemote,
                docTypeId = docTypeId,
                quads = quads,
            )
        _documentEvents.emit(event)
    }

    private fun releaseLeaseInternal(managed: ManagedDocument) {
        managed.refCount.update { it - 1 }
        val remaining = managed.refCount.load()
        updateActiveLeases()
        if (remaining <= 0) {
            managed.evictionJob?.cancel()
            if (evictionTimeoutMs > 0L) {
                scope.launch(dispatcher) {
                    val _ = runCatching {
                        flushPendingPersistence(managed, force = true)
                    }
                }
                managed.evictionJob =
                    scope.launch(dispatcher) {
                        delay(evictionTimeoutMs)
                        mutex.withLock {
                            if (
                                managed.refCount.load() <= 0 &&
                                    managedDocuments.load()[managed.docId] === managed
                            ) {
                                managed.observationJob?.cancel()
                                managed.debounceJob?.cancel()
                                val _ = runCatching {
                                    flushPendingPersistence(managed, force = true)
                                }
                                managedDocuments.update { current ->
                                    if (current[managed.docId] === managed) current - managed.docId
                                    else current
                                }
                                updateActiveLeases()
                            }
                        }
                    }
            } else {
                managed.observationJob?.cancel()
                managed.debounceJob?.cancel()
                val _ = runCatching {
                    scope.launch(dispatcher) {
                        flushPendingPersistence(managed, force = true)
                    }
                }
                managedDocuments.update { current ->
                    if (current[managed.docId] === managed) current - managed.docId else current
                }
                updateActiveLeases()
            }
        }
    }

    private inner class LeaseImpl(
        private val managed: ManagedDocument,
    ) : DocumentLease {
        private var released = false

        override val docId: String
            get() = managed.docId

        override val docTypeId: String
            get() = managed.docTypeId

        override val document: Document<*, TextRope, out TextEditor>
            get() = managed.document

        override val isReleased: Boolean
            get() = released

        override fun release() {
            if (!released) {
                released = true
                releaseLeaseInternal(managed)
            }
        }
    }

    override suspend fun readDocumentText(docId: String): String {
        val entry = managedDocuments.load()[docId]
        val openDoc = entry?.document
        if (openDoc != null) {
            return when (entry.docTypeId) {
                DocTypeIds.MARKDOWN_LD ->
                    if (openDoc is RichText<*, *>) {
                        @Suppress("UNCHECKED_CAST")
                        MDLDCodec.serialize(openDoc.currentRope as MdldRichTextRope)
                    } else openDoc.currentRope.text()
                DocTypeIds.MARKDOWN ->
                    if (openDoc is RichText<*, *>) {
                        @Suppress("UNCHECKED_CAST")
                        MarkdownCodec.serialize(openDoc.currentRope as MdRichTextRope)
                    } else openDoc.currentRope.text()
                else -> openDoc.currentRope.text()
            }
        }
        val bytes = store.read(DurableStoreKeys.docText(docId))
        if (bytes != null) {
            return bytes.decodeToString()
        }
        val docTypeId = getDocTypeIdOrNullInternal(docId) ?: DocTypeIds.MARKDOWN_LD
        val loaded = loadDocumentByType(store, docId, docTypeId, peerId)
        return if (loaded != null) {
            when (docTypeId) {
                DocTypeIds.MARKDOWN_LD ->
                    if (loaded is RichText<*, *>) {
                        @Suppress("UNCHECKED_CAST")
                        MDLDCodec.serialize(loaded.currentRope as MdldRichTextRope)
                    } else loaded.currentRope.text()
                DocTypeIds.MARKDOWN ->
                    if (loaded is RichText<*, *>) {
                        @Suppress("UNCHECKED_CAST")
                        MarkdownCodec.serialize(loaded.currentRope as MdRichTextRope)
                    } else loaded.currentRope.text()
                else -> loaded.currentRope.text()
            }
        } else ""
    }

    override suspend fun saveDocument(docId: String) {
        val managed = managedDocuments.load()[docId] ?: return
        flushPendingPersistence(managed, force = true)
    }

    override suspend fun flush(docId: String?) {
        if (docId != null) {
            val managed = managedDocuments.load()[docId] ?: return
            flushPendingPersistence(managed, force = true)
        } else {
            for ((_, managed) in managedDocuments.load()) {
                flushPendingPersistence(managed, force = true)
            }
        }
    }

    override suspend fun mergeRemoteDocumentState(docId: String, remoteBytes: ByteArray): Boolean =
        mutex.withLock {
            var managed = managedDocuments.load()[docId]
            var lease: DocumentLease? = null

            if (managed == null) {
                lease = acquireLeaseInternal(docId, null)
                managed = managedDocuments.load()[docId]
            }
            if (managed == null) {
                lease?.release()
                return@withLock false
            }

            try {
                val doc = managed.document
                val changed =
                    when (managed.docTypeId) {
                        DocTypeIds.TEXT -> {
                            val crdt = io.github.ptitjes.lava.core.crdt.TextCrdt.decode(remoteBytes)
                            (doc as io.github.ptitjes.lava.core.crdt.Text).piece(crdt)
                        }
                        DocTypeIds.MARKDOWN -> {
                            val crdt =
                                RichTextCrdt.decode(
                                    remoteBytes,
                                    MdBlock.serializer(),
                                    MdSpan.serializer(),
                                )
                            @Suppress("UNCHECKED_CAST") (doc as MdRichText).piece(crdt)
                        }
                        else -> {
                            val crdt =
                                RichTextCrdt.decode(
                                    remoteBytes,
                                    MdldBlock.serializer(),
                                    MdldSpan.serializer(),
                                )
                            @Suppress("UNCHECKED_CAST") (doc as MdldRichText).piece(crdt)
                        }
                    }
                if (changed) {
                    flushPendingPersistence(managed, force = true, forceRemote = true)
                }
                changed
            } finally {
                lease?.release()
            }
        }

    override suspend fun compactDocument(docId: String, maxOpsThreshold: Int): Boolean =
        mutex.withLock {
            val managed = managedDocuments.load()[docId] ?: return@withLock false
            val doc = managed.document
            val cut = VersionVector(mapOf(ReplicaId(peerId) to doc.lamportClock))
            val compacted = doc.compact(cut, cut, cut)
            if (compacted) {
                flushPendingPersistence(managed, force = true)
            }
            compacted
        }

    override fun observeDocument(docId: String, rootId: String): Flow<DocumentState> = flow {
        val lease = acquireLease(docId)
        try {
            val doc = lease.document
            emit(
                DocumentState(
                    docId = docId,
                    rootId = rootId,
                    title = docId,
                    text = doc.currentRope.text(),
                    lamportClock = doc.lamportClock,
                    isLoaded = true,
                    canUndo = doc.canUndo(),
                    canRedo = doc.canRedo(),
                    docTypeId = lease.docTypeId,
                ),
            )
            doc.rope.collect { r ->
                emit(
                    DocumentState(
                        docId = docId,
                        rootId = rootId,
                        title = docId,
                        text = r.text(),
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

    override suspend fun insertText(docId: String, offset: Int, text: String, rootId: String) {
        val lease = acquireLease(docId)
        try {
            val doc = lease.document
            val safeOffset = offset.coerceIn(0, doc.currentRope.length)
            if (
                lease.docTypeId == DocTypeIds.MARKDOWN_LD &&
                    text.contains('{') &&
                    text.contains('}')
            ) {
                @Suppress("UNCHECKED_CAST") val mdld = doc as MdldRichText
                mdld.edit(coalesce = false) {
                    if (
                        text.startsWith(" ") &&
                            safeOffset > 0 &&
                            mdld.currentRope.text().getOrNull(safeOffset - 1) != ' '
                    ) {
                        insert(safeOffset, " ")
                        insertMdld(safeOffset + 1, text.trimStart())
                    } else {
                        insertMdld(safeOffset, text)
                    }
                }
            } else {
                @Suppress("UNCHECKED_CAST")
                (doc as Document<*, TextRope, TextEditor>).edit(coalesce = false) {
                    insert(safeOffset, text)
                }
            }
            doc.flushActiveGroup()
            saveDocument(docId)
        } finally {
            lease.release()
        }
    }

    override suspend fun deleteText(docId: String, offset: Int, length: Int, rootId: String) {
        val lease = acquireLease(docId)
        try {
            val doc = lease.document
            @Suppress("UNCHECKED_CAST")
            (doc as Document<*, TextRope, TextEditor>).edit(coalesce = false) {
                delete(offset..<(offset + length))
            }
            doc.flushActiveGroup()
            saveDocument(docId)
        } finally {
            lease.release()
        }
    }

    override suspend fun replaceText(docId: String, newText: String, rootId: String) {
        val lease = acquireLease(docId)
        try {
            val doc = lease.document
            val len = doc.currentRope.length
            if (
                lease.docTypeId == DocTypeIds.MARKDOWN_LD &&
                    newText.contains('{') &&
                    newText.contains('}')
            ) {
                @Suppress("UNCHECKED_CAST")
                (doc as MdldRichText).edit(coalesce = false) {
                    if (len > 0) {
                        delete(0..<len)
                    }
                    insertMdld(0, newText)
                }
            } else {
                @Suppress("UNCHECKED_CAST")
                (doc as Document<*, TextRope, TextEditor>).edit(coalesce = false) {
                    if (len > 0) {
                        delete(0..<len)
                    }
                    insert(0, newText)
                }
            }
            doc.flushActiveGroup()
            saveDocument(docId)
        } finally {
            lease.release()
        }
    }

    override suspend fun undo(docId: String): Boolean {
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

    override suspend fun redo(docId: String): Boolean {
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
        val allManaged = managedDocuments.load()
        for ((_, managed) in allManaged) {
            managed.document.flushActiveGroup()
            managed.observationJob?.cancel()
            managed.evictionJob?.cancel()
            managed.debounceJob?.cancel()
        }
        val _ = runCatching {
            runBlocking(dispatcher) {
                for ((_, managed) in allManaged) {
                    flushPendingPersistence(managed, force = true)
                }
            }
        }
        scope.cancel()
        managedDocuments.store(emptyMap())
    }
}

private fun containsMdldOrMarkdownMarkup(text: String): Boolean =
    (text.contains('{') && text.contains('}')) ||
        text.startsWith("#") ||
        text.contains("**") ||
        text.contains("*") ||
        text.contains("_") ||
        text.contains("`") ||
        text.contains("[") ||
        text.contains("]") ||
        text.contains("(") ||
        text.contains(")")
