package io.github.ptitjes.lava.ui.di

import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.foundation.di.CoreConfig
import io.github.ptitjes.lava.core.foundation.di.PlatformPriority
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.core.foundation.storage.PrefixedDurableStore
import io.github.ptitjes.lava.core.foundation.storage.SqliteDurableStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.core.settings.HubSettings
import io.github.ptitjes.lava.core.settings.LavaSettingsStore
import io.github.ptitjes.lava.core.settings.SettingsStore
import io.github.ptitjes.lava.net.DynamicCompositeLoom
import io.github.ptitjes.lava.net.HubPlyController
import io.github.ptitjes.lava.net.KtorHubInceptionLookup
import io.ktor.client.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.PlyId
import us.tractat.kuilt.core.composite.CompositeLoom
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
        settingsStore: SettingsStore? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        httpClient: HttpClient = HttpClient(),
        enableHubPly: Boolean = settingsStore != null,
    ): Loom {
        val selfPeerId = PeerId(peerId)
        val inMemoryLoom = InMemoryMeshLoom(selfPeerId = selfPeerId)
        val basePlies: List<Pair<PlyId, Loom>> = listOf(PlyId("inmemory") to inMemoryLoom)

        if (!enableHubPly) {
            return inMemoryLoom
        }

        val controller =
            HubPlyController(
                basePlies = basePlies,
                selfPeerId = selfPeerId,
                settingsStore = settingsStore,
                dispatcher = dispatcher,
            )
        controller.start()

        return DynamicCompositeLoom(
            pliesFlow = controller.pliesFlow,
            closeableResources = listOf(controller, httpClient),
            hubPlyController = controller,
        )
    }

    public suspend fun createDefault(): Pair<CoreGraph, AppGraph> = create()

    public suspend fun create(
        dbName: String = "lava.db",
        store: DurableStore? = null,
        database: LavaDatabase? = null,
        peerId: String? = null,
        loom: Loom? = null,
        deviceKeyStore: DeviceKeyStore? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): Pair<CoreGraph, AppGraph> {
        val activeDatabase = database ?: LavaDatabase.open(dbName)
        val activeStore = store ?: SqliteDurableStore(activeDatabase)
        val activeDeviceKeyStore =
            deviceKeyStore ?: DeviceKeyStore.platform("io.github.ptitjes.lava")
        val activePeerId =
            peerId
                ?: IdentityStore.getPersistedPeerId(activeStore)
                ?: "peer-${kotlin.random.Random.nextInt(100000, 999999)}"
        val activeLoom =
            loom
                ?: createDefaultLoom(
                    activePeerId,
                    dispatcher = dispatcher,
                    enableHubPly = true,
                )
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
                    config = CoreConfig(electionPriority = PlatformPriority.WEB),
                    hubInceptionLookup = KtorHubInceptionLookup(dispatcher = dispatcher),
                )
        val appGraph = createGraphFactory<AppGraph.Factory>().create(coreGraph = coreGraph)
        (activeLoom as? DynamicCompositeLoom)?.hubPlyController?.let { controller ->
            controller.attachStatusTracker(coreGraph.hubConnectionStatusTracker)
            controller.attachSettingsStore(coreGraph.settingsStore)
        }
        (activeLoom as? AutoCloseable)?.let { closeable ->
            appGraph.lifecycle.registerCloseable { closeable.close() }
        }
        return coreGraph to appGraph
    }

    public suspend fun createInMemory(
        peerId: String = "peer-wasm-1",
        store: DurableStore = InMemoryDurableStore(),
        loom: Loom = InMemoryMeshLoom(selfPeerId = PeerId(peerId)),
        deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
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
