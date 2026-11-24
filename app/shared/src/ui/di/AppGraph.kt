package io.github.ptitjes.lava.ui.di

import app.cash.sqldelight.db.SqlDriver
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
import io.github.ptitjes.lava.core.di.CoreGraph
import io.github.ptitjes.lava.ui.screens.tree.TreeViewStateStore
import io.github.ptitjes.lava.ui.workbench.InMemoryWorkbenchGeometryStorage
import io.github.ptitjes.lava.ui.workbench.SqliteWorkbenchGeometryStorage
import io.github.ptitjes.lava.ui.workbench.WorkbenchGeometryStorage
import io.github.ptitjes.lava.ui.workbench.WorkbenchWindowCoordinator

@SingleIn(AppScope::class)
@DependencyGraph(AppScope::class)
public interface AppGraph {
    public val circuit: Circuit

    @Suppress("unused") public val treeViewStateStore: TreeViewStateStore
    public val workbenchWindowCoordinator: WorkbenchWindowCoordinator

    public fun close() {
        val _ = runCatching { workbenchWindowCoordinator.close() }
        val _ = runCatching { treeViewStateStore.close() }
    }

    @DependencyGraph.Factory
    public fun interface Factory {
        public fun create(
            @Includes coreGraph: CoreGraph,
        ): AppGraph
    }

    @SingleIn(AppScope::class)
    @Provides
    public fun provideWorkbenchGeometryStorage(
        projectionDriver: SqlDriver?,
    ): WorkbenchGeometryStorage =
        projectionDriver?.let { SqliteWorkbenchGeometryStorage(it) }
            ?: InMemoryWorkbenchGeometryStorage()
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
