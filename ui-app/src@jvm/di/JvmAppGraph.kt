package io.github.ptitjes.lava.ui.di

import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.foundation.storage.DurableStore
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.core.foundation.storage.ProfileDirectoryResolver
import io.github.ptitjes.lava.core.foundation.storage.SqliteDurableStore
import io.github.ptitjes.lava.core.foundation.storage.asKuiltDurableStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.net.MdnsWebSocketMeshLoom
import io.github.ptitjes.lava.net.NwPlatformLoom
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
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

public object JvmAppGraphs {
    public fun createDefaultLoom(
        peerId: String,
        httpClient: HttpClient = HttpClient {
            install(WebSockets)
        },
    ): Loom {
        val sessionSuffix = java.util.UUID.randomUUID().toString().take(8)
        val selfPeerId = PeerId("$peerId-$sessionSuffix")
        val plies = mutableListOf<Pair<PlyId, Loom>>()
        val mdnsLoom = MdnsWebSocketMeshLoom(selfPeerId = selfPeerId, httpClient = httpClient)
        plies.add(PlyId("mdns") to mdnsLoom)
        if (NwPlatformLoom.isAvailable()) {
            plies.add(PlyId("nw") to NwPlatformLoom(selfPeerId = selfPeerId))
        }
        return CloseableCompositeLoom(plies = plies, httpClient = httpClient)
    }

    @Suppress("UnusedParameter")
    public fun create(
        args: Array<String> = emptyArray(),
        dataDir: String =
            ProfileDirectoryResolver(System.getProperty("user.home") + "/.lava")
                .resolve(profile = "default"),
        database: LavaDatabase? = null,
        loom: Loom? = null,
        deviceKeyStore: DeviceKeyStore? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): Pair<CoreGraph, AppGraph> {
        val dirPath = Path(dataDir)
        SystemFileSystem.createDirectories(dirPath)
        val dbPath = Path(dirPath, "lava.db")

        val activeDatabase = database ?: runBlocking { LavaDatabase.open(dbPath.toString()) }
        val store = SqliteDurableStore(activeDatabase)

        // Read persisted peerId if available; do not auto-generate a User Master Identity before
        // onboarding
        val peerId =
            runBlocking {
                IdentityStore.getPersistedPeerId(store)
            } ?: "peer-${java.util.UUID.randomUUID().toString().take(8)}"
        val createdDefaultLoom = if (loom == null) createDefaultLoom(peerId) else null
        val activeLoom = loom ?: createdDefaultLoom!!
        val activeDeviceKeyStore =
            deviceKeyStore
                ?: DeviceKeyStore.platform(
                    appId = "io.github.ptitjes.lava",
                    directory = java.nio.file.Path.of(dataDir),
                )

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

    public fun createInMemory(
        peerId: String = "peer-jvm-1",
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
