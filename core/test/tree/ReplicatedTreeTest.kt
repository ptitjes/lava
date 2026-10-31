package io.github.ptitjes.lava.core.tree

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.storage.AtomicDurableStore
import io.github.ptitjes.lava.core.storage.CrashSimulatedDurableStore
import io.github.ptitjes.lava.core.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.storage.StoreKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Serializable
enum class TestNodeKind {
    FOLDER, LEAF, ALIAS
}

@Serializable
data class TestNodeMetadata(
    val name: String,
    val sortOrder: Double = 0.0
)

val ReplicatedTreeTest by testSuite {

    testSuite("Durable store") {
        test("reads, writes, lists, and deletes key-value entries.") {
            val store = InMemoryDurableStore()
            val key = StoreKey("test/file.txt")
            assertNull(store.read(key))

            val content = "hello world".encodeToByteArray()
            store.write(key, content)
            val readBytes = store.read(key)
            assertNotNull(readBytes)
            assertEquals("hello world", readBytes.decodeToString())

            val keys = store.list("test/")
            assertEquals(listOf(key), keys)

            store.delete(key)
            assertNull(store.read(key))
            assertTrue(store.list("test/").isEmpty())
        }
    }

    testSuite("Tree hierarchy") {
        test("adds and queries nested child nodes.") {
            val tree = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = "peer1",
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer()
            )

            val folderA = tree.addNode(
                parent = ReplicatedTree.ROOT_ID,
                kind = TestNodeKind.FOLDER,
                metadata = TestNodeMetadata("Folder A", 1.0)
            )
            val folderB = tree.addNode(
                parent = folderA,
                kind = TestNodeKind.FOLDER,
                metadata = TestNodeMetadata("Folder B", 2.0)
            )

            assertEquals(ReplicatedTree.ROOT_ID, tree.parentOf(folderA))
            assertEquals(folderA, tree.parentOf(folderB))
            assertTrue(tree.childrenOf(ReplicatedTree.ROOT_ID).contains(folderA))
            assertTrue(tree.childrenOf(folderA).contains(folderB))

            assertEquals("Folder A", tree.getMetadata(folderA)?.name)
            assertEquals("Folder B", tree.getMetadata(folderB)?.name)
            assertEquals(TestNodeKind.FOLDER, tree.getKind(folderA))
        }

        test("prevents cycles when moving ancestor nodes.") {
            val tree = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = "peer1",
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer()
            )

            val parent = tree.addNode(
                parent = ReplicatedTree.ROOT_ID,
                kind = TestNodeKind.FOLDER,
                metadata = TestNodeMetadata("Parent")
            )
            val child = tree.addNode(
                parent = parent,
                kind = TestNodeKind.FOLDER,
                metadata = TestNodeMetadata("Child")
            )
            val grandChild = tree.addNode(
                parent = child,
                kind = TestNodeKind.FOLDER,
                metadata = TestNodeMetadata("Grandchild")
            )

            // Cannot move a node to itself
            assertFalse(tree.move(parent, parent))

            // Cannot move parent into child (cycle!)
            assertFalse(tree.move(parent, child))

            // Cannot move parent into grandchild (cycle!)
            assertFalse(tree.move(parent, grandChild))

            // Moving grandchild to root should succeed
            assertTrue(tree.move(grandChild, ReplicatedTree.ROOT_ID))
            assertEquals(ReplicatedTree.ROOT_ID, tree.parentOf(grandChild))
        }

        test("updates metadata and reflects changes in query.") {
            val tree = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = "peer1",
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer()
            )

            val node = tree.addNode(
                parent = ReplicatedTree.ROOT_ID,
                kind = TestNodeKind.FOLDER,
                metadata = TestNodeMetadata("Old Name", 1.0)
            )

            tree.updateMetadata(node, TestNodeMetadata("New Name", 2.5))

            val meta = tree.getMetadata(node)
            assertNotNull(meta)
            assertEquals("New Name", meta.name)
            assertEquals(2.5, meta.sortOrder)
            assertEquals(ReplicatedTree.ROOT_ID, tree.parentOf(node))
        }
    }

    testSuite("Tree persistence") {
        test("saves and reloads tree state from durable store.") {
            val store = InMemoryDurableStore()
            val originalTree = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = "peer1",
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer()
            )

            val folder = originalTree.addNode(
                parent = ReplicatedTree.ROOT_ID,
                kind = TestNodeKind.FOLDER,
                metadata = TestNodeMetadata("Docs", 0.0)
            )
            val leaf = originalTree.addNode(
                parent = folder,
                kind = TestNodeKind.LEAF,
                metadata = TestNodeMetadata("Notes.md", 1.0)
            )

            originalTree.save(store, "roots/root-1")

            val restoredTree = ReplicatedTree.load<TestNodeKind, TestNodeMetadata>(
                store = store,
                keyPrefix = "roots/root-1",
                replicaId = "peer2",
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer()
            )

            assertNotNull(restoredTree)
            assertTrue(restoredTree.childrenOf(ReplicatedTree.ROOT_ID).contains(folder))
            assertTrue(restoredTree.childrenOf(folder).contains(leaf))
            assertEquals(folder, restoredTree.parentOf(leaf))
            assertEquals("Docs", restoredTree.getMetadata(folder)?.name)
            assertEquals("Notes.md", restoredTree.getMetadata(leaf)?.name)
            assertEquals(TestNodeKind.LEAF, restoredTree.getKind(leaf))
        }
    }

    testSuite("TreeState Quilted semilattice invariants") {
        test("satisfies idempotence: a.piece(a) == a.") {
            val tree = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = "peer1",
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer()
            )
            val nodeA = tree.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("Folder A"))
            val nodeB = tree.addNode(nodeA, TestNodeKind.LEAF, TestNodeMetadata("Leaf B"))

            val stateA = tree.state
            val mergedSelf = stateA.piece(stateA)

            assertEquals(stateA, mergedSelf)
        }

        test("satisfies commutativity: a.piece(b) == b.piece(a).") {
            val treeA = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = "peer1",
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer()
            )
            val treeB = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = "peer2",
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer()
            )

            val nodeA = treeA.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("A"))
            val nodeB = treeB.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("B"))

            val stateA = treeA.state
            val stateB = treeB.state

            val mergedAB = stateA.piece(stateB)
            val mergedBA = stateB.piece(stateA)

            assertEquals(mergedAB, mergedBA)
            assertTrue(mergedAB.contains(nodeA))
            assertTrue(mergedAB.contains(nodeB))
            assertEquals(TestNodeMetadata("A"), mergedAB.getMetadata(nodeA))
            assertEquals(TestNodeMetadata("B"), mergedAB.getMetadata(nodeB))
        }

        test("satisfies associativity: (a.piece(b)).piece(c) == a.piece(b.piece(c)).") {
            val treeA = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = "peer1",
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer()
            )
            val treeB = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = "peer2",
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer()
            )
            val treeC = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = "peer3",
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer()
            )

            val nodeA = treeA.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("A"))
            val nodeB = treeB.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("B"))
            val nodeC = treeC.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.LEAF, TestNodeMetadata("C"))

            val a = treeA.state
            val b = treeB.state
            val c = treeC.state

            val left = (a.piece(b)).piece(c)
            val right = a.piece(b.piece(c))

            assertEquals(left, right)
            assertTrue(left.contains(nodeA))
            assertTrue(left.contains(nodeB))
            assertTrue(left.contains(nodeC))
        }
    }

    testSuite("Delta-Mutator Law in TreeState") {
        test("enforces priorState.piece(patch.delta) == state for all pure mutators.") {
            val replica = ReplicaId("peer-delta")
            var state = TreeState.empty<TestNodeKind, TestNodeMetadata>()
            var clock = 0L

            // 1. addNode
            clock++
            val addResult1 = state.addNode(replica, clock, TreeState.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("RootFolder"))
            assertEquals(addResult1.state, state.piece(addResult1.patch.delta))
            state = addResult1.state
            val folderId = addResult1.value

            clock++
            val addResult2 = state.addNode(replica, clock, folderId, TestNodeKind.LEAF, TestNodeMetadata("Leaf1"))
            assertEquals(addResult2.state, state.piece(addResult2.patch.delta))
            state = addResult2.state
            val leafId = addResult2.value

            // 2. updateMetadata
            clock++
            val metaResult = state.updateMetadata(replica, clock, leafId, TestNodeMetadata("RenamedLeaf", 10.0))
            assertEquals(metaResult.state, state.piece(metaResult.patch.delta))
            state = metaResult.state
            assertEquals("RenamedLeaf", state.getMetadata(leafId)?.name)

            // 3. updateKind
            clock++
            val kindResult = state.updateKind(replica, clock, leafId, TestNodeKind.ALIAS)
            assertEquals(kindResult.state, state.piece(kindResult.patch.delta))
            state = kindResult.state
            assertEquals(TestNodeKind.ALIAS, state.getKind(leafId))

            // 4. move
            clock++
            val addResult3 = state.addNode(replica, clock, TreeState.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("TargetFolder"))
            state = addResult3.state
            val targetFolderId = addResult3.value

            clock++
            val moveResult = state.move(replica, clock, leafId, targetFolderId)
            assertTrue(moveResult.value)
            assertEquals(moveResult.state, state.piece(moveResult.patch.delta))
            state = moveResult.state
            assertEquals(targetFolderId, state.parentOf(leafId))

            // 5. deleteNode
            clock++
            val deleteResult = state.deleteNode(replica, clock, leafId)
            assertTrue(deleteResult.value)
            assertEquals(deleteResult.state, state.piece(deleteResult.patch.delta))
            state = deleteResult.state
            assertFalse(state.contains(leafId))
            assertEquals(TreeState.TRASH_ID, state.parentOf(leafId))
        }
    }

    testSuite("Tombstone deletion and monotonic convergence") {
        test("deleted nodes stay in trash and do not resurrect when merged with concurrent peer edits.") {
            val treeA = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = "peer-a",
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer(),
            )
            val treeB = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = "peer-b",
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer(),
            )

            val folder = treeA.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("Docs"))
            val leaf = treeA.addNode(folder, TestNodeKind.LEAF, TestNodeMetadata("Note.md"))
            treeB.piece(treeA)

            assertTrue(treeB.contains(leaf))

            // Peer A deletes leaf (moves to TRASH_ID)
            assertTrue(treeA.deleteNode(leaf))
            assertFalse(treeA.contains(leaf))
            assertEquals(ReplicatedTree.TRASH_ID, treeA.parentOf(leaf))
            assertFalse(treeA.childrenOf(folder).contains(leaf))
            assertFalse(treeA.allNodes().contains(leaf))

            // Peer B concurrently edits metadata of leaf
            treeB.updateMetadata(leaf, TestNodeMetadata("Note Edited by B.md"))

            // Sync A -> B
            treeB.piece(treeA)

            // Leaf must remain deleted on B because TRASH reparenting wins over unchanged parent
            assertFalse(treeB.contains(leaf))
            assertEquals(ReplicatedTree.TRASH_ID, treeB.parentOf(leaf))
            assertFalse(treeB.childrenOf(folder).contains(leaf))

            // Sync B -> A
            treeA.piece(treeB)
            assertEquals(treeA.state, treeB.state)
        }

        test("LWWMap kinds converge monotonically under concurrent updates.") {
            val treeA = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = "peer-a",
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer(),
            )
            val treeB = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = "peer-b",
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer(),
            )

            val doc = treeA.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.LEAF, TestNodeMetadata("Doc"))
            treeB.piece(treeA)

            // Peer A updates to ALIAS at clock 2
            treeA.updateKind(doc, TestNodeKind.ALIAS)

            // Sync A -> B
            treeB.piece(treeA)
            assertEquals(TestNodeKind.ALIAS, treeB.getKind(doc))
        }
    }

    testSuite("Reactive triple on ReplicatedTree") {
        test("emits stateFlow, patches (local only), and mutations (local and remote).") {
            val treeA = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = "peer-a",
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer(),
            )
            val treeB = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = "peer-b",
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer(),
            )

            val aPatches = mutableListOf<Patch<TreeState<TestNodeKind, TestNodeMetadata>>>()
            val aMutations = mutableListOf<TreeState<TestNodeKind, TestNodeMetadata>>()
            val bPatches = mutableListOf<Patch<TreeState<TestNodeKind, TestNodeMetadata>>>()
            val bMutations = mutableListOf<TreeState<TestNodeKind, TestNodeMetadata>>()

            val job = Job()
            val scope = CoroutineScope(Dispatchers.Unconfined + job)
            scope.launch { treeA.patches.collect { aPatches.add(it) } }
            scope.launch { treeA.mutations.collect { aMutations.add(it) } }
            scope.launch { treeB.patches.collect { bPatches.add(it) } }
            scope.launch { treeB.mutations.collect { bMutations.add(it) } }

            try {
                // Local edit on A: addNode
                val nodeA = treeA.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("Folder A"))

                assertEquals(1, aPatches.size)
                assertEquals(1, aMutations.size)
                assertEquals(treeA.state, treeA.stateFlow.value)
                assertEquals(treeA.state, aMutations.last())

                // Remote merge into B via applyPatch
                val patchFromA = aPatches.first()
                val applied = treeB.applyPatch(patchFromA)
                assertTrue(applied)

                // B should NOT emit to patches (patches is local-only)
                assertEquals(0, bPatches.size)
                // But B MUST emit to mutations and stateFlow
                assertEquals(1, bMutations.size)
                assertEquals(treeA.state, treeB.stateFlow.value)
                assertEquals(treeB.state, bMutations.last())

                // Local edit on A: updateMetadata
                treeA.updateMetadata(nodeA, TestNodeMetadata("Renamed A"))
                assertEquals(2, aPatches.size)
                assertEquals(2, aMutations.size)

                // Merge whole tree into B via piece
                treeB.piece(treeA)
                assertEquals(0, bPatches.size)
                assertEquals(2, bMutations.size)
                assertEquals(treeA.state, treeB.stateFlow.value)
            } finally {
                job.cancel()
            }
        }
    }

    testSuite("ReplicatedTree piece composition") {
        test("converges multi-peer concurrent mutations deterministically.") {
            val treeA = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = "peer1",
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer()
            )
            val treeB = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = "peer2",
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer()
            )

            // Peer A adds a root folder
            val folderA = treeA.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("Shared"))
            // Sync A -> B
            treeB.piece(treeA)

            // Concurrent mutations
            val leafFromA = treeA.addNode(folderA, TestNodeKind.LEAF, TestNodeMetadata("File from A"))
            treeA.updateMetadata(folderA, TestNodeMetadata("Shared (Renamed by A)"))

            val leafFromB = treeB.addNode(folderA, TestNodeKind.LEAF, TestNodeMetadata("File from B"))

            // Bidirectional piece sync
            treeA.piece(treeB)
            treeB.piece(treeA)

            assertEquals(treeA.state, treeB.state)
            assertTrue(treeA.contains(leafFromA))
            assertTrue(treeA.contains(leafFromB))
            assertEquals(folderA, treeA.parentOf(leafFromA))
            assertEquals(folderA, treeA.parentOf(leafFromB))
            assertEquals(treeA.getMetadata(folderA), treeB.getMetadata(folderA))
        }
    }

    testSuite("Deterministic store keys") {
        test("formats deterministic relative paths.") {
            assertEquals("roots/root-123/manifest.json", DurableStoreKeys.rootManifest("root-123").path)
            assertEquals("roots/root-123/tree.crdt", DurableStoreKeys.rootTree("root-123").path)
            assertEquals("roots/root-123/node-meta.crdt", DurableStoreKeys.rootNodeMeta("root-123").path)
            assertEquals("roots/root-123/kinds.json", DurableStoreKeys.rootKinds("root-123").path)
            assertEquals("roots/root-123/clock.meta", DurableStoreKeys.rootClock("root-123").path)
            assertEquals("roots/root-123/policy.crdt", DurableStoreKeys.rootPolicy("root-123").path)
            assertEquals("docs/doc-abc/content.crdt", DurableStoreKeys.docContent("doc-abc").path)
            assertEquals("docs/doc-abc/content.txt", DurableStoreKeys.docText("doc-abc").path)
            assertEquals("docs/doc-abc/frontier.clock", DurableStoreKeys.docFrontier("doc-abc").path)
            assertEquals("identity/device-key.enc", DurableStoreKeys.identityDeviceKey().path)
            assertEquals("keyring/contacts.crdt", DurableStoreKeys.keyringContacts().path)
        }
    }

    testSuite("Atomic storage and crash simulation") {
        test("atomic store stages and commits writes safely.") {
            val baseStore = InMemoryDurableStore()
            val atomicStore = AtomicDurableStore(baseStore)

            val key = StoreKey("roots/test/tree.crdt")
            val payload = "crdt-payload-data".encodeToByteArray()

            atomicStore.writeAtomically(key, payload)

            val read = atomicStore.read(key)
            assertNotNull(read)
            assertEquals("crdt-payload-data", read.decodeToString())

            // Listing should not show internal staging keys
            val list = atomicStore.list("roots/")
            assertEquals(listOf(key), list)
        }

        test("crash simulated store preserves previous snapshot on mid-write failure.") {
            val baseStore = InMemoryDurableStore()
            val crashStore = CrashSimulatedDurableStore(baseStore)

            val key = StoreKey("roots/test/manifest.json")
            crashStore.write(key, "v1-manifest".encodeToByteArray())

            // Simulate crash midway during write of v2
            crashStore.failNextWrite(atByteOffset = 3)
            assertFailsWith<IllegalStateException> {
                crashStore.writeAtomically(key, "v2-manifest-updated".encodeToByteArray())
            }

            // Target key remains at v1
            crashStore.restart()
            val read = crashStore.read(key)
            assertNotNull(read)
            assertEquals("v1-manifest", read.decodeToString())
        }
    }

    testSuite("ReplicatedTree causal compaction") {
        test("compacts superseded move operations when causally stable.") {
            val tree = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = "peer1",
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer(),
            )

            val folder1 = tree.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("Folder 1"))
            val folder2 = tree.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("Folder 2"))
            val leaf = tree.addNode(folder1, TestNodeKind.LEAF, TestNodeMetadata("Leaf"))

            // Perform multiple superseded moves
            for (i in 0 until 10) {
                tree.move(leaf, if (i % 2 == 0) folder2 else folder1)
            }
            tree.move(leaf, folder2)

            val cut = VersionVector(mapOf(ReplicaId("peer1") to tree.lamportClock))
            val compacted = tree.compact(cut, cut, cut)
            assertTrue(compacted)
            assertTrue(tree.contains(leaf))
            assertEquals(folder2, tree.parentOf(leaf))
        }
    }
}
