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
                assertEquals(expectedBundle.toQrString(), state.qrPayload)
                assertEquals(
                    persona.id.value,
                    InceptionBundle.parse(state.bundleText).personaId,
                )
                assertEquals(
                    persona.id.value,
                    InceptionBundle.parse(state.qrPayload).personaId,
                )

                state.eventSink(PersonaBackupSettingsScreen.Event.CopyBundle)
                val copiedBundle = awaitItem()
                assertTrue(copiedBundle.isBundleCopied)

                copiedBundle.eventSink(PersonaBackupSettingsScreen.Event.CopyQr)
                val copiedQr = awaitItem()
                assertTrue(copiedQr.isQrCopied)

                copiedQr.eventSink(
                    PersonaBackupSettingsScreen.Event.SavedFile("/tmp/persona-backup.json"),
                )
                val saved = awaitItem()
                assertEquals("/tmp/persona-backup.json", saved.savedFilePath)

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

    composeUiTest("PersonaBackupSettingsUi renders public Inception bundle and dispatches QR, file, and copy actions") {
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
                            qrPayload = "lava-inception-v1:deadbeef",
                            eventSink = { events.add(it) },
                        ),
                    onSaveFile = { suggestedName, content ->
                        assertEquals("persona-bob.json", suggestedName)
                        assertEquals(bundleJson, content)
                        "/tmp/persona-bob.json"
                    },
                )
            }
        }

        onNodeWithText("Public Inception Backup").assertIsDisplayed()
        onNodeWithText("persona:bob").assertIsDisplayed()

        onNodeWithText("Copy QR").performClick()
        onNodeWithText("Save File").performClick()
        onNodeWithText("Copy Bundle").performClick()

        assertTrue(events.contains(PersonaBackupSettingsScreen.Event.CopyQr))
        assertTrue(
            events.contains(
                PersonaBackupSettingsScreen.Event.SavedFile("/tmp/persona-bob.json"),
            ),
        )
        assertTrue(events.contains(PersonaBackupSettingsScreen.Event.CopyBundle))
    }
}
