package io.github.ptitjes.lava.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.settings.HubSettings
import io.github.ptitjes.lava.core.settings.SettingsKey
import io.github.ptitjes.lava.core.settings.SettingsScope
import io.github.ptitjes.lava.core.settings.SettingsSlice
import io.github.ptitjes.lava.core.settings.SettingsStore
import io.github.ptitjes.lava.core.settings.SettingsTree
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import us.tractat.kuilt.crdt.Patch

@OptIn(ExperimentalTestApi::class)
val HubSettingsCircuitTest by testSuite(testConfig = TestConfig.composeUiTest()) {
    testSuite("Presenter state and mutations") {
        test("reflects replicated StateFlow updates and persists HubSettings events") {
            val stateFlow = MutableStateFlow(HubSettings())
            val slice =
                object : SettingsSlice<HubSettings> {
                    override val state: StateFlow<HubSettings> = stateFlow.asStateFlow()

                    override suspend fun update(transform: (HubSettings) -> HubSettings) {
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
            val presenter = HubSettingsPresenter(fakeStore)

            presenter.test {
                val initial = awaitItem()
                assertNull(initial.hubUrl)
                assertNull(initial.pinnedCaCertificate)
                assertFalse(initial.isConfigured)

                // User updates Hub URL
                initial.eventSink(
                    HubSettingsScreen.Event.UpdateHubUrl("wss://hub.example.com/ws"),
                )
                val withUrl = awaitItem()
                assertEquals("wss://hub.example.com/ws", withUrl.hubUrl)
                assertTrue(withUrl.isConfigured)
                assertEquals("wss://hub.example.com/ws", stateFlow.value.hubUrl)

                // User updates pinned CA certificate
                withUrl.eventSink(
                    HubSettingsScreen.Event.UpdatePinnedCaCertificate(
                        "-----BEGIN CERTIFICATE-----\nMIIB...\n-----END CERTIFICATE-----",
                    ),
                )
                val withCert = awaitItem()
                assertEquals(
                    "-----BEGIN CERTIFICATE-----\nMIIB...\n-----END CERTIFICATE-----",
                    withCert.pinnedCaCertificate,
                )
                assertTrue(withCert.isConfigured)

                // User clears settings
                withCert.eventSink(HubSettingsScreen.Event.ClearHubSettings)
                val cleared = awaitItem()
                assertNull(cleared.hubUrl)
                assertNull(cleared.pinnedCaCertificate)
                assertFalse(cleared.isConfigured)

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    testSuite("HubSettingsUi Compose rendering") {
        composeUiTest("renders Hub configuration and clear button") {
            var cleared = false
            val state =
                HubSettingsScreen.State(
                    hubUrl = "wss://hub.example.com/ws",
                    pinnedCaCertificate = null,
                    isConfigured = true,
                    eventSink = { event ->
                        if (event is HubSettingsScreen.Event.ClearHubSettings) {
                            cleared = true
                        }
                    },
                )

            setContent {
                LavaTheme {
                    HubSettingsUi(state)
                }
            }

            onNodeWithText("WebSocket Hub Relay").assertExists()
            onNodeWithText("Hub Server URL").assertExists()
            onNodeWithText("Pinned CA Certificate").assertExists()
            onNodeWithText("Clear Hub Configuration").assertExists()
            onNodeWithText("Clear Hub Configuration").performClick()
            assertTrue(cleared)
        }

        composeUiTest("hides PEM editor and shows notice when supportsCustomCaPinning is false") {
            val state =
                HubSettingsScreen.State(
                    hubUrl = "wss://hub.example.com/ws",
                    pinnedCaCertificate = "-----BEGIN CERTIFICATE-----\nMIIB\n-----END CERTIFICATE-----",
                    isConfigured = true,
                    supportsCustomCaPinning = false,
                    eventSink = {},
                )

            setContent {
                LavaTheme {
                    HubSettingsUi(state)
                }
            }

            onNodeWithText("Pinned CA Certificate").assertExists()
            onNodeWithText(
                "Custom CA certificate pinning is not supported on this platform. " +
                    "Only system-trusted CAs can be used for Hub connections.",
            ).assertExists()
            onNodeWithText(
                "A pinned CA certificate is currently configured; " +
                    "Hub connections will refuse to dial until it is cleared.",
            ).assertExists()
            onNodeWithText("-----BEGIN CERTIFICATE-----\n...\n-----END CERTIFICATE-----")
                .assertDoesNotExist()
        }

        composeUiTest("renders inside a vertically scrollable container") {
            val state =
                HubSettingsScreen.State(
                    hubUrl = null,
                    pinnedCaCertificate = null,
                    isConfigured = false,
                    supportsCustomCaPinning = true,
                    eventSink = {},
                )

            setContent {
                LavaTheme {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        HubSettingsUi(state)
                    }
                }
            }

            onNodeWithText("WebSocket Hub Relay").assertExists()
            onNodeWithText("Pinned CA Certificate").assertExists()
        }
    }
}
