package io.github.ptitjes.lava.ui.identity.onboarding

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.identity.HubInceptionLookup
import io.github.ptitjes.lava.core.identity.HubInceptionLookupException
import io.github.ptitjes.lava.core.identity.HubPersonaRecord
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.RecoveryPhrase
import io.github.ptitjes.lava.core.settings.DeviceProfileSettings
import io.github.ptitjes.lava.core.settings.HubSettings
import io.github.ptitjes.lava.core.settings.SecuritySettings
import io.github.ptitjes.lava.core.settings.SettingsScope
import io.github.ptitjes.lava.core.settings.UserProfileSettings
import io.github.ptitjes.lava.core.settings.set
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.identity.createTestCoreGraph
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import us.tractat.kuilt.identity.DeviceRank
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.PersonaSealingKey
import us.tractat.kuilt.store.InMemoryDurableStore

@OptIn(ExperimentalTestApi::class)
val RestoreRecoveryPhraseTest by testSuite(testConfig = TestConfig.composeUiTest()) {

    test("RestoreRecoveryPhrasePresenter validates phrase, restores Persona, persists settings, starts CoreGraph, and opens Workbench") {
        val originalPhrase = RecoveryPhrase.fromEntropy(ByteArray(32) { (it + 1).toByte() })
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

            // Verify restored identity is a valid Persona
            val identityState = coreGraph.identityStore.identityState.value
            assertNotNull(identityState)
            assertTrue(identityState.userId.startsWith("persona:"))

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
            assertEquals(1, coreGraph.treeStore.roots.value.size)
            assertEquals(RootId.DEFAULT_PERSONAL, coreGraph.treeStore.roots.value.first().rootId)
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
        val validPhrase = RecoveryPhrase.fromEntropy(ByteArray(32) { (it + 2).toByte() })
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

    test("RestoreRecoveryPhrasePresenter prefills HubSettings and restores original Persona via Hub lookup") {
        val originStore = InMemoryDurableStore()
        val originKeyStore = InMemoryDeviceKeyStore()
        val originCore = createTestCoreGraph(store = originStore, deviceKeyStore = originKeyStore, autoStart = false)
        val phrase = RecoveryPhrase.generate()
        val (originPersona, bundle) = originCore.identityStore.mintPersona(phrase, "Original Laptop")

        val originPersonaStore = originCore.identityStore.getPersonaStore()
        val extraDeviceKey = originKeyStore.newPersonaKey()
        originPersonaStore.endorse(
            persona = originPersona.id,
            by = originPersona.key,
            key = extraDeviceKey.id,
            sealingKey = PersonaSealingKey(extraDeviceKey.id.compressedPoint()),
            rank = DeviceRank.Trusted,
        )
        val originStatementsHex =
            checkNotNull(originPersonaStore.graph(originPersona.id)).statements.map {
                it.wire.toHexString()
            }

        val capturedRequests = mutableListOf<Triple<String, String?, String?>>()
        val fakeLookup =
            object : HubInceptionLookup {
                override suspend fun fetchInceptions(
                    hubUrl: String,
                    pinnedCaCertificate: String?,
                    personaId: String?,
                ): List<HubPersonaRecord> {
                    capturedRequests.add(Triple(hubUrl, pinnedCaCertificate, personaId))
                    return listOf(
                        HubPersonaRecord(
                            personaId = bundle.personaId,
                            inceptionWireHex = bundle.wireHex,
                            statementWiresHex = originStatementsHex,
                        ),
                    )
                }
            }

        val targetStore = InMemoryDurableStore()
        val targetCore = createTestCoreGraph(store = targetStore, autoStart = false)
        targetCore.settingsStore
            .slice(HubSettings.Key, SettingsScope.User)
            .set(
                HubSettings(
                    hubUrl = "wss://hub.example.com/ws",
                    pinnedCaCertificate = "-----BEGIN CERTIFICATE-----\nTEST\n-----END CERTIFICATE-----",
                ),
            )

        val navigator = FakeNavigator(RestoreRecoveryPhraseScreen)
        val presenter =
            RestoreRecoveryPhrasePresenter(
                identityStore = targetCore.identityStore,
                deviceRegistryStore = targetCore.deviceRegistryStore,
                settingsStore = targetCore.settingsStore,
                treeStore = targetCore.treeStore,
                onStartCore = {},
                defaultDeviceNameProvider = { "replacement-phone" },
                navigator = navigator,
                hubInceptionLookup = fakeLookup,
                supportsCustomCaPinning = true,
            )

        presenter.test {
            var state = awaitItem()
            assertEquals("wss://hub.example.com/ws", state.hubUrlInput)
            assertEquals(
                "-----BEGIN CERTIFICATE-----\nTEST\n-----END CERTIFICATE-----",
                state.pinnedCaCertificateInput,
            )

            state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdatePhraseInput(phrase.phrase))
            state = awaitItem()
            assertTrue(state.canLookupHub)

            state.eventSink(RestoreRecoveryPhraseScreen.Event.NextFromPhrase)
            do {
                state = awaitItem()
            } while (state.isValidatingPhrase || state.isLookingUpHub)

            assertNull(state.hubLookupError)
            assertEquals(RestoreRecoveryPhraseScreen.Step.NAMES, state.step)
            assertEquals(originPersona.id.value, state.resolvedPersonaId)
            assertEquals(1, capturedRequests.size)
            assertEquals("wss://hub.example.com/ws", capturedRequests[0].first)
            assertFalse(capturedRequests[0].first.contains(phrase.words.first()))

            state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdateDisplayName("Alice"))
            state = awaitItem()
            state.eventSink(RestoreRecoveryPhraseScreen.Event.NextFromNames)
            state = awaitItem()
            assertEquals(RestoreRecoveryPhraseScreen.Step.BIOMETRIC_PREFERENCE, state.step)

            state.eventSink(RestoreRecoveryPhraseScreen.Event.Complete)
            val submitting = awaitItem()
            assertTrue(submitting.isSubmitting)
            val done = awaitItem()
            assertFalse(done.isSubmitting)

            val restoredPersona = targetCore.identityStore.getActivePersona()
            assertNotNull(restoredPersona)
            assertEquals(originPersona.id, restoredPersona.id)
            val restoredGraph = checkNotNull(targetCore.identityStore.getPersonaStore().graph(originPersona.id))
            assertTrue(restoredGraph.isValid(extraDeviceKey.id))
            assertTrue(restoredGraph.isValid(restoredPersona.key.id))

            cancelAndIgnoreRemainingEvents()
        }

        originCore.close()
        targetCore.close()
    }

    test("RestoreRecoveryPhrasePresenter rejects wrong phrase, Hub failure, TLS mismatch, and unsupported pinning cleanly") {
        val realPhrase = RecoveryPhrase.fromEntropy(ByteArray(32) { (it + 5).toByte() })
        val wrongPhrase = RecoveryPhrase.fromEntropy(ByteArray(32) { (it + 6).toByte() })

        val originStore = InMemoryDurableStore()
        val originCore = createTestCoreGraph(store = originStore, autoStart = false)
        val (_, bundle) = originCore.identityStore.mintPersona(realPhrase, "Origin")

        // 1. Mismatched local bundle rejection
        val targetStore1 = InMemoryDurableStore()
        val targetCore1 = createTestCoreGraph(store = targetStore1, autoStart = false)
        val presenter1 =
            RestoreRecoveryPhrasePresenter(
                identityStore = targetCore1.identityStore,
                deviceRegistryStore = targetCore1.deviceRegistryStore,
                settingsStore = targetCore1.settingsStore,
                treeStore = targetCore1.treeStore,
                onStartCore = {},
                defaultDeviceNameProvider = { "host" },
                navigator = FakeNavigator(RestoreRecoveryPhraseScreen),
                hubInceptionLookup = HubInceptionLookup.Unsupported,
                supportsCustomCaPinning = true,
            )

        presenter1.test {
            var state = awaitItem()
            state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdatePhraseInput(wrongPhrase.phrase))
            state = awaitItem()
            state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdateInceptionBundleInput(bundle.toText()))
            state = awaitItem()
            state.eventSink(RestoreRecoveryPhraseScreen.Event.NextFromPhrase)
            do {
                state = awaitItem()
            } while (state.isValidatingPhrase)
            assertEquals(RestoreRecoveryPhraseScreen.Step.RECOVERY_PHRASE, state.step)
            assertTrue(state.bundleError?.contains("does not match", ignoreCase = true) == true)
            assertFalse(targetCore1.identityStore.hasPersistedIdentity())
            assertNull(targetStore1.read(IdentityStore.Companion.SelfIdentityKey))
            cancelAndIgnoreRemainingEvents()
        }

        // 2. Hub unreachable & TLS pin mismatch & missing persona errors
        var mode = "unreachable"
        val errorLookup =
            object : HubInceptionLookup {
                override suspend fun fetchInceptions(
                    hubUrl: String,
                    pinnedCaCertificate: String?,
                    personaId: String?,
                ): List<HubPersonaRecord> =
                    when (mode) {
                        "unreachable" -> throw HubInceptionLookupException.HubUnreachable("Connection refused")
                        "tls" -> throw HubInceptionLookupException.TlsPinMismatch("Pin mismatch")
                        "empty" -> emptyList()
                        "other" -> listOf(HubPersonaRecord(bundle.personaId, bundle.wireHex))
                        else -> emptyList()
                    }
            }

        val targetStore2 = InMemoryDurableStore()
        val targetCore2 = createTestCoreGraph(store = targetStore2, autoStart = false)
        val presenter2 =
            RestoreRecoveryPhrasePresenter(
                identityStore = targetCore2.identityStore,
                deviceRegistryStore = targetCore2.deviceRegistryStore,
                settingsStore = targetCore2.settingsStore,
                treeStore = targetCore2.treeStore,
                onStartCore = {},
                defaultDeviceNameProvider = { "host" },
                navigator = FakeNavigator(RestoreRecoveryPhraseScreen),
                hubInceptionLookup = errorLookup,
                supportsCustomCaPinning = true,
            )

        presenter2.test {
            var state = awaitItem()
            state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdatePhraseInput(wrongPhrase.phrase))
            state = awaitItem()
            state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdateHubUrlInput("wss://hub.example.com/ws"))
            state = awaitItem()

            for ((nextMode, expectedSubstring) in listOf(
                "unreachable" to "Connection refused",
                "tls" to "Pin mismatch",
                "empty" to "No Persona Inception records",
                "other" to "No matching Inception found",
            )) {
                mode = nextMode
                state.eventSink(RestoreRecoveryPhraseScreen.Event.LookupHubInception)
                do {
                    state = awaitItem()
                } while (state.isLookingUpHub)
                assertEquals(RestoreRecoveryPhraseScreen.Step.RECOVERY_PHRASE, state.step)
                assertTrue(
                    state.hubLookupError?.contains(expectedSubstring, ignoreCase = true) == true,
                    "Expected '$expectedSubstring' in '${state.hubLookupError}'",
                )
            }
            assertFalse(targetCore2.identityStore.hasPersistedIdentity())
            assertNull(targetStore2.read(IdentityStore.Companion.SelfIdentityKey))
            cancelAndIgnoreRemainingEvents()
        }

        // 3. Fail-closed custom CA pinning on unsupported platform (never dials network)
        var dialed = false
        val neverDialLookup =
            object : HubInceptionLookup {
                override suspend fun fetchInceptions(
                    hubUrl: String,
                    pinnedCaCertificate: String?,
                    personaId: String?,
                ): List<HubPersonaRecord> {
                    dialed = true
                    return emptyList()
                }
            }
        val targetStore3 = InMemoryDurableStore()
        val targetCore3 = createTestCoreGraph(store = targetStore3, autoStart = false)
        targetCore3.settingsStore
            .slice(HubSettings.Key, SettingsScope.User)
            .set(
                HubSettings(
                    hubUrl = "wss://hub.example.com/ws",
                    pinnedCaCertificate = "-----BEGIN CERTIFICATE-----\nPIN\n-----END CERTIFICATE-----",
                ),
            )
        val presenter3 =
            RestoreRecoveryPhrasePresenter(
                identityStore = targetCore3.identityStore,
                deviceRegistryStore = targetCore3.deviceRegistryStore,
                settingsStore = targetCore3.settingsStore,
                treeStore = targetCore3.treeStore,
                onStartCore = {},
                defaultDeviceNameProvider = { "host" },
                navigator = FakeNavigator(RestoreRecoveryPhraseScreen),
                hubInceptionLookup = neverDialLookup,
                supportsCustomCaPinning = false,
            )

        presenter3.test {
            var state = awaitItem()
            assertFalse(state.supportsCustomCaPinning)
            state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdatePhraseInput(realPhrase.phrase))
            state = awaitItem()
            state.eventSink(RestoreRecoveryPhraseScreen.Event.LookupHubInception)
            do {
                state = awaitItem()
            } while (state.isLookingUpHub)
            assertFalse(dialed)
            assertTrue(state.hubLookupError?.contains("not supported", ignoreCase = true) == true)
            cancelAndIgnoreRemainingEvents()
        }

        originCore.close()
        targetCore1.close()
        targetCore2.close()
        targetCore3.close()
    }

    composeUiTest("RestoreRecoveryPhraseUi renders Hub lookup section, status, errors, and capability gating") {
        val events = mutableListOf<RestoreRecoveryPhraseScreen.Event>()

        setContent {
            LavaTheme {
                RestoreRecoveryPhraseUi(
                    state =
                        RestoreRecoveryPhraseScreen.State(
                            step = RestoreRecoveryPhraseScreen.Step.RECOVERY_PHRASE,
                            phraseInput = "abandon ".repeat(24).trim(),
                            hubUrlInput = "wss://hub.example.com/ws",
                            supportsCustomCaPinning = false,
                            pinnedCaCertificateInput = "PEM",
                            hubLookupError = "Hub TLS certificate pin mismatch",
                            eventSink = { events.add(it) },
                        ),
                )
            }
        }

        onNodeWithText("Hub Recovery Lookup (optional)").assertIsDisplayed()
        onNodeWithText("Look up on Hub").performScrollTo().assertIsDisplayed().performClick()
        onNodeWithText("Hub TLS certificate pin mismatch").performScrollTo().assertIsDisplayed()
        onNodeWithText(
            "Custom CA certificate pinning is not supported on this platform. " +
                "Only system-trusted CAs can be used for Hub lookup.",
        ).performScrollTo().assertIsDisplayed()
        assertTrue(events.contains(RestoreRecoveryPhraseScreen.Event.LookupHubInception))
    }
}
