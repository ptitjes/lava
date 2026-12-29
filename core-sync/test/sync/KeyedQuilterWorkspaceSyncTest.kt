package io.github.ptitjes.lava.core.sync
import io.github.ptitjes.lava.core.text.Document
import io.github.ptitjes.lava.core.text.RichText
import io.github.ptitjes.lava.core.text.Text

import de.infix.testBalloon.framework.core.testSuite
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.github.ptitjes.lava.core.di.createTestCoreGraph
import io.github.ptitjes.lava.core.access.AccessPolicyStore
import io.github.ptitjes.lava.core.access.KeyManagementService
import io.github.ptitjes.lava.core.document.DocSyncSummary
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.text.MdRichText
import io.github.ptitjes.lava.core.foundation.sync.CausalWatermark
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.identity.ContactCard
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.DeviceRegistryStore
import io.github.ptitjes.lava.core.identity.EnrolledDevice
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.tree.RootItemState
import io.github.ptitjes.lava.core.tree.TreeStore
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.store.InMemoryDurableStore

val KeyedQuilterWorkspaceSyncTest by testSuite {
    test("personal-to-shared Root transition excludes UserSyncKey.Root from Personal Sync Room.") {
        val rootId = RootId("root-trans-1")
        val docId = DocId("doc-trans-1")
        val rootsFlow = MutableStateFlow(
            listOf(RootItemState(rootId = rootId, name = "Personal-to-Shared", isShared = false)),
        )

        val documentStore = mock<DocumentStore>(MockMode.autofill) {
            everySuspend { listSyncSummaries(any()) } returns mapOf(
                docId to DocSyncSummary(
                    docTypeId = DocTypeIds.Text,
                    watermark = CausalWatermark(),
                    stateRoot = 0L,
                ),
            )
        }
        val treeStore = mock<TreeStore>(MockMode.autofill) {
            every { roots } returns rootsFlow
            everySuspend { docIdsForRoot(rootId) } returns setOf(docId)
            everySuspend { docIdsIncludingTrash(rootId) } returns setOf(docId)
            everySuspend { getRootCatalog() } returns LWWMap.empty()
        }
        val deviceRegistryStore = mock<DeviceRegistryStore>(MockMode.autofill) {
            every { devices } returns MutableStateFlow(LWWMap.empty())
        }
        val contactStore = mock<ContactStore>(MockMode.autofill) {
            every { contacts } returns MutableStateFlow(LWWMap.empty())
        }
        val accessPolicyStore = mock<AccessPolicyStore>(MockMode.autofill)
        val keyManagementService = mock<KeyManagementService>(MockMode.autofill)
        val identityStore = mock<IdentityStore>(MockMode.autofill)

        val userProvider =
            UserSyncEntityProvider(
                documentStore = documentStore,
                treeStore = treeStore,
                deviceRegistryStore = deviceRegistryStore,
                contactStore = contactStore,
            )
        userProvider.refreshSummaries()
        assertTrue(userProvider.listSummaries().containsKey(UserSyncKey.Catalog))
        assertTrue(userProvider.listSummaries().containsKey(UserSyncKey.Root.Tree(rootId)))

        // Promote to shared
        rootsFlow.value = listOf(RootItemState(rootId = rootId, name = "Personal-to-Shared", isShared = true))
        userProvider.refreshSummaries()

        assertFalse(userProvider.listSummaries().containsKey(UserSyncKey.Root.Tree(rootId)))
        assertTrue(userProvider.openBinding(UserSyncKey.Root.Tree(rootId)) == null)

        val rootProvider =
            RootSyncEntityProvider(
                rootId = rootId,
                documentStore = documentStore,
                treeStore = treeStore,
                accessPolicyStore = accessPolicyStore,
                keyManagementService = keyManagementService,
                identityStore = identityStore,
            )
        rootProvider.refreshSummaries()
        assertTrue(rootProvider.listSummaries().containsKey(RootSyncKey.Policy))
        assertTrue(rootProvider.listSummaries().containsKey(RootSyncKey.Tree))
        assertTrue(
            rootProvider.listSummaries().keys.any { it is RootSyncKey.Doc && it.docId == docId },
        )
    }

    test("replicates catalog, devices, contacts, and personal tree across peers via KeyedQuilter.") {
        val loomA = InMemoryMeshLoom(PeerId("peer-user-a"))
        val loomB = InMemoryMeshLoom(PeerId("peer-user-b"))
        val wsA = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-user-a", loom = loomA)
        val wsB = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-user-b", loom = loomB)
        try {
            val idA = wsA.identityStore.getOrCreateIdentity()
            val idB = wsB.identityStore.getOrCreateIdentity()
            val kpA = wsA.identityStore.getLocalDeviceKeyPair()
            val kpB = wsB.identityStore.getLocalDeviceKeyPair()
            val pairingKeyB = wsB.identityStore.getOrCreatePairingDeviceKey()
            val personaA = checkNotNull(wsA.identityStore.getActivePersona())
            val personaStoreA = wsA.identityStore.getPersonaStore()
            personaStoreA.endorse(
                persona = personaA.id,
                by = personaA.key,
                key = pairingKeyB.id,
                sealingKey = us.tractat.kuilt.identity.PersonaSealingKey(pairingKeyB.id.compressedPoint()),
                rank = us.tractat.kuilt.identity.DeviceRank.Trusted,
            )
            val statementsWireHex = checkNotNull(personaStoreA.graph(personaA.id)).statements.map { it.wire.toHexString() }
            wsB.identityStore.setPersonalSyncSecret(wsA.identityStore.getPersonalSyncSecret())
            wsB.identityStore.adoptPersonaStatements(statementsWireHex)
            wsA.deviceRegistryStore.enrollDevice(
                deviceName = "Peer B",
                signingPubKeyHex = kpB.didKey.value,
                encryptionPubKeyHex = idB.deviceEncryptionPublicKeyHex ?: "",
            )
            wsB.deviceRegistryStore.enrollDevice(
                deviceName = "Peer A",
                signingPubKeyHex = kpA.didKey.value,
                encryptionPubKeyHex = idA.deviceEncryptionPublicKeyHex ?: "",
            )

            // Mutate catalog, devices, contacts, and personal tree on A
            val root = wsA.treeStore.createRoot("Personal Root", rootId = RootId("root-pers-1"))
            wsA.treeStore.createDocRef(rootId = root.rootId, docId = DocId("doc-pers-1"), name = "Pers Doc")
            wsA.deviceRegistryStore.enrollDevice(
                EnrolledDevice(
                    deviceId = "dev-a",
                    deviceName = "Laptop A",
                    deviceSigningPublicKeyHex = "aa",
                    deviceEncryptionPublicKeyHex = "bb",
                ),
            )
            val bobPersonaStore =
                us.tractat.kuilt.identity.PersonaStore.open(
                    InMemoryDurableStore(),
                    us.tractat.kuilt.identity.InMemoryDeviceKeyStore(),
                )
            val bobPersona = bobPersonaStore.mint(random = kotlin.random.Random(123))
            val bobInception =
                checkNotNull(bobPersonaStore.graph(bobPersona.id))
                    .statements
                    .filterIsInstance<us.tractat.kuilt.identity.Inception>()
                    .first()
            val bobCard =
                ContactCard.of(
                    personaId = bobPersona.id,
                    inception = bobInception,
                    displayName = "Bob",
                )
            wsA.contactStore.addContact(bobCard)

            withClue("Peer B converges catalog, devices, contacts, and personal tree") {
                until(10.seconds) {
                    wsB.treeStore.roots.value.any { it.rootId == root.rootId } &&
                        wsB.deviceRegistryStore.devices.value["dev-a"] != null &&
                        wsB.contactStore.contacts.value[bobCard.personaId] != null &&
                        wsB.treeStore.docIdsForRoot(root.rootId).contains(DocId("doc-pers-1"))
                }
            }
        } finally {
            wsA.close()
            wsB.close()
        }
    }

    test("replicates pasted Markdown content in an open Md document across paired peers.") {
        val loomA = InMemoryMeshLoom(PeerId("peer-md-a"))
        val loomB = InMemoryMeshLoom(PeerId("peer-md-b"))
        val wsA = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-md-a", loom = loomA)
        val wsB = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-md-b", loom = loomB)
        try {
            val idA = wsA.identityStore.getOrCreateIdentity()
            val idB = wsB.identityStore.getOrCreateIdentity()
            val kpA = wsA.identityStore.getLocalDeviceKeyPair()
            val kpB = wsB.identityStore.getLocalDeviceKeyPair()
            val pairingKeyB = wsB.identityStore.getOrCreatePairingDeviceKey()
            val personaA = checkNotNull(wsA.identityStore.getActivePersona())
            val personaStoreA = wsA.identityStore.getPersonaStore()
            personaStoreA.endorse(
                persona = personaA.id,
                by = personaA.key,
                key = pairingKeyB.id,
                sealingKey = us.tractat.kuilt.identity.PersonaSealingKey(pairingKeyB.id.compressedPoint()),
                rank = us.tractat.kuilt.identity.DeviceRank.Trusted,
            )
            val statementsWireHex = checkNotNull(personaStoreA.graph(personaA.id)).statements.map { it.wire.toHexString() }
            wsB.identityStore.setPersonalSyncSecret(wsA.identityStore.getPersonalSyncSecret())
            wsB.identityStore.adoptPersonaStatements(statementsWireHex)
            wsA.deviceRegistryStore.enrollDevice(
                deviceName = "Peer B",
                signingPubKeyHex = kpB.didKey.value,
                encryptionPubKeyHex = idB.deviceEncryptionPublicKeyHex ?: "",
            )
            wsB.deviceRegistryStore.enrollDevice(
                deviceName = "Peer A",
                signingPubKeyHex = kpA.didKey.value,
                encryptionPubKeyHex = idA.deviceEncryptionPublicKeyHex ?: "",
            )

            val root = wsA.treeStore.createRoot("Personal Root", rootId = RootId("root-md-1"))
            val docId = DocId("doc-md-1")
            wsA.treeStore.createDocRef(
                rootId = root.rootId,
                docId = docId,
                name = "Untitled.md",
                docTypeId = DocTypeIds.Markdown,
            )

            withClue("Peer B receives root and docRef") {
                until(10.seconds) {
                    wsB.treeStore.docIdsForRoot(root.rootId).contains(docId)
                }
            }

            // Open on both (without passing docTypeId, just like DocumentEditorPresenter -> observeDocument)
            val leaseA = wsA.documentStore.acquireLease(docId)
            val leaseB = wsB.documentStore.acquireLease(docId)
            @Suppress("UNCHECKED_CAST") val mdDocA = leaseA.document as MdRichText
            @Suppress("UNCHECKED_CAST") val mdDocB = leaseB.document as MdRichText

            mdDocA.edit { insert(0, "# Hello\n\nSome bold text") }

            withClue("Peer B receives pasted markdown content (was '${mdDocB.currentView.text()}')") {
                until(10.seconds) {
                    mdDocB.currentView.text().contains("Hello")
                }
            }
            leaseA.release()
            leaseB.release()
        } finally {
            wsA.close()
            wsB.close()
        }
    }

    test("replicates directly trashed documents and descendants of trashed folders across peers via KeyedQuilter.") {
        val loomA = InMemoryMeshLoom(PeerId("peer-trash-a"))
        val loomB = InMemoryMeshLoom(PeerId("peer-trash-b"))
        val wsA = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-trash-a", loom = loomA)
        val wsB = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-trash-b", loom = loomB)
        try {
            val idA = wsA.identityStore.getOrCreateIdentity()
            val idB = wsB.identityStore.getOrCreateIdentity()
            val kpA = wsA.identityStore.getLocalDeviceKeyPair()
            val kpB = wsB.identityStore.getLocalDeviceKeyPair()
            val pairingKeyB = wsB.identityStore.getOrCreatePairingDeviceKey()
            val personaA = checkNotNull(wsA.identityStore.getActivePersona())
            val personaStoreA = wsA.identityStore.getPersonaStore()
            personaStoreA.endorse(
                persona = personaA.id,
                by = personaA.key,
                key = pairingKeyB.id,
                sealingKey = us.tractat.kuilt.identity.PersonaSealingKey(pairingKeyB.id.compressedPoint()),
                rank = us.tractat.kuilt.identity.DeviceRank.Trusted,
            )
            val statementsWireHex = checkNotNull(personaStoreA.graph(personaA.id)).statements.map { it.wire.toHexString() }
            wsB.identityStore.setPersonalSyncSecret(wsA.identityStore.getPersonalSyncSecret())
            wsB.identityStore.adoptPersonaStatements(statementsWireHex)
            wsA.deviceRegistryStore.enrollDevice(
                deviceName = "Peer B",
                signingPubKeyHex = kpB.didKey.value,
                encryptionPubKeyHex = idB.deviceEncryptionPublicKeyHex ?: "",
            )
            wsB.deviceRegistryStore.enrollDevice(
                deviceName = "Peer A",
                signingPubKeyHex = kpA.didKey.value,
                encryptionPubKeyHex = idA.deviceEncryptionPublicKeyHex ?: "",
            )

            val root = wsA.treeStore.createRoot("Personal Root", rootId = RootId("root-trash-sync-1"))
            val folder = wsA.treeStore.createFolder(root.rootId, "Archive Folder")
            val docDirect = DocId("doc-direct-trash")
            val docNested = DocId("doc-nested-trash")

            val refDirect = wsA.treeStore.createDocRef(
                rootId = root.rootId,
                docId = docDirect,
                name = "Direct.md",
                docTypeId = DocTypeIds.Markdown,
            )
            val refNested = wsA.treeStore.createDocRef(
                rootId = root.rootId,
                docId = docNested,
                name = "Nested.md",
                docTypeId = DocTypeIds.Markdown,
                parentFolderId = folder.nodeId,
            )

            // Edit both documents on Peer A before trashing
            val leaseDirect = wsA.documentStore.acquireLease(docDirect)
            @Suppress("UNCHECKED_CAST") (leaseDirect.document as MdRichText).edit { insert(0, "Direct Trashed Content") }
            leaseDirect.release()

            val leaseNested = wsA.documentStore.acquireLease(docNested)
            @Suppress("UNCHECKED_CAST") (leaseNested.document as MdRichText).edit { insert(0, "Nested Trashed Content") }
            leaseNested.release()

            // Trash direct document and trash archive folder (containing nested document) on Peer A
            assertTrue(wsA.treeStore.deleteNode(root.rootId, refDirect.nodeId))
            assertTrue(wsA.treeStore.deleteNode(root.rootId, folder.nodeId))

            // Peer A docIdsForRoot excludes directly trashed docDirect, but docIdsIncludingTrash contains both
            assertFalse(wsA.treeStore.docIdsForRoot(root.rootId).contains(docDirect))
            assertEquals(setOf(docDirect, docNested), wsA.treeStore.docIdsIncludingTrash(root.rootId))

            // Peer B should synchronize the root and both trashed documents into its document store
            withClue("Peer B receives both directly trashed and folder-descendant trashed documents") {
                until(10.seconds) {
                    val leaseBDirect = wsB.documentStore.acquireLease(docDirect)
                    val directText = (leaseBDirect.document as MdRichText).currentView.text()
                    leaseBDirect.release()

                    val leaseBNested = wsB.documentStore.acquireLease(docNested)
                    val nestedText = (leaseBNested.document as MdRichText).currentView.text()
                    leaseBNested.release()

                    directText.contains("Direct Trashed Content") &&
                        nestedText.contains("Nested Trashed Content") &&
                        wsB.treeStore.docIdsIncludingTrash(root.rootId) == setOf(docDirect, docNested)
                }
            }
        } finally {
            wsA.close()
            wsB.close()
        }
    }
}
