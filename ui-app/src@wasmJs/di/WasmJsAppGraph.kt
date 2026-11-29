package io.github.ptitjes.lava.ui.di

import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.foundation.storage.DurableStore
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.core.foundation.storage.SqliteDurableStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.ktor.client.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId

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
        driver: SqlDriver? = null,
        database: LavaDatabase? = null,
        peerId: String? = null,
        loom: Loom? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    ): Pair<CoreGraph, AppGraph> {
        val activeDatabase = database ?: LavaDatabase.open(dbName)
        val activeStore = store ?: SqliteDurableStore(activeDatabase)
        val activePeerId =
            peerId
                ?: IdentityStore.getPersistedPeerId(activeStore)
                ?: "peer-${kotlin.random.Random.nextInt(100000, 999999)}"
        val activeLoom = loom ?: createDefaultLoom(activePeerId)
        val coreGraph =
            createGraphFactory<CoreGraph.Factory>()
                .create(
                    store = activeStore,
                    projectionDriver = driver,
                    database = activeDatabase,
                    peerId = activePeerId,
                    loom = activeLoom,
                    dispatcher = dispatcher,
                )
        val appGraph = createGraphFactory<AppGraph.Factory>().create(coreGraph = coreGraph)
        return coreGraph to appGraph
    }

    public suspend fun createInMemory(
        peerId: String = "peer-wasm-1",
        store: DurableStore = InMemoryDurableStore(),
        driver: SqlDriver? = null,
        loom: Loom = InMemoryMeshLoom(selfPeerId = PeerId(peerId)),
        dispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    ): Pair<CoreGraph, AppGraph> {
        return create(
            database = LavaDatabase.open(LavaDatabase.IN_MEMORY_PATH),
            store = store,
            driver = driver,
            peerId = peerId,
            loom = loom,
            dispatcher = dispatcher,
        )
    }
}
