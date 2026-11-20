package io.github.ptitjes.lava.ui.di

import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Includes
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.di.CoreGraph
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.ktor.client.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId

@SingleIn(AppScope::class)
@DependencyGraph(AppScope::class)
public interface WasmJsAppGraph : AppGraph {

    @DependencyGraph.Factory
    public fun interface Factory {
        public fun create(
            @Includes coreGraph: CoreGraph,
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
        val activeLoom = loom ?: createDefaultLoom(peerId)
        val coreGraph = createGraphFactory<CoreGraph.Factory>().create(
            store = store,
            projectionDriver = driver,
            peerId = peerId,
            loom = activeLoom,
            dispatcher = dispatcher,
        )
        val graph = createGraphFactory<WasmJsAppGraph.Factory>().create(coreGraph = coreGraph)
        coreGraph.start()
        return graph
    }
}

public actual fun getPlatformAppGraph(): AppGraph = WasmJsAppGraphs.create()
