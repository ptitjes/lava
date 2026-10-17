package us.tractat.kuilt.ext.tree

import de.infix.testBalloon.framework.core.testSuite
import kotlinx.serialization.Serializable
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Serializable
enum class TestNodeKind {
    FOLDER, LEAF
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
    }

    testSuite("Metadata updates") {
        test("updates metadata without altering tree topology.") {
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

    testSuite("Persistence") {
        test("saves and restores hierarchy and metadata across sessions.") {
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
}
