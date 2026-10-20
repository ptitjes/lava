package io.github.ptitjes.lava.di

import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.TreeProjection
import us.tractat.kuilt.core.InMemoryLoom
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.ext.tree.DurableStore
import us.tractat.kuilt.ext.tree.InMemoryDurableStore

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
        ): WasmJsAppGraph
    }
}

public object WasmJsAppGraphs {
    public fun create(
        store: DurableStore = InMemoryDurableStore(),
        driver: SqlDriver? = null,
        peerId: String = "peer-wasm-1",
        loom: Loom = InMemoryLoom(),
    ): WasmJsAppGraph {
        driver?.let { TreeProjection.createTables(it) }
        val factory = createGraphFactory<WasmJsAppGraph.Factory>()
        val graph = factory.create(
            store = store,
            projectionDriver = driver,
            peerId = peerId,
            loom = loom,
        )
        return graph
    }
}

public actual fun getPlatformAppGraph(): AppGraph = WasmJsAppGraphs.create()
