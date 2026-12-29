package io.github.ptitjes.lava.core.document

import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.storage.write
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.text.Document
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import us.tractat.kuilt.store.DurableStore

/**
 * Internal helper encapsulating debounced persistence scheduling, sequence-gated flushing,
 * dirty-state tracking, single-pass CRDT and plain-text serialization, RDF quad extraction, atomic
 * metadata persistence, and [DocumentChangeEvent.ContentChanged] event emission.
 */
@OptIn(ExperimentalAtomicApi::class)
@Suppress("TooManyFunctions")
internal class DocumentPersister(
    private val store: DurableStore,
    private val metadataResolver: DocumentMetadataAndOfflineResolver,
    private val typeRegistry: DocumentTypeRegistry = DocumentTypeRegistry.INSTANCE,
    private val debounceTimeoutMs: Long = LavaDocumentStore.DEFAULT_DEBOUNCE_TIMEOUT_MS,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val onSummaryPersisted: (DocId, DocSyncSummary) -> Unit = { _, _ -> },
) {

    private val closed = AtomicBoolean(false)

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private data class PersistenceState(
        val hasPendingPersistence: Boolean = false,
        val hasPendingLocalChange: Boolean = false,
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
        val remoteMergeDepth: AtomicReference<Int> = AtomicReference(0),
    ) {
        fun markPending(isRemote: Boolean, overrideLocal: Boolean = false): Long {
            var newSeq = 0L
            state.update { curr ->
                newSeq = curr.pendingSeq + 1L
                val nextLocal =
                    when {
                        overrideLocal -> !isRemote
                        !isRemote -> true
                        else -> curr.hasPendingLocalChange
                    }
                curr.copy(
                    hasPendingPersistence = true,
                    hasPendingLocalChange = nextLocal,
                    pendingSeq = newSeq,
                )
            }
            return newSeq
        }

        fun consumeIsLocalFlag(forceRemote: Boolean?): Boolean {
            var wasLocal = false
            state.update { curr ->
                wasLocal = curr.hasPendingLocalChange
                curr.copy(hasPendingLocalChange = false)
            }
            return if (forceRemote != null) !forceRemote else wasLocal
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

        fun markFailed(isLocal: Boolean) {
            state.update { curr ->
                curr.copy(
                    hasPendingPersistence = true,
                    hasPendingLocalChange = curr.hasPendingLocalChange || isLocal,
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

    /** Update the registered [docTypeId] for an active document. */
    fun updateDocTypeId(docId: DocId, docTypeId: DocTypeId) {
        trackedDocuments.load()[docId]?.docTypeId = docTypeId
    }

    /** Update the recorded Lamport timestamp after loading persisted state from storage. */
    fun updateLastPersistedLamportClock(docId: DocId, lamportClock: Long) {
        trackedDocuments.load()[docId]?.setInitialLamportClock(lamportClock)
    }

    /** Serialize an open tracked document directly to text, or null if untracked. */
    fun readDocumentText(docId: DocId): String? {
        val context = trackedDocuments.load()[docId] ?: return null
        val doc = context.document
        @Suppress("UNCHECKED_CAST")
        val handler =
            typeRegistry.handlerFor(context.docTypeId) as DocumentTypeHandler<Document<*, *, *>>
        return handler.serializeToText(doc)
    }

    /**
     * Track active remote merge scope so synchronous `doc.view` observers preserve `isRemote=true`.
     */
    fun beginRemoteMerge(docId: DocId) {
        trackedDocuments.load()[docId]?.remoteMergeDepth?.update { it + 1 }
    }

    fun endRemoteMerge(docId: DocId) {
        trackedDocuments.load()[docId]?.remoteMergeDepth?.update { (it - 1).coerceAtLeast(0) }
    }

    fun isRemoteMergeActive(docId: DocId): Boolean =
        (trackedDocuments.load()[docId]?.remoteMergeDepth?.load() ?: 0) > 0

    /** Schedule a debounced persistence task for [docId]. */
    fun scheduleDebouncedPersistence(
        docId: DocId,
        isRemote: Boolean = false,
        overrideLocal: Boolean = false,
    ) {
        val context = trackedDocuments.load()[docId] ?: return
        context.markPending(isRemote, overrideLocal)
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

    /** Immediately flush pending persistence for [docId]. */
    suspend fun flushDocument(docId: DocId, force: Boolean = true, forceRemote: Boolean? = null) {
        flush(docId = docId, force = force, forceRemote = forceRemote)
    }

    /** Check whether [docId] has un-persisted pending changes. */
    fun hasPendingPersistence(docId: DocId): Boolean =
        trackedDocuments.load()[docId]?.state?.load()?.hasPendingPersistence ?: false

    /** Check whether [docId] has un-persisted pending local changes. */
    fun hasPendingLocalChange(docId: DocId): Boolean =
        trackedDocuments.load()[docId]?.state?.load()?.hasPendingLocalChange ?: false

    /** Return the last persisted Lamport clock for [docId]. */
    fun lastPersistedLamportClock(docId: DocId): Long =
        trackedDocuments.load()[docId]?.state?.load()?.lastPersistedLamportClock ?: -1L

    /**
     * Stop tracking [docId], cancelling any active debounce job if it still tracks
     * [expectedDocument].
     */
    fun unregisterDocument(docId: DocId, expectedDocument: Document<*, *, *>? = null) {
        val context = trackedDocuments.load()[docId] ?: return
        if (expectedDocument != null && context.document !== expectedDocument) return
        context.debounceJob?.cancel()
        trackedDocuments.update { current ->
            if (current[docId] === context) current - docId else current
        }
    }

    private suspend fun flushContext(
        context: DocumentPersistenceContext,
        force: Boolean = false,
        forceRemote: Boolean? = null,
    ) {
        context.flushMutex.withLock {
            val existingDebounce = context.debounceJob
            val currentJob = currentCoroutineContext()[Job]
            if (existingDebounce != null && existingDebounce !== currentJob) {
                existingDebounce.cancel()
            }
            context.debounceJob = null
            val targetSeq = context.state.load().pendingSeq
            if (!context.shouldFlush(targetSeq, force, forceRemote)) {
                return
            }
            val isLocal = context.consumeIsLocalFlag(forceRemote)
            val doc = context.document
            val docId = context.docId
            val docTypeId = context.docTypeId

            val previousWatermark = runSuspendCatching {
                store.read(DurableStoreKeys.docSyncSummary(docId))?.watermark
            }
                .getOrNull()

            // Save to DurableStore with single serialization pass
            val saveResult = runSuspendCatching {
                val snap =
                    saveDocumentByType(
                        doc,
                        docTypeId,
                        store,
                        docId,
                        typeRegistry,
                    )
                metadataResolver.writeDocTypeIdAtomically(docId, docTypeId)
                store.write(DurableStoreKeys.docSyncSummary(docId), snap.syncSummary)
                snap
            }

            if (saveResult.isSuccess) {
                val snapshot = saveResult.getOrThrow()
                onSummaryPersisted(docId, snapshot.syncSummary)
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
                        previousWatermark = previousWatermark,
                        isLocal = isLocal,
                        docTypeId = docTypeId,
                        quads = quads,
                    )
                _documentEvents.emit(event)
            } else {
                context.markFailed(isLocal)
            }
        }
    }

    suspend fun close(): Unit =
        withContext(NonCancellable) {
            if (!closed.compareAndSet(false, true)) {
                return@withContext
            }
            val contexts = trackedDocuments.load().values
            for (context in contexts) {
                context.debounceJob?.cancel()
                val _ = runSuspendCatching {
                    flushContext(context, force = true)
                }
            }
            scope.cancel()
            trackedDocuments.store(emptyMap())
        }
}
