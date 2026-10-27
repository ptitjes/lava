package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.XDH
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.ext.access.AccessRole
import us.tractat.kuilt.ext.access.RootAccessPolicy
import us.tractat.kuilt.ext.tree.CrashSimulatedDurableStore
import us.tractat.kuilt.ext.tree.DurableStoreKeys
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val CrashSimulationPersistenceTest by testSuite {

    testSuite("Atomic snapshot persistence and crash recovery") {
        test("recovers consistent state after process kill during document snapshot write") {
            val baseStore = InMemoryDurableStore()
            val crashStore = CrashSimulatedDurableStore(baseStore)

            // Step 1: Create engine, root, and initial document
            var engine = LavaEngine(store = crashStore, peerId = "peer-a")
            val root = engine.createRoot("Project Alpha", "root-alpha")
            val docRef = root.createDocRef("Notes", "doc-1", "markdown")
            val doc = engine.openDocument("doc-1", "root-alpha")
            doc.appendText("Initial stable content")
            doc.save(crashStore, "doc-1")

            // Verify initial save
            val loadedInitial = DocumentSequence.load(crashStore, "doc-1", "peer-a")
            assertNotNull(loadedInitial)
            assertEquals("Initial stable content", loadedInitial.text())

            // Step 2: Attempt to save updated content with a simulated crash during write
            doc.appendText(" - Uncommitted work in progress")
            crashStore.failNextWrite(atByteOffset = 5)

            assertFailsWith<IllegalStateException> {
                doc.save(crashStore, "doc-1")
            }

            // Step 3: Simulate restart of the engine process
            crashStore.restart()
            engine.close()

            engine = LavaEngine(store = crashStore, peerId = "peer-a")
            val recoveredRoot = engine.openRoot("root-alpha")
            assertNotNull(recoveredRoot)
            assertEquals("Project Alpha", recoveredRoot.name)

            val recoveredDoc = engine.openDocument("doc-1", "root-alpha")
            assertEquals("Initial stable content", recoveredDoc.text())
            engine.close()
        }

        test("recovers consistent tree hierarchy after simulated kill during tree save") {
            val baseStore = InMemoryDurableStore()
            val crashStore = CrashSimulatedDurableStore(baseStore)

            var engine = LavaEngine(store = crashStore, peerId = "peer-a")
            val root = engine.createRoot("Workspace", "root-ws")
            val folder1 = root.createFolder("Folder 1")
            val folder2 = root.createFolder("Folder 2")
            val docRef = root.createDocRef("Spec", "doc-spec", "markdown", parentFolderId = folder1.nodeId)

            // Tree is saved atomically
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
            crashStore.restart()
            engine.close()

            engine = LavaEngine(store = crashStore, peerId = "peer-a")
            val recoveredRoot = engine.openRoot("root-ws")
            assertNotNull(recoveredRoot)

            val recoveredChildren = recoveredRoot.listChildren(folder1.nodeId)
            assertEquals(1, recoveredChildren.size)
            assertEquals("Spec", recoveredChildren[0].name)
            engine.close()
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

            var engine = LavaEngine(store = store, peerId = "peer-a")
            val root = engine.createRoot("Compaction Project", "root-compact")
            val accessRepo = io.github.ptitjes.lava.core.repository.LavaAccessRepository(engine = engine)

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
            val doc = engine.openDocument("doc-c", "root-compact")
            doc.appendText("Hello World")
            for (i in 0 until 6) {
                doc.removeAt(5) // Remove " World"
            }
            doc.appendText(" Universe!")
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
            val rootCompacted = engine.compactRoot("root-compact", cut, cut, cut)
            val docCompacted = engine.compactDocument("doc-c", cut, cut, cut)
            accessRepo.compactPolicy("root-compact", 100L)

            assertTrue(rootCompacted)
            assertTrue(docCompacted)

            // Verify policy pruned revoked member
            val policyAfter = accessRepo.getAccessPolicy("root-compact")
            assertNotNull(policyAfter)
            assertFalse(policyAfter.isMember(memberPubKey.toHexString()))

            // 5. Restart engine and verify state restoration
            engine.close()

            engine = LavaEngine(store = store, peerId = "peer-a")
            val reloadedRoot = engine.openRoot("root-compact")
            assertNotNull(reloadedRoot)
            assertEquals("Compaction Project", reloadedRoot.name)

            val childrenF2 = reloadedRoot.listChildren(f2.nodeId)
            assertEquals(1, childrenF2.size)
            assertEquals("Doc C", childrenF2[0].name)

            val reloadedDoc = engine.openDocument("doc-c", "root-compact")
            assertEquals("Hello Universe!", reloadedDoc.text())

            val reloadedAccessRepo = io.github.ptitjes.lava.core.repository.LavaAccessRepository(engine = engine)
            val reloadedPolicy = reloadedAccessRepo.getAccessPolicy("root-compact")
            assertNotNull(reloadedPolicy)
            assertFalse(reloadedPolicy.isMember(memberPubKey.toHexString()))
            engine.close()
        }
    }

    testSuite("Deterministic store key conventions") {
        test("all Lava persistence operations use canonical StoreKey paths") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-a")
            val root = engine.createRoot("Layout Test", "root-layout")
            val doc = engine.openDocument("doc-layout", "root-layout")
            doc.appendText("Test Content")
            doc.save(store, "doc-layout")

            val allKeys = store.list().map { it.path }

            assertTrue(allKeys.contains("roots/root-layout/manifest.json"))
            assertTrue(allKeys.contains("roots/root-layout/tree.crdt"))
            assertTrue(allKeys.contains("roots/root-layout/node-meta.crdt"))
            assertTrue(allKeys.contains("roots/root-layout/kinds.json"))
            assertTrue(allKeys.contains("roots/root-layout/clock.meta"))
            assertTrue(allKeys.contains("docs/doc-layout/content.txt"))
            assertTrue(allKeys.contains("docs/doc-layout/content.crdt"))

            engine.close()
        }
    }
}
