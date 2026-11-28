package io.github.ptitjes.lava.core
import io.github.ptitjes.lava.core.text.Document

import de.infix.testBalloon.framework.core.testSuite
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.XDH
import io.github.ptitjes.lava.core.access.AccessRole
import io.github.ptitjes.lava.core.access.LavaAccessPolicyStore
import io.github.ptitjes.lava.core.access.LavaInviteService
import io.github.ptitjes.lava.core.access.LavaKeyManagementService
import io.github.ptitjes.lava.core.access.RootAccessPolicy
import io.github.ptitjes.lava.core.text.Text
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.di.createTestCoreGraph
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.repository.toRootId
import io.github.ptitjes.lava.core.document.loadTextDocument
import io.github.ptitjes.lava.core.document.save
import io.github.ptitjes.lava.core.storage.CrashSimulatedDurableStore
import io.github.ptitjes.lava.core.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.tree.LavaTreeStore
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val CrashSimulationPersistenceTest by testSuite {

    testSuite("Atomic snapshot persistence and crash recovery") {
        test("recovers consistent state after process kill during document snapshot write") {
            val baseStore = InMemoryDurableStore()
            val crashStore = CrashSimulatedDurableStore(baseStore)

            // Step 1: Create workspace, root, and initial document
            var ws = createTestCoreGraph(store = crashStore, peerId = "peer-a")
            ws.treeStore.createRoot("Project Alpha", RootId("root-alpha"))
            ws.treeStore.createDocRef(RootId("root-alpha"), DocId("doc-1"), "Notes", DocTypeIds.Text)
            ws.documentStore.insertText(DocId("doc-1"), 0, "Initial stable content", RootId("root-alpha"))

            // Verify initial save
            val loadedInitial = loadTextDocument(crashStore, DocId("doc-1"), ReplicaId("peer-a"))
            assertNotNull(loadedInitial)
            assertEquals("Initial stable content", loadedInitial.currentView.text())

            // Step 2: Attempt to save updated content with a simulated crash during write
            crashStore.failNextWrite(atByteOffset = 5)

            assertFailsWith<IllegalStateException> {
                crashStore.write(
                    DurableStoreKeys.docText(DocId("doc-1")),
                    "Initial stable content - Uncommitted work in progress",
                )
            }

            // Step 3: Simulate restart of the workspace process
            crashStore.restart()
            ws.close()

            ws = createTestCoreGraph(store = crashStore, peerId = "peer-a")
            ws.treeStore.refreshRoots()
            val recoveredRoot = ws.treeStore.roots.value.firstOrNull { it.rootId == RootId("root-alpha") }
            assertNotNull(recoveredRoot)
            assertEquals("Project Alpha", recoveredRoot.name)

            val recoveredText = ws.documentStore.readDocumentText(DocId("doc-1"))
            assertEquals("Initial stable content", recoveredText)
            ws.close()
        }

        test("recovers consistent tree hierarchy after simulated kill during tree save") {
            val baseStore = InMemoryDurableStore()
            val crashStore = CrashSimulatedDurableStore(baseStore)

            var ws = createTestCoreGraph(store = crashStore, peerId = "peer-a")
            ws.treeStore.createRoot("Workspace", RootId("root-ws"))
            val folder1 = ws.treeStore.createFolder(RootId("root-ws"), "Folder 1")
            ws.treeStore.createFolder(RootId("root-ws"), "Folder 2")
            ws.treeStore.createDocRef(RootId("root-ws"), DocId("doc-spec"), "Spec", DocTypeIds.Markdown, folder1.nodeId)

            // Tree is saved atomically
            val root = requireNotNull((ws.treeStore as LavaTreeStore).getInternalRootForTesting("root-ws"))
            val childrenInitial = root.listChildren(folder1.nodeId)
            assertEquals(1, childrenInitial.size)
            assertEquals("Spec", childrenInitial[0].name)

            // Simulate crash during subsequent tree write
            crashStore.failNextWrite(atByteOffset = 8)
            assertFailsWith<IllegalStateException> {
                crashStore.write(
                    DurableStoreKeys.rootTree(RootId("root-ws")),
                    "corrupted-half-written-tree".encodeToByteArray(),
                )
            }

            // Restart process
            crashStore.restart()
            ws.close()

            ws = createTestCoreGraph(store = crashStore, peerId = "peer-a")
            (ws.treeStore as LavaTreeStore).getOrOpenRoot(RootId("root-ws"))
            val treeFlow = ws.treeStore.observeTree(RootId("root-ws"))
            val recoveredChildren = treeFlow.value.filter { it.parentId == folder1.nodeId }
            assertEquals(1, recoveredChildren.size)
            assertEquals("Spec", recoveredChildren[0].name)
            ws.close()
        }
    }

    testSuite("RootAccessPolicy persistence and restoration across restarts") {
        test("persists access policy and restores active members and key distributions") {
            val store = InMemoryDurableStore()
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val editorKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val editorPubKey = editorKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val identityStore = LavaIdentityStore(store = store)
            val keyManagementService = LavaKeyManagementService(store = store, identityStore = identityStore)
            val inviteService = LavaInviteService()

            // Initialize root and access policy
            val accessPolicyStore = LavaAccessPolicyStore(
                store = store,
                keyManagementService = keyManagementService,
                inviteService = inviteService,
                identityStore = identityStore,
                peerId = ReplicaId("peer-a"),
            )
            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-a"))
            treeStore.createRoot("Secure Root", RootId("root-secure"))

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-secure"),
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()
            val keyBox = policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = editorPubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )
            accessPolicyStore.setAccessPolicy(RootId("root-secure"), policy)

            // Verify stored policy key exists
            val policyBytes = store.read(DurableStoreKeys.rootPolicy(RootId("root-secure")))
            assertNotNull(policyBytes)

            // Reload from store
            val reloadedAccessPolicyStore = LavaAccessPolicyStore(
                store = store,
                keyManagementService = keyManagementService,
                inviteService = inviteService,
                identityStore = identityStore,
                peerId = ReplicaId("peer-a"),
            )
            val loadedPolicy = reloadedAccessPolicyStore.getAccessPolicy(RootId("root-secure"))
            assertNotNull(loadedPolicy)

            assertEquals(RootId("root-secure"), loadedPolicy.rootId)
            assertTrue(loadedPolicy.isMember(editorPubKey.toHexString()))
            assertEquals(AccessRole.Editor, loadedPolicy.getRole(editorPubKey.toHexString()))

            val loadedKeyBox = loadedPolicy.getKeyBox(editorPubKey.toHexString())
            assertNotNull(loadedKeyBox)
            val decryptedKey = loadedPolicy.decryptKeyBox(loadedKeyBox, editorKeyPair.privateKey)
            assertNotNull(decryptedKey)
            assertTrue(decryptedKey.contentEquals(contentKey))
        }
    }

    testSuite("Coordinated causal compaction across domain layers") {
        test("compacts tree, documents, and access policy and preserves zero-data-loss consistency") {
            val store = InMemoryDurableStore()

            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val memberKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val memberPubKey = memberKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            var ws = createTestCoreGraph(store = store, peerId = "peer-a")
            ws.treeStore.createRoot("Compaction Project", RootId("root-compact"))
            val root = requireNotNull((ws.treeStore as LavaTreeStore).getInternalRootForTesting("root-compact"))
            val accessPolicyStore = ws.accessPolicyStore

            // 1. Setup policy with a revoked member
            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-compact"),
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()
            val keyBox = policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = memberPubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )
            policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberKeyHex = memberPubKey.toHexString(),
                newRootContentKey = RootAccessPolicy.generateRootContentKey(),
            )
            accessPolicyStore.setAccessPolicy(RootId("root-compact"), policy)

            // 2. Setup document with multiple edits and deletions
            val lease = ws.documentStore.acquireLease(DocId("doc-c"), DocTypeIds.Text)
            val doc = lease.document as Text
            for (ch in "Hello World") {
                doc.edit { insert(length, ch.toString()) }
            }
            for (i in 0 until 6) {
                doc.edit { delete(5..5) } // Remove " World"
            }
            for (ch in " Universe!") {
                doc.edit { insert(length, ch.toString()) }
            }
            doc.save(store, DocId("doc-c"))
            assertEquals("Hello Universe!", doc.currentView.text())

            // 3. Setup tree with superseded moves
            val f1 = root.createFolder("Folder 1")
            val f2 = root.createFolder("Folder 2")
            val docRef = root.createDocRef("Doc C", DocId("doc-c"), DocTypeIds.Markdown, parentFolderId = f1.nodeId)
            for (i in 0 until 10) {
                root.move(docRef.nodeId, if (i % 2 == 0) f2.nodeId else f1.nodeId)
            }
            root.move(docRef.nodeId, f2.nodeId)

            // 4. Run causal compaction
            val cut = VersionVector(mapOf(ReplicaId("peer-a") to 100L))
            val rootCompacted = ws.treeStore.compactRoot(RootId("root-compact"), 100)
            val docCompacted = ws.documentStore.compactDocument(DocId("doc-c"), 100)
            accessPolicyStore.compactPolicy(RootId("root-compact"), 100L)

            assertTrue(rootCompacted)
            assertTrue(docCompacted)

            // Verify policy pruned revoked member
            val policyAfter = accessPolicyStore.getAccessPolicy(RootId("root-compact"))
            assertNotNull(policyAfter)
            assertFalse(policyAfter.isMember(memberPubKey.toHexString()))

            // 5. Restart workspace and verify state restoration
            lease.release()
            ws.close()

            ws = createTestCoreGraph(store = store, peerId = "peer-a")
            ws.treeStore.refreshRoots()
            val reloadedRootManifest = ws.treeStore.roots.value.firstOrNull { it.rootId == RootId("root-compact") }
            assertNotNull(reloadedRootManifest)
            assertEquals("Compaction Project", reloadedRootManifest.name)

            (ws.treeStore as LavaTreeStore).getOrOpenRoot(RootId("root-compact"))
            val treeFlow = ws.treeStore.observeTree(RootId("root-compact"))
            val childrenF2 = treeFlow.value.filter { it.parentId == f2.nodeId }
            assertEquals(1, childrenF2.size)
            assertEquals("Doc C", childrenF2[0].name)

            val reloadedText = ws.documentStore.readDocumentText(DocId("doc-c"))
            assertEquals("Hello Universe!", reloadedText)

            val reloadedPolicy = ws.accessPolicyStore.getAccessPolicy(RootId("root-compact"))
            assertNotNull(reloadedPolicy)
            assertFalse(reloadedPolicy.isMember(memberPubKey.toHexString()))
            ws.close()
        }
    }

    testSuite("Deterministic store key conventions") {
        test("all Lava persistence operations use canonical StoreKey paths") {
            val store = InMemoryDurableStore()
            val ws = createTestCoreGraph(store = store, peerId = "peer-a")
            ws.treeStore.createRoot("Layout Test", RootId("root-layout"))
            ws.documentStore.insertText(DocId("doc-layout"), 0, "Test Content", RootId("root-layout"))

            val allKeys = store.list()

            assertTrue(allKeys.contains("roots/root-layout/manifest.json"))
            assertTrue(allKeys.contains("roots/root-layout/tree.crdt"))
            assertTrue(allKeys.contains("roots/root-layout/node-meta.crdt"))
            assertTrue(allKeys.contains("roots/root-layout/kinds.json"))
            assertTrue(allKeys.contains("roots/root-layout/clock.meta"))
            assertTrue(allKeys.contains("docs/doc-layout/content.txt"))
            assertTrue(allKeys.contains("docs/doc-layout/content.crdt"))

            ws.close()
        }
    }
}
