package io.github.ptitjes.lava.ui.workbench

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.ui.contracts.AppLifecycle
import io.github.ptitjes.lava.ui.contracts.WorkbenchGeometryStorage

@ContributesTo(AppScope::class)
@BindingContainer
public object WorkbenchBindings {
    @SingleIn(AppScope::class)
    @Provides
    public fun provideWorkbenchGeometryStorage(
        database: LavaDatabase,
    ): WorkbenchGeometryStorage = SqliteWorkbenchGeometryStorage(database)

    @SingleIn(AppScope::class)
    @Provides
    public fun provideWorkbenchWindowCoordinator(
        documentStore: DocumentStore,
        storage: WorkbenchGeometryStorage,
        lifecycle: AppLifecycle,
    ): io.github.ptitjes.lava.ui.contracts.WorkbenchWindowCoordinator =
        WorkbenchWindowCoordinator(
            documentStore = documentStore,
            storage = storage,
            lifecycle = lifecycle,
        )
}
