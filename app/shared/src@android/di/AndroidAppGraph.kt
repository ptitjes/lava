package io.github.ptitjes.lava.ui.di

import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.di.CoreGraph
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.FileSystemDurableStore
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.ui.workbench.InMemoryWorkbenchGeometryStorage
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

    public fun createForFilesDir(filesDir: String): Pair<CoreGraph, AppGraph> = create(filesDir = filesDir)

    public fun create(
        filesDir: String = "lava-android",
        driver: SqlDriver? = null,
        loom: Loom? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): Pair<CoreGraph, AppGraph> {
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
        val appGraph =
            createGraphFactory<AppGraph.Factory>()
                .create(
                    coreGraph = coreGraph,
                    workbenchGeometryStorage = InMemoryWorkbenchGeometryStorage(),
                )
        return coreGraph to appGraph
    }

    public fun createInMemoryDefault(): Pair<CoreGraph, AppGraph> = createInMemory()

    public fun createInMemory(
        peerId: String = "peer-android-1",
        store: DurableStore = InMemoryDurableStore(),
        driver: SqlDriver? = null,
        loom: Loom = InMemoryMeshLoom(selfPeerId = PeerId(peerId)),
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): Pair<CoreGraph, AppGraph> {
        val coreGraph = createGraphFactory<CoreGraph.Factory>().create(
            store = store,
            projectionDriver = driver,
            peerId = peerId,
            loom = loom,
            dispatcher = dispatcher,
        )
        val appGraph =
            createGraphFactory<AppGraph.Factory>()
                .create(
                    coreGraph = coreGraph,
                    workbenchGeometryStorage = InMemoryWorkbenchGeometryStorage(),
                )
        return coreGraph to appGraph
    }
}
