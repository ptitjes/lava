package io.github.ptitjes.lava.ui.di

import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.TreeProjection
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import io.github.ptitjes.lava.net.NwPlatformLoom
import io.github.ptitjes.lava.ui.di.AppGraph
import io.ktor.client.HttpClient
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.PlyId
import us.tractat.kuilt.core.composite.CompositeLoom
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
    public fun createDefaultLoom(
        peerId: String,
        httpClient: HttpClient = HttpClient(),
    ): Loom {
        val selfPeerId = PeerId(peerId)
        val plies = listOf(
            PlyId("nw") to NwPlatformLoom(selfPeerId = selfPeerId),
        )
        return CompositeLoom(plies)
    }

    public fun create(
        dataDir: String = "lava-ios",
        driver: SqlDriver? = null,
        loom: Loom? = null,
    ): IosAppGraph {
        val store = FileSystemDurableStore(Path(dataDir, "store"), SystemFileSystem)
        val identityRepo = LavaIdentityRepository(store)
        val peerId = runBlocking { identityRepo.getPeerId() }
        val activeLoom = loom ?: createDefaultLoom(peerId)
        driver?.let { TreeProjection.createTables(it) }

        val factory = createGraphFactory<IosAppGraph.Factory>()
        val graph = factory.create(
            store = store,
            projectionDriver = driver,
            peerId = peerId,
            loom = activeLoom,
        )
        graph.searchRepository
        graph.syncRepository
        runBlocking {
            graph.projectionPipeline.catchUp()
        }
        return graph
    }

    public fun createInMemory(
        peerId: String = "peer-ios-1",
        store: DurableStore = InMemoryDurableStore(),
        driver: SqlDriver? = null,
        loom: Loom = InMemoryMeshLoom(selfPeerId = PeerId(peerId)),
    ): IosAppGraph {
        val factory = createGraphFactory<IosAppGraph.Factory>()
        val graph = factory.create(
            store = store,
            projectionDriver = driver,
            peerId = peerId,
            loom = loom,
        )
        graph.searchRepository
        graph.syncRepository
        runBlocking {
            graph.projectionPipeline.catchUp()
        }
        return graph
    }
}

public actual fun getPlatformAppGraph(): AppGraph = IosAppGraphs.createInMemory()
