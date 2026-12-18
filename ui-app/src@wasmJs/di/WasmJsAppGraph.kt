package io.github.ptitjes.lava.ui.di

import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.core.foundation.storage.PrefixedDurableStore
import io.github.ptitjes.lava.core.foundation.storage.SqliteDurableStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.ktor.client.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.identity.platform
import us.tractat.kuilt.store.DurableStore
import us.tractat.kuilt.store.InMemoryDurableStore

public object WasmJsAppGraphs {
    public fun createDefaultLoom(
        peerId: String,
        httpClient: HttpClient = HttpClient(),
    ): Loom {
        return InMemoryMeshLoom(selfPeerId = PeerId(peerId))
    }

    public suspend fun createDefault(): Pair<CoreGraph, AppGraph> = create()

    public suspend fun create(
        dbName: String = "lava.db",
        store: DurableStore? = null,
        database: LavaDatabase? = null,
        peerId: String? = null,
        loom: Loom? = null,
        deviceKeyStore: DeviceKeyStore? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    ): Pair<CoreGraph, AppGraph> {
        val activeDatabase = database ?: LavaDatabase.open(dbName)
        val activeStore = store ?: SqliteDurableStore(activeDatabase)
        val activePeerId =
            peerId
                ?: IdentityStore.getPersistedPeerId(activeStore)
                ?: "peer-${kotlin.random.Random.nextInt(100000, 999999)}"
        val activeLoom = loom ?: createDefaultLoom(activePeerId)
        val activeDeviceKeyStore =
            deviceKeyStore ?: DeviceKeyStore.platform("io.github.ptitjes.lava")
        val revocationList = RevocationList.open(PrefixedDurableStore(activeStore))
        val personaStore = PersonaStore.open(PrefixedDurableStore(activeStore), activeDeviceKeyStore)
        val personaCache = PersonaCache.inMemory(bound = 1024, keys = activeDeviceKeyStore)
        val coreGraph =
            createGraphFactory<CoreGraph.Factory>()
                .create(
                    store = activeStore,
                    database = activeDatabase,
                    peerId = activePeerId,
                    loom = activeLoom,
                    deviceKeyStore = activeDeviceKeyStore,
                    revocationList = revocationList,
                    personaStore = personaStore,
                    personaCache = personaCache,
                    dispatcher = dispatcher,
                )
        val appGraph = createGraphFactory<AppGraph.Factory>().create(coreGraph = coreGraph)
        return coreGraph to appGraph
    }

    public suspend fun createInMemory(
        peerId: String = "peer-wasm-1",
        store: DurableStore = InMemoryDurableStore(),
        loom: Loom = InMemoryMeshLoom(selfPeerId = PeerId(peerId)),
        deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
        dispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    ): Pair<CoreGraph, AppGraph> {
        return create(
            database = LavaDatabase.open(LavaDatabase.IN_MEMORY_PATH),
            store = store,
            peerId = peerId,
            loom = loom,
            deviceKeyStore = deviceKeyStore,
            dispatcher = dispatcher,
        )
    }
}
