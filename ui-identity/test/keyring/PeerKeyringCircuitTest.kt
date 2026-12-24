package io.github.ptitjes.lava.keyring

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.test.TestEventSink
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.github.ptitjes.lava.core.identity.ContactCard
import io.github.ptitjes.lava.core.identity.ContactCardState
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.DeviceSealAnnouncement
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.InceptionBundle
import io.github.ptitjes.lava.core.identity.LavaContactStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.identity.RecoveryPhrase
import io.github.ptitjes.lava.core.identity.UserIdentityState
import io.github.ptitjes.lava.core.identity.toState
import io.github.ptitjes.lava.core.identity.toUri
import io.github.ptitjes.lava.ui.contracts.ContactCardItemState
import io.github.ptitjes.lava.ui.contracts.ImportContactFormState
import io.github.ptitjes.lava.ui.contracts.PeerKeyringScreen
import io.github.ptitjes.lava.ui.contracts.PeerKeyringScreen.Event.DismissExportPublicPersonaDialog
import io.github.ptitjes.lava.ui.contracts.PeerKeyringScreen.Event.DismissImportDialog
import io.github.ptitjes.lava.ui.contracts.PeerKeyringScreen.Event.DismissShareDialog
import io.github.ptitjes.lava.ui.contracts.PeerKeyringScreen.Event.ExportContactPublicPersona
import io.github.ptitjes.lava.ui.contracts.PeerKeyringScreen.Event.ImportContact
import io.github.ptitjes.lava.ui.contracts.PeerKeyringScreen.Event.OpenImportDialog
import io.github.ptitjes.lava.ui.contracts.PeerKeyringScreen.Event.OpenShareDialog
import io.github.ptitjes.lava.ui.contracts.PeerKeyringScreen.Event.RemoveContact
import io.github.ptitjes.lava.ui.contracts.PeerKeyringScreen.Event.SelectContact
import io.github.ptitjes.lava.ui.contracts.PeerKeyringScreen.Event.UpdateImportInput
import io.github.ptitjes.lava.ui.contracts.PeerKeyringScreen.Event.UpdateSearchQuery
import io.github.ptitjes.lava.ui.contracts.formatFingerprint
import io.github.ptitjes.lava.ui.contracts.generateContactCardUri
import io.github.ptitjes.lava.ui.contracts.parseContactCardUri
import io.github.ptitjes.lava.ui.identity.keyring.ContactsStateProducer
import io.github.ptitjes.lava.ui.identity.keyring.PeerKeyringPresenter
import io.github.ptitjes.lava.ui.identity.keyring.PeerKeyringUi
import io.github.ptitjes.lava.ui.identity.keyring.isContactCardPayload
import io.github.ptitjes.lava.ui.kit.qr.LocalCameraQrScanningSupported
import io.github.ptitjes.lava.ui.screens.workbench.LocalToolWindowHeaderActions
import io.github.ptitjes.lava.ui.screens.workbench.ToolWindowHeaderActionsState
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.Inception
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.identity.RecoveryKeySource
import us.tractat.kuilt.seal.SealPrivateKey
import us.tractat.kuilt.store.InMemoryDurableStore

val PeerKeyringCircuitTest by testSuite(testConfig = TestConfig.composeUiTest()) {

    suspend fun createSamplePersona(): Triple<us.tractat.kuilt.identity.StoredPersona, Inception, DeviceSealAnnouncement> {
        val personaStore = PersonaStore.open(InMemoryDurableStore(), InMemoryDeviceKeyStore())
        val persona = personaStore.mint(random = kotlin.random.Random(101))
        val inception = checkNotNull(personaStore.graph(persona.id))
            .statements
            .filterIsInstance<Inception>()
            .first()
        val announcement =
            DeviceSealAnnouncement.create(
                deviceKey = persona.key,
                personaId = persona.id,
                sealPublicKey = SealPrivateKey.generate().publicKey,
                friendlyName = "Primary Device",
            )
        return Triple(persona, inception, announcement)
    }

    testSuite("ContactsStateProducer output") {
        test("observes local user identity and formats trusted contacts without presenter duplication") {
            val (localPersona, localInception, localAnnouncement) = createSamplePersona()
            val localIdentity = UserIdentityState(
                userId = localPersona.id.value,
                deviceEncryptionPublicKeyHex = localAnnouncement.payload.sealPublicKeyHex,
            )
            val contactsFlow = MutableStateFlow<List<ContactCardState>>(emptyList())
            val identityStore = mock<IdentityStore> {
                every { identityState } returns MutableStateFlow(localIdentity)
                everySuspend { getInceptionBundle() } returns InceptionBundle.of(localInception)
                everySuspend { getDeviceSealAnnouncement() } returns localAnnouncement
            }
            val contactStore = mock<ContactStore> {
                every { trustedContacts } returns contactsFlow
                everySuspend { addContact(any<ContactCardState>()) } calls { args ->
                    val contact = args.arg<ContactCardState>(0)
                    contactsFlow.value = contactsFlow.value.filterNot { it.personaId == contact.personaId } + contact
                }
            }

            val producer = ContactsStateProducer(identityStore, contactStore)
            val testPresenter = object : Presenter<ContactsStateProducer.State> {
                @Composable
                override fun present(): ContactsStateProducer.State = producer.produce()
            }

            val (alicePersona, aliceInception, aliceAnnouncement) = createSamplePersona()

            testPresenter.test {
                var initial = awaitItem()
                while (initial.localUser == null || initial.localContactCardUri.isEmpty()) {
                    initial = awaitItem()
                }
                assertNotNull(initial.localUser)
                assertTrue(initial.localFingerprint.isNotBlank())
                assertTrue(initial.localContactCardUri.startsWith("lava:user?p="))
                assertTrue(initial.contactItems.isEmpty())

                val validCardUri = generateContactCardUri(
                    personaId = alicePersona.id,
                    inception = aliceInception,
                    displayName = "Alice Wonderland",
                    activeDeviceSealAnnouncements = listOf(aliceAnnouncement),
                )
                val parsed = parseContactCardUri(validCardUri)
                assertNotNull(parsed)
                contactStore.addContact(parsed)

                var withAlice = awaitItem()
                while (withAlice.contactItems.isEmpty()) {
                    withAlice = awaitItem()
                }
                assertEquals(1, withAlice.contactItems.size)
                assertEquals("Alice Wonderland", withAlice.contactItems.first().displayName)
                assertEquals(alicePersona.id.value, withAlice.contactItems.first().personaId)
                assertEquals(formatFingerprint(alicePersona.id.value), withAlice.contactItems.first().formattedFingerprint)
            }
        }
    }

    testSuite("Presenter state emissions and intents") {
        test("emits local identity and manages dialogs, memoized search filtering, import, export, and removal.") {
            val (localPersona, localInception, localAnnouncement) = createSamplePersona()
            val localIdentity = UserIdentityState(
                userId = localPersona.id.value,
                deviceEncryptionPublicKeyHex = localAnnouncement.payload.sealPublicKeyHex,
            )
            val contactsFlow = MutableStateFlow<List<ContactCardState>>(emptyList())
            val identityStore = mock<IdentityStore> {
                every { identityState } returns MutableStateFlow(localIdentity)
                everySuspend { getInceptionBundle() } returns InceptionBundle.of(localInception)
                everySuspend { getDeviceSealAnnouncement() } returns localAnnouncement
            }
            val (bobPersona, bobInception, bobAnnouncement) = createSamplePersona()
            val bobBundle = InceptionBundle.of(bobInception)
            val contactStore = mock<ContactStore> {
                every { trustedContacts } returns contactsFlow
                everySuspend { importContactCard(any()) } calls { args ->
                    val card = args.arg<ContactCard>(0)
                    val state = card.toState()
                    contactsFlow.value = contactsFlow.value.filterNot { it.personaId == state.personaId } + state
                    Result.success(card)
                }
                everySuspend { addContact(any<ContactCardState>()) } calls { args ->
                    val contact = args.arg<ContactCardState>(0)
                    contactsFlow.value = contactsFlow.value.filterNot { it.personaId == contact.personaId } + contact
                }
                everySuspend { exportContactPublicPersona(any()) } calls { args ->
                    val pId = args.arg<String>(0)
                    if (pId == bobPersona.id.value) bobBundle else null
                }
                everySuspend { removeContact(any()) } calls { args ->
                    val userId = args.arg<String>(0)
                    contactsFlow.value = contactsFlow.value.filterNot { it.personaId == userId }
                    true
                }
            }

            val presenter = PeerKeyringPresenter(identityStore, contactStore)

            presenter.test {
                var initial = awaitItem()
                while (initial.localUser == null || initial.localContactCardUri.isEmpty()) {
                    initial = awaitItem()
                }
                assertNotNull(initial.localUser)
                assertTrue(initial.localFingerprint.isNotBlank())
                assertTrue(initial.localContactCardUri.startsWith("lava:user?p="))
                assertNull(initial.dialog)

                // Open and dismiss share dialog
                initial.eventSink(OpenShareDialog)
                val shareOpen = awaitItem()
                val shareCard = shareOpen.dialog
                assertTrue(shareCard is PeerKeyringScreen.Dialog.ShareCard)
                assertEquals(shareOpen.localContactCardUri, shareCard.uri)
                assertEquals(shareOpen.localFingerprint, shareCard.fingerprint)
                assertEquals(localPersona.id.value, shareCard.personaId)

                shareOpen.eventSink(DismissShareDialog)
                val shareClosed = awaitItem()
                assertNull(shareClosed.dialog)

                // Open import dialog, update text, dismiss
                shareClosed.eventSink(OpenImportDialog)
                val importOpen = awaitItem()
                val importCard = importOpen.dialog
                assertTrue(importCard is PeerKeyringScreen.Dialog.ImportCard)
                assertEquals("", importCard.inputText)
                assertNull(importCard.errorMessage)

                importOpen.eventSink(UpdateImportInput("lava:user?p=test"))
                val inputUpdated = awaitItem()
                val inputUpdatedCard = inputUpdated.dialog as PeerKeyringScreen.Dialog.ImportCard
                assertEquals("lava:user?p=test", inputUpdatedCard.inputText)

                inputUpdated.eventSink(DismissImportDialog)
                val importClosed = awaitItem()
                assertNull(importClosed.dialog)

                // Import invalid contact card (validation error)
                importClosed.eventSink(OpenImportDialog)
                val importReopen = awaitItem()
                importReopen.eventSink(ImportContact("invalid:link"))
                val importFailed = awaitItem()
                val failedCard = importFailed.dialog
                assertTrue(failedCard is PeerKeyringScreen.Dialog.ImportCard)
                assertEquals("Invalid Contact Card invite link or payload.", failedCard.errorMessage)

                // Import valid contact card
                val validCardUri = generateContactCardUri(
                    personaId = bobPersona.id,
                    inception = bobInception,
                    displayName = "Bob",
                    activeDeviceSealAnnouncements = listOf(bobAnnouncement),
                )
                importFailed.eventSink(ImportContact(validCardUri))

                // Consume until contact is present and dialog dismissed
                var withBob = awaitItem()
                while (withBob.contactItems.none { it.personaId == bobPersona.id.value } || withBob.dialog != null) {
                    withBob = awaitItem()
                }
                assertEquals(1, withBob.contactItems.size)
                assertEquals("Bob", withBob.contactItems.first().displayName)
                assertEquals(formatFingerprint(bobPersona.id.value), withBob.contactItems.first().formattedFingerprint)
                assertNull(withBob.dialog)

                // Export Contact's Public Persona
                withBob.eventSink(ExportContactPublicPersona(bobPersona.id.value))
                var exportOpen = awaitItem()
                while (exportOpen.dialog !is PeerKeyringScreen.Dialog.ExportPublicPersona) {
                    exportOpen = awaitItem()
                }
                val exportDialog = exportOpen.dialog as PeerKeyringScreen.Dialog.ExportPublicPersona
                assertEquals(bobPersona.id.value, exportDialog.personaId)
                assertEquals("Bob", exportDialog.displayName)
                assertTrue(exportDialog.qrPayload.startsWith("lava-inception-v1:") || exportDialog.qrPayload.startsWith("lava-persona-v1:"))
                assertEquals(bobBundle.toText(), exportDialog.bundleText)
                assertNull(exportDialog.errorMessage)

                exportOpen.eventSink(DismissExportPublicPersonaDialog)
                val exportClosed = awaitItem()
                assertNull(exportClosed.dialog)

                // Search filtering
                exportClosed.eventSink(UpdateSearchQuery("nonexistent"))
                var searchEmpty = awaitItem()
                while (searchEmpty.searchQuery != "nonexistent") {
                    searchEmpty = awaitItem()
                }
                assertEquals("nonexistent", searchEmpty.searchQuery)
                assertTrue(searchEmpty.filteredContacts.isEmpty())

                searchEmpty.eventSink(UpdateSearchQuery("bob"))
                var searchFound = awaitItem()
                while (searchFound.searchQuery != "bob") {
                    searchFound = awaitItem()
                }
                assertEquals(1, searchFound.filteredContacts.size)

                // Clear search
                searchFound.eventSink(UpdateSearchQuery(""))
                var searchCleared = awaitItem()
                while (searchCleared.searchQuery != "") {
                    searchCleared = awaitItem()
                }
                assertEquals(1, searchCleared.filteredContacts.size)

                // Memoization check: opening dialog or updating input does not recompute filtered contacts list instance
                val initialFilteredInstance = searchCleared.filteredContacts
                searchCleared.eventSink(OpenShareDialog)
                val shareModalOpen = awaitItem()
                assertSame(initialFilteredInstance, shareModalOpen.filteredContacts)

                shareModalOpen.eventSink(DismissShareDialog)
                val shareModalClosed = awaitItem()
                assertSame(initialFilteredInstance, shareModalClosed.filteredContacts)

                // Select contact
                val bobItem = shareModalClosed.contactItems.first()
                shareModalClosed.eventSink(SelectContact(bobItem))
                var contactSelected = awaitItem()
                while (contactSelected.selectedContact == null) {
                    contactSelected = awaitItem()
                }
                assertEquals(bobItem.personaId, contactSelected.selectedContact?.personaId)

                // Remove contact
                contactSelected.eventSink(RemoveContact(bobPersona.id.value))
                var contactRemoved = awaitItem()
                while (contactRemoved.contactItems.any { it.personaId == bobPersona.id.value } || contactRemoved.selectedContact != null) {
                    contactRemoved = awaitItem()
                }
                assertTrue(contactRemoved.contactItems.isEmpty())
                assertNull(contactRemoved.selectedContact)

                // Import valid contact card via JSON payload
                val (carolPersona, carolInception, carolAnnouncement) = createSamplePersona()
                val carolCard = ContactCard.of(
                    personaId = carolPersona.id,
                    inception = carolInception,
                    displayName = "Carol",
                    activeDeviceSealAnnouncements = listOf(carolAnnouncement),
                )
                val validCardJson = """{"personaId":"${carolPersona.id.value}","compactInceptionHex":"${carolCard.compactInceptionHex}","displayName":"Carol"}"""
                contactRemoved.eventSink(OpenImportDialog)
                val importCarolOpen = awaitItem()
                importCarolOpen.eventSink(ImportContact(validCardJson))

                var withCarol = awaitItem()
                while (withCarol.contactItems.none { it.personaId == carolPersona.id.value } || withCarol.dialog != null) {
                    withCarol = awaitItem()
                }
                assertEquals(1, withCarol.contactItems.size)
                assertEquals("Carol", withCarol.contactItems.first().displayName)
                assertEquals(formatFingerprint(carolPersona.id.value), withCarol.contactItems.first().formattedFingerprint)
                assertNull(withCarol.dialog)
            }
        }

        test("exported public persona from PersonaCache rescues a replacement device holding only 24-word RecoveryPhrase.") {
            // Bob mints his Persona with a 24-word recovery phrase
            val bobStore = InMemoryDurableStore()
            val bobIdStore = LavaIdentityStore(bobStore)
            val bobPhrase = RecoveryPhrase.generate()
            val (bobPersona, bobInceptionBundle) = bobIdStore.mintPersona(bobPhrase, "Bob Laptop")
            val bobAnnouncement = checkNotNull(bobIdStore.getDeviceSealAnnouncement())
            val bobCard =
                ContactCard.of(
                    personaId = bobPersona.id,
                    inception = bobInceptionBundle.toInception(),
                    displayName = "Bob",
                    activeDeviceSealAnnouncements = listOf(bobAnnouncement),
                )

            // Alice imports Bob's ContactCard into her ContactStore (which pre-seeds PersonaCache)
            val aliceStore = InMemoryDurableStore()
            val aliceIdStore = LavaIdentityStore(aliceStore)
            aliceIdStore.getOrCreateIdentity()
            val aliceContactStore = LavaContactStore(aliceStore, aliceIdStore)
            assertTrue(aliceContactStore.importContactCardUri(bobCard.toUri()).isSuccess)

            // Alice exports Bob's Public Persona via PeerKeyringPresenter
            val presenter = PeerKeyringPresenter(aliceIdStore, aliceContactStore)
            var exportedBundleText = ""
            presenter.test {
                var state = awaitItem()
                while (state.contactItems.none { it.personaId == bobPersona.id.value }) {
                    state = awaitItem()
                }
                state.eventSink(ExportContactPublicPersona(bobPersona.id.value))
                var exportState = awaitItem()
                while (exportState.dialog !is PeerKeyringScreen.Dialog.ExportPublicPersona) {
                    exportState = awaitItem()
                }
                val dialog = exportState.dialog as PeerKeyringScreen.Dialog.ExportPublicPersona
                assertNull(dialog.errorMessage)
                exportedBundleText = dialog.bundleText
                cancelAndIgnoreRemainingEvents()
            }

            // Replacement device holding only Bob's 24-word RecoveryPhrase + Alice's exported bundle executes endorseAsRecovery
            val replacementStore = InMemoryDurableStore()
            val replacementIdStore = LavaIdentityStore(replacementStore)
            val parsedBundle = InceptionBundle.parse(exportedBundleText)
            val recoveredPersona =
                replacementIdStore.restorePersona(
                    recoveryPhrase = bobPhrase,
                    inceptionBundle = parsedBundle,
                    deviceName = "Replacement Phone",
                )
            assertEquals(bobPersona.id, recoveredPersona.id)
            val recoveredGraph =
                replacementIdStore.getPersonaStore().graph(recoveredPersona.id)
            assertNotNull(recoveredGraph)
            assertTrue(recoveredGraph.isValid(recoveredPersona.key.id))

            aliceContactStore.close()
            aliceIdStore.close()
            bobIdStore.close()
            replacementIdStore.close()
        }
    }

    testSuite("Stateless UI event sink") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("dispatches UI events for share dialog, export public persona, and contact removal.") {
            val events = TestEventSink<PeerKeyringScreen.Event>()
            val contact = ContactCardItemState(
                personaId = "persona:alice",
                displayName = "Alice",
                formattedFingerprint = "0102-0304-0506-0708",
            )
            val state = PeerKeyringScreen.State(
                contactItems = listOf(contact),
                filteredContacts = listOf(contact),
                eventSink = events::invoke,
            )

            setContent {
                LavaTheme {
                    PeerKeyringUi(state = state)
                }
            }

            onNodeWithContentDescription("My Card").performClick()
            events.assertEvent(OpenShareDialog)

            onNodeWithContentDescription("Import Contact").performClick()
            events.assertEvents(
                OpenShareDialog,
                OpenImportDialog,
            )

            onNodeWithText("Export Public Persona").performClick()
            events.assertEvents(
                OpenShareDialog,
                OpenImportDialog,
                ExportContactPublicPersona("persona:alice"),
            )

            onNodeWithContentDescription("Remove Alice").performClick()
            events.assertEvents(
                OpenShareDialog,
                OpenImportDialog,
                ExportContactPublicPersona("persona:alice"),
                RemoveContact("persona:alice"),
            )

            onNodeWithText("Filter contacts by name or fingerprint...").performTextInput("bob")
            waitForIdle()
            events.assertEvents(
                OpenShareDialog,
                OpenImportDialog,
                ExportContactPublicPersona("persona:alice"),
                RemoveContact("persona:alice"),
                UpdateSearchQuery("bob"),
            )
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders share contact card dialog and copies contact card URI.") {
            val events = TestEventSink<PeerKeyringScreen.Event>()
            val sampleUri = "lava:user?p=persona:1&i=abcd&n=Alice"
            val state = PeerKeyringScreen.State(
                dialog = PeerKeyringScreen.Dialog.ShareCard(
                    uri = sampleUri,
                    fingerprint = "0102-0304-0506-0708",
                    personaId = "persona:1",
                ),
                localFingerprint = "0102-0304-0506-0708",
                localContactCardUri = sampleUri,
                eventSink = events::invoke,
            )

            setContent {
                LavaTheme {
                    PeerKeyringUi(state = state)
                }
            }

            onNodeWithText("Your Contact Card").assertExists()
            onNodeWithText("0102-0304-0506-0708").assertExists()
            onNodeWithText("Persona ID").assertDoesNotExist()
            onNodeWithText("persona:1").assertDoesNotExist()
            onNodeWithText("Contact Card Link").assertDoesNotExist()
            onNodeWithText(sampleUri).assertDoesNotExist()
            onNodeWithContentDescription("Contact card QR code").assertExists()
            onNodeWithText("Copy Contact Link").performClick()
            onNodeWithText("Copied!").assertExists()
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders import contact card dialog with validation error message.") {
            val events = TestEventSink<PeerKeyringScreen.Event>()
            val formState = ImportContactFormState(initialInput = "invalid:uri")
            formState.submit()
            val state = PeerKeyringScreen.State(
                dialog = PeerKeyringScreen.Dialog.ImportCard(form = formState),
                eventSink = events::invoke,
            )

            setContent {
                CompositionLocalProvider(LocalCameraQrScanningSupported provides false) {
                    LavaTheme {
                        PeerKeyringUi(state = state)
                    }
                }
            }

            onNodeWithText("Import Contact Card").assertExists()
            onNodeWithText("Invalid Contact Card invite link or payload.").assertExists()
            onNodeWithText("Scan QR").assertDoesNotExist()
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders import contact card dialog on Paste Link tab and submits valid payload.") {
            val events = TestEventSink<PeerKeyringScreen.Event>()
            val sampleUri = "lava:user?p=persona:bob&i=abcd&n=Bob"
            val state = PeerKeyringScreen.State(
                dialog = PeerKeyringScreen.Dialog.ImportCard(
                    form = ImportContactFormState(),
                    inputText = sampleUri,
                ),
                eventSink = events::invoke,
            )

            setContent {
                CompositionLocalProvider(LocalCameraQrScanningSupported provides false) {
                    LavaTheme {
                        PeerKeyringUi(state = state)
                    }
                }
            }

            onNodeWithText("Import Contact Card").assertExists()
            onNodeWithText("Scan QR").assertDoesNotExist()
            onNodeWithText("Import & Verify").performClick()
            events.assertEvent(ImportContact(sampleUri))
        }

        test("isContactCardPayload filters Contact Card URIs and JSON while rejecting pairing codes") {
            val (bobPersona, bobInception, bobAnnouncement) = createSamplePersona()
            val card = ContactCard.of(
                personaId = bobPersona.id,
                inception = bobInception,
                displayName = "Bob",
                activeDeviceSealAnnouncements = listOf(bobAnnouncement),
            )
            val uri = card.toUri()
            val json = """{"personaId":"${bobPersona.id.value}","compactInceptionHex":"${card.compactInceptionHex}","displayName":"Bob"}"""

            assertTrue(isContactCardPayload(uri))
            assertTrue(isContactCardPayload(json))
            assertFalse(isContactCardPayload("lava:pair?id=session123&sas=8A3F"))
            assertFalse(isContactCardPayload("https://example.com"))
            assertFalse(isContactCardPayload("""{"pairingId":"123"}"""))
            assertFalse(isContactCardPayload(""))
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders export contact public persona dialog with bundle and copy actions.") {
            val events = TestEventSink<PeerKeyringScreen.Event>()
            val state = PeerKeyringScreen.State(
                dialog = PeerKeyringScreen.Dialog.ExportPublicPersona(
                    personaId = "persona:bob",
                    displayName = "Bob",
                    qrPayload = "lava-persona-v1:abcd",
                    bundleText = """{"personaId":"persona:bob","wireHex":"abcd"}""",
                ),
                eventSink = events::invoke,
            )

            setContent {
                LavaTheme {
                    PeerKeyringUi(state = state)
                }
            }

            onNodeWithText("Export Contact's Public Persona").assertExists()
            onNodeWithText("persona:bob").assertExists()
            onNodeWithText("Copy Bundle").performClick()
            onNodeWithText("Copied!").assertExists()
            onNodeWithText("Copy QR").performClick()
            onNodeWithText("QR Copied!").assertExists()
            onNodeWithText("Close").performClick()
            events.assertEvent(DismissExportPublicPersonaDialog)
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("provides My Card and Import actions to tool window header and omits redundant chrome.") {
            val events = TestEventSink<PeerKeyringScreen.Event>()
            val contact = ContactCardItemState(
                personaId = "persona:alice",
                displayName = "Alice",
                formattedFingerprint = "0102-0304-0506-0708",
            )
            val state = PeerKeyringScreen.State(
                localUser = UserIdentityState(userId = "persona:me"),
                localFingerprint = "AAAA-BBBB-CCCC-DDDD",
                contactItems = listOf(contact),
                filteredContacts = listOf(contact),
                eventSink = events::invoke,
            )

            setContent {
                val headerActionsState = remember { ToolWindowHeaderActionsState() }
                LavaTheme {
                    Column {
                        Row {
                            headerActionsState.actions?.invoke(this)
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            CompositionLocalProvider(LocalToolWindowHeaderActions provides headerActionsState) {
                                PeerKeyringUi(state = state)
                            }
                        }
                    }
                }
            }

            onNodeWithText("Peer Keyring").assertDoesNotExist()
            onNodeWithText("This Device (persona:me)").assertDoesNotExist()
            onNodeWithText("Active Profile").assertDoesNotExist()
            onNodeWithText("Filter contacts by name or fingerprint...").assertExists()
            onNodeWithText("Alice").assertExists()

            onNodeWithContentDescription("My Card").performClick()
            onNodeWithContentDescription("Import Contact").performClick()
            events.assertEvents(
                OpenShareDialog,
                OpenImportDialog,
            )
        }
    }
}
