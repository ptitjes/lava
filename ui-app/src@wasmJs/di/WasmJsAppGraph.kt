@file:Suppress("ForbiddenUnconfinedDispatcher")

package io.github.ptitjes.lava.ui.di

import dev.zacsweers.metro.createGraphFactory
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
import io.github.ptitjes.lava.net.LavaHubLinkLoom
import io.github.ptitjes.lava.net.createHubHttpClient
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

private class DynamicCompositeLoom(
    private val pliesFlow: StateFlow<List<Pair<PlyId, Loom>>>,
    private val closeableResources: List<AutoCloseable> = emptyList(),
) : Loom by CompositeLoom(plies = pliesFlow), AutoCloseable {
    override fun close() {
        for ((_, ply) in pliesFlow.value) {
            if (ply is AutoCloseable) {
                val _ = runCatching { ply.close() }
            }
        }
        for (resource in closeableResources) {
            val _ = runCatching { resource.close() }
        }
    }
}

public object WasmJsAppGraphs {
    public fun createDefaultLoom(
        peerId: String,
        settingsStore: SettingsStore? = null,
        coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        httpClient: HttpClient = HttpClient(),
    ): Loom {
        val selfPeerId = PeerId(peerId)
        val inMemoryLoom = InMemoryMeshLoom(selfPeerId = selfPeerId)
        val basePlies: List<Pair<PlyId, Loom>> = listOf(PlyId("inmemory") to inMemoryLoom)

        if (settingsStore == null) {
            return inMemoryLoom
        }

        val pliesState = MutableStateFlow<List<Pair<PlyId, Loom>>>(basePlies)
        var currentHubLoom: LavaHubLinkLoom? = null
        var currentHubSettings: HubSettings? = null

        coroutineScope.launch {
            settingsStore.slice(HubSettings.Key).state.collect { hubSettings ->
                if (hubSettings == currentHubSettings) return@collect
                currentHubSettings = hubSettings

                currentHubLoom?.let { old ->
                    val _ = runCatching { old.close() }
                }
                currentHubLoom = null

                val newPlies = basePlies.toMutableList()
                if (hubSettings.isConfigured) {
                    val hubClient = createHubHttpClient(hubSettings.pinnedCaCertificate)
                    val hubLoom =
                        LavaHubLinkLoom(
                            hubUrl = hubSettings.hubUrl!!,
                            httpClient = hubClient,
                            selfPeerId = selfPeerId,
                        )
                    currentHubLoom = hubLoom
                    newPlies.add(PlyId("hub") to hubLoom)
                }
                pliesState.value = newPlies
            }
        }

        return DynamicCompositeLoom(
            pliesFlow = pliesState,
            closeableResources =
                listOf(
                    AutoCloseable {
                        currentHubLoom?.close()
                        httpClient.close()
                        coroutineScope.cancel()
                    },
                ),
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
        dispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    ): Pair<CoreGraph, AppGraph> {
        val activeDatabase = database ?: LavaDatabase.open(dbName)
        val activeStore = store ?: SqliteDurableStore(activeDatabase)
        val activeIdentityStore = LavaIdentityStore(activeStore)
        val settingsStore = LavaSettingsStore(activeStore, activeIdentityStore)
        val activePeerId =
            peerId
                ?: IdentityStore.getPersistedPeerId(activeStore)
                ?: "peer-${kotlin.random.Random.nextInt(100000, 999999)}"
        val activeLoom = loom ?: createDefaultLoom(activePeerId, settingsStore = settingsStore)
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
