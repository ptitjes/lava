package io.github.ptitjes.lava.core.document

import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.text.Document
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.store.DurableStore

/**
 * Internal lifecycle manager encapsulating canonical in-memory [Document] caching,
 * reference-counted [DocumentLease] acquisition and release, [activeLeases] state tracking,
 * 30-second eviction grace period handling, and shutdown flushing in coordination with
 * [DocumentPersister].
 */
@OptIn(ExperimentalAtomicApi::class)
@Suppress("TooManyFunctions")
internal class DocumentLeaseManager(
    private val store: DurableStore,
    private val metadataResolver: DocumentMetadataAndOfflineResolver,
    private val persister: DocumentPersister,
    private val peerId: ReplicaId = ReplicaId("peer-default"),
    private val evictionTimeoutMs: Long = LavaDocumentStore.DEFAULT_EVICTION_TIMEOUT_MS,
    private val typeRegistry: DocumentTypeRegistry = DocumentTypeRegistry.INSTANCE,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {

    private val closed = AtomicBoolean(false)

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutex = Mutex()

    private val _activeLeases = MutableStateFlow<Set<DocId>>(emptySet())
    val activeLeases: StateFlow<Set<DocId>> = _activeLeases.asStateFlow()

    private class ManagedDocument(
        val docId: DocId,
        var docTypeId: DocTypeId,
        val document: Document<*, *, *>,
        val refCount: AtomicReference<Int> = AtomicReference(0),
        var evictionJob: Job? = null,
        var observationJob: Job? = null,
    )

    private val managedDocuments = AtomicReference<Map<DocId, ManagedDocument>>(emptyMap())
    private val pendingEvictionFlushes = AtomicReference<Set<ManagedDocument>>(emptySet())

    private fun updateActiveLeases() {
        _activeLeases.value = managedDocuments.load().keys
    }

    fun peekDocument(docId: DocId): Document<*, *, *>? = managedDocuments.load()[docId]?.document

    fun peekDocTypeId(docId: DocId): DocTypeId? = managedDocuments.load()[docId]?.docTypeId

    fun leaseCount(docId: DocId): Int = managedDocuments.load()[docId]?.refCount?.load() ?: 0

    fun updateDocTypeId(docId: DocId, docTypeId: DocTypeId) {
        val entry = managedDocuments.load()[docId]
        if (entry != null) {
            entry.docTypeId = docTypeId
            persister.updateDocTypeId(docId, docTypeId)
        }
    }

    fun getOrCreateDocument(
        docId: DocId,
        docTypeId: DocTypeId,
    ): Document<*, *, *> {
        val existing = managedDocuments.load()[docId]
        if (existing != null) {
            return existing.document
        }
        val repId = peerId
        val handler = typeRegistry.handlerFor(docTypeId)
        val doc: Document<*, *, *> = handler.createDocument(repId)
        val managed =
            ManagedDocument(
                docId = docId,
                docTypeId = docTypeId,
                document = doc,
                refCount = AtomicReference(0),
            )
        persister.trackDocument(docId, doc, docTypeId)
        managed.observationJob =
            @Suppress("ForbiddenUnconfinedDispatcher")
            scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                doc.view.drop(1).collect {
                    persister.scheduleDebouncedPersistence(
                        docId,
                        isRemote = persister.isRemoteMergeActive(docId),
                    )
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
            val loaded = handler.loadDocument(store, docId, repId)
            if (loaded != null) {
                @Suppress("UNCHECKED_CAST")
                (handler as DocumentTypeHandler<Document<*, *, *>>).mergeLoadedState(
                    doc,
                    loaded,
                )
                persister.updateLastPersistedLamportClock(docId, doc.lamportClock)
            }
        }
        return doc
    }

    suspend fun acquireLease(docId: DocId, docTypeId: DocTypeId? = null): DocumentLease =
        mutex.withLock {
            acquireLeaseInternal(docId, docTypeId)
        }

    private suspend fun acquireLeaseInternal(docId: DocId, docTypeId: DocTypeId?): DocumentLease {
        val entry = managedDocuments.load()[docId]
        if (entry != null) {
            entry.refCount.update { it + 1 }
            entry.evictionJob?.cancel()
            entry.evictionJob = null
            if (docTypeId != null && docTypeId.value.isNotBlank() && entry.docTypeId != docTypeId) {
                entry.docTypeId = docTypeId
                persister.updateDocTypeId(docId, docTypeId)
                metadataResolver.writeDocTypeId(docId, docTypeId)
            }
            updateActiveLeases()
            return LeaseImpl(entry)
        }

        // Determine effective docTypeId
        val persistedType = metadataResolver.readPersistedDocTypeId(docId)

        val effectiveType =
            docTypeId?.takeIf { it.value.isNotBlank() }
                ?: persistedType
                ?: metadataResolver.resolvePersistedDocTypeIdOrNull(docId)
                ?: DocTypeIds.MarkdownLd

        // Persist metadata if explicitly supplied or already persisted and changed
        if (docTypeId != null && docTypeId.value.isNotBlank() && persistedType != effectiveType) {
            metadataResolver.writeDocTypeId(docId, effectiveType)
        }

        // Load canonical document
        val handler = typeRegistry.handlerFor(effectiveType)
        val doc: Document<*, *, *> =
            handler.loadDocument(store, docId, peerId) ?: handler.createDocument(peerId)

        val managed =
            ManagedDocument(
                docId = docId,
                docTypeId = effectiveType,
                document = doc,
                refCount = AtomicReference(1),
            )
        persister.trackDocument(docId, doc, effectiveType)

        managed.observationJob =
            @Suppress("ForbiddenUnconfinedDispatcher")
            scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                doc.view.drop(1).collect {
                    persister.scheduleDebouncedPersistence(
                        docId,
                        isRemote = persister.isRemoteMergeActive(docId),
                    )
                }
            }

        managedDocuments.update { it + (docId to managed) }
        updateActiveLeases()
        return LeaseImpl(managed)
    }

    private fun releaseLeaseInternal(managed: ManagedDocument) {
        managed.refCount.update { it - 1 }
        val remaining = managed.refCount.load()
        updateActiveLeases()
        if (remaining <= 0) {
            managed.evictionJob?.cancel()
            if (evictionTimeoutMs > 0L) {
                managed.evictionJob =
                    scope.launch(dispatcher) {
                        delay(evictionTimeoutMs)
                        mutex.withLock {
                            if (
                                managed.refCount.load() <= 0 &&
                                    managedDocuments.load()[managed.docId] === managed
                            ) {
                                managed.observationJob?.cancel()
                                pendingEvictionFlushes.update { it + managed }
                                try {
                                    val _ = runSuspendCatching {
                                        persister.flush(managed.docId, force = false)
                                    }
                                } finally {
                                    persister.unregisterDocument(managed.docId, managed.document)
                                    pendingEvictionFlushes.update { it - managed }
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
                pendingEvictionFlushes.update { it + managed }
                scope.launch(dispatcher) {
                    try {
                        val _ = runSuspendCatching {
                            persister.flush(managed.docId, force = false)
                        }
                    } finally {
                        persister.unregisterDocument(managed.docId, managed.document)
                        pendingEvictionFlushes.update { it - managed }
                    }
                }
                managedDocuments.update { it - managed.docId }
                updateActiveLeases()
            }
        }
    }

    suspend fun flushAllActiveDocuments(force: Boolean = true) {
        val active = managedDocuments.load().values.toList()
        for (managed in active) {
            runSuspendCatching {
                persister.flush(managed.docId, force = force)
            }
        }
    }

    suspend fun waitForPendingFlushes() {
        while (pendingEvictionFlushes.load().isNotEmpty()) {
            delay(10)
        }
    }

    suspend fun close(): Unit =
        withContext(NonCancellable) {
            if (!closed.compareAndSet(false, true)) {
                return@withContext
            }
            val docs = managedDocuments.load().values
            for (managed in docs) {
                managed.observationJob?.cancel()
                managed.evictionJob?.cancel()
                managed.document.close()
            }
            scope.cancel()
            managedDocuments.store(emptyMap())
            updateActiveLeases()
        }

    private inner class LeaseImpl(
        private val managed: ManagedDocument,
    ) : DocumentLease {
        private var released = false

        override val isReleased: Boolean
            get() = released

        override val docId: DocId
            get() = managed.docId

        override val docTypeId: DocTypeId
            get() = managed.docTypeId

        override val document: Document<*, *, *>
            get() = managed.document

        override fun release() {
            if (!released) {
                released = true
                releaseLeaseInternal(managed)
            }
        }

        override fun close() {
            release()
        }
    }
}
