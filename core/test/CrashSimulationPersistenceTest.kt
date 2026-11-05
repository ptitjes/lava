package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.XDH
import io.github.ptitjes.lava.core.access.AccessRole
import io.github.ptitjes.lava.core.access.RootAccessPolicy
import io.github.ptitjes.lava.core.crdt.Text
import io.github.ptitjes.lava.core.storage.CrashSimulatedDurableStore
import io.github.ptitjes.lava.core.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.storage.save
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
            var ws = TestLavaWorkspace(store = crashStore, peerId = "peer-a")
            ws.treeRepository.createRoot("Project Alpha", "root-alpha")
            ws.treeRepository.createDocRef("root-alpha", "doc-1", "Notes", "markdown")
            val handle = ws.documentRepository.acquireSession("root-alpha", "doc-1")
            val doc = handle.session.document as Text
            for (ch in "Initial stable content") {
                doc.edit { insert(length, ch.toString()) }
            }
            doc.save(crashStore, "doc-1")

            // Verify initial save
            val loadedInitial = io.github.ptitjes.lava.core.storage.loadTextDocument(crashStore, "doc-1", "peer-a")
            assertNotNull(loadedInitial)
            assertEquals("Initial stable content", loadedInitial.text())

            // Step 2: Attempt to save updated content with a simulated crash during write
            for (ch in " - Uncommitted work in progress") {
                doc.edit { insert(length, ch.toString()) }
            }

            crashStore.failNextWrite(atByteOffset = 5)

            assertFailsWith<IllegalStateException> {
                doc.save(crashStore, "doc-1")
            }

            // Step 3: Simulate restart of the workspace process
            ws.close()
            crashStore.restart()

            ws = TestLavaWorkspace(store = crashStore, peerId = "peer-a")
            ws.treeRepository.refreshRoots()
            val recoveredRoot = ws.treeRepository.roots.value.firstOrNull { it.rootId == "root-alpha" }
            assertNotNull(recoveredRoot)
            assertEquals("Project Alpha", recoveredRoot.name)

            val recoveredText = ws.documentRepository.readDocumentText("doc-1", "root-alpha")
            assertEquals("Initial stable content", recoveredText)
            ws.close()
        }

        test("recovers consistent tree hierarchy after simulated kill during tree save") {
            val baseStore = InMemoryDurableStore()
            val crashStore = CrashSimulatedDurableStore(baseStore)

            var ws = TestLavaWorkspace(store = crashStore, peerId = "peer-a")
            ws.treeRepository.createRoot("Workspace", "root-ws")
            val folder1 = ws.treeRepository.createFolder("root-ws", "Folder 1")
            ws.treeRepository.createFolder("root-ws", "Folder 2")
            ws.treeRepository.createDocRef("root-ws", "doc-spec", "Spec", "markdown", folder1.nodeId)

            // Tree is saved atomically
            val root = requireNotNull(ws.treeRepository.getInternalRootForTesting("root-ws"))
            val childrenInitial = root.listChildren(folder1.nodeId)
            assertEquals(1, childrenInitial.size)
            assertEquals("Spec", childrenInitial[0].name)

            // Simulate crash during subsequent tree write
            crashStore.failNextWrite(atByteOffset = 8)
            assertFailsWith<IllegalStateException> {
                crashStore.writeAtomically(
                    DurableStoreKeys.rootTree("root-ws"),
                    "corrupted-half-written-tree".encodeToByteArray(),
                )
            }

            // Restart process
            ws.close()
            crashStore.restart()

            ws = TestLavaWorkspace(store = crashStore, peerId = "peer-a")
            ws.treeRepository.getOrOpenRoot("root-ws")
            val treeFlow = ws.treeRepository.observeTree("root-ws")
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
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val editorKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val editorPubKey = editorKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            // Initialize root and access policy
            val accessRepo = io.github.ptitjes.lava.core.repository.LavaAccessRepository(
                store = store,
                treeRepository = io.github.ptitjes.lava.core.repository.LavaTreeRepository(store = store, peerId = "peer-a"),
                identityRepository = io.github.ptitjes.lava.core.repository.LavaIdentityRepository(store = store),
                peerId = "peer-a",
            )
            val treeRepo = io.github.ptitjes.lava.core.repository.LavaTreeRepository(store = store, peerId = "peer-a")
            treeRepo.createRoot("Secure Root", "root-secure")

            val policy = RootAccessPolicy.create(
                replicaId = "peer-a",
                rootId = "root-secure",
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()
            val keyBox = policy.addMember(
                replicaId = "peer-a",
                memberEncryptionPublicKey = editorPubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )
            accessRepo.setAccessPolicy("root-secure", policy)

            // Verify stored policy key exists
            val policyBytes = store.read(DurableStoreKeys.rootPolicy("root-secure"))
            assertNotNull(policyBytes)

            // Reload from store
            val reloadedAccessRepo = io.github.ptitjes.lava.core.repository.LavaAccessRepository(
                store = store,
                treeRepository = io.github.ptitjes.lava.core.repository.LavaTreeRepository(store = store, peerId = "peer-a"),
                identityRepository = io.github.ptitjes.lava.core.repository.LavaIdentityRepository(store = store),
                peerId = "peer-a",
            )
            val loadedPolicy = reloadedAccessRepo.getAccessPolicy("root-secure")
            assertNotNull(loadedPolicy)

            assertEquals("root-secure", loadedPolicy.rootId)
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
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val memberKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val memberPubKey = memberKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            var ws = TestLavaWorkspace(store = store, peerId = "peer-a")
            ws.treeRepository.createRoot("Compaction Project", "root-compact")
            val root = requireNotNull(ws.treeRepository.getInternalRootForTesting("root-compact"))
            val accessRepo = ws.accessRepository

            // 1. Setup policy with a revoked member
            val policy = RootAccessPolicy.create(
                replicaId = "peer-a",
                rootId = "root-compact",
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()
            policy.addMember(
                replicaId = "peer-a",
                memberEncryptionPublicKey = memberPubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )
            policy.revokeMemberWithRatchet(
                replicaId = "peer-a",
                memberKeyHex = memberPubKey.toHexString(),
                newRootContentKey = RootAccessPolicy.generateRootContentKey(),
            )
            accessRepo.setAccessPolicy("root-compact", policy)

            // 2. Setup document with multiple edits and deletions
            val handle = ws.documentRepository.acquireSession("root-compact", "doc-c")
            val doc = handle.session.document as Text
            for (ch in "Hello World") {
                doc.edit { insert(length, ch.toString()) }
            }
            for (i in 0 until 6) {
                doc.edit { delete(5..5) } // Remove " World"
            }
            for (ch in " Universe!") {
                doc.edit { insert(length, ch.toString()) }
            }
            doc.save(store, "doc-c")
            assertEquals("Hello Universe!", doc.text())

            // 3. Setup tree with superseded moves
            val f1 = root.createFolder("Folder 1")
            val f2 = root.createFolder("Folder 2")
            val docRef = root.createDocRef("Doc C", "doc-c", "markdown", parentFolderId = f1.nodeId)
            for (i in 0 until 10) {
                root.move(docRef.nodeId, if (i % 2 == 0) f2.nodeId else f1.nodeId)
            }
            root.move(docRef.nodeId, f2.nodeId)

            // 4. Run causal compaction
            val cut = VersionVector(mapOf(ReplicaId("peer-a") to 100L))
            val rootCompacted = ws.treeRepository.compactRoot("root-compact", cut, cut, cut)
            val docCompacted = ws.documentRepository.compactDocument("doc-c", cut, cut, cut)
            accessRepo.compactPolicy("root-compact", 100L)

            assertTrue(rootCompacted)
            assertTrue(docCompacted)

            // Verify policy pruned revoked member
            val policyAfter = accessRepo.getAccessPolicy("root-compact")
            assertNotNull(policyAfter)
            assertFalse(policyAfter.isMember(memberPubKey.toHexString()))

            // 5. Restart workspace and verify state restoration
            handle.close()
            ws.close()

            ws = TestLavaWorkspace(store = store, peerId = "peer-a")
            ws.treeRepository.refreshRoots()
            val reloadedRootManifest = ws.treeRepository.roots.value.firstOrNull { it.rootId == "root-compact" }
            assertNotNull(reloadedRootManifest)
            assertEquals("Compaction Project", reloadedRootManifest.name)

            ws.treeRepository.getOrOpenRoot("root-compact")
            val treeFlow = ws.treeRepository.observeTree("root-compact")
            val childrenF2 = treeFlow.value.filter { it.parentId == f2.nodeId }
            assertEquals(1, childrenF2.size)
            assertEquals("Doc C", childrenF2[0].name)

            val reloadedText = ws.documentRepository.readDocumentText("doc-c", "root-compact")
            assertEquals("Hello Universe!", reloadedText)

            val reloadedPolicy = ws.accessRepository.getAccessPolicy("root-compact")
            assertNotNull(reloadedPolicy)
            assertFalse(reloadedPolicy.isMember(memberPubKey.toHexString()))
            ws.close()
        }
    }

    testSuite("Deterministic store key conventions") {
        test("all Lava persistence operations use canonical StoreKey paths") {
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-a")
            ws.treeRepository.createRoot("Layout Test", "root-layout")
            ws.documentRepository.insertText("root-layout", "doc-layout", 0, "Test Content")

            val allKeys = store.list().map { it.path }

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
