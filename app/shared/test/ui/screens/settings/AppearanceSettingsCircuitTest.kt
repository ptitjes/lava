package io.github.ptitjes.lava.ui.screens.settings

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.settings.AppearanceSettings
import io.github.ptitjes.lava.core.settings.SettingsKey
import io.github.ptitjes.lava.core.settings.SettingsScope
import io.github.ptitjes.lava.core.settings.SettingsSlice
import io.github.ptitjes.lava.core.settings.SettingsStore
import io.github.ptitjes.lava.core.settings.SettingsTree
import io.github.ptitjes.lava.core.settings.ThemeMode
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import io.github.ptitjes.lava.ui.di.AppGraph
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.Patch

@OptIn(ExperimentalTestApi::class)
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

                val settingsPresenter =
                    circuit.presenter(
                        SettingsScreen(),
                        FakeNavigator(SettingsScreen()),
                    )
                assertNotNull(settingsPresenter)

                settingsPresenter.test {
                    val state = awaitItem() as SettingsScreen.State
                    val appearanceNode =
                        state.rootNodes.find { it.node.id == SettingsNodeId("appearance") }
                    assertNotNull(appearanceNode, "Appearance node should be in settings tree")
                    assertEquals("Appearance", appearanceNode.node.titleKey)

                    val themePanel =
                        appearanceNode.panels.find { it.id == SettingsPanelId("appearance.theme") }
                    assertNotNull(themePanel, "Theme panel should be in appearance node")
                    assertEquals(AppearanceSettingsScreen, themePanel.screen)
                    cancelAndIgnoreRemainingEvents()
                }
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
            val fakeStore =
                object : SettingsStore {
                    override val patches: SharedFlow<Patch<SettingsTree>> =
                        MutableSharedFlow<Patch<SettingsTree>>().asSharedFlow()

                    @Suppress("UNCHECKED_CAST")
                    override fun <T : Any> slice(
                        key: SettingsKey<T>,
                        scope: SettingsScope?,
                    ): SettingsSlice<T> = slice as SettingsSlice<T>

                    override suspend fun encodeState(): ByteArray = byteArrayOf()

                    override suspend fun applyRemoteState(bytes: ByteArray) {}

                    override suspend fun applyPatch(patch: Patch<SettingsTree>) {}

                    override suspend fun pruneDevice(deviceId: String) {}
                }
            val presenter = AppearanceSettingsPresenter(fakeStore)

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

    testSuite("AppearanceSettingsUi Compose rendering") {
        test("renders SectionCard, SettingBox, and triggers SelectThemeMode event") {
            var selectedMode: ThemeMode? = null
            val state =
                AppearanceSettingsScreen.State(
                    themeMode = ThemeMode.SYSTEM,
                    eventSink = { event ->
                        if (event is AppearanceSettingsScreen.Event.SelectThemeMode) {
                            selectedMode = event.themeMode
                        }
                    },
                )

            runComposeUiTest {
                setContent {
                    LavaTheme {
                        AppearanceSettingsUi(state)
                    }
                }

                onNodeWithText("Appearance").assertExists()
                onNodeWithText("Theme").assertExists()
                onNodeWithText("Dark").assertExists()
                onNodeWithText("Dark").performClick()
                assertEquals(ThemeMode.DARK, selectedMode)
            }
        }
    }
}
