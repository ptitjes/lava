package io.github.ptitjes.lava.core.document

import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocumentChangeEvent
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.repository.toDocTypeId
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.saveDocumentByType
import io.github.ptitjes.lava.core.util.runBlockingPlatform
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlin.jvm.JvmName
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Internal helper encapsulating debounced persistence scheduling, sequence-gated flushing,
 * dirty-state tracking, single-pass CRDT and plain-text serialization, RDF quad extraction, atomic
 * metadata persistence, and [DocumentChangeEvent.ContentChanged] event emission.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class DocumentPersister(
    private val store: DurableStore,
    private val metadataResolver: DocumentMetadataAndOfflineResolver,
    private val typeRegistry: DocumentTypeRegistry = DocumentTypeRegistry.INSTANCE,
    private val debounceTimeoutMs: Long = LavaDocumentStore.DEFAULT_DEBOUNCE_TIMEOUT_MS,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private data class PersistenceState(
        val hasPendingPersistence: Boolean = false,
        val hasPendingRemoteChange: Boolean = false,
        val lastPersistedLamportClock: Long = -1L,
        val pendingSeq: Long = 0L,
        val persistedSeq: Long = 0L,
    )

    private class DocumentPersistenceContext(
        val docId: DocId,
        val document: Document<*, *, *>,
        var docTypeId: DocTypeId,
        val state: AtomicReference<PersistenceState> = AtomicReference(PersistenceState()),
        val flushMutex: Mutex = Mutex(),
        var debounceJob: Job? = null,
    ) {
        fun markPending(isRemote: Boolean): Long {
            var newSeq = 0L
            state.update { curr ->
                newSeq = curr.pendingSeq + 1L
                curr.copy(
                    hasPendingPersistence = true,
                    hasPendingRemoteChange = curr.hasPendingRemoteChange || isRemote,
                    pendingSeq = newSeq,
                )
            }
            return newSeq
        }

        fun consumeRemoteFlag(forceRemote: Boolean?): Boolean {
            if (forceRemote != null) return forceRemote
            var wasRemote = false
            state.update { curr ->
                wasRemote = curr.hasPendingRemoteChange
                curr.copy(hasPendingRemoteChange = false)
            }
            return wasRemote
        }

        fun shouldFlush(targetSeq: Long, force: Boolean, forceRemote: Boolean?): Boolean {
            if (force || forceRemote != null) return true
            return state.load().persistedSeq < targetSeq
        }

        fun markPersisted(targetSeq: Long, lamportClock: Long) {
            state.update { curr ->
                curr.copy(
                    persistedSeq = maxOf(curr.persistedSeq, targetSeq),
                    hasPendingPersistence = curr.pendingSeq > targetSeq,
                    lastPersistedLamportClock = lamportClock,
                )
            }
        }

        fun markFailed(isRemote: Boolean) {
            state.update { curr ->
                curr.copy(
                    hasPendingPersistence = true,
                    hasPendingRemoteChange = curr.hasPendingRemoteChange || isRemote,
                )
            }
        }

        fun setInitialLamportClock(lamportClock: Long) {
            state.update { curr ->
                curr.copy(lastPersistedLamportClock = lamportClock)
            }
        }
    }

    private val trackedDocuments =
        AtomicReference<Map<DocId, DocumentPersistenceContext>>(emptyMap())

    private val _documentEvents =
        MutableSharedFlow<DocumentChangeEvent>(
            replay = 16,
            extraBufferCapacity = 256,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    val documentEvents: Flow<DocumentChangeEvent> = _documentEvents.asSharedFlow()

    /** Track a canonical in-memory document instance for persistence and event publishing. */
    fun trackDocument(docId: DocId, document: Document<*, *, *>, docTypeId: DocTypeId) {
        val existing = trackedDocuments.load()[docId]
        if (existing != null) {
            existing.docTypeId = docTypeId
            return
        }
        val context =
            DocumentPersistenceContext(
                docId = docId,
                document = document,
                docTypeId = docTypeId,
            )
        context.setInitialLamportClock(document.lamportClock)
        trackedDocuments.update { it + (docId to context) }
    }

    @JvmName("trackDocumentByString")
    fun trackDocument(docId: String, document: Document<*, *, *>, docTypeId: String) =
        trackDocument(docId.toDocId(), document, docTypeId.toDocTypeId())

    /** Update the registered [docTypeId] for an active document. */
    fun updateDocTypeId(docId: DocId, docTypeId: DocTypeId) {
        trackedDocuments.load()[docId]?.docTypeId = docTypeId
    }

    @JvmName("updateDocTypeIdByString")
    fun updateDocTypeId(docId: String, docTypeId: String) =
        updateDocTypeId(docId.toDocId(), docTypeId.toDocTypeId())

    /** Update the recorded Lamport timestamp after loading persisted state from storage. */
    fun updateLastPersistedLamportClock(docId: DocId, lamportClock: Long) {
        trackedDocuments.load()[docId]?.setInitialLamportClock(lamportClock)
    }

    @JvmName("updateLastPersistedLamportClockByString")
    fun updateLastPersistedLamportClock(docId: String, lamportClock: Long) =
        updateLastPersistedLamportClock(docId.toDocId(), lamportClock)

    /** Serialize an open tracked document directly to text, or null if untracked. */
    fun readDocumentText(docId: DocId): String? {
        val context = trackedDocuments.load()[docId] ?: return null
        val doc = context.document
        @Suppress("UNCHECKED_CAST")
        val handler =
            typeRegistry.handlerFor(context.docTypeId) as DocumentTypeHandler<Document<*, *, *>>
        return handler.serializeToText(doc)
    }

    @JvmName("readDocumentTextByString")
    fun readDocumentText(docId: String): String? = readDocumentText(docId.toDocId())

    /** Schedule a debounced persistence task for [docId]. */
    fun scheduleDebouncedPersistence(docId: DocId, isRemote: Boolean = false) {
        val context = trackedDocuments.load()[docId] ?: return
        context.markPending(isRemote)
        if (debounceTimeoutMs <= 0L) {
            scope.launch(dispatcher) {
                flushContext(context)
            }
            return
        }
        context.debounceJob?.cancel()
        context.debounceJob =
            scope.launch(dispatcher) {
                delay(debounceTimeoutMs)
                flushContext(context)
            }
    }

    @JvmName("scheduleDebouncedPersistenceByString")
    fun scheduleDebouncedPersistence(docId: String, isRemote: Boolean = false) =
        scheduleDebouncedPersistence(docId.toDocId(), isRemote)

    /** Immediately flush pending persistence for a specific [docId] or all tracked documents. */
    suspend fun flush(docId: DocId? = null, force: Boolean = true, forceRemote: Boolean? = null) {
        if (docId != null) {
            val context = trackedDocuments.load()[docId] ?: return
            flushContext(context, force = force, forceRemote = forceRemote)
        } else {
            for ((_, context) in trackedDocuments.load()) {
                flushContext(context, force = force, forceRemote = forceRemote)
            }
        }
    }

    @JvmName("flushByString")
    suspend fun flush(docId: String?, force: Boolean = true, forceRemote: Boolean? = null) =
        flush(docId?.toDocId(), force = force, forceRemote = forceRemote)

    /** Immediately flush pending persistence for [docId]. */
    suspend fun flushDocument(docId: DocId, force: Boolean = true, forceRemote: Boolean? = null) {
        flush(docId = docId, force = force, forceRemote = forceRemote)
    }

    @JvmName("flushDocumentByString")
    suspend fun flushDocument(docId: String, force: Boolean = true, forceRemote: Boolean? = null) =
        flushDocument(docId.toDocId(), force = force, forceRemote = forceRemote)

    /** Check whether [docId] has un-persisted pending changes. */
    fun hasPendingPersistence(docId: DocId): Boolean =
        trackedDocuments.load()[docId]?.state?.load()?.hasPendingPersistence ?: false

    @JvmName("hasPendingPersistenceByString")
    fun hasPendingPersistence(docId: String): Boolean = hasPendingPersistence(docId.toDocId())

    /** Check whether [docId] has pending remote changes. */
    fun hasPendingRemoteChange(docId: DocId): Boolean =
        trackedDocuments.load()[docId]?.state?.load()?.hasPendingRemoteChange ?: false

    @JvmName("hasPendingRemoteChangeByString")
    fun hasPendingRemoteChange(docId: String): Boolean = hasPendingRemoteChange(docId.toDocId())

    /** Return the last persisted Lamport clock for [docId]. */
    fun lastPersistedLamportClock(docId: DocId): Long =
        trackedDocuments.load()[docId]?.state?.load()?.lastPersistedLamportClock ?: -1L

    @JvmName("lastPersistedLamportClockByString")
    fun lastPersistedLamportClock(docId: String): Long = lastPersistedLamportClock(docId.toDocId())

    /** Stop tracking [docId], cancelling any active debounce job. */
    fun unregisterDocument(docId: DocId) {
        val context = trackedDocuments.load()[docId]
        context?.debounceJob?.cancel()
        trackedDocuments.update { it - docId }
    }

    @JvmName("unregisterDocumentByString")
    fun unregisterDocument(docId: String) = unregisterDocument(docId.toDocId())

    private suspend fun flushContext(
        context: DocumentPersistenceContext,
        force: Boolean = false,
        forceRemote: Boolean? = null,
    ) {
        context.flushMutex.withLock {
            context.debounceJob?.cancel()
            context.debounceJob = null
            val targetSeq = context.state.load().pendingSeq
            val isRemote = context.consumeRemoteFlag(forceRemote)
            if (!context.shouldFlush(targetSeq, force, forceRemote)) {
                return
            }
            val doc = context.document
            val docId = context.docId
            val docTypeId = context.docTypeId

            // Save to DurableStore with single serialization pass
            val saveResult = runSuspendCatching {
                val snap =
                    saveDocumentByType(
                        doc,
                        docTypeId.value,
                        store,
                        docId.value,
                        typeRegistry,
                    )
                metadataResolver.writeDocTypeIdAtomically(docId, docTypeId)
                snap
            }

            if (saveResult.isSuccess) {
                val snapshot = saveResult.getOrThrow()
                context.markPersisted(targetSeq, doc.lamportClock)

                @Suppress("UNCHECKED_CAST")
                val handler =
                    typeRegistry.handlerFor(docTypeId) as DocumentTypeHandler<Document<*, *, *>>
                val quads = handler.extractProjection(docId, doc).quads

                val event =
                    DocumentChangeEvent.ContentChanged(
                        docId = docId,
                        rootId = null,
                        title = docId.value,
                        markdownText = snapshot.formattedText,
                        plainText = snapshot.plainText,
                        causalWatermark = doc.lamportClock.toInt(),
                        isLocal = !isRemote,
                        docTypeId = docTypeId,
                        quads = quads,
                    )
                _documentEvents.emit(event)
            } else {
                context.markFailed(isRemote)
            }
        }
    }

    override fun close() {
        val contexts = trackedDocuments.load().values
        for (context in contexts) {
            context.debounceJob?.cancel()
            val _ = runCatching {
                runBlockingPlatform(dispatcher) {
                    flushContext(context, force = true)
                }
            }
        }
        scope.cancel()
        trackedDocuments.store(emptyMap())
    }
}
