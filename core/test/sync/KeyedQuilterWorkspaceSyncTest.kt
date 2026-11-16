package io.github.ptitjes.lava.core.sync

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.TestLavaWorkspace
import io.github.ptitjes.lava.core.identity.ContactCard
import io.github.ptitjes.lava.core.identity.EnrolledDevice
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.ReplicaId

val KeyedQuilterWorkspaceSyncTest by testSuite {
    test("personal-to-shared Root transition excludes UserSyncKey.Root from Personal Sync Room.") {
        val loom = InMemoryMeshLoom(PeerId("peer-trans-1"))
        val ws = TestLavaWorkspace(store = InMemoryDurableStore(), peerId = ReplicaId("peer-trans-1"), loom = loom)
        try {
            val root = ws.treeStore.createRoot("Personal-to-Shared", rootId = RootId("root-trans-1"))
            val docId = DocId("doc-trans-1")
            ws.treeStore.createDocRef(rootId = root.rootId, docId = docId, name = "Note")
            val lease = ws.documentStore.acquireLease(docId)
            ws.documentStore.insertText(docId, 0, "hello")
            lease.release()

            val userProvider =
                UserSyncEntityProvider(
                    documentStore = ws.documentStore,
                    treeStore = ws.treeStore,
                    deviceRegistryStore = ws.deviceRegistryStore,
                    contactStore = ws.contactStore,
                )
            userProvider.refreshSummaries()
            assertTrue(userProvider.listSummaries().containsKey(UserSyncKey.Catalog))
            assertTrue(userProvider.listSummaries().containsKey(UserSyncKey.Root.Tree(root.rootId)))

            // Promote to shared
            ws.syncCoordinator.hostSharedRoot(root.rootId)
            userProvider.refreshSummaries()

            assertFalse(userProvider.listSummaries().containsKey(UserSyncKey.Root.Tree(root.rootId)))
            assertTrue(userProvider.openBinding(UserSyncKey.Root.Tree(root.rootId)) == null)

            val rootProvider =
                RootSyncEntityProvider(
                    rootId = root.rootId,
                    documentStore = ws.documentStore,
                    treeStore = ws.treeStore,
                    accessPolicyStore = ws.accessPolicyStore,
                    keyManagementService = ws.keyManagementService,
                    identityStore = ws.identityStore,
                )
            rootProvider.refreshSummaries()
            assertTrue(rootProvider.listSummaries().containsKey(RootSyncKey.Policy))
            assertTrue(rootProvider.listSummaries().containsKey(RootSyncKey.Tree))
            assertTrue(
                rootProvider.listSummaries().keys.any { it is RootSyncKey.Doc && it.docId == docId },
            )
        } finally {
            ws.close()
        }
    }

    test("replicates catalog, devices, contacts, and personal tree across peers via KeyedQuilter.") {
        val loomA = InMemoryMeshLoom(PeerId("peer-user-a"))
        val loomB = InMemoryMeshLoom(PeerId("peer-user-b"))
        val wsA = TestLavaWorkspace(store = InMemoryDurableStore(), peerId = ReplicaId("peer-user-a"), loom = loomA)
        val wsB = TestLavaWorkspace(store = InMemoryDurableStore(), peerId = ReplicaId("peer-user-b"), loom = loomB)
        try {
            val idA = wsA.identityStore.getOrCreateIdentity()
            val kpB = wsB.identityStore.getLocalDeviceKeyPair()
            val certB =
                wsA.identityStore.issueCertificateForDevice(
                    signingPubKeyHex =
                        kpB.signingPublicKeyBytes.joinToString("") {
                            it.toUByte().toString(16).padStart(2, '0')
                        },
                    encryptionPubKeyHex =
                        kpB.encryptionPublicKeyBytes.joinToString("") {
                            it.toUByte().toString(16).padStart(2, '0')
                        },
                )
            wsB.identityStore.setPersonalSyncSecret(wsA.identityStore.getPersonalSyncSecret())
            wsB.identityStore.importDelegatedIdentity(
                masterPublicKeyHex = idA.masterPublicKeyHex,
                deviceCertificate = certB,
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
            wsA.contactStore.addContact(
                ContactCard(
                    userId = "bob",
                    displayName = "Bob",
                    masterPublicKey = byteArrayOf(1, 2, 3),
                ),
            )

            withClue("Peer B converges catalog, devices, contacts, and personal tree") {
                until(10.seconds) {
                    wsB.treeStore.roots.value.any { it.rootId == root.rootId } &&
                        wsB.deviceRegistryStore.devices.value["dev-a"] != null &&
                        wsB.contactStore.contacts.value["bob"] != null &&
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
        val wsA = TestLavaWorkspace(store = InMemoryDurableStore(), peerId = ReplicaId("peer-md-a"), loom = loomA)
        val wsB = TestLavaWorkspace(store = InMemoryDurableStore(), peerId = ReplicaId("peer-md-b"), loom = loomB)
        try {
            val idA = wsA.identityStore.getOrCreateIdentity()
            val kpB = wsB.identityStore.getLocalDeviceKeyPair()
            val certB =
                wsA.identityStore.issueCertificateForDevice(
                    signingPubKeyHex =
                        kpB.signingPublicKeyBytes.joinToString("") {
                            it.toUByte().toString(16).padStart(2, '0')
                        },
                    encryptionPubKeyHex =
                        kpB.encryptionPublicKeyBytes.joinToString("") {
                            it.toUByte().toString(16).padStart(2, '0')
                        },
                )
            wsB.identityStore.setPersonalSyncSecret(wsA.identityStore.getPersonalSyncSecret())
            wsB.identityStore.importDelegatedIdentity(
                masterPublicKeyHex = idA.masterPublicKeyHex,
                deviceCertificate = certB,
            )

            val root = wsA.treeStore.createRoot("Personal Root", rootId = RootId("root-md-1"))
            val docId = DocId("doc-md-1")
            wsA.treeStore.createDocRef(
                rootId = root.rootId,
                docId = docId,
                name = "Untitled.md",
                docTypeId = io.github.ptitjes.lava.core.repository.DocTypeIds.Markdown,
            )

            withClue("Peer B receives root and docRef") {
                until(10.seconds) {
                    wsB.treeStore.docIdsForRoot(root.rootId).contains(docId)
                }
            }

            // Open on both (without passing docTypeId, just like DocumentEditorPresenter -> observeDocument)
            val leaseA = wsA.documentStore.acquireLease(docId)
            val leaseB = wsB.documentStore.acquireLease(docId)
            val mdDocA = leaseA.document as io.github.ptitjes.lava.core.document.text.MdRichText
            val mdDocB = leaseB.document as io.github.ptitjes.lava.core.document.text.MdRichText

            val controllerA = io.github.ptitjes.lava.core.editor.controller.MdEditorController(mdDocA)
            controllerA.pasteMarkdown("# Hello\n\nSome **bold** text").join()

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
}
