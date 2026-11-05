package io.github.ptitjes.lava.ui.di

import app.cash.sqldelight.db.SqlDriver
import com.slack.circuit.foundation.Circuit
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.runtime.ui.Ui
import com.slack.circuit.runtime.ui.ui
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
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyPresenter
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyScreen
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyUi
import io.github.ptitjes.lava.ui.screens.diagnostics.NetworkDiagnosticsPresenter
import io.github.ptitjes.lava.ui.screens.diagnostics.NetworkDiagnosticsScreen
import io.github.ptitjes.lava.ui.screens.diagnostics.NetworkDiagnosticsUi
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorPresenter
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorUi
import io.github.ptitjes.lava.ui.screens.grid.EditorGridPresenter
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen
import io.github.ptitjes.lava.ui.screens.grid.EditorGridUi
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringPresenter
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringScreen
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringUi
import io.github.ptitjes.lava.ui.screens.pairing.DevicePairingPresenter
import io.github.ptitjes.lava.ui.screens.pairing.DevicePairingScreen
import io.github.ptitjes.lava.ui.screens.pairing.DevicePairingUi
import io.github.ptitjes.lava.ui.screens.search.OmnisearchPresenter
import io.github.ptitjes.lava.ui.screens.search.OmnisearchScreen
import io.github.ptitjes.lava.ui.screens.search.OmnisearchUi
import io.github.ptitjes.lava.ui.screens.tree.TreeNavigatorPresenter
import io.github.ptitjes.lava.ui.screens.tree.TreeNavigatorScreen
import io.github.ptitjes.lava.ui.screens.tree.TreeNavigatorUi
import io.github.ptitjes.lava.ui.screens.workbench.WorkbenchPresenter
import io.github.ptitjes.lava.ui.screens.workbench.WorkbenchScreen
import io.github.ptitjes.lava.ui.screens.workbench.WorkbenchUi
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
        workbenchFactory: WorkbenchPresenter.Factory,
        treeNavigatorFactory: TreeNavigatorPresenter.Factory,
        documentEditorFactory: DocumentEditorPresenter.Factory,
        omnisearchFactory: OmnisearchPresenter.Factory,
        peerKeyringPresenter: PeerKeyringPresenter,
        rootAccessPolicyFactory: RootAccessPolicyPresenter.Factory,
        devicePairingFactory: DevicePairingPresenter.Factory,
        networkDiagnosticsPresenter: NetworkDiagnosticsPresenter,
        editorGridFactory: EditorGridPresenter.Factory,
    ): Circuit {
        val compositePresenterFactory = Presenter.Factory { screen, navigator, context ->
            when (screen) {
                is WorkbenchScreen -> workbenchFactory.create(screen)
                is TreeNavigatorScreen -> treeNavigatorFactory.create(screen, navigator)
                is DocumentEditorScreen -> documentEditorFactory.create(screen, navigator)
                is OmnisearchScreen -> omnisearchFactory.create(screen, navigator)
                is PeerKeyringScreen -> peerKeyringPresenter
                is RootAccessPolicyScreen -> rootAccessPolicyFactory.create(screen, navigator)
                is DevicePairingScreen -> devicePairingFactory.create(screen)
                is NetworkDiagnosticsScreen -> networkDiagnosticsPresenter
                is EditorGridScreen -> editorGridFactory.create(screen, navigator)
                else -> null
            }
        }

        val compositeUiFactory = Ui.Factory { screen, context ->
            when (screen) {
                is WorkbenchScreen -> ui<WorkbenchScreen.State> { state, modifier -> WorkbenchUi(state, modifier) }
                is TreeNavigatorScreen -> ui<TreeNavigatorScreen.State> { state, modifier -> TreeNavigatorUi(state, modifier) }
                is DocumentEditorScreen -> ui<DocumentEditorScreen.State> { state, modifier -> DocumentEditorUi(state, modifier) }
                is OmnisearchScreen -> ui<OmnisearchScreen.State> { state, modifier -> OmnisearchUi(state, modifier) }
                is PeerKeyringScreen -> ui<PeerKeyringScreen.State> { state, modifier -> PeerKeyringUi(state, modifier) }
                is RootAccessPolicyScreen -> ui<RootAccessPolicyScreen.State> { state, modifier -> RootAccessPolicyUi(state, modifier) }
                is DevicePairingScreen -> ui<DevicePairingScreen.State> { state, modifier -> DevicePairingUi(state, modifier) }
                is NetworkDiagnosticsScreen -> ui<NetworkDiagnosticsScreen.State> { state, modifier -> NetworkDiagnosticsUi(state, modifier) }
                is EditorGridScreen -> ui<EditorGridScreen.State> { state, modifier -> EditorGridUi(state, modifier) }
                else -> null
            }
        }

        return Circuit.Builder()
            .addPresenterFactories(presenterFactories)
            .addPresenterFactory(compositePresenterFactory)
            .addUiFactories(uiFactories)
            .addUiFactory(compositeUiFactory)
            .build()
    }

    @SingleIn(AppScope::class)
    @Provides
    public fun provideWorkspaceGeometryStorage(): WorkspaceGeometryStorage =
        InMemoryWorkspaceGeometryStorage()
}

public expect fun getPlatformAppGraph(): AppGraph
