package io.github.ptitjes.lava.ui.di

import app.cash.sqldelight.db.SqlDriver
import com.slack.circuit.foundation.Circuit
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Multibinds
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
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.sync.NetworkDiagnosticsService
import io.github.ptitjes.lava.core.sync.SyncCoordinator
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.core.tree.TreeViewStateStore
import io.github.ptitjes.lava.core.workspace.InMemoryWorkspaceGeometryStorage
import io.github.ptitjes.lava.core.workspace.WorkspaceGeometryStorage
import io.github.ptitjes.lava.ui.screens.editor.DocumentStageAdapter
import io.github.ptitjes.lava.ui.screens.editor.DocumentStageRegistry
import kotlinx.coroutines.CoroutineDispatcher
import us.tractat.kuilt.core.Loom

public interface AppGraph : AutoCloseable {
    public val store: DurableStore
    public val projectionDriver: SqlDriver?
    public val peerId: String
    public val dispatcher: CoroutineDispatcher
    public val treeStore: TreeStore
    public val treeViewStateStore: TreeViewStateStore
    public val documentStore: DocumentStore
    public val documentTypeRegistry: DocumentTypeRegistry
    public val documentTypeHandlers: Map<String, DocumentTypeHandler<*>>
    public val documentStageRegistry: DocumentStageRegistry
    public val documentStageAdapters: Map<String, DocumentStageAdapter>
    public val searchQueryService: SearchQueryService
    public val identityStore: IdentityStore
    public val contactStore: ContactStore
    public val deviceRegistryStore: DeviceRegistryStore
    public val accessPolicyStore: AccessPolicyStore
    public val keyManagementService: KeyManagementService
    public val inviteService: InviteService
    public val presenceService: PresenceService
    public val networkRoomManager: NetworkRoomManager
    public val syncCoordinator: SyncCoordinator
    public val devicePairingCoordinator: DevicePairingCoordinator
    public val networkDiagnosticsService: NetworkDiagnosticsService
    public val projectionPipeline: ProjectionPipeline
    public val loom: Loom

    public val circuit: Circuit
    public val workspaceGeometryStorage: WorkspaceGeometryStorage

    override fun close() {
        val _ = runCatching { networkDiagnosticsService.close() }
        val _ = runCatching { devicePairingCoordinator.close() }
        val _ = runCatching { syncCoordinator.close() }
        val _ = runCatching { networkRoomManager.close() }
        val _ = runCatching { projectionPipeline.close() }
        val _ = runCatching { searchQueryService.close() }
        val _ = runCatching { presenceService.close() }
        val _ = runCatching { (documentStore as? AutoCloseable)?.close() }
        val _ = runCatching { accessPolicyStore.close() }
        val _ = runCatching { treeStore.close() }
        val _ = runCatching { treeViewStateStore.close() }
        val _ = runCatching { (loom as? AutoCloseable)?.close() }
        val _ = runCatching { store.close() }
    }

    public suspend fun closeGraph() {
        val _ = runCatching { networkDiagnosticsService.close() }
        val _ = runCatching { devicePairingCoordinator.close() }
        val _ = runCatching { syncCoordinator.close() }
        val _ = runCatching { networkRoomManager.close() }
        val _ = runCatching { projectionPipeline.close() }
        val _ = runCatching { searchQueryService.close() }
        val _ = runCatching { presenceService.close() }
        val _ = runCatching { documentStore.close() }
        val _ = runCatching { accessPolicyStore.close() }
        val _ = runCatching { treeStore.close() }
        val _ = runCatching { treeViewStateStore.close() }
        val _ = runCatching { (loom as? AutoCloseable)?.close() }
        val _ = runCatching { store.close() }
    }
}

@ContributesTo(AppScope::class)
public interface CircuitGraphModule {
    @Multibinds(allowEmpty = true) public fun presenterFactories(): Set<Presenter.Factory>

    @Multibinds(allowEmpty = true) public fun uiFactories(): Set<Ui.Factory>

    @SingleIn(AppScope::class)
    @Provides
    public fun provideCircuit(
        presenterFactories: Set<Presenter.Factory>,
        uiFactories: Set<Ui.Factory>,
    ): Circuit {
        return Circuit.Builder()
            .addPresenterFactories(presenterFactories)
            .addUiFactories(uiFactories)
            .build()
    }

    @SingleIn(AppScope::class)
    @Provides
    public fun provideWorkspaceGeometryStorage(): WorkspaceGeometryStorage =
        InMemoryWorkspaceGeometryStorage()

    @SingleIn(AppScope::class)
    @Provides
    public fun provideReplicaId(peerId: String): us.tractat.kuilt.crdt.ReplicaId =
        us.tractat.kuilt.crdt.ReplicaId(peerId)
}

public expect fun getPlatformAppGraph(): AppGraph
