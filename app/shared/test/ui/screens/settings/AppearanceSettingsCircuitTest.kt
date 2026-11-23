package io.github.ptitjes.lava.ui.screens.settings

import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.di.CoreGraph
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.settings.AppearanceSettings
import io.github.ptitjes.lava.core.settings.SettingsSlice
import io.github.ptitjes.lava.core.settings.ThemeMode
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.ui.di.AppGraph
import io.github.ptitjes.lava.ui.workbench.InMemoryWorkbenchGeometryStorage
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import us.tractat.kuilt.core.PeerId

val AppearanceSettingsCircuitTest by testSuite {
    testSuite("Circuit DI resolution") {
        test("AppGraph.circuit resolves AppearanceSettingsPresenter and AppearanceSettingsUi") {
            val coreGraph =
                createGraphFactory<CoreGraph.Factory>()
                    .create(
                        store = InMemoryDurableStore(),
                        projectionDriver = null,
                        peerId = "peer-settings-test",
                        loom = InMemoryMeshLoom(selfPeerId = PeerId("peer-settings-test")),
                        dispatcher = Dispatchers.Default,
                    )
            val appGraph =
                createGraphFactory<AppGraph.Factory>()
                    .create(
                        coreGraph = coreGraph,
                        workbenchGeometryStorage = InMemoryWorkbenchGeometryStorage(),
                    )
            coreGraph.start()
            try {
                val circuit = appGraph.circuit
                assertNotNull(circuit)

                val presenter =
                    circuit.presenter(
                        AppearanceSettingsScreen,
                        FakeNavigator(AppearanceSettingsScreen),
                    )
                assertNotNull(presenter)

                val ui = circuit.ui(AppearanceSettingsScreen)
                assertNotNull(ui)
            } finally {
                appGraph.close()
                coreGraph.close()
            }
        }
    }

    testSuite("Presenter state and mutations") {
        test("reflects replicated StateFlow updates and persists SelectThemeMode") {
            val stateFlow = MutableStateFlow(AppearanceSettings())
            val slice =
                object : SettingsSlice<AppearanceSettings> {
                    override val state: StateFlow<AppearanceSettings> = stateFlow.asStateFlow()

                    override suspend fun update(
                        transform: (AppearanceSettings) -> AppearanceSettings
                    ) {
                        stateFlow.update(transform)
                    }
                }
            val presenter = AppearanceSettingsPresenter(slice)

            presenter.test {
                val initial = awaitItem()
                assertEquals(ThemeMode.SYSTEM, initial.themeMode)

                // User selects Dark theme
                initial.eventSink(AppearanceSettingsScreen.Event.SelectThemeMode(ThemeMode.DARK))
                val updated = awaitItem()
                assertEquals(ThemeMode.DARK, updated.themeMode)
                assertEquals(ThemeMode.DARK, stateFlow.value.themeMode)

                // Replicated update arrives from another device
                stateFlow.value = AppearanceSettings(themeMode = ThemeMode.LIGHT)
                val replicated = awaitItem()
                assertEquals(ThemeMode.LIGHT, replicated.themeMode)

                cancelAndIgnoreRemainingEvents()
            }
        }
    }
}
