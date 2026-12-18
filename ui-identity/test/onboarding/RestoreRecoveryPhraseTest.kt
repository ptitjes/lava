package io.github.ptitjes.lava.ui.identity.onboarding

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.identity.createTestCoreGraph
import io.github.ptitjes.lava.core.identity.UserIdentity
import io.github.ptitjes.lava.core.settings.DeviceProfileSettings
import io.github.ptitjes.lava.core.settings.SecuritySettings
import io.github.ptitjes.lava.core.settings.SettingsScope
import io.github.ptitjes.lava.core.settings.UserProfileSettings
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import us.tractat.kuilt.store.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
val RestoreRecoveryPhraseTest by testSuite(testConfig = TestConfig.composeUiTest()) {

    test("RestoreRecoveryPhrasePresenter validates phrase, re-derives exact UserIdentity, persists settings, starts CoreGraph, and opens Workbench") {
        val (originalIdentity, originalPhrase) = UserIdentity.generateWithRecoveryPhrase()
        val store = InMemoryDurableStore()
        val coreGraph = createTestCoreGraph(store = store, autoStart = false)
        val navigator = FakeNavigator(RestoreRecoveryPhraseScreen)
        var coreStarted = false

        val presenter =
            RestoreRecoveryPhrasePresenter(
                identityStore = coreGraph.identityStore,
                deviceRegistryStore = coreGraph.deviceRegistryStore,
                settingsStore = coreGraph.settingsStore,
                treeStore = coreGraph.treeStore,
                onStartCore = { coreStarted = true },
                defaultDeviceNameProvider = { "restored-host" },
                navigator = navigator,
            )

        presenter.test {
            var state = awaitItem()
            assertEquals(RestoreRecoveryPhraseScreen.Step.RECOVERY_PHRASE, state.step)
            assertEquals("restored-host", state.deviceName)
            assertFalse(state.canAdvanceFromPhrase)

            // Enter valid 24-word recovery phrase
            state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdatePhraseInput(originalPhrase.phrase))
            state = awaitItem()
            assertTrue(state.canAdvanceFromPhrase)

            state.eventSink(RestoreRecoveryPhraseScreen.Event.NextFromPhrase)
            // Validated -> advances to Step 2 (NAMES)
            do {
                state = awaitItem()
            } while (state.isValidatingPhrase)
            assertFalse(state.isValidatingPhrase)
            assertNull(state.phraseError)
            assertEquals(RestoreRecoveryPhraseScreen.Step.NAMES, state.step)

            // Update display name and device name
            state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdateDisplayName("Alice"))
            state = awaitItem()
            assertEquals("Alice", state.displayName)

            state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdateDeviceName("Alice Restored"))
            state = awaitItem()
            assertEquals("Alice Restored", state.deviceName)

            state.eventSink(RestoreRecoveryPhraseScreen.Event.NextFromNames)
            state = awaitItem()
            assertEquals(RestoreRecoveryPhraseScreen.Step.BIOMETRIC_PREFERENCE, state.step)
            assertFalse(state.biometricLockEnabled)

            // Enable biometric lock and complete
            state.eventSink(RestoreRecoveryPhraseScreen.Event.ToggleBiometricLock(true))
            state = awaitItem()
            assertTrue(state.biometricLockEnabled)

            state.eventSink(RestoreRecoveryPhraseScreen.Event.Complete)
            val submittingState = awaitItem()
            assertTrue(submittingState.isSubmitting)

            val doneState = awaitItem()
            assertFalse(doneState.isSubmitting)

            val resetEvent = navigator.awaitResetRoot()
            assertEquals(WorkbenchScreen(showUsageTourPrompt = true), resetEvent.newRoot)
            assertTrue(coreStarted)

            // Verify restored identity matches original User Master Identity
            val identityState = coreGraph.identityStore.identityState.value
            assertNotNull(identityState)
            assertEquals(originalIdentity.userId, identityState.userId)
            assertNotNull(identityState.masterPublicKeyHex)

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
            assertEquals("Alice Restored", deviceProfile.deviceName)
            assertEquals("Alice Restored", coreGraph.deviceRegistryStore.getCurrentDeviceName())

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

    test("RestoreRecoveryPhrasePresenter restores Persona identity when Inception bundle is provided") {
        val store1 = InMemoryDurableStore()
        val coreGraph1 = createTestCoreGraph(store = store1, autoStart = false)
        val phrase = io.github.ptitjes.lava.core.identity.RecoveryPhrase.generate()
        val (originalPersona, inceptionBundle) = coreGraph1.identityStore.mintPersona(phrase, "Original Device")

        val store2 = InMemoryDurableStore()
        val coreGraph2 = createTestCoreGraph(store = store2, autoStart = false)
        val navigator = FakeNavigator(RestoreRecoveryPhraseScreen)

        val presenter =
            RestoreRecoveryPhrasePresenter(
                identityStore = coreGraph2.identityStore,
                deviceRegistryStore = coreGraph2.deviceRegistryStore,
                settingsStore = coreGraph2.settingsStore,
                treeStore = coreGraph2.treeStore,
                onStartCore = {},
                defaultDeviceNameProvider = { "restored-device" },
                navigator = navigator,
            )

        presenter.test {
            var state = awaitItem()
            state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdatePhraseInput(phrase.phrase))
            state = awaitItem()
            state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdateInceptionBundleInput(inceptionBundle.toText()))
            state = awaitItem()

            state.eventSink(RestoreRecoveryPhraseScreen.Event.NextFromPhrase)
            do {
                state = awaitItem()
            } while (state.isValidatingPhrase)
            assertEquals(RestoreRecoveryPhraseScreen.Step.NAMES, state.step)

            state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdateDisplayName("Bob"))
            state = awaitItem()
            state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdateDeviceName("Bob Replacement"))
            state = awaitItem()

            state.eventSink(RestoreRecoveryPhraseScreen.Event.NextFromNames)
            state = awaitItem()
            assertEquals(RestoreRecoveryPhraseScreen.Step.BIOMETRIC_PREFERENCE, state.step)

            state.eventSink(RestoreRecoveryPhraseScreen.Event.Complete)
            val submittingState = awaitItem()
            assertTrue(submittingState.isSubmitting)
            val doneState = awaitItem()
            assertFalse(doneState.isSubmitting)

            val recoveredPersona = coreGraph2.identityStore.getActivePersona()
            assertNotNull(recoveredPersona)
            assertEquals(originalPersona.id, recoveredPersona.id)

            cancelAndIgnoreRemainingEvents()
        }

        coreGraph1.close()
        coreGraph2.close()
    }

    test("RestoreRecoveryPhrasePresenter shows clear validation errors on invalid word count, unknown words, and checksum failure") {
        val (_, validPhrase) = UserIdentity.generateWithRecoveryPhrase()
        val store = InMemoryDurableStore()
        val coreGraph = createTestCoreGraph(store = store, autoStart = false)
        val navigator = FakeNavigator(RestoreRecoveryPhraseScreen)

        val presenter =
            RestoreRecoveryPhrasePresenter(
                identityStore = coreGraph.identityStore,
                deviceRegistryStore = coreGraph.deviceRegistryStore,
                settingsStore = coreGraph.settingsStore,
                treeStore = coreGraph.treeStore,
                onStartCore = {},
                defaultDeviceNameProvider = { "test-host" },
                navigator = navigator,
            )

        presenter.test {
            var state = awaitItem()

            // 1. Invalid word count
            state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdatePhraseInput("abandon ability able"))
            state = awaitItem()
            state.eventSink(RestoreRecoveryPhraseScreen.Event.NextFromPhrase)
            do {
                state = awaitItem()
            } while (state.isValidatingPhrase) // error
            assertEquals(RestoreRecoveryPhraseScreen.Step.RECOVERY_PHRASE, state.step)
            assertTrue(state.phraseError?.contains("24") == true)

            // 2. Unknown word
            val unknownWords = validPhrase.words.dropLast(1) + "notawordxyz"
            state.eventSink(
                RestoreRecoveryPhraseScreen.Event.UpdatePhraseInput(unknownWords.joinToString(" ")),
            )
            state = awaitItem()
            assertNull(state.phraseError)
            state.eventSink(RestoreRecoveryPhraseScreen.Event.NextFromPhrase)
            do {
                state = awaitItem()
            } while (state.isValidatingPhrase) // error
            assertEquals(RestoreRecoveryPhraseScreen.Step.RECOVERY_PHRASE, state.step)
            assertTrue(state.phraseError?.contains("notawordxyz") == true)

            // 3. Checksum failure (swap two different words or replace last word with another valid word)
            val replacement = if (validPhrase.words.last() == "abandon") "ability" else "abandon"
            val badChecksumWords = validPhrase.words.dropLast(1) + replacement
            state.eventSink(
                RestoreRecoveryPhraseScreen.Event.UpdatePhraseInput(
                    badChecksumWords.joinToString(" "),
                ),
            )
            state = awaitItem()
            state.eventSink(RestoreRecoveryPhraseScreen.Event.NextFromPhrase)
            do {
                state = awaitItem()
            } while (state.isValidatingPhrase) // error
            assertEquals(RestoreRecoveryPhraseScreen.Step.RECOVERY_PHRASE, state.step)
            assertTrue(state.phraseError?.contains("checksum", ignoreCase = true) == true)

            cancelAndIgnoreRemainingEvents()
        }

        coreGraph.close()
    }

    composeUiTest("RestoreRecoveryPhraseUi renders Step 1 with phrase input and error, and dispatches events") {
        val events = mutableListOf<RestoreRecoveryPhraseScreen.Event>()

        
            setContent {
                LavaTheme {
                    RestoreRecoveryPhraseUi(
                        state =
                            RestoreRecoveryPhraseScreen.State(
                                step = RestoreRecoveryPhraseScreen.Step.RECOVERY_PHRASE,
                                phraseInput = "",
                                phraseError = "Invalid recovery phrase checksum",
                                eventSink = { events.add(it) },
                            ),
                    )
                }
            }

            onNodeWithText("Step 1 of 3").assertIsDisplayed()
            onNodeWithText("Invalid recovery phrase checksum").assertIsDisplayed()

            onAllNodes(hasSetTextAction())[0].performTextInput("abandon ability")
            waitForIdle()
            assertTrue(
                events.contains(RestoreRecoveryPhraseScreen.Event.UpdatePhraseInput("abandon ability")),
            )
        
    }

    composeUiTest("RestoreRecoveryPhraseUi renders Step 3 and dispatches Complete") {
        val events = mutableListOf<RestoreRecoveryPhraseScreen.Event>()

        
            setContent {
                LavaTheme {
                    RestoreRecoveryPhraseUi(
                        state =
                            RestoreRecoveryPhraseScreen.State(
                                step = RestoreRecoveryPhraseScreen.Step.BIOMETRIC_PREFERENCE,
                                biometricLockEnabled = false,
                                eventSink = { events.add(it) },
                            ),
                    )
                }
            }

            onNodeWithText("Step 3 of 3").assertIsDisplayed()
            onNodeWithText("Enable biometric lock").performClick()
            onNodeWithText("Restore Vault").performClick()

            assertTrue(
                events.contains(RestoreRecoveryPhraseScreen.Event.ToggleBiometricLock(true)),
            )
            assertTrue(events.contains(RestoreRecoveryPhraseScreen.Event.Complete))
        
    }
}
