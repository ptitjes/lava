package io.github.ptitjes.lava.core.di

import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.access.AccessPolicyStore
import io.github.ptitjes.lava.core.access.InviteService
import io.github.ptitjes.lava.core.access.KeyManagementService
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.document.DocumentTypeHandler
import io.github.ptitjes.lava.core.document.DocumentTypeRegistry
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.DevicePairingCoordinator
import io.github.ptitjes.lava.core.identity.DeviceRegistryStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.net.NetworkRoomManager
import io.github.ptitjes.lava.core.presence.PresenceService
import io.github.ptitjes.lava.core.projection.SearchQueryService
import io.github.ptitjes.lava.core.repository.ProjectionPipeline
import io.github.ptitjes.lava.core.repository.ProjectionService
import io.github.ptitjes.lava.core.settings.AppearanceSettings
import io.github.ptitjes.lava.core.settings.SettingsScope
import io.github.ptitjes.lava.core.settings.SettingsSlice
import io.github.ptitjes.lava.core.settings.SettingsStore
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.sync.NetworkDiagnosticsService
import io.github.ptitjes.lava.core.sync.SyncCoordinator
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.crdt.ReplicaId

@SingleIn(CoreScope::class)
@DependencyGraph(CoreScope::class)
public interface CoreGraph {
    public val store: DurableStore
    public val projectionDriver: SqlDriver?
    public val peerId: String
    public val replicaId: ReplicaId
    public val dispatcher: CoroutineDispatcher
    public val loom: Loom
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
    public val appearanceSettings: SettingsSlice<AppearanceSettings>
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
        projectionPipeline.scope.launch {
            projectionPipeline.catchUp()
        }
    }

    public suspend fun close() {
        lifecycle.close {
            val _ = runCatching { networkDiagnosticsService.close() }
            val _ = runCatching { devicePairingCoordinator.close() }
            val _ = runCatching { syncCoordinator.close() }
            val _ = runCatching { networkRoomManager.close() }
            val _ = runCatching { projectionPipeline.close() }
            val _ = runCatching { searchQueryService.close() }
            val _ = runCatching { presenceService.close() }
            val _ = runSuspendCatching { documentStore.close() }
            val _ = runCatching { accessPolicyStore.close() }
            val _ = runCatching { treeStore.close() }
            val _ = runCatching { (loom as? AutoCloseable)?.close() }
            val _ = runCatching { store.close() }
            val _ = runCatching { projectionDriver?.close() }
        }
    }

    @DependencyGraph.Factory
    public interface Factory {
        public fun create(
            @Provides store: DurableStore,
            @Provides projectionDriver: SqlDriver?,
            @Provides peerId: String,
            @Provides loom: Loom,
            @Provides dispatcher: CoroutineDispatcher,
            @Provides config: CoreConfig = CoreConfig(),
        ): CoreGraph
    }
}

@OptIn(ExperimentalAtomicApi::class)
@SingleIn(CoreScope::class)
@Inject
public class CoreLifecycle {
    private val closed = AtomicBoolean(false)

    public suspend fun close(block: suspend () -> Unit) {
        if (closed.compareAndSet(expectedValue = false, newValue = true)) {
            block()
        }
    }
}

@ContributesTo(CoreScope::class)
@BindingContainer
public object CoreGraphModule {
    @SingleIn(CoreScope::class)
    @Provides
    public fun provideReplicaId(peerId: String): ReplicaId = ReplicaId(peerId)

    @SingleIn(CoreScope::class)
    @Provides
    public fun provideAppearanceSettings(
        settingsStore: SettingsStore,
    ): SettingsSlice<AppearanceSettings> =
        settingsStore.slice(
            name = "appearance",
            serializer = AppearanceSettings.serializer(),
            scope = SettingsScope.User,
        )
}
