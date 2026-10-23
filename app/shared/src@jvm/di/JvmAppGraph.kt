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
import io.github.ptitjes.lava.core.net.DynamicCompositeLoom
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import io.github.ptitjes.lava.net.NwPlatformLoom
import io.github.ptitjes.lava.ui.di.AppGraph
import io.ktor.client.*
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import us.tractat.kuilt.core.InMemoryLoom
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.PlyId
import us.tractat.kuilt.ext.tree.DurableStore
import us.tractat.kuilt.ext.tree.FileSystemDurableStore
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import us.tractat.kuilt.mdns.MDNSPeerLinkFactory
import us.tractat.kuilt.websocket.KtorClientLoom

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
        ): JvmAppGraph
    }
}

public object JvmAppGraphs {
    public fun createDefaultLoom(
        peerId: String,
        mdnsFactory: MDNSPeerLinkFactory? = null,
        httpClient: HttpClient = HttpClient {
            install(WebSockets)
        },
    ): DynamicCompositeLoom {
        val peerHostServerLoom = PeerHostServerLoom(selfPeerId = PeerId(peerId))
        val plies = mutableListOf<Pair<PlyId, Loom>>()
        plies.add(PlyId("ws-host") to peerHostServerLoom)
        plies.add(PlyId("ws") to KtorClientLoom(httpClient = httpClient, selfPeerId = PeerId(peerId)))
        if (mdnsFactory != null) {
            plies.add(PlyId("mdns") to mdnsFactory)
        }
        if (NwPlatformLoom.isAvailable()) {
            plies.add(PlyId("nw") to NwPlatformLoom())
        }
        return DynamicCompositeLoom(
            configuredPlies = plies,
            localRendezvousEndpoint = peerHostServerLoom.wsEndpoint,
        ).also { composite ->
            composite.addCloseable(peerHostServerLoom)
            composite.addCloseable(AutoCloseable { httpClient.close() })
        }
    }

    public fun create(
        args: Array<String> = emptyArray(),
        dataDir: String = ProfileDirectoryResolver.resolve(
            args = args,
            userHome = System.getProperty("user.home"),
        ),
        loom: Loom? = null,
    ): JvmAppGraph {
        val dirPath = Path(dataDir)
        val storePath = Path(dirPath, "store")
        val store = FileSystemDurableStore(storePath, SystemFileSystem)
        val dbPath = Path(dirPath, "projection.db")

        val driver = JdbcSqliteDriver("jdbc:sqlite:$dbPath")
        TreeProjection.createTables(driver)

        // Bootstrap persistent identity and peerId
        val storedIdentity = runBlocking { LavaIdentityRepository.bootstrap(store) }
        val peerId = storedIdentity.peerId
        val createdDefaultLoom = if (loom == null) createDefaultLoom(peerId) else null
        val activeLoom = loom ?: createdDefaultLoom!!

        val factory = createGraphFactory<JvmAppGraph.Factory>()
        val graph = factory.create(
            store = store,
            projectionDriver = driver,
            peerId = peerId,
            loom = activeLoom,
        )

        if (activeLoom is DynamicCompositeLoom && activeLoom.localRendezvousEndpoint != null) {
            graph.engine.localRendezvousEndpoint = activeLoom.localRendezvousEndpoint
        }
        if (createdDefaultLoom != null) {
            graph.engine.addCloseListener { createdDefaultLoom.close() }
        }

        // Trigger projection catch-up
        runBlocking {
            graph.engine.projectionManager?.catchUp()
        }

        return graph
    }

    public fun createInMemory(
        peerId: String = "peer-jvm-1",
        store: DurableStore = InMemoryDurableStore(),
        driver: SqlDriver? = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { TreeProjection.createTables(it) },
        loom: Loom = InMemoryLoom(),
    ): JvmAppGraph {
        val factory = createGraphFactory<JvmAppGraph.Factory>()
        val graph = factory.create(
            store = store,
            projectionDriver = driver,
            peerId = peerId,
            loom = loom,
        )
        if (loom is DynamicCompositeLoom && loom.localRendezvousEndpoint != null) {
            graph.engine.localRendezvousEndpoint = loom.localRendezvousEndpoint
        }
        runBlocking {
            graph.engine.projectionManager?.catchUp()
        }
        return graph
    }
}

public actual fun getPlatformAppGraph(): AppGraph = JvmAppGraphs.create(
    dataDir = ProfileDirectoryResolver.resolve(
        userHome = System.getProperty("user.home"),
    )
)
