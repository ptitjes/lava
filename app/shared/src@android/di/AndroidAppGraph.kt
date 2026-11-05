package io.github.ptitjes.lava.ui.di

import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.FileSystemDurableStore
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.ktor.client.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.PlyId
import us.tractat.kuilt.core.composite.CompositeLoom
import us.tractat.kuilt.nearby.NearbyLoom

@SingleIn(AppScope::class)
@DependencyGraph(AppScope::class)
public interface AndroidAppGraph : AppGraph {

    @DependencyGraph.Factory
    public fun interface Factory {
        public fun create(
            @Provides store: DurableStore,
            @Provides projectionDriver: SqlDriver?,
            @Provides peerId: String,
            @Provides loom: Loom,
            @Provides dispatcher: CoroutineDispatcher,
        ): AndroidAppGraph
    }
}

public object AndroidAppGraphs {
    public fun createDefaultLoom(
        peerId: String,
        nearbyLoom: NearbyLoom? = null,
        httpClient: HttpClient = HttpClient(),
    ): Loom {
        val selfPeerId = PeerId(peerId)
        val plies = mutableListOf<Pair<PlyId, Loom>>()
        if (nearbyLoom != null) {
            plies.add(PlyId("nearby") to nearbyLoom)
        }
        return if (plies.isNotEmpty()) {
            CompositeLoom(plies)
        } else {
            InMemoryMeshLoom(selfPeerId)
        }
    }

    public fun createForFilesDir(filesDir: String): AndroidAppGraph = create(filesDir = filesDir)

    public fun create(
        filesDir: String = "lava-android",
        driver: SqlDriver? = null,
        loom: Loom? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): AndroidAppGraph {
        val storePath = Path(filesDir, "store")
        val store = FileSystemDurableStore(storePath, SystemFileSystem, ioDispatcher = Dispatchers.IO)
        val storedIdentity = LavaIdentityRepository.bootstrapSync(storePath, SystemFileSystem)
        val peerId = storedIdentity.peerId
        val activeLoom = loom ?: createDefaultLoom(peerId)

        val factory = createGraphFactory<AndroidAppGraph.Factory>()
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

    public fun createInMemoryDefault(): AndroidAppGraph = createInMemory()

    public fun createInMemory(
        peerId: String = "peer-android-1",
        store: DurableStore = InMemoryDurableStore(),
        driver: SqlDriver? = null,
        loom: Loom = InMemoryMeshLoom(selfPeerId = PeerId(peerId)),
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): AndroidAppGraph {
        val factory = createGraphFactory<AndroidAppGraph.Factory>()
        val graph = factory.create(
            store = store,
            projectionDriver = driver,
            peerId = peerId,
            loom = loom,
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

public actual fun getPlatformAppGraph(): AppGraph = AndroidAppGraphs.createInMemory()
