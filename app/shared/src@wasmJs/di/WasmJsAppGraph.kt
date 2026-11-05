package io.github.ptitjes.lava.ui.di

import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.identity.KuiltCryptoProviderInitializer
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.ktor.client.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId

@SingleIn(AppScope::class)
@DependencyGraph(AppScope::class)
public interface WasmJsAppGraph : AppGraph {

    @DependencyGraph.Factory
    public fun interface Factory {
        public fun create(
            @Provides store: DurableStore,
            @Provides projectionDriver: SqlDriver?,
            @Provides peerId: String,
            @Provides loom: Loom,
            @Provides dispatcher: CoroutineDispatcher,
        ): WasmJsAppGraph
    }
}

public object WasmJsAppGraphs {
    public fun createDefaultLoom(
        peerId: String,
        httpClient: HttpClient = HttpClient(),
    ): Loom {
        return InMemoryMeshLoom(selfPeerId = PeerId(peerId))
    }

    public fun createDefault(): WasmJsAppGraph = create()

    public fun create(
        store: DurableStore = InMemoryDurableStore(),
        driver: SqlDriver? = null,
        peerId: String = "peer-wasm-1",
        loom: Loom? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    ): WasmJsAppGraph {
        KuiltCryptoProviderInitializer.init()
        val activeLoom = loom ?: createDefaultLoom(peerId)
        val factory = createGraphFactory<WasmJsAppGraph.Factory>()
        val graph = factory.create(
            store = store,
            projectionDriver = driver,
            peerId = peerId,
            loom = activeLoom,
            dispatcher = dispatcher,
        )
        graph.searchRepository
        graph.syncRepository
        graph.syncCoordinator
        graph.projectionPipeline.scope.launch {
            graph.projectionPipeline.catchUp()
        }
        return graph
    }
}

public actual fun getPlatformAppGraph(): AppGraph = WasmJsAppGraphs.create()
