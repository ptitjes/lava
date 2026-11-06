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
import io.github.ptitjes.lava.core.identity.DevicePairingCoordinator
import io.github.ptitjes.lava.core.net.NetworkRoomManager
import io.github.ptitjes.lava.core.repository.AccessRepository
import io.github.ptitjes.lava.core.repository.DocumentRepository
import io.github.ptitjes.lava.core.repository.IdentityRepository
import io.github.ptitjes.lava.core.repository.ProjectionPipeline
import io.github.ptitjes.lava.core.repository.SearchRepository
import io.github.ptitjes.lava.core.repository.SyncRepository
import io.github.ptitjes.lava.core.repository.TreeRepository
import io.github.ptitjes.lava.core.session.DocumentSessionManager
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.sync.NetworkDiagnosticsService
import io.github.ptitjes.lava.core.sync.SyncCoordinator
import io.github.ptitjes.lava.core.workspace.InMemoryWorkspaceGeometryStorage
import io.github.ptitjes.lava.core.workspace.WorkspaceGeometryStorage
import kotlinx.coroutines.CoroutineDispatcher
import us.tractat.kuilt.core.Loom

public interface AppGraph : AutoCloseable {
    public val store: DurableStore
    public val projectionDriver: SqlDriver?
    public val peerId: String
    public val dispatcher: CoroutineDispatcher
    public val treeRepository: TreeRepository
    public val documentRepository: DocumentRepository
    public val searchRepository: SearchRepository
    public val identityRepository: IdentityRepository
    public val accessRepository: AccessRepository
    public val syncRepository: SyncRepository
    public val networkRoomManager: NetworkRoomManager
    public val syncCoordinator: SyncCoordinator
    public val devicePairingCoordinator: DevicePairingCoordinator
    public val networkDiagnosticsService: NetworkDiagnosticsService
    public val sessionManager: DocumentSessionManager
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
        val _ = runCatching { searchRepository.close() }
        val _ = runCatching { syncRepository.close() }
        val _ = runCatching { sessionManager.close() }
        val _ = runCatching { documentRepository.close() }
        val _ = runCatching { accessRepository.close() }
        val _ = runCatching { treeRepository.close() }
        val _ = runCatching { identityRepository.close() }
        val _ = runCatching { (loom as? AutoCloseable)?.close() }
        val _ = runCatching { store.close() }
    }
}

@ContributesTo(AppScope::class)
public interface CircuitGraphModule {
    @Multibinds(allowEmpty = true)
    public fun presenterFactories(): Set<Presenter.Factory>

    @Multibinds(allowEmpty = true)
    public fun uiFactories(): Set<Ui.Factory>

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
}

public expect fun getPlatformAppGraph(): AppGraph
