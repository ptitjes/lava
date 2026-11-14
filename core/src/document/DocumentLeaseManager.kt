package io.github.ptitjes.lava.core.document

import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.repository.toDocTypeId
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlin.jvm.JvmName
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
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
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Internal lifecycle manager encapsulating canonical in-memory [Document] caching,
 * reference-counted [DocumentLease] acquisition and release, [activeLeases] state tracking,
 * 30-second eviction grace period handling, and shutdown flushing in coordination with
 * [DocumentPersister].
 */
@OptIn(ExperimentalAtomicApi::class)
internal class DocumentLeaseManager(
    private val store: DurableStore,
    private val metadataResolver: DocumentMetadataAndOfflineResolver,
    private val persister: DocumentPersister,
    private val peerId: String = "peer-default",
    private val evictionTimeoutMs: Long = LavaDocumentStore.DEFAULT_EVICTION_TIMEOUT_MS,
    private val typeRegistry: DocumentTypeRegistry = DocumentTypeRegistry.INSTANCE,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {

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

    @JvmName("peekDocumentByString")
    fun peekDocument(docId: String): Document<*, *, *>? = peekDocument(docId.toDocId())

    fun peekDocTypeId(docId: DocId): DocTypeId? = managedDocuments.load()[docId]?.docTypeId

    @JvmName("peekDocTypeIdByString")
    fun peekDocTypeId(docId: String): String? = peekDocTypeId(docId.toDocId())?.value

    fun leaseCount(docId: DocId): Int = managedDocuments.load()[docId]?.refCount?.load() ?: 0

    @JvmName("leaseCountByString") fun leaseCount(docId: String): Int = leaseCount(docId.toDocId())

    fun updateDocTypeId(docId: DocId, docTypeId: DocTypeId) {
        val entry = managedDocuments.load()[docId]
        if (entry != null) {
            entry.docTypeId = docTypeId
            persister.updateDocTypeId(docId, docTypeId)
        }
    }

    @JvmName("updateDocTypeIdByString")
    fun updateDocTypeId(docId: String, docTypeId: String) =
        updateDocTypeId(docId.toDocId(), docTypeId.toDocTypeId())

    fun getOrCreateDocument(
        docId: DocId,
        docTypeId: DocTypeId,
    ): Document<*, *, *> {
        val existing = managedDocuments.load()[docId]
        if (existing != null) {
            return existing.document
        }
        val repId = ReplicaId(peerId)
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
            scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                doc.view.collect {
                    persister.scheduleDebouncedPersistence(docId, isRemote = false)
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

    @JvmName("getOrCreateDocumentByString")
    fun getOrCreateDocument(docId: String, docTypeId: String): Document<*, *, *> =
        getOrCreateDocument(docId.toDocId(), docTypeId.toDocTypeId())

    suspend fun acquireLease(docId: DocId, docTypeId: DocTypeId? = null): DocumentLease =
        mutex.withLock {
            acquireLeaseInternal(docId, docTypeId)
        }

    @JvmName("acquireLeaseByString")
    suspend fun acquireLease(docId: String, docTypeId: String? = null): DocumentLease =
        acquireLease(docId.toDocId(), docTypeId?.toDocTypeId())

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
            handler.loadDocument(store, docId, ReplicaId(peerId))
                ?: handler.createDocument(ReplicaId(peerId))

        val managed =
            ManagedDocument(
                docId = docId,
                docTypeId = effectiveType,
                document = doc,
                refCount = AtomicReference(1),
            )
        persister.trackDocument(docId, doc, effectiveType)

        managed.observationJob =
            scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                doc.view.collect {
                    persister.scheduleDebouncedPersistence(docId, isRemote = false)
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
                pendingEvictionFlushes.update { it + managed }
                scope.launch(dispatcher) {
                    try {
                        val _ = runSuspendCatching {
                            persister.flush(managed.docId, force = true)
                        }
                    } finally {
                        pendingEvictionFlushes.update { it - managed }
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
                                val _ = runSuspendCatching {
                                    persister.flush(managed.docId, force = true)
                                }
                                persister.unregisterDocument(managed.docId)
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
                            persister.flush(managed.docId, force = true)
                        }
                    } finally {
                        persister.unregisterDocument(managed.docId)
                        pendingEvictionFlushes.update { it - managed }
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

        override val docId: DocId
            get() = managed.docId

        override val docTypeId: DocTypeId
            get() = managed.docTypeId

        override val document: Document<*, *, *>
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

    override fun close() {
        val toFlush = (managedDocuments.load().values + pendingEvictionFlushes.load()).distinct()
        for (managed in toFlush) {
            managed.document.flushActiveGroup()
            managed.observationJob?.cancel()
            managed.evictionJob?.cancel()
        }
        scope.cancel()
        managedDocuments.store(emptyMap())
        pendingEvictionFlushes.store(emptySet())
        updateActiveLeases()
    }
}
