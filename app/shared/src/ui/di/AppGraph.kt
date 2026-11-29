package io.github.ptitjes.lava.ui.di

import com.slack.circuit.foundation.Circuit
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Includes
import dev.zacsweers.metro.Multibinds
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.ui.contracts.AppBootstrap
import io.github.ptitjes.lava.ui.contracts.AppLifecycle
import io.github.ptitjes.lava.ui.contracts.TreeViewStateStore
import io.github.ptitjes.lava.ui.contracts.WorkbenchWindowCoordinator

@SingleIn(AppScope::class)
@DependencyGraph(AppScope::class)
public interface AppGraph {
    public val circuit: Circuit
    public val bootstrap: AppBootstrap
    public val lifecycle: AppLifecycle

    @Suppress("unused") public val treeViewStateStore: TreeViewStateStore
    public val workbenchWindowCoordinator: WorkbenchWindowCoordinator

    public fun close() {
        lifecycle.close()
    }

    @DependencyGraph.Factory
    public fun interface Factory {
        public fun create(
            @Includes coreGraph: CoreGraph,
        ): AppGraph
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
}
