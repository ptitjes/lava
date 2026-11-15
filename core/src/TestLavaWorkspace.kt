package io.github.ptitjes.lava.core

import app.cash.sqldelight.db.SqlDriver
import io.github.ptitjes.lava.core.access.LavaAccessPolicyStore
import io.github.ptitjes.lava.core.access.LavaInviteService
import io.github.ptitjes.lava.core.access.LavaKeyManagementService
import io.github.ptitjes.lava.core.document.LavaDocumentStore
import io.github.ptitjes.lava.core.identity.LavaContactStore
import io.github.ptitjes.lava.core.identity.LavaDevicePairingCoordinator
import io.github.ptitjes.lava.core.identity.LavaDeviceRegistryStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaNetworkRoomManager
import io.github.ptitjes.lava.core.presence.LavaPresenceService
import io.github.ptitjes.lava.core.projection.LavaSearchQueryService
import io.github.ptitjes.lava.core.repository.ProjectionPipeline
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.sync.LavaNetworkDiagnosticsService
import io.github.ptitjes.lava.core.sync.LavaSyncCoordinator
import io.github.ptitjes.lava.core.tree.LavaTreeStore
import io.github.ptitjes.lava.core.tree.LavaTreeViewStateStore
import io.github.ptitjes.lava.core.util.defaultSqliteDispatcher
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Lightweight composition helper that wires the deep Domain Stores, Services, and Coordinators over
 * Category 2 infrastructure seams ([DurableStore], optional SQLite [SqlDriver], and [Loom]) for
 * unit and multi-service integration tests.
 */
@OptIn(ExperimentalAtomicApi::class)
public class TestLavaWorkspace(
    public val store: DurableStore = InMemoryDurableStore(),
    public val peerId: ReplicaId = ReplicaId("peer-default"),
    public val userId: String = peerId.value,
    public val projectionDriver: SqlDriver? = null,
    public val loom: Loom = InMemoryMeshLoom(PeerId(peerId.value)),
    public val evictionTimeoutMs: Long = 0L,
    public val debounceTimeoutMs: Long = 0L,
    public val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    public val sqliteDispatcher: CoroutineDispatcher = defaultSqliteDispatcher,
) {

    private val closed = AtomicBoolean(false)

    public val identityStore: LavaIdentityStore =
        LavaIdentityStore(
            store = store,
            dispatcher = dispatcher,
        )

    public val contactStore: LavaContactStore =
        LavaContactStore(
            store = store,
            dispatcher = dispatcher,
        )

    public val deviceRegistryStore: LavaDeviceRegistryStore =
        LavaDeviceRegistryStore(
            store = store,
            identityStore = identityStore,
            dispatcher = dispatcher,
        )

    public val treeStore: LavaTreeStore =
        LavaTreeStore(
            store = store,
            peerId = peerId,
            dispatcher = dispatcher,
        )

    public val treeViewStateStore: LavaTreeViewStateStore = LavaTreeViewStateStore()

    public val keyManagementService: LavaKeyManagementService =
        LavaKeyManagementService(
            store = store,
            identityStore = identityStore,
            dispatcher = dispatcher,
        )

    public val inviteService: LavaInviteService = LavaInviteService()

    public val accessPolicyStore: LavaAccessPolicyStore =
        LavaAccessPolicyStore(
            store = store,
            keyManagementService = keyManagementService,
            inviteService = inviteService,
            identityStore = identityStore,
            peerId = peerId,
            userId = userId,
            dispatcher = dispatcher,
        )

    public val documentStore: LavaDocumentStore =
        LavaDocumentStore(
            store = store,
            peerId = peerId,
            evictionTimeoutMs = evictionTimeoutMs,
            debounceTimeoutMs = debounceTimeoutMs,
            dispatcher = dispatcher,
        )

    public val presenceService: LavaPresenceService =
        LavaPresenceService(
            localPeerId = peerId,
            dispatcher = dispatcher,
        )

    public val projectionPipeline: ProjectionPipeline =
        ProjectionPipeline(
            store = store,
            treeStore = treeStore,
            documentStore = documentStore,
            projectionDriver = projectionDriver,
            peerId = peerId,
            userId = userId,
            dispatcher = dispatcher,
            sqliteDispatcher = sqliteDispatcher,
        )

    public val searchQueryService: LavaSearchQueryService =
        LavaSearchQueryService(
            projectionPipeline = projectionPipeline,
            dispatcher = dispatcher,
        )

    public val networkRoomManager: LavaNetworkRoomManager =
        LavaNetworkRoomManager(
            loom = loom,
            peerId = peerId,
            dispatcher = dispatcher,
        )

    public val syncCoordinator: LavaSyncCoordinator =
        LavaSyncCoordinator(
            networkRoomManager = networkRoomManager,
            identityStore = identityStore,
            deviceRegistryStore = deviceRegistryStore,
            contactStore = contactStore,
            treeStore = treeStore,
            accessPolicyStore = accessPolicyStore,
            documentStore = documentStore,
            keyManagementService = keyManagementService,
            presenceService = presenceService,
            dispatcher = dispatcher,
        )

    public val devicePairingCoordinator: LavaDevicePairingCoordinator =
        LavaDevicePairingCoordinator(
            loom = loom,
            identityStore = identityStore,
            deviceRegistryStore = deviceRegistryStore,
            dispatcher = dispatcher,
        )

    public val networkDiagnosticsService: LavaNetworkDiagnosticsService =
        LavaNetworkDiagnosticsService(
            syncCoordinator = syncCoordinator,
            networkRoomManager = networkRoomManager,
            treeStore = treeStore,
        )

    public suspend fun close() {
        if (!closed.compareAndSet(false, true)) {
            return
        }
        val _ = runCatching { networkDiagnosticsService.close() }
        val _ = runCatching { devicePairingCoordinator.close() }
        val _ = runCatching { syncCoordinator.close() }
        val _ = runCatching { networkRoomManager.close() }
        val _ = runCatching { searchQueryService.close() }
        val _ = runCatching { projectionPipeline.close() }
        val _ = runCatching { presenceService.close() }
        val _ = runSuspendCatching { documentStore.close() }
        val _ = runCatching { accessPolicyStore.close() }
        val _ = runCatching { treeViewStateStore.close() }
        val _ = runCatching { treeStore.close() }
        val _ = runCatching { (loom as? AutoCloseable)?.close() }
        val _ = runCatching { store.close() }
    }
}
