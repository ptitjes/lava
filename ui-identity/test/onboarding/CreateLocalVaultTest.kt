package io.github.ptitjes.lava.ui.identity.onboarding

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.identity.createTestCoreGraph
import io.github.ptitjes.lava.core.settings.DeviceProfileSettings
import io.github.ptitjes.lava.core.settings.SecuritySettings
import io.github.ptitjes.lava.core.settings.SettingsScope
import io.github.ptitjes.lava.core.settings.UserProfileSettings
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
val CreateLocalVaultTest by testSuite(testConfig = TestConfig.composeUiTest()) {

    test("CreateLocalVaultPresenter gates Step 1 on checkbox, persists all state on Complete, starts CoreGraph, ensures personal Root, and opens Workbench") {
        val store = InMemoryDurableStore()
        val coreGraph = createTestCoreGraph(store = store, autoStart = false)
        val navigator = FakeNavigator(CreateLocalVaultScreen)
        var coreStarted = false

        val presenter =
            CreateLocalVaultPresenter(
                identityStore = coreGraph.identityStore,
                deviceRegistryStore = coreGraph.deviceRegistryStore,
                settingsStore = coreGraph.settingsStore,
                treeStore = coreGraph.treeStore,
                onStartCore = { coreStarted = true },
                defaultDeviceNameProvider = { "test-host" },
                navigator = navigator,
            )

        presenter.test {
            // Initial emission before LaunchedEffect generates phrase, then emission with 24 words
            var state = awaitItem()
            if (state.recoveryWords.isEmpty()) {
                state = awaitItem()
            }
            assertEquals(CreateLocalVaultScreen.Step.RECOVERY_PHRASE, state.step)
            assertEquals(24, state.recoveryWords.size)
            assertEquals("test-host", state.deviceName)
            assertFalse(state.canAdvanceFromPhrase)

            // Attempting to advance before checking the box does nothing
            state.eventSink(CreateLocalVaultScreen.Event.NextFromPhrase)
            expectNoEvents()

            // Copy phrase
            state.eventSink(CreateLocalVaultScreen.Event.CopyPhrase)
            state = awaitItem()
            assertTrue(state.isPhraseCopied)

            // Check "I have saved my recovery phrase" and advance
            state.eventSink(CreateLocalVaultScreen.Event.ToggleSavedPhrase(true))
            state = awaitItem()
            assertTrue(state.canAdvanceFromPhrase)

            state.eventSink(CreateLocalVaultScreen.Event.NextFromPhrase)
            state = awaitItem()
            assertEquals(CreateLocalVaultScreen.Step.NAMES, state.step)

            // Update display name and device name
            state.eventSink(CreateLocalVaultScreen.Event.UpdateDisplayName("Alice"))
            state = awaitItem()
            assertEquals("Alice", state.displayName)

            state.eventSink(CreateLocalVaultScreen.Event.UpdateDeviceName("Alice Laptop"))
            state = awaitItem()
            assertEquals("Alice Laptop", state.deviceName)

            state.eventSink(CreateLocalVaultScreen.Event.NextFromNames)
            state = awaitItem()
            assertEquals(CreateLocalVaultScreen.Step.BIOMETRIC_PREFERENCE, state.step)
            assertFalse(state.biometricLockEnabled)

            // Enable biometric lock and complete
            state.eventSink(CreateLocalVaultScreen.Event.ToggleBiometricLock(true))
            state = awaitItem()
            assertTrue(state.biometricLockEnabled)

            state.eventSink(CreateLocalVaultScreen.Event.Complete)
            // Submitting state
            val submittingState = awaitItem()
            assertTrue(submittingState.isSubmitting)
            // Completion state
            val doneState = awaitItem()
            assertFalse(doneState.isSubmitting)

            val resetEvent = navigator.awaitResetRoot()
            assertEquals(WorkbenchScreen(showUsageTourPrompt = true), resetEvent.newRoot)
            assertTrue(coreStarted)

            // Verify persisted identity
            val identityState = coreGraph.identityStore.identityState.value
            assertNotNull(identityState)

            // Verify User Settings (Display Name)
            val userProfile =
                coreGraph.settingsStore
                    .slice(UserProfileSettings.Key, SettingsScope.User)
                    .state
                    .value
            assertEquals("Alice", userProfile.displayName)

            // Verify Device Settings & DeviceRegistryStore (Device Name)
            val deviceProfile =
                coreGraph.settingsStore
                    .slice(DeviceProfileSettings.Key, SettingsScope.CurrentDevice)
                    .state
                    .value
            assertEquals("Alice Laptop", deviceProfile.deviceName)
            assertEquals("Alice Laptop", coreGraph.deviceRegistryStore.getCurrentDeviceName())

            // Verify Local-Only Settings (Biometric Lock Preference)
            val securitySettings =
                coreGraph.settingsStore
                    .slice(SecuritySettings.Key, SettingsScope.LocalOnly)
                    .state
                    .value
            assertTrue(securitySettings.biometricLockEnabled)

            // Verify default personal Root exists
            assertTrue(coreGraph.treeStore.roots.value.isNotEmpty())
            assertEquals("Personal", coreGraph.treeStore.roots.value.first().name)

            cancelAndIgnoreRemainingEvents()
        }

        coreGraph.close()
    }

    test("CreateLocalVaultUi renders Step 1 with 24 words, copy button, and checkbox gate") {
        val events = mutableListOf<CreateLocalVaultScreen.Event>()
        val words = List(24) { "word${it + 1}" }

        runComposeUiTest {
            setContent {
                LavaTheme {
                    CreateLocalVaultUi(
                        state =
                            CreateLocalVaultScreen.State(
                                step = CreateLocalVaultScreen.Step.RECOVERY_PHRASE,
                                recoveryWords = words,
                                hasSavedPhrase = false,
                                eventSink = { events.add(it) },
                            ),
                    )
                }
            }

            onNodeWithText("Step 1 of 3").assertIsDisplayed()
            onNodeWithText("1. word1").assertIsDisplayed()
            onNodeWithText("24. word24").assertIsDisplayed()

            // Continue is disabled when checkbox is unchecked
            onNodeWithText("Continue").performClick()
            assertFalse(events.contains(CreateLocalVaultScreen.Event.NextFromPhrase))

            onNodeWithText("Copy recovery phrase").performClick()
            onNodeWithText("I have saved my recovery phrase").performClick()

            assertTrue(events.contains(CreateLocalVaultScreen.Event.CopyPhrase))
            assertTrue(events.contains(CreateLocalVaultScreen.Event.ToggleSavedPhrase(true)))
        }
    }

    test("CreateLocalVaultUi renders Step 2 and Step 3 and dispatches input and toggle events") {
        val events = mutableListOf<CreateLocalVaultScreen.Event>()

        runComposeUiTest {
            setContent {
                LavaTheme {
                    CreateLocalVaultUi(
                        state =
                            CreateLocalVaultScreen.State(
                                step = CreateLocalVaultScreen.Step.NAMES,
                                displayName = "",
                                deviceName = "my-host",
                                eventSink = { events.add(it) },
                            ),
                    )
                }
            }

            onNodeWithText("Step 2 of 3").assertIsDisplayed()
            val textFields = onAllNodes(hasSetTextAction())
            textFields[0].performTextInput("Bob")
            textFields[1].performTextReplacement("Bob Desktop")
            onNodeWithText("Continue").performClick()

            assertTrue(events.contains(CreateLocalVaultScreen.Event.UpdateDisplayName("Bob")))
            assertTrue(
                events.contains(CreateLocalVaultScreen.Event.UpdateDeviceName("Bob Desktop")),
            )
            assertTrue(events.contains(CreateLocalVaultScreen.Event.NextFromNames))
        }

        events.clear()
        runComposeUiTest {
            setContent {
                LavaTheme {
                    CreateLocalVaultUi(
                        state =
                            CreateLocalVaultScreen.State(
                                step = CreateLocalVaultScreen.Step.BIOMETRIC_PREFERENCE,
                                biometricLockEnabled = false,
                                eventSink = { events.add(it) },
                            ),
                    )
                }
            }

            onNodeWithText("Step 3 of 3").assertIsDisplayed()
            onNodeWithText("Enable biometric lock").performClick()
            onNodeWithText("Create Vault").performClick()

            assertTrue(events.contains(CreateLocalVaultScreen.Event.ToggleBiometricLock(true)))
            assertTrue(events.contains(CreateLocalVaultScreen.Event.Complete))
        }
    }
}
