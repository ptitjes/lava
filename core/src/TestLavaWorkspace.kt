package io.github.ptitjes.lava.core

import app.cash.sqldelight.db.SqlDriver
import io.github.ptitjes.lava.core.document.LavaDocumentStore
import io.github.ptitjes.lava.core.identity.LavaDevicePairingCoordinator
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaNetworkRoomManager
import io.github.ptitjes.lava.core.presence.LavaPresenceService
import io.github.ptitjes.lava.core.repository.LavaAccessRepository
import io.github.ptitjes.lava.core.repository.LavaDocumentRepository
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import io.github.ptitjes.lava.core.repository.LavaSearchRepository
import io.github.ptitjes.lava.core.repository.LavaSyncRepository
import io.github.ptitjes.lava.core.repository.LavaTreeRepository
import io.github.ptitjes.lava.core.repository.ProjectionPipeline
import io.github.ptitjes.lava.core.session.DocumentSessionManager
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.sync.LavaNetworkDiagnosticsService
import io.github.ptitjes.lava.core.sync.LavaSyncCoordinator
import io.github.ptitjes.lava.core.util.defaultSqliteDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId

/**
 * Lightweight composition helper that wires the deep Domain Repositories and [DocumentSessionManager]
 * over Category 2 infrastructure seams ([DurableStore], optional SQLite [SqlDriver], and [Loom])
 * for unit and multi-repository integration tests.
 */
public class TestLavaWorkspace(
    public val store: DurableStore = InMemoryDurableStore(),
    public val peerId: String = "peer-default",
    public val userId: String = peerId,
    public val projectionDriver: SqlDriver? = null,
    public val loom: Loom = InMemoryMeshLoom(PeerId(peerId)),
    public val evictionTimeoutMs: Long = DocumentSessionManager.DEFAULT_EVICTION_TIMEOUT_MS,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    sqliteDispatcher: CoroutineDispatcher = defaultSqliteDispatcher,
) : AutoCloseable {

    public val identityRepository: LavaIdentityRepository = LavaIdentityRepository(
        store = store,
        dispatcher = dispatcher,
    )

    public val treeRepository: LavaTreeRepository = LavaTreeRepository(
        store = store,
        peerId = peerId,
        userId = userId,
        projectionDriver = projectionDriver,
        dispatcher = dispatcher,
        sqliteDispatcher = sqliteDispatcher,
    )

    public val accessRepository: LavaAccessRepository = LavaAccessRepository(
        store = store,
        treeRepository = treeRepository,
        identityRepository = identityRepository,
        peerId = peerId,
        userId = userId,
        dispatcher = dispatcher,
    )

    public val documentStore: LavaDocumentStore = LavaDocumentStore(
        store = store,
        peerId = peerId,
        evictionTimeoutMs = evictionTimeoutMs,
        dispatcher = dispatcher,
    )

    public val presenceService: LavaPresenceService = LavaPresenceService(
        localPeerId = peerId,
        dispatcher = dispatcher,
    )

    public val sessionManager: DocumentSessionManager = DocumentSessionManager(
        store = store,
        treeRepository = treeRepository,
        peerId = peerId,
        evictionTimeoutMs = evictionTimeoutMs,
        dispatcher = dispatcher,
        documentStore = documentStore,
        presenceService = presenceService,
        treeStore = treeRepository.treeStore,
    )

    public val documentRepository: LavaDocumentRepository = LavaDocumentRepository(
        store = store,
        treeRepository = treeRepository,
        peerId = peerId,
        sessionManager = sessionManager,
        dispatcher = dispatcher,
    )

    public val projectionPipeline: ProjectionPipeline = ProjectionPipeline(
        store = store,
        treeRepository = treeRepository,
        documentRepository = documentRepository,
        projectionDriver = projectionDriver,
        peerId = peerId,
        userId = userId,
        dispatcher = dispatcher,
        sqliteDispatcher = sqliteDispatcher,
    )

    public val searchRepository: LavaSearchRepository = LavaSearchRepository(
        projectionPipeline = projectionPipeline,
        treeRepository = treeRepository,
        documentRepository = documentRepository,
        peerId = peerId,
        dispatcher = dispatcher,
    )

    public val syncRepository: LavaSyncRepository = LavaSyncRepository(
        store = store,
        treeRepository = treeRepository,
        documentRepository = documentRepository,
        accessRepository = accessRepository,
        identityRepository = identityRepository,
        loom = loom,
        peerId = peerId,
        projectionPipeline = projectionPipeline,
        dispatcher = dispatcher,
    )

    public val networkRoomManager: LavaNetworkRoomManager = LavaNetworkRoomManager(
        loom = loom,
        peerId = peerId,
        dispatcher = dispatcher,
    )

    public val syncCoordinator: LavaSyncCoordinator = LavaSyncCoordinator(
        networkRoomManager = networkRoomManager,
        identityStore = identityRepository.identityStore,
        deviceRegistryStore = identityRepository.deviceRegistryStore,
        contactStore = identityRepository.contactStore,
        treeStore = treeRepository.treeStore,
        accessPolicyStore = accessRepository.accessPolicyStore,
        documentStore = documentStore,
        keyManagementService = accessRepository.keyManagementService,
        presenceService = presenceService,
        dispatcher = dispatcher,
    )

    public val devicePairingCoordinator: LavaDevicePairingCoordinator = LavaDevicePairingCoordinator(
        loom = loom,
        identityStore = identityRepository.identityStore,
        deviceRegistryStore = identityRepository.deviceRegistryStore,
        dispatcher = dispatcher,
    )

    public val networkDiagnosticsService: LavaNetworkDiagnosticsService = LavaNetworkDiagnosticsService(
        networkRoomManager = networkRoomManager,
        syncCoordinator = syncCoordinator,
        treeStore = treeRepository.treeStore,
        dispatcher = dispatcher,
    )

    init {
        documentRepository.syncRepository = syncRepository
    }

    override fun close() {
        val _ = runCatching { networkDiagnosticsService.close() }
        val _ = runCatching { devicePairingCoordinator.close() }
        val _ = runCatching { syncCoordinator.close() }
        val _ = runCatching { networkRoomManager.close() }
        val _ = runCatching { projectionPipeline.close() }
        val _ = runCatching { syncRepository.close() }
        val _ = runCatching { sessionManager.close() }
        val _ = runCatching { documentRepository.close() }
        val _ = runCatching { presenceService.close() }
        val _ = runCatching { documentStore.close() }
        val _ = runCatching { accessRepository.close() }
        val _ = runCatching { treeRepository.close() }
        val _ = runCatching { identityRepository.close() }
        val _ = runCatching { store.close() }
    }
}
