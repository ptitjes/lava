package io.github.ptitjes.lava.ui.di

import android.content.Context
import android.net.nsd.NsdManager
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.foundation.di.CoreConfig
import io.github.ptitjes.lava.core.foundation.di.PlatformPriority
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.core.foundation.storage.PrefixedDurableStore
import io.github.ptitjes.lava.core.foundation.storage.SqliteDurableStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaNetworkRoomManager
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.core.settings.HubSettings
import io.github.ptitjes.lava.core.settings.LavaSettingsStore
import io.github.ptitjes.lava.core.settings.SettingsStore
import io.github.ptitjes.lava.net.AndroidMdnsWebSocketClientLoom
import io.github.ptitjes.lava.net.DynamicCompositeLoom
import io.github.ptitjes.lava.net.HubPlyController
import io.github.ptitjes.lava.net.KtorHubInceptionLookup
import io.github.ptitjes.lava.net.hasLocalNetworkPermission
import io.ktor.client.*
import java.util.concurrent.atomic.AtomicReference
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

private class LocalNetworkAccessObserver(
    private val localNetworkAccess: StateFlow<Boolean>,
    private val initialAllowed: Boolean,
    private val controller: HubPlyController,
    private val buildBasePlies: (Boolean) -> List<Pair<PlyId, Loom>>,
    private val onLocalNetworkGranted: (() -> Unit)?,
    dispatcher: CoroutineDispatcher,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    init {
        var lastApplied = initialAllowed
        scope.launch {
            localNetworkAccess.collect { allowed ->
                if (allowed == lastApplied) return@collect
                val wasDenied = !lastApplied
                lastApplied = allowed
                controller.updateBasePlies(buildBasePlies(allowed))
                if (wasDenied && allowed) {
                    onLocalNetworkGranted?.invoke()
                }
            }
        }
    }

    override fun close() {
        scope.cancel()
    }
}

public object AndroidAppGraphs {
    public fun createDefaultLoom(
        peerId: String,
        context: Context? = null,
        nearbyLoom: NearbyLoom? = null,
        settingsStore: SettingsStore? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        httpClient: HttpClient = HttpClient(),
        deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
        enableHubPly: Boolean = settingsStore != null,
        localNetworkAccess: StateFlow<Boolean>? = null,
        discoveryEnabled: StateFlow<Boolean> = MutableStateFlow(true),
        onLocalNetworkGranted: (() -> Unit)? = null,
    ): Loom {
        val sessionSuffix = java.util.UUID.randomUUID().toString().take(8)
        val selfPeerId = PeerId("$peerId-$sessionSuffix")
        val activeLocalNetworkAccess =
            localNetworkAccess ?: MutableStateFlow(context?.let(::hasLocalNetworkPermission) ?: true)
        val initialAllowed = activeLocalNetworkAccess.value
        val nsdManager = context?.getSystemService(NsdManager::class.java)
        val mdnsLoom =
            nsdManager?.let {
                AndroidMdnsWebSocketClientLoom(
                    selfPeerId = selfPeerId,
                    nsdManager = it,
                    deviceKeyStore = deviceKeyStore,
                    localNetworkAccess = activeLocalNetworkAccess,
                    discoveryEnabled = discoveryEnabled,
                )
            }
        val inMemoryFallback =
            if (mdnsLoom != null && nearbyLoom == null) InMemoryMeshLoom(selfPeerId) else null

        fun buildBasePlies(allowLocalNetwork: Boolean): List<Pair<PlyId, Loom>> {
            val plies = mutableListOf<Pair<PlyId, Loom>>()
            if (mdnsLoom != null && allowLocalNetwork) {
                plies.add(PlyId("mdns") to mdnsLoom)
            }
            if (nearbyLoom != null) {
                plies.add(PlyId("nearby") to nearbyLoom)
            }
            if (plies.isEmpty()) {
                plies.add(PlyId("inmemory") to (inMemoryFallback ?: InMemoryMeshLoom(selfPeerId)))
            }
            return plies
        }

        if (!enableHubPly) {
            val lanPlies = buildList {
                if (mdnsLoom != null && initialAllowed) {
                    add(PlyId("mdns") to mdnsLoom)
                }
                if (nearbyLoom != null) {
                    add(PlyId("nearby") to nearbyLoom)
                }
            }
            if (mdnsLoom != null && !initialAllowed) {
                val _ = runCatching { mdnsLoom.close() }
            }
            return if (lanPlies.isNotEmpty()) {
                CloseableCompositeLoom(lanPlies, httpClient)
            } else {
                inMemoryFallback ?: InMemoryMeshLoom(selfPeerId)
            }
        }

        val initialBasePlies = buildBasePlies(initialAllowed)
        val controller =
            HubPlyController(
                basePlies = initialBasePlies,
                selfPeerId = selfPeerId,
                settingsStore = settingsStore,
                dispatcher = dispatcher,
            )
        controller.start()

        val observer =
            mdnsLoom?.let {
                LocalNetworkAccessObserver(
                    localNetworkAccess = activeLocalNetworkAccess,
                    initialAllowed = initialAllowed,
                    controller = controller,
                    buildBasePlies = ::buildBasePlies,
                    onLocalNetworkGranted = onLocalNetworkGranted,
                    dispatcher = dispatcher,
                )
            }
        val closeables = buildList<AutoCloseable> {
            observer?.let(::add)
            add(controller)
            mdnsLoom?.let(::add)
            inMemoryFallback?.let(::add)
            add(httpClient)
        }

        return DynamicCompositeLoom(
            pliesFlow = controller.pliesFlow,
            closeableResources = closeables,
            hubPlyController = controller,
        )
    }

    public suspend fun createForFilesDir(
        filesDir: String,
        context: Context? = null,
        deviceKeyStore: DeviceKeyStore? = null,
        localNetworkAccess: StateFlow<Boolean>? = null,
    ): Pair<CoreGraph, AppGraph> =
        create(
            context = context,
            filesDir = filesDir,
            deviceKeyStore = deviceKeyStore,
            localNetworkAccess = localNetworkAccess,
        )

    public suspend fun create(
        context: Context? = null,
        filesDir: String = context?.filesDir?.absolutePath ?: "lava-android",
        database: LavaDatabase? = null,
        loom: Loom? = null,
        deviceKeyStore: DeviceKeyStore? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        localNetworkAccess: StateFlow<Boolean>? = null,
        discoveryEnabled: StateFlow<Boolean> = MutableStateFlow(true),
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
            val activeDeviceKeyStore =
                deviceKeyStore
                    ?: if (context != null) {
                        DeviceKeyStore.platform("io.github.ptitjes.lava", context)
                    } else {
                        InMemoryDeviceKeyStore()
                    }
            val peerId =
                IdentityStore.getPersistedPeerId(store)
                    ?: "peer-${java.util.UUID.randomUUID().toString().take(8)}"
            val roomManagerRef = AtomicReference<LavaNetworkRoomManager?>(null)
            val activeLoom =
                loom
                    ?: createDefaultLoom(
                            peerId = peerId,
                            context = context,
                            dispatcher = dispatcher,
                            deviceKeyStore = activeDeviceKeyStore,
                            enableHubPly = true,
                            localNetworkAccess = localNetworkAccess,
                            discoveryEnabled = discoveryEnabled,
                            onLocalNetworkGranted = { roomManagerRef.get()?.restartSoloHostRooms() },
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
                        config = CoreConfig(electionPriority = PlatformPriority.MOBILE),
                        hubInceptionLookup = KtorHubInceptionLookup(dispatcher = dispatcher),
                    )
            roomManagerRef.set(coreGraph.networkRoomManager as? LavaNetworkRoomManager)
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
                        config = CoreConfig(electionPriority = PlatformPriority.MOBILE),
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
