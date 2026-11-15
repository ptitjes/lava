package io.github.ptitjes.lava.core.sync

import io.github.ptitjes.lava.core.document.Document
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.document.DocumentTypeHandler
import io.github.ptitjes.lava.core.document.DocumentTypeRegistry
import io.github.ptitjes.lava.core.document.util.crdt.CausalWatermark
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.tree.TreeStore
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import us.tractat.kuilt.quilter.CutFrontier

/**
 * Shared [EntityBinding] implementation backed by [DocumentStore.withDocument], serving both cold
 * on-disk documents and hot leased documents without upfront hydration.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class DocumentStoreEntityBinding<K>(
    private val key: K,
    private val docId: DocId,
    private val docTypeId: DocTypeId,
    private val documentStore: DocumentStore,
    private val typeRegistry: DocumentTypeRegistry,
    private val summaryCache: AtomicReference<Map<K, EntitySyncSummary>>,
    private val priority: Int = 2,
) : EntityBinding {

    @Suppress("UNCHECKED_CAST")
    private fun handler(): DocumentTypeHandler<Document<*, *, *>> =
        typeRegistry.handlerFor(docTypeId) as DocumentTypeHandler<Document<*, *, *>>

    override fun summary(): EntitySyncSummary =
        summaryCache.load()[key]
            ?: EntitySyncSummary(
                priority = priority,
                watermark = CausalWatermark(),
                stateRoot = 0L,
            )

    override suspend fun encodeFullState(): ByteArray =
        documentStore.withDocument(docId, docTypeId) { lease ->
            val binding = handler().createEntityBinding(lease.document, priority = priority)
            val s = binding.summary()
            updateCache(s)
            binding.encodeFullState()
        }

    override suspend fun encodeSliceSince(watermark: CausalWatermark): ByteArray? =
        documentStore.withDocument(docId, docTypeId) { lease ->
            handler()
                .createEntityBinding(lease.document, priority = priority)
                .encodeSliceSince(watermark)
        }

    override suspend fun decodeAndMerge(bytes: ByteArray): MergeOutcome =
        documentStore.withDocument(docId, docTypeId) { lease ->
            val outcome =
                handler()
                    .createEntityBinding(lease.document, priority = priority)
                    .decodeAndMerge(bytes)
            updateCache(outcome.summary)
            outcome
        }

    override suspend fun compact(cut: CutFrontier): ByteArray? =
        documentStore.withDocument(docId, docTypeId) { lease ->
            handler().createEntityBinding(lease.document, priority = priority).compact(cut)
        }

    override fun close() {}

    private fun updateCache(summary: EntitySyncSummary) {
        while (true) {
            val current = summaryCache.load()
            val updated = current + (key to summary)
            if (summaryCache.compareAndSet(current, updated)) break
        }
    }
}

/**
 * [KeyedEntityProvider] for [UserSyncKey] serving `Doc` keys from [DocumentStore] and [TreeStore].
 */
@OptIn(ExperimentalAtomicApi::class)
public class UserSyncEntityProvider(
    private val documentStore: DocumentStore,
    private val treeStore: TreeStore,
    private val typeRegistry: DocumentTypeRegistry = DocumentTypeRegistry.INSTANCE,
) : KeyedEntityProvider<UserSyncKey> {

    private val summaryCache = AtomicReference<Map<UserSyncKey, EntitySyncSummary>>(emptyMap())
    private val refreshMutex = Mutex()

    public suspend fun refreshSummaries() {
        refreshMutex.withLock {
            val docSummaries = documentStore.listSyncSummaries()
            val roots = treeStore.roots.value
            val map = LinkedHashMap<UserSyncKey, EntitySyncSummary>()
            for (root in roots) {
                val docIds = treeStore.docIdsForRoot(root.rootId)
                for (docId in docIds) {
                    val docSummary = docSummaries[docId] ?: continue
                    val key =
                        UserSyncKey.Root.Doc(
                            rootId = root.rootId,
                            docId = docId,
                            docTypeId = docSummary.docTypeId,
                        )
                    map[key] =
                        EntitySyncSummary(
                            priority = 2,
                            watermark = docSummary.watermark,
                            stateRoot = docSummary.stateRoot,
                        )
                }
            }
            summaryCache.store(map)
        }
    }

    override fun listSummaries(): Map<UserSyncKey, EntitySyncSummary> = summaryCache.load()

    override suspend fun openBinding(key: UserSyncKey): EntityBinding? =
        when (key) {
            is UserSyncKey.Root.Doc ->
                DocumentStoreEntityBinding(
                    key = key,
                    docId = key.docId,
                    docTypeId = key.docTypeId,
                    documentStore = documentStore,
                    typeRegistry = typeRegistry,
                    summaryCache = summaryCache,
                )
            else -> null
        }
}

/** [KeyedEntityProvider] for [RootSyncKey] serving `Doc` keys for a single [rootId]. */
@OptIn(ExperimentalAtomicApi::class)
public class RootSyncEntityProvider(
    private val rootId: RootId,
    private val documentStore: DocumentStore,
    private val treeStore: TreeStore,
    private val typeRegistry: DocumentTypeRegistry = DocumentTypeRegistry.INSTANCE,
) : KeyedEntityProvider<RootSyncKey> {

    private val summaryCache = AtomicReference<Map<RootSyncKey, EntitySyncSummary>>(emptyMap())
    private val refreshMutex = Mutex()

    public suspend fun refreshSummaries() {
        refreshMutex.withLock {
            val docSummaries = documentStore.listSyncSummaries()
            val docIds = treeStore.docIdsForRoot(rootId)
            val map = LinkedHashMap<RootSyncKey, EntitySyncSummary>()
            for (docId in docIds) {
                val docSummary = docSummaries[docId] ?: continue
                val key = RootSyncKey.Doc(docId = docId, docTypeId = docSummary.docTypeId)
                map[key] =
                    EntitySyncSummary(
                        priority = 2,
                        watermark = docSummary.watermark,
                        stateRoot = docSummary.stateRoot,
                    )
            }
            summaryCache.store(map)
        }
    }

    override fun listSummaries(): Map<RootSyncKey, EntitySyncSummary> = summaryCache.load()

    override suspend fun openBinding(key: RootSyncKey): EntityBinding? =
        when (key) {
            is RootSyncKey.Doc ->
                DocumentStoreEntityBinding(
                    key = key,
                    docId = key.docId,
                    docTypeId = key.docTypeId,
                    documentStore = documentStore,
                    typeRegistry = typeRegistry,
                    summaryCache = summaryCache,
                )
            else -> null
        }
}
