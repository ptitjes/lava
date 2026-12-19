package io.github.ptitjes.lava.core.di

import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.createDynamicGraphFactory
import io.github.ptitjes.lava.core.access.AccessPolicyStore
import io.github.ptitjes.lava.core.access.InviteService
import io.github.ptitjes.lava.core.access.KeyManagementService
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.document.DocumentTypeHandler
import io.github.ptitjes.lava.core.document.DocumentTypeRegistry
import io.github.ptitjes.lava.core.foundation.di.CoreConfig
import io.github.ptitjes.lava.core.foundation.di.CoreLifecycle
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.core.foundation.storage.PrefixedDurableStore
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.DevicePairingCoordinator
import io.github.ptitjes.lava.core.identity.DeviceRegistryStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.net.ActAsProvider
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.NetworkRoomManager
import io.github.ptitjes.lava.core.net.RoomAdmissionPolicy
import io.github.ptitjes.lava.core.presence.PresenceService
import io.github.ptitjes.lava.core.settings.SettingsStore
import io.github.ptitjes.lava.core.sync.NetworkDiagnosticsService
import io.github.ptitjes.lava.core.sync.SyncCoordinator
import io.github.ptitjes.lava.core.tree.ProjectionPipeline
import io.github.ptitjes.lava.core.tree.ProjectionService
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.core.tree.projection.SearchQueryService
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.store.DurableStore
import us.tractat.kuilt.store.InMemoryDurableStore

@SingleIn(CoreScope::class)
@DependencyGraph(CoreScope::class)
public interface TestSyncGraph {
    public val store: DurableStore
    public val database: LavaDatabase
    public val peerId: String
    public val replicaId: ReplicaId
    public val dispatcher: CoroutineDispatcher
    public val loom: Loom
    public val deviceKeyStore: DeviceKeyStore
    public val revocationList: RevocationList
    public val personaStore: PersonaStore
    public val personaCache: PersonaCache
    public val roomAdmissionPolicy: RoomAdmissionPolicy
    public val actAsProvider: ActAsProvider
    public val config: CoreConfig

    public val treeStore: TreeStore
    public val documentStore: DocumentStore
    public val documentTypeRegistry: DocumentTypeRegistry
    public val documentTypeHandlers: Map<String, DocumentTypeHandler<*>>
    public val searchQueryService: SearchQueryService
    public val identityStore: IdentityStore
    public val contactStore: ContactStore
    public val deviceRegistryStore: DeviceRegistryStore
    public val settingsStore: SettingsStore
    public val accessPolicyStore: AccessPolicyStore
    public val keyManagementService: KeyManagementService
    public val inviteService: InviteService
    public val presenceService: PresenceService
    public val networkRoomManager: NetworkRoomManager
    public val syncCoordinator: SyncCoordinator
    public val devicePairingCoordinator: DevicePairingCoordinator
    public val networkDiagnosticsService: NetworkDiagnosticsService
    public val projectionPipeline: ProjectionPipeline
    public val projectionService: ProjectionService
    public val lifecycle: CoreLifecycle

    public fun start() {
        syncCoordinator
        networkDiagnosticsService
        projectionPipeline.scope.launch {
            projectionPipeline.catchUp()
        }
    }

    public suspend fun close() {
        lifecycle.close {
            val _ = runCatching { (loom as? AutoCloseable)?.close() }
            val _ = runCatching { database.close() }
        }
    }

    @DependencyGraph.Factory
    public interface Factory {
        public fun create(
            @Provides store: DurableStore,
            @Provides database: LavaDatabase,
            @Provides peerId: String,
            @Provides loom: Loom,
            @Provides deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
            @Provides revocationList: RevocationList = RevocationList.inMemory(),
            @Provides personaStore: PersonaStore,
            @Provides personaCache: PersonaCache = PersonaCache.inMemory(bound = 1024),
            @Provides dispatcher: CoroutineDispatcher,
            @Provides config: CoreConfig = CoreConfig(),
        ): TestSyncGraph
    }
}

@BindingContainer
internal class FastTestBindings(
    private val userId: String = "local-user",
    private val documentEvictionTimeoutMs: Long = 0L,
    private val documentDebounceTimeoutMs: Long = 0L,
) {
    @SingleIn(CoreScope::class)
    @Provides
    fun provideFastCoreConfig(): CoreConfig =
        CoreConfig(
            documentEvictionTimeoutMs = documentEvictionTimeoutMs,
            documentDebounceTimeoutMs = documentDebounceTimeoutMs,
            userId = userId,
            joinAttemptTimeoutMs = 300L,
        )
}

internal suspend fun createTestCoreGraph(
    store: DurableStore = InMemoryDurableStore(),
    database: LavaDatabase? = null,
    peerId: String = "peer-default",
    loom: Loom = InMemoryMeshLoom(selfPeerId = PeerId(peerId)),
    deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
    revocationList: RevocationList? = null,
    personaStore: PersonaStore? = null,
    personaCache: PersonaCache? = null,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    userId: String = "local-user",
    documentEvictionTimeoutMs: Long = 0L,
    documentDebounceTimeoutMs: Long = 0L,
    autoStart: Boolean = true,
): TestSyncGraph {
    val resolvedDatabase = database ?: LavaDatabase.open(LavaDatabase.IN_MEMORY_PATH)
    val resolvedRevocationList = revocationList ?: RevocationList.open(PrefixedDurableStore(store))
    val resolvedPersonaStore =
        personaStore ?: PersonaStore.open(PrefixedDurableStore(store), deviceKeyStore)
    val resolvedPersonaCache =
        personaCache ?: PersonaCache.inMemory(bound = 1024, keys = deviceKeyStore)
    val graph =
        createDynamicGraphFactory<TestSyncGraph.Factory>(
                FastTestBindings(
                    userId = userId,
                    documentEvictionTimeoutMs = documentEvictionTimeoutMs,
                    documentDebounceTimeoutMs = documentDebounceTimeoutMs,
                )
            )
            .create(
                store = store,
                database = resolvedDatabase,
                peerId = peerId,
                loom = loom,
                deviceKeyStore = deviceKeyStore,
                revocationList = resolvedRevocationList,
                personaStore = resolvedPersonaStore,
                personaCache = resolvedPersonaCache,
                dispatcher = dispatcher,
                config =
                    CoreConfig(
                        documentEvictionTimeoutMs = documentEvictionTimeoutMs,
                        documentDebounceTimeoutMs = documentDebounceTimeoutMs,
                        userId = userId,
                        joinAttemptTimeoutMs = 300L,
                    ),
            )
    if (autoStart) {
        graph.start()
    }
    return graph
}
