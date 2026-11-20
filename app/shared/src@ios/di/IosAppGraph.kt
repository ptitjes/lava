package io.github.ptitjes.lava.ui.di

import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Includes
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.di.CoreGraph
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.FileSystemDurableStore
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.net.NwPlatformLoom
import io.ktor.client.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.PlyId
import us.tractat.kuilt.core.composite.CompositeLoom

@SingleIn(AppScope::class)
@DependencyGraph(AppScope::class)
public interface IosAppGraph : AppGraph {

    @DependencyGraph.Factory
    public fun interface Factory {
        public fun create(
            @Includes coreGraph: CoreGraph,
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
        val storedIdentity = runBlocking { IdentityStore.bootstrapSync(storePath, SystemFileSystem) }
        val peerId = storedIdentity.peerId
        val activeLoom = loom ?: createDefaultLoom(peerId)

        val coreGraph = createGraphFactory<CoreGraph.Factory>().create(
            store = store,
            projectionDriver = driver,
            peerId = peerId,
            loom = activeLoom,
            dispatcher = dispatcher,
        )
        val graph = createGraphFactory<IosAppGraph.Factory>().create(coreGraph = coreGraph)
        coreGraph.start()
        return graph
    }

    public fun createInMemory(
        peerId: String = "peer-ios-1",
        store: DurableStore = InMemoryDurableStore(),
        driver: SqlDriver? = null,
        loom: Loom = InMemoryMeshLoom(selfPeerId = PeerId(peerId)),
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): IosAppGraph {
        val coreGraph = createGraphFactory<CoreGraph.Factory>().create(
            store = store,
            projectionDriver = driver,
            peerId = peerId,
            loom = loom,
            dispatcher = dispatcher,
        )
        val graph = createGraphFactory<IosAppGraph.Factory>().create(coreGraph = coreGraph)
        coreGraph.start()
        return graph
    }
}

public actual fun getPlatformAppGraph(): AppGraph = IosAppGraphs.createInMemory()
