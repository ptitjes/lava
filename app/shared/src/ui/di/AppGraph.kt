package io.github.ptitjes.lava.ui.di

import app.cash.sqldelight.db.SqlDriver
import com.slack.circuit.foundation.Circuit
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Includes
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Multibinds
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.di.CoreGraph
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.ui.screens.tree.TreeViewStateStore
import io.github.ptitjes.lava.ui.workbench.InMemoryWorkbenchGeometryStorage
import io.github.ptitjes.lava.ui.workbench.SqliteWorkbenchGeometryStorage
import io.github.ptitjes.lava.ui.workbench.WorkbenchGeometryStorage
import io.github.ptitjes.lava.ui.workbench.WorkbenchWindowCoordinator
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

@SingleIn(AppScope::class)
@Inject
public class AppBootstrap(
    private val store: DurableStore,
) {
    public suspend fun isFirstLaunch(): Boolean =
        store.read(LavaIdentityStore.Companion.SelfIdentityKey) == null

    public suspend fun hasPersistedIdentity(): Boolean =
        store.read(LavaIdentityStore.Companion.SelfIdentityKey) != null
}

@OptIn(ExperimentalAtomicApi::class)
@SingleIn(AppScope::class)
@Inject
public class AppLifecycle {
    private val closed = AtomicBoolean(false)
    private val closeables = mutableListOf<() -> Unit>()

    public fun registerCloseable(closeable: () -> Unit) {
        if (!closed.load()) {
            closeables.add(closeable)
        }
    }

    public fun close() {
        if (closed.compareAndSet(expectedValue = false, newValue = true)) {
            for (closeable in closeables.asReversed()) {
                val _ = runCatching { closeable() }
            }
        }
    }
}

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
