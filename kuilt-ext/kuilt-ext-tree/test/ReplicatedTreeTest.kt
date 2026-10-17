package us.tractat.kuilt.ext.tree

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlin.test.Test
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

class ReplicatedTreeTest {

    @Test
    fun inMemoryDurableStoreBasicOps() = runTest {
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

    @Test
    fun addAndQueryNestedNodes() {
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

    @Test
    fun cycleSafetyPreventsInvalidMoves() {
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

    @Test
    fun metadataUpdatesWithoutAlteringTopology() {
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

    @Test
    fun persistenceRestoresHierarchyAndMetadata() = runTest {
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
