package io.github.ptitjes.lava.ui.di

import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.TreeProjection
import io.github.ptitjes.lava.core.net.DynamicCompositeLoom
import io.github.ptitjes.lava.ui.di.AppGraph
import io.ktor.client.HttpClient
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.PlyId
import us.tractat.kuilt.ext.tree.DurableStore
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import us.tractat.kuilt.websocket.KtorClientLoom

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
    public fun createDefaultLoom(
        peerId: String,
        httpClient: HttpClient = HttpClient(),
    ): Loom {
        val plies = listOf(
            PlyId("ws") to KtorClientLoom(httpClient = httpClient, selfPeerId = PeerId(peerId)),
        )
        return DynamicCompositeLoom(plies)
    }

    public fun create(
        store: DurableStore = InMemoryDurableStore(),
        driver: SqlDriver? = null,
        peerId: String = "peer-wasm-1",
        loom: Loom? = null,
    ): WasmJsAppGraph {
        driver?.let { TreeProjection.createTables(it) }
        val activeLoom = loom ?: createDefaultLoom(peerId)
        val factory = createGraphFactory<WasmJsAppGraph.Factory>()
        val graph = factory.create(
            store = store,
            projectionDriver = driver,
            peerId = peerId,
            loom = activeLoom,
        )
        return graph
    }
}

public actual fun getPlatformAppGraph(): AppGraph = WasmJsAppGraphs.create()
