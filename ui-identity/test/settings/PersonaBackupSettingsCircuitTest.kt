package io.github.ptitjes.lava.ui.identity.settings

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.identity.InceptionBundle
import io.github.ptitjes.lava.core.identity.RecoveryPhrase
import io.github.ptitjes.lava.ui.identity.createTestCoreGraph
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import us.tractat.kuilt.store.InMemoryDurableStore

@OptIn(ExperimentalTestApi::class)
val PersonaBackupSettingsCircuitTest by testSuite(testConfig = TestConfig.composeUiTest()) {

    test("PersonaBackupSettingsPresenter loads active InceptionBundle and updates export feedback state") {
        val coreGraph = createTestCoreGraph(store = InMemoryDurableStore(), autoStart = false)
        val phrase = RecoveryPhrase.generate()
        val (persona, expectedBundle) = coreGraph.identityStore.mintPersona(phrase, "Backup Laptop")

        val presenter = PersonaBackupSettingsPresenter(identityStore = coreGraph.identityStore)

        try {
            presenter.test {
                var state = awaitItem()
                while (state.isLoading) {
                    state = awaitItem()
                }

                assertTrue(state.hasBundle)
                assertEquals(persona.id.value, state.personaId)
                assertEquals(expectedBundle.toJson(), state.bundleText)
                assertEquals(
                    persona.id.value,
                    InceptionBundle.parse(state.bundleText).personaId,
                )

                state.eventSink(PersonaBackupSettingsScreen.Event.CopyBundle)
                val copiedBundle = awaitItem()
                assertTrue(copiedBundle.isBundleCopied)

                cancelAndIgnoreRemainingEvents()
            }
        } finally {
            coreGraph.close()
        }
    }

    test("PersonaBackupSettingsPresenter reports no bundle when no identity is persisted") {
        val coreGraph = createTestCoreGraph(store = InMemoryDurableStore(), autoStart = false)
        val presenter = PersonaBackupSettingsPresenter(identityStore = coreGraph.identityStore)

        try {
            presenter.test {
                var state = awaitItem()
                while (state.isLoading) {
                    state = awaitItem()
                }
                assertFalse(state.hasBundle)
                assertFalse(coreGraph.identityStore.hasPersistedIdentity())
                cancelAndIgnoreRemainingEvents()
            }
        } finally {
            coreGraph.close()
        }
    }

    composeUiTest("PersonaBackupSettingsUi omits bundle text field and dispatches Copy Bundle action") {
        val events = mutableListOf<PersonaBackupSettingsScreen.Event>()
        val bundleJson = """{"personaId":"persona:bob","wireHex":"deadbeef"}"""

        setContent {
            LavaTheme {
                PersonaBackupSettingsContent(
                    state =
                        PersonaBackupSettingsScreen.State(
                            isLoading = false,
                            personaId = "persona:bob",
                            bundleText = bundleJson,
                            eventSink = { events.add(it) },
                        ),
                )
            }
        }

        onNodeWithText("Public Inception Backup").assertIsDisplayed()
        onNodeWithText("persona:bob").assertIsDisplayed()
        onNodeWithText("Public Inception Bundle (JSON)").assertDoesNotExist()
        onNodeWithText(bundleJson).assertDoesNotExist()
        onNodeWithText("Copy QR").assertDoesNotExist()
        onNodeWithText("Save File").assertDoesNotExist()

        onNodeWithText("Copy Bundle").performClick()

        assertEquals(
            listOf<PersonaBackupSettingsScreen.Event>(
                PersonaBackupSettingsScreen.Event.CopyBundle,
            ),
            events,
        )
    }
}
