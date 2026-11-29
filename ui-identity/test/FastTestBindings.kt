package io.github.ptitjes.lava.ui.identity

import app.cash.sqldelight.db.SqlDriver
import com.slack.circuit.foundation.Circuit
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Includes
import dev.zacsweers.metro.Multibinds
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.createDynamicGraphFactory
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.foundation.di.CoreConfig
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.storage.DurableStore
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.ui.contracts.SettingsNode
import io.github.ptitjes.lava.ui.contracts.SettingsPanel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId

@BindingContainer
internal class FastTestBindings(
    private val userId: String = "local-user",
    private val documentEvictionTimeoutMs: Long = 0L,
    private val documentDebounceTimeoutMs: Long = 0L,
) {
    @SingleIn(CoreScope::class)
    @Provides
    fun provideFastCoreConfig(): CoreConfig =
        CoreConfig(
            documentEvictionTimeoutMs = documentEvictionTimeoutMs,
            documentDebounceTimeoutMs = documentDebounceTimeoutMs,
            userId = userId,
        )
}

internal fun createTestCoreGraph(
    store: DurableStore = InMemoryDurableStore(),
    projectionDriver: SqlDriver? = null,
    database: LavaDatabase = runBlocking { LavaDatabase.open(LavaDatabase.IN_MEMORY_PATH) },
    peerId: String = "peer-default",
    loom: Loom = InMemoryMeshLoom(selfPeerId = PeerId(peerId)),
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    userId: String = "local-user",
    documentEvictionTimeoutMs: Long = 0L,
    documentDebounceTimeoutMs: Long = 0L,
    autoStart: Boolean = true,
): CoreGraph {
    val graph =
        createDynamicGraphFactory<CoreGraph.Factory>(
                FastTestBindings(
                    userId = userId,
                    documentEvictionTimeoutMs = documentEvictionTimeoutMs,
                    documentDebounceTimeoutMs = documentDebounceTimeoutMs,
                )
            )
            .create(
                store = store,
                projectionDriver = projectionDriver,
                database = database,
                peerId = peerId,
                loom = loom,
                dispatcher = dispatcher,
                config =
                    CoreConfig(
                        documentEvictionTimeoutMs = documentEvictionTimeoutMs,
                        documentDebounceTimeoutMs = documentDebounceTimeoutMs,
                        userId = userId,
                    ),
            )
    if (autoStart) {
        graph.start()
    }
    return graph
}

@DependencyGraph(AppScope::class)
internal interface IdentityTestGraph {
    val bootstrap: io.github.ptitjes.lava.ui.contracts.AppBootstrap
    val circuit: Circuit
    val settingsNodes: Set<SettingsNode>
    val settingsPanels: Set<SettingsPanel>

    @Multibinds(allowEmpty = true) val settingsNodesMultibinding: Set<SettingsNode>

    @Multibinds(allowEmpty = true) val settingsPanelsMultibinding: Set<SettingsPanel>

    @Provides
    @SingleIn(AppScope::class)
    fun provideCircuit(
        presenterFactories: Set<Presenter.Factory>,
        uiFactories: Set<Ui.Factory>,
    ): Circuit =
        Circuit.Builder()
            .addPresenterFactories(presenterFactories)
            .addUiFactories(uiFactories)
            .build()

    @DependencyGraph.Factory
    fun interface Factory {
        fun create(@Includes coreGraph: CoreGraph): IdentityTestGraph
    }
}

internal fun createIdentityTestGraph(coreGraph: CoreGraph): IdentityTestGraph =
    createGraphFactory<IdentityTestGraph.Factory>().create(coreGraph)
