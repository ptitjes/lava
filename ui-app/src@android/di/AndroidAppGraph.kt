package io.github.ptitjes.lava.ui.di

import android.content.Context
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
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
import us.tractat.kuilt.nearby.NearbyLoom
import us.tractat.kuilt.store.DurableStore
import us.tractat.kuilt.store.InMemoryDurableStore

private class CloseableCompositeLoom(
    private val plies: List<Pair<PlyId, Loom>>,
    private val httpClient: HttpClient,
) : Loom by CompositeLoom(plies = plies), AutoCloseable {
    override fun close() {
        for ((_, ply) in plies) {
            if (ply is AutoCloseable) {
                val _ = runCatching { ply.close() }
            }
        }
        val _ = runCatching { httpClient.close() }
    }
}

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

public object AndroidAppGraphs {
    public fun createDefaultLoom(
        peerId: String,
        nearbyLoom: NearbyLoom? = null,
        settingsStore: SettingsStore? = null,
        coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        httpClient: HttpClient = HttpClient(),
    ): Loom {
        val selfPeerId = PeerId(peerId)
        val lanPlies = mutableListOf<Pair<PlyId, Loom>>()
        if (nearbyLoom != null) {
            lanPlies.add(PlyId("nearby") to nearbyLoom)
        }

        if (settingsStore == null) {
            return if (lanPlies.isNotEmpty()) {
                CloseableCompositeLoom(lanPlies, httpClient)
            } else {
                InMemoryMeshLoom(selfPeerId)
            }
        }

        val basePlies =
            if (lanPlies.isNotEmpty()) lanPlies
            else listOf(PlyId("inmemory") to InMemoryMeshLoom(selfPeerId))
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

    public suspend fun createForFilesDir(
        filesDir: String,
        context: Context? = null,
        deviceKeyStore: DeviceKeyStore? = null,
    ): Pair<CoreGraph, AppGraph> =
        create(
            context = context,
            filesDir = filesDir,
            deviceKeyStore = deviceKeyStore,
        )

    public suspend fun create(
        context: Context? = null,
        filesDir: String = context?.filesDir?.absolutePath ?: "lava-android",
        database: LavaDatabase? = null,
        loom: Loom? = null,
        deviceKeyStore: DeviceKeyStore? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): Pair<CoreGraph, AppGraph> {
        val dirPath = Path(filesDir)
        withContext(Dispatchers.IO) { SystemFileSystem.createDirectories(dirPath) }
        val dbPath = Path(dirPath, "lava.db")
        val createdDatabase = if (database == null) LavaDatabase.open(dbPath.toString()) else null
        val activeDatabase = database ?: checkNotNull(createdDatabase)
        var createdDefaultLoom: Loom? = null
        var succeeded = false
        try {
            val store: DurableStore = SqliteDurableStore(activeDatabase)
            val identityStore = LavaIdentityStore(store)
            val settingsStore = LavaSettingsStore(store, identityStore)
            val peerId =
                IdentityStore.getPersistedPeerId(store)
                    ?: "peer-${java.util.UUID.randomUUID().toString().take(8)}"
            val activeLoom =
                loom
                    ?: createDefaultLoom(peerId, settingsStore = settingsStore).also {
                        createdDefaultLoom = it
                    }
            val activeDeviceKeyStore =
                deviceKeyStore
                    ?: if (context != null) {
                        DeviceKeyStore.platform("io.github.ptitjes.lava", context)
                    } else {
                        InMemoryDeviceKeyStore()
                    }

            val revocationList = RevocationList.open(PrefixedDurableStore(store))
            val personaStore = PersonaStore.open(PrefixedDurableStore(store), activeDeviceKeyStore)
            val personaCache =
                PersonaCache.open(
                    PrefixedDurableStore(store),
                    bound = 1024,
                    keys = activeDeviceKeyStore,
                )
            val coreGraph =
                createGraphFactory<CoreGraph.Factory>()
                    .create(
                        store = store,
                        database = activeDatabase,
                        peerId = peerId,
                        loom = activeLoom,
                        deviceKeyStore = activeDeviceKeyStore,
                        revocationList = revocationList,
                        personaStore = personaStore,
                        personaCache = personaCache,
                        dispatcher = dispatcher,
                    )
            val appGraph = createGraphFactory<AppGraph.Factory>().create(coreGraph = coreGraph)
            succeeded = true
            return coreGraph to appGraph
        } finally {
            if (!succeeded) {
                withContext(NonCancellable) {
                    val _ = runCatching { (createdDefaultLoom as? AutoCloseable)?.close() }
                    val _ = runCatching { createdDatabase?.close() }
                }
            }
        }
    }

    public suspend fun createInMemoryDefault(): Pair<CoreGraph, AppGraph> = createInMemory()

    public suspend fun createInMemory(
        peerId: String = "peer-android-1",
        store: DurableStore = InMemoryDurableStore(),
        database: LavaDatabase? = null,
        loom: Loom = InMemoryMeshLoom(selfPeerId = PeerId(peerId)),
        deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): Pair<CoreGraph, AppGraph> {
        val createdDatabase =
            if (database == null) LavaDatabase.open(LavaDatabase.IN_MEMORY_PATH) else null
        val activeDatabase = database ?: checkNotNull(createdDatabase)
        var succeeded = false
        try {
            val personaStore = PersonaStore.open(PrefixedDurableStore(store), deviceKeyStore)
            val personaCache = PersonaCache.inMemory(bound = 1024, keys = deviceKeyStore)
            val coreGraph =
                createGraphFactory<CoreGraph.Factory>()
                    .create(
                        store = store,
                        database = activeDatabase,
                        peerId = peerId,
                        loom = loom,
                        deviceKeyStore = deviceKeyStore,
                        personaStore = personaStore,
                        personaCache = personaCache,
                        dispatcher = dispatcher,
                    )
            val appGraph = createGraphFactory<AppGraph.Factory>().create(coreGraph = coreGraph)
            succeeded = true
            return coreGraph to appGraph
        } finally {
            if (!succeeded) {
                withContext(NonCancellable) {
                    val _ = runCatching { createdDatabase?.close() }
                }
            }
        }
    }
}
