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
import io.github.ptitjes.lava.core.di.CoreGraph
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
import io.github.ptitjes.lava.ui.screens.editor.DocumentStageAdapter
import io.github.ptitjes.lava.ui.screens.editor.DocumentStageRegistry
import io.github.ptitjes.lava.ui.screens.tree.TreeViewStateStore
import io.github.ptitjes.lava.ui.workbench.InMemoryWorkbenchGeometryStorage
import io.github.ptitjes.lava.ui.workbench.WorkbenchGeometryStorage
import kotlinx.coroutines.CoroutineDispatcher
import us.tractat.kuilt.core.Loom

public interface AppGraph {
    public val coreGraph: CoreGraph

    public val store: DurableStore
        get() = coreGraph.store

    public val projectionDriver: SqlDriver?
        get() = coreGraph.projectionDriver

    public val peerId: String
        get() = coreGraph.peerId

    public val dispatcher: CoroutineDispatcher
        get() = coreGraph.dispatcher

    public val treeStore: TreeStore
        get() = coreGraph.treeStore

    public val treeViewStateStore: TreeViewStateStore
    public val documentStore: DocumentStore
        get() = coreGraph.documentStore

    public val documentTypeRegistry: DocumentTypeRegistry
        get() = coreGraph.documentTypeRegistry

    public val documentTypeHandlers: Map<String, DocumentTypeHandler<*>>
        get() = coreGraph.documentTypeHandlers

    public val documentStageRegistry: DocumentStageRegistry
    public val documentStageAdapters: Map<String, DocumentStageAdapter>
    public val searchQueryService: SearchQueryService
        get() = coreGraph.searchQueryService

    public val identityStore: IdentityStore
        get() = coreGraph.identityStore

    public val contactStore: ContactStore
        get() = coreGraph.contactStore

    public val deviceRegistryStore: DeviceRegistryStore
        get() = coreGraph.deviceRegistryStore

    public val accessPolicyStore: AccessPolicyStore
        get() = coreGraph.accessPolicyStore

    public val keyManagementService: KeyManagementService
        get() = coreGraph.keyManagementService

    public val inviteService: InviteService
        get() = coreGraph.inviteService

    public val presenceService: PresenceService
        get() = coreGraph.presenceService

    public val networkRoomManager: NetworkRoomManager
        get() = coreGraph.networkRoomManager

    public val syncCoordinator: SyncCoordinator
        get() = coreGraph.syncCoordinator

    public val devicePairingCoordinator: DevicePairingCoordinator
        get() = coreGraph.devicePairingCoordinator

    public val networkDiagnosticsService: NetworkDiagnosticsService
        get() = coreGraph.networkDiagnosticsService

    public val projectionPipeline: ProjectionPipeline
        get() = coreGraph.projectionPipeline

    public val loom: Loom
        get() = coreGraph.loom

    public val circuit: Circuit
    public val workbenchGeometryStorage: WorkbenchGeometryStorage

    public suspend fun close() {
        val _ = runCatching { treeViewStateStore.close() }
        coreGraph.close()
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
    public fun provideWorkbenchGeometryStorage(): WorkbenchGeometryStorage =
        InMemoryWorkbenchGeometryStorage()
}

public expect fun getPlatformAppGraph(): AppGraph
