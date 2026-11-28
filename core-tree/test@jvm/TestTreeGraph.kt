package io.github.ptitjes.lava.core.tree

import app.cash.sqldelight.db.SqlDriver
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.document.DocumentTypeRegistry
import io.github.ptitjes.lava.core.document.LavaDocumentStore
import io.github.ptitjes.lava.core.foundation.di.CoreLifecycle
import io.github.ptitjes.lava.core.foundation.storage.DurableStore
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.foundation.util.defaultSqliteDispatcher
import io.github.ptitjes.lava.core.tree.projection.LavaSearchQueryService
import io.github.ptitjes.lava.core.tree.projection.SearchQueryService
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import us.tractat.kuilt.crdt.ReplicaId

public class TestTreeGraph(
    public val store: DurableStore,
    public val treeStore: TreeStore,
    public val documentStore: DocumentStore,
    public val projectionPipeline: ProjectionPipeline,
    public val projectionService: ProjectionService,
    public val searchQueryService: SearchQueryService,
    public val lifecycle: CoreLifecycle,
) : AutoCloseable {
    override fun close() {
        searchQueryService.close()
        projectionPipeline.close()
        treeStore.close()
        store.close()
    }
}

public fun createTestTreeGraph(
    store: DurableStore = InMemoryDurableStore(),
    projectionDriver: SqlDriver? = null,
    peerId: String = "peer-default",
    userId: String = "local-user",
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    sqliteDispatcher: CoroutineDispatcher = defaultSqliteDispatcher,
    autoStart: Boolean = true,
): TestTreeGraph {
    val replicaId = ReplicaId(peerId)
    val lifecycle = CoreLifecycle()
    val treeStore = LavaTreeStore(store = store, peerId = replicaId, dispatcher = dispatcher)
    val documentStore =
        LavaDocumentStore(
            store = store,
            peerId = replicaId,
            dispatcher = dispatcher,
            evictionTimeoutMs = 0L,
            debounceTimeoutMs = 0L,
        )
    val typeRegistry = DocumentTypeRegistry.INSTANCE
    val pipeline =
        ProjectionPipeline(
            store = store,
            treeStore = treeStore,
            documentStore = documentStore,
            projectionDriver = projectionDriver,
            peerId = replicaId,
            userId = userId,
            typeRegistry = typeRegistry,
            dispatcher = dispatcher,
            sqliteDispatcher = sqliteDispatcher,
            lifecycle = lifecycle,
        )
    val searchService =
        LavaSearchQueryService(
            projectionPipeline = pipeline,
            peerId = peerId,
            dispatcher = dispatcher,
            lifecycle = lifecycle,
        )
    if (autoStart) {
        pipeline.scope.launch { pipeline.catchUp() }
    }
    return TestTreeGraph(
        store = store,
        treeStore = treeStore,
        documentStore = documentStore,
        projectionPipeline = pipeline,
        projectionService = pipeline,
        searchQueryService = searchService,
        lifecycle = lifecycle,
    )
}
