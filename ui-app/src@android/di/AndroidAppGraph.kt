package io.github.ptitjes.lava.ui.di

import android.content.Context
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.foundation.storage.DurableStore
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.core.foundation.storage.SqliteDurableStore
import io.github.ptitjes.lava.core.foundation.storage.asKuiltDurableStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.runtime.CoreGraph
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

    public fun createForFilesDir(
        filesDir: String,
        context: Context? = null,
        deviceKeyStore: DeviceKeyStore? = null,
    ): Pair<CoreGraph, AppGraph> =
        create(
            context = context,
            filesDir = filesDir,
            deviceKeyStore = deviceKeyStore,
        )

    public fun create(
        context: Context? = null,
        filesDir: String = context?.filesDir?.absolutePath ?: "lava-android",
        database: LavaDatabase? = null,
        loom: Loom? = null,
        deviceKeyStore: DeviceKeyStore? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): Pair<CoreGraph, AppGraph> {
        val dirPath = Path(filesDir)
        SystemFileSystem.createDirectories(dirPath)
        val dbPath = Path(dirPath, "lava.db")
        val activeDatabase = database ?: runBlocking { LavaDatabase.open(dbPath.toString()) }

        val store: DurableStore = SqliteDurableStore(activeDatabase)
        val peerId =
            runBlocking {
                IdentityStore.getPersistedPeerId(store)
            } ?: "peer-${java.util.UUID.randomUUID().toString().take(8)}"
        val activeLoom = loom ?: createDefaultLoom(peerId)
        val activeDeviceKeyStore =
            deviceKeyStore
                ?: if (context != null) {
                    DeviceKeyStore.platform("io.github.ptitjes.lava", context)
                } else {
                    InMemoryDeviceKeyStore()
                }

        val revocationList = runBlocking { RevocationList.open(store.asKuiltDurableStore()) }
        val coreGraph =
            createGraphFactory<CoreGraph.Factory>()
                .create(
                    store = store,
                    database = activeDatabase,
                    peerId = peerId,
                    loom = activeLoom,
                    deviceKeyStore = activeDeviceKeyStore,
                    revocationList = revocationList,
                    dispatcher = dispatcher,
                )
        val appGraph = createGraphFactory<AppGraph.Factory>().create(coreGraph = coreGraph)
        return coreGraph to appGraph
    }

    public fun createInMemoryDefault(): Pair<CoreGraph, AppGraph> = createInMemory()

    public fun createInMemory(
        peerId: String = "peer-android-1",
        store: DurableStore = InMemoryDurableStore(),
        database: LavaDatabase? = null,
        loom: Loom = InMemoryMeshLoom(selfPeerId = PeerId(peerId)),
        deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): Pair<CoreGraph, AppGraph> {
        val activeDatabase =
            database ?: runBlocking { LavaDatabase.open(LavaDatabase.IN_MEMORY_PATH) }
        val coreGraph =
            createGraphFactory<CoreGraph.Factory>()
                .create(
                    store = store,
                    database = activeDatabase,
                    peerId = peerId,
                    loom = loom,
                    deviceKeyStore = deviceKeyStore,
                    dispatcher = dispatcher,
                )
        val appGraph = createGraphFactory<AppGraph.Factory>().create(coreGraph = coreGraph)
        return coreGraph to appGraph
    }
}
