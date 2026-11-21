package io.github.ptitjes.lava.ui.di

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.di.CoreGraph
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.FileSystemDurableStore
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.storage.ProfileDirectoryResolver
import io.github.ptitjes.lava.net.MdnsWebSocketMeshLoom
import io.github.ptitjes.lava.net.NwPlatformLoom
import io.github.ptitjes.lava.ui.workbench.FileSystemWorkbenchGeometryStorage
import io.github.ptitjes.lava.ui.workbench.InMemoryWorkbenchGeometryStorage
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

    public fun create(
        args: Array<String> = emptyArray(),
        dataDir: String =
            ProfileDirectoryResolver.resolve(
                args = args,
                userHome = System.getProperty("user.home"),
            ),
        loom: Loom? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): Pair<CoreGraph, AppGraph> {
        val dirPath = Path(dataDir)
        val storePath = Path(dirPath, "store")
        val store =
            FileSystemDurableStore(storePath, SystemFileSystem, ioDispatcher = Dispatchers.IO)
        val dbPath = Path(dirPath, "projection.db")

        val driver = JdbcSqliteDriver("jdbc:sqlite:$dbPath")

        // Bootstrap persistent identity and peerId
        val storedIdentity = runBlocking {
            IdentityStore.bootstrapSync(storePath, SystemFileSystem)
        }
        val peerId = storedIdentity.peerId.value
        val createdDefaultLoom = if (loom == null) createDefaultLoom(peerId) else null
        val activeLoom = loom ?: createdDefaultLoom!!

        val coreGraph =
            createGraphFactory<CoreGraph.Factory>()
                .create(
                    store = store,
                    projectionDriver = driver,
                    peerId = peerId,
                    loom = activeLoom,
                    dispatcher = dispatcher,
                )
        val geometryStorage =
            FileSystemWorkbenchGeometryStorage(
                filePath = Path(dirPath, "workbench-geometry.json"),
                fileSystem = SystemFileSystem,
                ioDispatcher = Dispatchers.IO,
            )
        val appGraph =
            createGraphFactory<AppGraph.Factory>()
                .create(coreGraph = coreGraph, workbenchGeometryStorage = geometryStorage)
        return coreGraph to appGraph
    }

    public fun createInMemory(
        peerId: String = "peer-jvm-1",
        store: DurableStore = InMemoryDurableStore(),
        driver: SqlDriver? = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY),
        loom: Loom = InMemoryMeshLoom(selfPeerId = PeerId(peerId)),
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): Pair<CoreGraph, AppGraph> {
        val coreGraph =
            createGraphFactory<CoreGraph.Factory>()
                .create(
                    store = store,
                    projectionDriver = driver,
                    peerId = peerId,
                    loom = loom,
                    dispatcher = dispatcher,
                )
        val appGraph =
            createGraphFactory<AppGraph.Factory>()
                .create(
                    coreGraph = coreGraph,
                    workbenchGeometryStorage = InMemoryWorkbenchGeometryStorage(),
                )
        return coreGraph to appGraph
    }
}
