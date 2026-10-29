package io.github.ptitjes.lava.ui.di

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.ProfileDirectoryResolver
import io.github.ptitjes.lava.core.TreeProjection
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import io.github.ptitjes.lava.net.MdnsWebSocketMeshLoom
import io.github.ptitjes.lava.net.NwPlatformLoom
import io.github.ptitjes.lava.ui.di.AppGraph
import io.ktor.client.*
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.PlyId
import us.tractat.kuilt.core.composite.CompositeLoom
import us.tractat.kuilt.ext.tree.DurableStore
import us.tractat.kuilt.ext.tree.FileSystemDurableStore
import us.tractat.kuilt.ext.tree.InMemoryDurableStore

@SingleIn(AppScope::class)
@DependencyGraph(AppScope::class)
public interface JvmAppGraph : AppGraph {

    @DependencyGraph.Factory
    public fun interface Factory {
        public fun create(
            @Provides store: DurableStore,
            @Provides projectionDriver: SqlDriver?,
            @Provides peerId: String,
            @Provides loom: Loom,
            @Provides dispatcher: CoroutineDispatcher,
        ): JvmAppGraph
    }
}

private class CloseableCompositeLoom(
    private val plies: List<Pair<PlyId, Loom>>,
    private val httpClient: HttpClient,
) : Loom by CompositeLoom(plies = plies), AutoCloseable {
    override fun close() {
        for ((_, ply) in plies) {
            if (ply is AutoCloseable) {
                runCatching { ply.close() }
            }
        }
        runCatching { httpClient.close() }
    }
}

public object JvmAppGraphs {
    public fun createDefaultLoom(
        peerId: String,
        httpClient: HttpClient = HttpClient {
            install(WebSockets)
        },
    ): Loom {
        val selfPeerId = PeerId(peerId)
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
        dataDir: String = ProfileDirectoryResolver.resolve(
            args = args,
            userHome = System.getProperty("user.home"),
        ),
        loom: Loom? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): JvmAppGraph {
        val dirPath = Path(dataDir)
        val storePath = Path(dirPath, "store")
        val store = FileSystemDurableStore(storePath, SystemFileSystem, ioDispatcher = Dispatchers.IO)
        val dbPath = Path(dirPath, "projection.db")

        val driver = JdbcSqliteDriver("jdbc:sqlite:$dbPath")
        TreeProjection.createTables(driver)

        // Bootstrap persistent identity and peerId
        val storedIdentity = LavaIdentityRepository.bootstrapSync(storePath, SystemFileSystem)
        val peerId = storedIdentity.peerId
        val createdDefaultLoom = if (loom == null) createDefaultLoom(peerId) else null
        val activeLoom = loom ?: createdDefaultLoom!!

        val factory = createGraphFactory<JvmAppGraph.Factory>()
        val graph = factory.create(
            store = store,
            projectionDriver = driver,
            peerId = peerId,
            loom = activeLoom,
            dispatcher = dispatcher,
        )

        // Eagerly initialize search and sync repositories to connect reactive flows
        graph.searchRepository
        graph.syncRepository

        // Trigger projection catch-up asynchronously on the pipeline's scope
        graph.projectionPipeline.scope.launch {
            graph.projectionPipeline.catchUp()
        }

        return graph
    }

    public fun createInMemory(
        peerId: String = "peer-jvm-1",
        store: DurableStore = InMemoryDurableStore(),
        driver: SqlDriver? = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { TreeProjection.createTables(it) },
        loom: Loom = InMemoryMeshLoom(selfPeerId = PeerId(peerId)),
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): JvmAppGraph {
        val factory = createGraphFactory<JvmAppGraph.Factory>()
        val graph = factory.create(
            store = store,
            projectionDriver = driver,
            peerId = peerId,
            loom = loom,
            dispatcher = dispatcher,
        )
        graph.searchRepository
        graph.syncRepository
        graph.projectionPipeline.scope.launch {
            graph.projectionPipeline.catchUp()
        }
        return graph
    }
}

public actual fun getPlatformAppGraph(): AppGraph = JvmAppGraphs.createInMemory()
