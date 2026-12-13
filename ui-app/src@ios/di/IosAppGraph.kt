package io.github.ptitjes.lava.ui.di

import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.foundation.storage.DurableStore
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.core.foundation.storage.SqliteDurableStore
import io.github.ptitjes.lava.core.foundation.storage.asKuiltDurableStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.net.NwPlatformLoom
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
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.identity.platform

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
        database: LavaDatabase? = null,
        loom: Loom? = null,
        deviceKeyStore: DeviceKeyStore? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): Pair<CoreGraph, AppGraph> {
        val dirPath = Path(dataDir)
        SystemFileSystem.createDirectories(dirPath)
        val dbPath = Path(dirPath, "lava.db")
        val activeDatabase = database ?: runBlocking { LavaDatabase.open(dbPath.toString()) }

        val store: DurableStore = SqliteDurableStore(activeDatabase)
        val peerId = runBlocking {
            IdentityStore.getPersistedPeerId(store)
        } ?: "peer-${kotlin.random.Random.nextInt(100000, 999999)}"
        val activeLoom = loom ?: createDefaultLoom(peerId)
        val activeDeviceKeyStore = deviceKeyStore ?: DeviceKeyStore.platform("io.github.ptitjes.lava")

        val revocationList = runBlocking { RevocationList.open(store.asKuiltDurableStore()) }
        val coreGraph = createGraphFactory<CoreGraph.Factory>().create(
            store = store,
            database = activeDatabase,
            peerId = peerId,
            loom = activeLoom,
            deviceKeyStore = activeDeviceKeyStore,
            revocationList = revocationList,
            dispatcher = dispatcher,
        )
        val appGraph =
            createGraphFactory<AppGraph.Factory>()
                .create(coreGraph = coreGraph)
        return coreGraph to appGraph
    }

    public fun createInMemory(
        peerId: String = "peer-ios-1",
        store: DurableStore = InMemoryDurableStore(),
        database: LavaDatabase? = null,
        loom: Loom = InMemoryMeshLoom(selfPeerId = PeerId(peerId)),
        deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): Pair<CoreGraph, AppGraph> {
        val activeDatabase = database ?: runBlocking { LavaDatabase.open(LavaDatabase.IN_MEMORY_PATH) }
        val coreGraph = createGraphFactory<CoreGraph.Factory>().create(
            store = store,
            database = activeDatabase,
            peerId = peerId,
            loom = loom,
            deviceKeyStore = deviceKeyStore,
            dispatcher = dispatcher,
        )
        val appGraph =
            createGraphFactory<AppGraph.Factory>()
                .create(coreGraph = coreGraph)
        return coreGraph to appGraph
    }
}
