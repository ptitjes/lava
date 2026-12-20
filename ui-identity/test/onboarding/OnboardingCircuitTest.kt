package io.github.ptitjes.lava.ui.identity.onboarding

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.foundation.storage.write
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.identity.StoredProfileIdentity
import io.github.ptitjes.lava.ui.contracts.DevicePairingScreen
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.identity.IdentityTestGraph
import io.github.ptitjes.lava.ui.identity.createTestCoreGraph
import io.github.ptitjes.lava.ui.kit.LavaUiCapabilities
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.store.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
val OnboardingCircuitTest by testSuite(testConfig = TestConfig.composeUiTest()) {

    test("SplashPresenter routes to OnboardingHubScreen on first launch without starting CoreGraph") {
        val store = InMemoryDurableStore()
        val coreGraph = createTestCoreGraph(store = store, autoStart = false)
        val appGraph = createGraphFactory<IdentityTestGraph.Factory>().create(coreGraph = coreGraph)
        val navigator = FakeNavigator(SplashScreen)
        var coreStarted = false

        val presenter = SplashPresenter(
            bootstrap = appGraph.bootstrap,
            onStartCore = { coreStarted = true },
            navigator = navigator,
        )

        presenter.test {
            val state = awaitItem()
            assertTrue(state.isChecking)
            val resetEvent = navigator.awaitResetRoot()
            assertEquals(OnboardingHubScreen, resetEvent.newRoot)
            assertFalse(coreStarted)
            cancelAndIgnoreRemainingEvents()
        }

        coreGraph.close()
        coreGraph.close()
    }

    test("SplashPresenter starts CoreGraph and routes to WorkbenchScreen on returning launch") {
        val store = InMemoryDurableStore()
        store.write(
            LavaIdentityStore.Companion.SelfIdentityKey,
            StoredProfileIdentity(
                peerId = ReplicaId("peer-1"),
                personaId = "persona:test-1",
                inceptionWireHex = "00",
                deviceDidKey = "did:key:zDnTest1",
                deviceEncryptionPrivateKeyHex = "04",
                deviceEncryptionPublicKeyHex = "05",
            ),
        )
        val coreGraph = createTestCoreGraph(store = store, autoStart = false)
        val appGraph = createGraphFactory<IdentityTestGraph.Factory>().create(coreGraph = coreGraph)
        val navigator = FakeNavigator(SplashScreen)
        var coreStarted = false

        val presenter = SplashPresenter(
            bootstrap = appGraph.bootstrap,
            onStartCore = { coreStarted = true },
            navigator = navigator,
        )

        presenter.test {
            awaitItem()
            val resetEvent = navigator.awaitResetRoot()
            assertEquals(WorkbenchScreen(), resetEvent.newRoot)
            assertTrue(coreStarted)
            cancelAndIgnoreRemainingEvents()
        }

        coreGraph.close()
        coreGraph.close()
    }

    test("OnboardingHubPresenter routes to pairing, create vault, and restore screens") {
        val navigator = FakeNavigator(OnboardingHubScreen)
        val presenter = OnboardingHubPresenter(navigator = navigator)

        presenter.test {
            val state = awaitItem()

            state.eventSink(OnboardingHubScreen.Event.PairExistingDevice)
            assertEquals(
                DevicePairingScreen(
                    initialMode = DevicePairingScreen.Mode.HOST_ENROLL,
                    enrollOnly = true,
                ),
                navigator.awaitNextScreen(),
            )

            state.eventSink(OnboardingHubScreen.Event.CreateLocalVault)
            assertEquals(CreateLocalVaultScreen, navigator.awaitNextScreen())

            state.eventSink(OnboardingHubScreen.Event.RestoreFromRecoveryPhrase)
            assertEquals(RestoreRecoveryPhraseScreen, navigator.awaitNextScreen())

            cancelAndIgnoreRemainingEvents()
        }
    }

    composeUiTest("OnboardingHubPresenter routes PairExistingDevice to SCANNER_AUTHORIZE on phone") {
        val navigator = FakeNavigator(OnboardingHubScreen)
        val presenter = OnboardingHubPresenter(navigator = navigator)
        lateinit var state: OnboardingHubScreen.State

        setContent {
            CompositionLocalProvider(
                LocalLavaUiCapabilities provides LavaUiCapabilities(isTouchPlatform = true),
            ) {
                state = presenter.present()
            }
        }

        runOnIdle {
            state.eventSink(OnboardingHubScreen.Event.PairExistingDevice)
        }

        assertEquals(
            DevicePairingScreen(
                initialMode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE,
                enrollOnly = true,
            ),
            navigator.awaitNextScreen(),
        )
    }

    composeUiTest("OnboardingHubUi renders primary tiles and secondary restore action and dispatches events") {
        val events = mutableListOf<OnboardingHubScreen.Event>()

        
            setContent {
                LavaTheme {
                    OnboardingHubUi(
                        state = OnboardingHubScreen.State(
                            eventSink = { events.add(it) },
                        ),
                    )
                }
            }

            onNodeWithText("I already have Lava on a device").assertIsDisplayed().performClick()
            onNodeWithText("I don't have any existing Lava vault").assertIsDisplayed().performClick()
            onNodeWithText("Restore from recovery phrase").assertIsDisplayed().performClick()

            assertEquals(
                listOf(
                    OnboardingHubScreen.Event.PairExistingDevice,
                    OnboardingHubScreen.Event.CreateLocalVault,
                    OnboardingHubScreen.Event.RestoreFromRecoveryPhrase,
                ),
                events,
            )
        
    }
}
