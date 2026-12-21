package io.github.ptitjes.lava.ui.di

import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.foundation.di.CoreConfig
import io.github.ptitjes.lava.core.foundation.di.PlatformPriority
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.core.foundation.storage.PrefixedDurableStore
import io.github.ptitjes.lava.core.foundation.storage.SqliteDurableStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.core.settings.SettingsStore
import io.github.ptitjes.lava.net.DynamicCompositeLoom
import io.github.ptitjes.lava.net.HubPlyController
import io.github.ptitjes.lava.net.KtorHubInceptionLookup
import io.github.ptitjes.lava.net.MdnsWebSocketMeshLoom
import io.github.ptitjes.lava.net.NwPlatformLoom
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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
import us.tractat.kuilt.store.DurableStore
import us.tractat.kuilt.store.InMemoryDurableStore

internal class CloseableCompositeLoom(
    internal val plies: List<Pair<PlyId, Loom>>,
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

public object JvmAppGraphs {
    public fun createDefaultLoom(
        peerId: String,
        settingsStore: SettingsStore? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        httpClient: HttpClient = HttpClient {
            install(WebSockets)
        },
        deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
        enableHubPly: Boolean = settingsStore != null,
    ): Loom {
        val sessionSuffix = java.util.UUID.randomUUID().toString().take(8)
        val selfPeerId = PeerId("$peerId-$sessionSuffix")
        val lanPlies = mutableListOf<Pair<PlyId, Loom>>()
        val mdnsLoom =
            MdnsWebSocketMeshLoom(
                selfPeerId = selfPeerId,
                httpClient = httpClient,
                deviceKeyStore = deviceKeyStore,
                nodeId = peerId,
            )
        lanPlies.add(PlyId("mdns") to mdnsLoom)
        if (NwPlatformLoom.isAvailable()) {
            lanPlies.add(PlyId("nw") to NwPlatformLoom(selfPeerId = selfPeerId))
        }

        if (!enableHubPly) {
            return CloseableCompositeLoom(plies = lanPlies, httpClient = httpClient)
        }

        val controller =
            HubPlyController(
                basePlies = lanPlies,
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

    @Suppress("LongMethod")
    public suspend fun create(
        dataDir: String,
        database: LavaDatabase? = null,
        loom: Loom? = null,
        deviceKeyStore: DeviceKeyStore? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): Pair<CoreGraph, AppGraph> {
        val dirPath = Path(dataDir)
        withContext(Dispatchers.IO) { SystemFileSystem.createDirectories(dirPath) }
        val dbPath = Path(dirPath, "lava.db")

        val createdDatabase = if (database == null) LavaDatabase.open(dbPath.toString()) else null
        val activeDatabase = database ?: checkNotNull(createdDatabase)
        var createdDefaultLoom: Loom? = null
        var succeeded = false
        try {
            val store = SqliteDurableStore(activeDatabase)
            val activeDeviceKeyStore = deviceKeyStore ?: defaultDeviceKeyStore(dataDir)
            // Read persisted peerId if available; do not auto-generate a Persona identity
            // before onboarding
            val peerId =
                IdentityStore.getPersistedPeerId(store)
                    ?: "peer-${java.util.UUID.randomUUID().toString().take(8)}"
            val activeLoom =
                loom
                    ?: createDefaultLoom(
                            peerId,
                            dispatcher = dispatcher,
                            deviceKeyStore = activeDeviceKeyStore,
                            enableHubPly = true,
                        )
                        .also { createdDefaultLoom = it }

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
                        config = CoreConfig(electionPriority = PlatformPriority.DESKTOP),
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

    private fun defaultDeviceKeyStore(dataDir: String): DeviceKeyStore =
        DeviceKeyStore.platform(
            appId = "io.github.ptitjes.lava",
            directory = java.nio.file.Path.of(dataDir),
        )

    public suspend fun createInMemory(
        peerId: String = "peer-jvm-1",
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
                        config = CoreConfig(electionPriority = PlatformPriority.DESKTOP),
                        hubInceptionLookup = KtorHubInceptionLookup(dispatcher = dispatcher),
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
