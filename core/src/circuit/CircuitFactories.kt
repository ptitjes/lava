package io.github.ptitjes.lava.core.circuit

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

public interface CircuitPresenterFactory {
    public fun createPresenter(screen: CircuitScreen): Presenter<*>?
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
public class LavaCircuitPresenterFactory(
    private val workbenchFactory: WorkbenchPresenter.Factory,
    private val treeNavigatorFactory: TreeNavigatorPresenter.Factory,
    private val documentEditorFactory: DocumentEditorPresenter.Factory,
    private val omnisearchFactory: OmnisearchPresenter.Factory,
    private val peerKeyringFactory: PeerKeyringPresenter.Factory,
    private val rootAccessPolicyFactory: RootAccessPolicyPresenter.Factory,
    private val devicePairingFactory: DevicePairingPresenter.Factory,
    private val networkDiagnosticsFactory: NetworkDiagnosticsPresenter.Factory,
    private val editorGridFactory: EditorGridPresenter.Factory,
) : CircuitPresenterFactory {
    override fun createPresenter(screen: CircuitScreen): Presenter<*>? {
        return when (screen) {
            is WorkbenchScreen -> workbenchFactory.create(screen)
            is TreeNavigatorScreen -> treeNavigatorFactory.create(screen)
            is DocumentEditorScreen -> documentEditorFactory.create(screen)
            is OmnisearchScreen -> omnisearchFactory.create(screen)
            is PeerKeyringScreen -> peerKeyringFactory.create(screen)
            is RootAccessPolicyScreen -> rootAccessPolicyFactory.create(screen, "self")
            is DevicePairingScreen -> devicePairingFactory.create(screen)
            is NetworkDiagnosticsScreen -> networkDiagnosticsFactory.create(screen)
            is EditorGridScreen -> editorGridFactory.create(InMemoryWorkspaceGeometryStorage(), screen)
        }
    }
}
