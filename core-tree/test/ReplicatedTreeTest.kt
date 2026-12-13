package io.github.ptitjes.lava.core.tree

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.foundation.storage.StoreCbor
import io.github.ptitjes.lava.core.foundation.storage.TypedStoreKey
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.storage.write
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.crdt.MovableTree
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.store.InMemoryDurableStore
import us.tractat.kuilt.store.StoreKey
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@Serializable
private enum class TestNodeKind {
    FOLDER,
    LEAF,
}

@Serializable
private data class TestNodeMetadata(
    val name: String,
    val order: Double = 0.0,
)

val ReplicatedTreeTest by testSuite {

    testSuite("Core operations") {
        test("addNode creates node under root and assigns metadata.") {
            val tree = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = ReplicaId("peer1"),
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer(),
            )

            val nodeId = tree.addNode(
                parent = ReplicatedTree.ROOT_ID,
                kind = TestNodeKind.FOLDER,
                metadata = TestNodeMetadata(name = "Documents", order = 0.0),
            )

            assertTrue(tree.contains(nodeId))
            assertEquals(ReplicatedTree.ROOT_ID, tree.parentOf(nodeId))
            assertEquals(TestNodeKind.FOLDER, tree.getKind(nodeId))
            assertEquals("Documents", tree.getMetadata(nodeId)?.name)
            assertEquals(0.0, tree.getMetadata(nodeId)?.order)
            assertEquals(listOf(nodeId), tree.childrenOf(ReplicatedTree.ROOT_ID).toList())
        }

        test("addNode creates nested children.") {
            val tree = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = ReplicaId("peer1"),
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer(),
            )

            val folderId = tree.addNode(
                parent = ReplicatedTree.ROOT_ID,
                kind = TestNodeKind.FOLDER,
                metadata = TestNodeMetadata(name = "Folder"),
            )
            val leafId = tree.addNode(
                parent = folderId,
                kind = TestNodeKind.LEAF,
                metadata = TestNodeMetadata(name = "File.txt"),
            )

            assertEquals(folderId, tree.parentOf(leafId))
            assertEquals(listOf(leafId), tree.childrenOf(folderId).toList())
            assertEquals(setOf(folderId, leafId), tree.allNodes())
        }

        test("move updates parent correctly.") {
            val tree = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = ReplicaId("peer1"),
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer(),
            )

            val folder1 = tree.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("Folder 1"))
            val folder2 = tree.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("Folder 2"))
            val leaf = tree.addNode(folder1, TestNodeKind.LEAF, TestNodeMetadata("Leaf"))

            assertEquals(folder1, tree.parentOf(leaf))

            val moved = tree.move(leaf, folder2)
            assertTrue(moved)
            assertEquals(folder2, tree.parentOf(leaf))
            assertEquals(listOf(leaf), tree.childrenOf(folder2).toList())
            assertTrue(tree.childrenOf(folder1).isEmpty())
        }

        test("move rejects cycles.") {
            val tree = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = ReplicaId("peer1"),
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer(),
            )

            val folder1 = tree.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("Folder 1"))
            val folder2 = tree.addNode(folder1, TestNodeKind.FOLDER, TestNodeMetadata("Folder 2"))

            // Attempt to move folder1 into its own child folder2
            val moved = tree.move(folder1, folder2)
            assertFalse(moved)
            assertEquals(ReplicatedTree.ROOT_ID, tree.parentOf(folder1))
        }

        test("updateMetadata changes metadata.") {
            val tree = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = ReplicaId("peer1"),
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer(),
            )

            val node = tree.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("Old Name", 1.0))
            tree.updateMetadata(node, TestNodeMetadata("New Name", 2.0))

            assertEquals("New Name", tree.getMetadata(node)?.name)
            assertEquals(2.0, tree.getMetadata(node)?.order)
        }

        test("updateKind changes kind.") {
            val tree = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = ReplicaId("peer1"),
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer(),
            )

            val node = tree.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("Item"))
            assertEquals(TestNodeKind.FOLDER, tree.getKind(node))

            tree.updateKind(node, TestNodeKind.LEAF)
            assertEquals(TestNodeKind.LEAF, tree.getKind(node))
        }

        test("deleteNode moves node to trash.") {
            val tree = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = ReplicaId("peer1"),
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer(),
            )

            val node = tree.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.LEAF, TestNodeMetadata("Doomed"))
            assertTrue(tree.contains(node))

            val deleted = tree.deleteNode(node)
            assertTrue(deleted)
            assertFalse(tree.contains(node))
            assertEquals(ReplicatedTree.TRASH_ID, tree.parentOf(node))
        }
    }

    testSuite("Reactivity and Flow emissions") {
        test("stateFlow reflects latest state synchronously.") {
            val tree = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = ReplicaId("peer1"),
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer(),
            )

            assertEquals(0, tree.stateFlow.value.allNodes().size)

            val node = tree.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("Live"))
            assertEquals(1, tree.stateFlow.value.allNodes().size)
            assertTrue(tree.stateFlow.value.contains(node))
        }

        test("patches flow emits on each local mutation.") {
            val tree = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = ReplicaId("peer1"),
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer(),
            )

            val emittedPatches = mutableListOf<Any>()
            val job = CoroutineScope(Dispatchers.Unconfined).launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                tree.patches.collect { emittedPatches.add(it) }
            }

            val node = tree.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("Patched"))
            tree.updateMetadata(node, TestNodeMetadata("Renamed"))
            tree.deleteNode(node)

            job.cancel()
            assertTrue(emittedPatches.size >= 3)
        }
    }

    testSuite("Delta Patching & Convergence") {
        test("local mutation produces delta Patch applied by remote replica via piece.") {
            val tree1 = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = ReplicaId("peer1"),
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer(),
            )
            val tree2 = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = ReplicaId("peer2"),
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer(),
            )

            val emittedPatches = mutableListOf<us.tractat.kuilt.crdt.Patch<TreeState<TestNodeKind, TestNodeMetadata>>>()
            val job = CoroutineScope(Dispatchers.Unconfined).launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                tree1.patches.collect { emittedPatches.add(it) }
            }

            val node = tree1.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("Shared"))
            tree1.updateMetadata(node, TestNodeMetadata("Shared v2"))

            job.cancel()
            for (patch in emittedPatches) {
                tree2.piece(patch)
            }

            assertTrue(tree2.contains(node))
            assertEquals("Shared v2", tree2.getMetadata(node)?.name)
        }

        test("two-way piece merges state between replicas.") {
            val tree1 = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = ReplicaId("peer1"),
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer(),
            )
            val tree2 = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = ReplicaId("peer2"),
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer(),
            )

            val node1 = tree1.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("From 1"))
            val node2 = tree2.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.LEAF, TestNodeMetadata("From 2"))

            tree1.piece(tree2)
            tree2.piece(tree1)

            assertTrue(tree1.contains(node1))
            assertTrue(tree1.contains(node2))
            assertTrue(tree2.contains(node1))
            assertTrue(tree2.contains(node2))
        }
    }

    testSuite("Deterministic store keys") {
        test("formats deterministic relative paths.") {
            assertEquals("roots/root-123/manifest.json", DurableStoreKeys.rootManifest(RootId("root-123")).path)
            assertEquals("roots/root-123/tree.crdt", DurableStoreKeys.rootTree(RootId("root-123")).name)
            assertEquals("roots/root-123/node-meta.crdt", DurableStoreKeys.rootNodeMeta(RootId("root-123")).name)
            assertEquals("roots/root-123/kinds.json", DurableStoreKeys.rootKinds(RootId("root-123")).name)
            assertEquals("roots/root-123/clock.meta", DurableStoreKeys.rootClock(RootId("root-123")).path)
            assertEquals("roots/root-123/policy.crdt", DurableStoreKeys.rootPolicy(RootId("root-123")).name)
            assertEquals("docs/doc-abc/content.crdt", DurableStoreKeys.docContent(DocId("doc-abc")).name)
            assertEquals("docs/doc-abc/content.txt", DurableStoreKeys.docText(DocId("doc-abc")).path)
            assertEquals("docs/doc-abc/frontier.clock", DurableStoreKeys.docFrontier(DocId("doc-abc")).name)
            assertEquals("identity/device-key.enc", DurableStoreKeys.identityDeviceKey().name)
            assertEquals("keyring/contacts.crdt", DurableStoreKeys.keyringContacts().name)
            assertEquals("roots/catalog.crdt", DurableStoreKeys.personalRootCatalog().name)
        }
    }

    testSuite("Atomic storage and crash simulation") {
        test("store writes and reads back safely.") {
            val store = InMemoryDurableStore()
            val key = TypedStoreKey("roots/test/manifest.json", String.serializer())

            store.write(key, "v1-manifest")
            val read = store.read(key)
            assertNotNull(read)
            assertEquals("v1-manifest", read)
        }

        test("persists tree.crdt, node-meta.crdt, kinds.json, and catalog.crdt as raw bytes without CBOR envelope.") {
            val store = InMemoryDurableStore()
            val rootId = RootId("root-raw-test")
            val tree = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = ReplicaId("peer1"),
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer(),
            )
            tree.addNode(
                parent = ReplicatedTree.ROOT_ID,
                kind = TestNodeKind.FOLDER,
                metadata = TestNodeMetadata("Folder1"),
            )
            tree.save(store, "roots/${rootId.value}")

            val rawTree = store.read(DurableStoreKeys.rootTree(rootId))
            assertNotNull(rawTree)
            val decodedTree = StoreCbor.decodeFromByteArray(MovableTree.serializer(TestNodeKind.serializer()), rawTree)
            assertEquals(tree.tree, decodedTree)

            val rawMeta = store.read(DurableStoreKeys.rootNodeMeta(rootId))
            assertNotNull(rawMeta)
            val decodedMeta = StoreCbor.decodeFromByteArray(LWWMap.serializer(String.serializer(), TestNodeMetadata.serializer()), rawMeta)
            assertEquals(tree.metadataMap, decodedMeta)

            val rawKinds = store.read(DurableStoreKeys.rootKinds(rootId))
            assertNotNull(rawKinds)
            val json = Json { ignoreUnknownKeys = true }
            val decodedKinds = json.decodeFromString(LWWMap.serializer(String.serializer(), TestNodeKind.serializer()), rawKinds.decodeToString())
            assertEquals(tree.kindsMap, decodedKinds)

            val catalog = LWWMap.empty<String, RootManifest>()
            val manifest = RootManifest(rootId = rootId, name = "Raw Test")
            val patch = catalog.set(ReplicaId("peer1"), 1L, rootId.value, manifest)
            val updatedCatalog = catalog.piece(patch.delta)
            val catalogBytes = StoreCbor.encodeToByteArray(LWWMap.serializer(String.serializer(), RootManifest.serializer()), updatedCatalog)
            store.write(DurableStoreKeys.personalRootCatalog(), catalogBytes)

            val rawCatalog = store.read(DurableStoreKeys.personalRootCatalog())
            assertNotNull(rawCatalog)
            val decodedCatalog = StoreCbor.decodeFromByteArray(LWWMap.serializer(String.serializer(), RootManifest.serializer()), rawCatalog)
            assertEquals(updatedCatalog, decodedCatalog)
        }
    }

    testSuite("ReplicatedTree causal compaction") {
        test("compacts superseded move operations when causally stable.") {
            val tree = ReplicatedTree<TestNodeKind, TestNodeMetadata>(
                replicaId = ReplicaId("peer1"),
                kindSerializer = TestNodeKind.serializer(),
                metadataSerializer = TestNodeMetadata.serializer(),
            )

            val folder1 = tree.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("Folder 1"))
            val folder2 = tree.addNode(ReplicatedTree.ROOT_ID, TestNodeKind.FOLDER, TestNodeMetadata("Folder 2"))
            val leaf = tree.addNode(folder1, TestNodeKind.LEAF, TestNodeMetadata("Leaf"))

            for (i in 0 until 10) {
                tree.move(leaf, if (i % 2 == 0) folder2 else folder1)
            }
            tree.move(leaf, folder2)

            val cut = VersionVector(mapOf(ReplicaId("peer1") to 100L))
            val compacted = tree.compact(cut, cut, cut)
            assertTrue(compacted)
            assertEquals(folder2, tree.parentOf(leaf))
        }
    }
}
