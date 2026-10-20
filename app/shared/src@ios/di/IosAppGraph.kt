package io.github.ptitjes.lava.di

import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.TreeProjection
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import us.tractat.kuilt.core.InMemoryLoom
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.ext.tree.DurableStore
import us.tractat.kuilt.ext.tree.FileSystemDurableStore
import us.tractat.kuilt.ext.tree.InMemoryDurableStore

@SingleIn(AppScope::class)
@DependencyGraph(AppScope::class)
public interface IosAppGraph : AppGraph {

    @DependencyGraph.Factory
    public fun interface Factory {
        public fun create(
            @Provides store: DurableStore,
            @Provides projectionDriver: SqlDriver?,
            @Provides peerId: String,
            @Provides loom: Loom,
        ): IosAppGraph
    }
}

public object IosAppGraphs {
    public fun create(
        dataDir: String = "lava-ios",
        driver: SqlDriver? = null,
        loom: Loom? = null,
    ): IosAppGraph {
        val store = FileSystemDurableStore(Path(dataDir, "store"), SystemFileSystem)
        val identityRepo = LavaIdentityRepository(store)
        val peerId = runBlocking { identityRepo.getPeerId() }
        val activeLoom = loom ?: InMemoryLoom()
        driver?.let { TreeProjection.createTables(it) }

        val factory = createGraphFactory<IosAppGraph.Factory>()
        val graph = factory.create(
            store = store,
            projectionDriver = driver,
            peerId = peerId,
            loom = activeLoom,
        )
        runBlocking {
            graph.engine.projectionManager?.catchUp()
        }
        return graph
    }

    public fun createInMemory(
        peerId: String = "peer-ios-1",
        store: DurableStore = InMemoryDurableStore(),
        driver: SqlDriver? = null,
        loom: Loom = InMemoryLoom(),
    ): IosAppGraph {
        val factory = createGraphFactory<IosAppGraph.Factory>()
        val graph = factory.create(
            store = store,
            projectionDriver = driver,
            peerId = peerId,
            loom = loom,
        )
        runBlocking {
            graph.engine.projectionManager?.catchUp()
        }
        return graph
    }
}

public actual fun getPlatformAppGraph(): AppGraph = IosAppGraphs.createInMemory()
