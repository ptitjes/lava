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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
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
            @Provides dispatcher: CoroutineDispatcher,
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
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): IosAppGraph {
        val storePath = Path(dataDir, "store")
        val store = FileSystemDurableStore(storePath, SystemFileSystem, ioDispatcher = Dispatchers.IO)
        val storedIdentity = LavaIdentityRepository.bootstrapSync(storePath, SystemFileSystem)
        val peerId = storedIdentity.peerId
        val activeLoom = loom ?: createDefaultLoom(peerId)
        driver?.let { TreeProjection.createTables(it) }

        val factory = createGraphFactory<IosAppGraph.Factory>()
        val graph = factory.create(
            store = store,
            projectionDriver = driver,
            peerId = peerId,
            loom = activeLoom,
            dispatcher = dispatcher,
        )
        graph.searchRepository
        graph.syncRepository
        graph.projectionPipeline.scope.launch {
            graph.projectionPipeline.catchUp()
        }
        return graph
    }

    public fun createInMemory(
        peerId: String = "peer-ios-1",
        store: DurableStore = InMemoryDurableStore(),
        driver: SqlDriver? = null,
        loom: Loom = InMemoryMeshLoom(selfPeerId = PeerId(peerId)),
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): IosAppGraph {
        val factory = createGraphFactory<IosAppGraph.Factory>()
        val graph = factory.create(
            store = store,
            projectionDriver = driver,
            peerId = peerId,
            loom = loom,
            dispatcher = dispatcher,
        )
        graph.searchRepository
        graph.syncRepository
        graph.projectionPipeline.scope.launch {
            graph.projectionPipeline.catchUp()
        }
        return graph
    }
}

public actual fun getPlatformAppGraph(): AppGraph = IosAppGraphs.createInMemory()
