package io.github.ptitjes.lava.ui.di

import com.slack.circuit.foundation.Circuit
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Multibinds
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.LavaEngine
import io.github.ptitjes.lava.core.circuit.CircuitPresenterFactory
import io.github.ptitjes.lava.core.circuit.DevicePairingPresenter
import io.github.ptitjes.lava.core.circuit.DocumentEditorPresenter
import io.github.ptitjes.lava.core.circuit.EditorGridPresenter
import io.github.ptitjes.lava.core.circuit.InMemoryWorkspaceGeometryStorage
import io.github.ptitjes.lava.core.circuit.NetworkDiagnosticsPresenter
import io.github.ptitjes.lava.core.circuit.OmnisearchPresenter
import io.github.ptitjes.lava.core.circuit.PeerKeyringPresenter
import io.github.ptitjes.lava.core.circuit.RootAccessPolicyPresenter
import io.github.ptitjes.lava.core.circuit.TreeNavigatorPresenter
import io.github.ptitjes.lava.core.circuit.WorkbenchPresenter
import io.github.ptitjes.lava.core.circuit.WorkspaceGeometryStorage
import io.github.ptitjes.lava.core.repository.AccessRepository
import io.github.ptitjes.lava.core.repository.DocumentRepository
import io.github.ptitjes.lava.core.repository.IdentityRepository
import io.github.ptitjes.lava.core.repository.SearchRepository
import io.github.ptitjes.lava.core.repository.SyncRepository
import io.github.ptitjes.lava.core.repository.TreeRepository
import io.github.ptitjes.lava.core.session.DocumentSessionManager
import us.tractat.kuilt.core.Loom

public interface AppGraph {
    public val engine: LavaEngine
    public val treeRepository: TreeRepository
    public val documentRepository: DocumentRepository
    public val searchRepository: SearchRepository
    public val identityRepository: IdentityRepository
    public val accessRepository: AccessRepository
    public val syncRepository: SyncRepository
    public val sessionManager: DocumentSessionManager
    public val loom: Loom

    public val circuit: Circuit
    public val workspaceGeometryStorage: WorkspaceGeometryStorage

    public val presenterFactory: CircuitPresenterFactory
    public val workbenchPresenterFactory: WorkbenchPresenter.Factory
    public val treeNavigatorPresenterFactory: TreeNavigatorPresenter.Factory
    public val documentEditorPresenterFactory: DocumentEditorPresenter.Factory
    public val omnisearchPresenterFactory: OmnisearchPresenter.Factory
    public val peerKeyringPresenterFactory: PeerKeyringPresenter.Factory
    public val rootAccessPolicyPresenterFactory: RootAccessPolicyPresenter.Factory
    public val devicePairingPresenterFactory: DevicePairingPresenter.Factory
    public val networkDiagnosticsPresenterFactory: NetworkDiagnosticsPresenter.Factory
    public val editorGridPresenterFactory: EditorGridPresenter.Factory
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
    ): Circuit = Circuit.Builder()
        .addPresenterFactories(presenterFactories)
        .addUiFactories(uiFactories)
        .build()

    @SingleIn(AppScope::class)
    @Provides
    public fun provideWorkspaceGeometryStorage(): WorkspaceGeometryStorage =
        InMemoryWorkspaceGeometryStorage()
}

public expect fun getPlatformAppGraph(): AppGraph
