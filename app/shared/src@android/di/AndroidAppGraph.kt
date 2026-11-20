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
import io.ktor.client.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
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
            @Includes coreGraph: CoreGraph,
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
        val storedIdentity = runBlocking { IdentityStore.bootstrapSync(storePath, SystemFileSystem) }
        val peerId = storedIdentity.peerId.value
        val activeLoom = loom ?: createDefaultLoom(peerId)

        val coreGraph = createGraphFactory<CoreGraph.Factory>().create(
            store = store,
            projectionDriver = driver,
            peerId = peerId,
            loom = activeLoom,
            dispatcher = dispatcher,
        )
        val graph = createGraphFactory<AndroidAppGraph.Factory>().create(coreGraph = coreGraph)
        coreGraph.start()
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
        val coreGraph = createGraphFactory<CoreGraph.Factory>().create(
            store = store,
            projectionDriver = driver,
            peerId = peerId,
            loom = loom,
            dispatcher = dispatcher,
        )
        val graph = createGraphFactory<AndroidAppGraph.Factory>().create(coreGraph = coreGraph)
        coreGraph.start()
        return graph
    }
}

public actual fun getPlatformAppGraph(): AppGraph = AndroidAppGraphs.createInMemory()
