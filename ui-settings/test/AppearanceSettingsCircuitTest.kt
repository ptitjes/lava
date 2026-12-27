package io.github.ptitjes.lava.ui.settings

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.settings.AppearanceSettings
import io.github.ptitjes.lava.core.settings.SettingsKey
import io.github.ptitjes.lava.core.settings.SettingsScope
import io.github.ptitjes.lava.core.settings.SettingsSlice
import io.github.ptitjes.lava.core.settings.SettingsStore
import io.github.ptitjes.lava.core.settings.SettingsTree
import io.github.ptitjes.lava.core.foundation.ThemeMode
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import us.tractat.kuilt.crdt.Patch

@OptIn(ExperimentalTestApi::class)
val AppearanceSettingsCircuitTest by testSuite(testConfig = TestConfig.composeUiTest()) {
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
                assertEquals(true, initial.codeLigatures)

                // User selects Dark theme
                initial.eventSink(AppearanceSettingsScreen.Event.SelectThemeMode(ThemeMode.DARK))
                val updated = awaitItem()
                assertEquals(ThemeMode.DARK, updated.themeMode)
                assertEquals(ThemeMode.DARK, stateFlow.value.themeMode)

                // User disables code ligatures
                updated.eventSink(AppearanceSettingsScreen.Event.SetCodeLigatures(false))
                val ligaturesUpdated = awaitItem()
                assertEquals(false, ligaturesUpdated.codeLigatures)
                assertEquals(false, stateFlow.value.codeLigatures)

                // Replicated update arrives from another device
                stateFlow.value =
                    AppearanceSettings(themeMode = ThemeMode.LIGHT, codeLigatures = true)
                val replicated = awaitItem()
                assertEquals(ThemeMode.LIGHT, replicated.themeMode)
                assertEquals(true, replicated.codeLigatures)

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    testSuite("AppearanceSettingsUi Compose rendering") {
        composeUiTest("renders SectionCard, SettingBox, and triggers SelectThemeMode and SetCodeLigatures events") {
            var selectedMode: ThemeMode? = null
            var codeLigaturesEvent: Boolean? = null
            val state =
                AppearanceSettingsScreen.State(
                    themeMode = ThemeMode.SYSTEM,
                    codeLigatures = true,
                    eventSink = { event ->
                        when (event) {
                            is AppearanceSettingsScreen.Event.SelectThemeMode ->
                                selectedMode = event.themeMode
                            is AppearanceSettingsScreen.Event.SetCodeLigatures ->
                                codeLigaturesEvent = event.enabled
                        }
                    },
                )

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

            onNodeWithText("Code ligatures").assertExists()
            onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
                .performClick()
            assertEquals(false, codeLigaturesEvent)
        }
    }
}
