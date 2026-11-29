package io.github.ptitjes.lava.ui.di

import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.foundation.storage.DurableStore
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.core.foundation.storage.SqliteDurableStore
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
        database: LavaDatabase? = null,
        loom: Loom? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): Pair<CoreGraph, AppGraph> {
        val dirPath = Path(filesDir)
        SystemFileSystem.createDirectories(dirPath)
        val dbPath = Path(dirPath, "lava.db")
        val activeDatabase = database ?: runBlocking { LavaDatabase.open(dbPath.toString()) }

        val store: DurableStore =
            if (driver != null) SqliteDurableStore(driver) else InMemoryDurableStore()
        val peerId = runBlocking {
            IdentityStore.getPersistedPeerId(store)
        } ?: "peer-${java.util.UUID.randomUUID().toString().take(8)}"
        val activeLoom = loom ?: createDefaultLoom(peerId)

        val coreGraph = createGraphFactory<CoreGraph.Factory>().create(
            store = store,
            projectionDriver = driver,
            database = activeDatabase,
            peerId = peerId,
            loom = activeLoom,
            dispatcher = dispatcher,
        )
        val appGraph =
            createGraphFactory<AppGraph.Factory>()
                .create(coreGraph = coreGraph)
        return coreGraph to appGraph
    }

    public fun createInMemoryDefault(): Pair<CoreGraph, AppGraph> = createInMemory()

    public fun createInMemory(
        peerId: String = "peer-android-1",
        store: DurableStore = InMemoryDurableStore(),
        driver: SqlDriver? = null,
        database: LavaDatabase? = null,
        loom: Loom = InMemoryMeshLoom(selfPeerId = PeerId(peerId)),
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): Pair<CoreGraph, AppGraph> {
        val activeDatabase = database ?: runBlocking { LavaDatabase.open(LavaDatabase.IN_MEMORY_PATH) }
        val coreGraph = createGraphFactory<CoreGraph.Factory>().create(
            store = store,
            projectionDriver = driver,
            database = activeDatabase,
            peerId = peerId,
            loom = loom,
            dispatcher = dispatcher,
        )
        val appGraph =
            createGraphFactory<AppGraph.Factory>()
                .create(coreGraph = coreGraph)
        return coreGraph to appGraph
    }
}
