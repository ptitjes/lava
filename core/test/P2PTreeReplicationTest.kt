package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.crdt.MovableTree
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import us.tractat.kuilt.ext.tree.ReplicatedTree
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val P2PTreeReplicationTest by testSuite {

    testSuite("CRDT merge") {
        test("two independent trees converge after merging.") {
            val treeA = ReplicatedTree<LavaNodeKind, LavaNodeMetadata>(
                replicaId = "peer-a",
                kindSerializer = LavaNodeKind.serializer(),
                metadataSerializer = LavaNodeMetadata.serializer(),
            )
            val treeB = ReplicatedTree<LavaNodeKind, LavaNodeMetadata>(
                replicaId = "peer-b",
                kindSerializer = LavaNodeKind.serializer(),
                metadataSerializer = LavaNodeMetadata.serializer(),
            )

            val nodeA = treeA.addNode(
                parent = ReplicatedTree.ROOT_ID,
                kind = LavaNodeKind.Folder,
                metadata = LavaNodeMetadata(name = "Research", sortOrder = 0.0),
            )
            val nodeB = treeB.addNode(
                parent = ReplicatedTree.ROOT_ID,
                kind = LavaNodeKind.Folder,
                metadata = LavaNodeMetadata(name = "Notes", sortOrder = 1.0),
            )

            treeA.merge(treeB.tree, treeB.metadataMap, treeB.getKinds())
            treeB.merge(treeA.tree, treeA.metadataMap, treeA.getKinds())

            val childrenA = treeA.childrenOf(ReplicatedTree.ROOT_ID)
            val childrenB = treeB.childrenOf(ReplicatedTree.ROOT_ID)

            assertEquals(2, childrenA.size)
            assertEquals(2, childrenB.size)
            assertTrue(childrenA.contains(nodeA))
            assertTrue(childrenA.contains(nodeB))
            assertTrue(childrenB.contains(nodeA))
            assertTrue(childrenB.contains(nodeB))
            assertEquals("Research", treeA.getMetadata(nodeA)?.name)
            assertEquals("Notes", treeA.getMetadata(nodeB)?.name)
        }
    }

    testSuite("Multi-peer tree convergence") {
        test("two peers editing the same Root tree converge automatically upon exchanging channel messages.") {
            val json = Json { ignoreUnknownKeys = true }

            // Simulate two peers with independent engines
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()

            val engineA = LavaEngine(store = storeA, peerId = "peer-a")
            val engineB = LavaEngine(store = storeB, peerId = "peer-b")

            val rootA = engineA.createRoot("Shared Root", rootId = "shared-root")
            val rootB = engineB.createRoot("Shared Root", rootId = "shared-root")

            // Peer A creates a folder
            rootA.createFolder("Research", sortOrder = 0.0)

            // Peer B creates a different folder
            rootB.createFolder("Notes", sortOrder = 1.0)

            // Simulate channel message exchange: A broadcasts its tree, B merges it
            val treeA = rootA.tree
            val treeB = rootB.tree
            treeB.merge(treeA.tree, treeA.metadataMap, treeA.getKinds())

            // B broadcasts its tree, A merges it
            treeA.merge(treeB.tree, treeB.metadataMap, treeB.getKinds())

            val childrenA = rootA.listChildren()
            val childrenB = rootB.listChildren()

            assertEquals(2, childrenA.size, "Peer A should see 2 folders")
            assertEquals(2, childrenB.size, "Peer B should see 2 folders")

            assertTrue(childrenA.any { it.name == "Research" })
            assertTrue(childrenA.any { it.name == "Notes" })
            assertTrue(childrenB.any { it.name == "Research" })
            assertTrue(childrenB.any { it.name == "Notes" })

            val researchA = childrenA.find { it.name == "Research" }
            val researchB = childrenB.find { it.name == "Research" }
            assertNotNull(researchA)
            assertNotNull(researchB)
            assertEquals(researchA.nodeId, researchB.nodeId)

            engineA.close()
            engineB.close()
        }
    }

    testSuite("Partition and reconnection") {
        test("peers disconnected and later reconnected converge to identical tree structures.") {
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()

            val engineA = LavaEngine(store = storeA, peerId = "peer-a")
            val engineB = LavaEngine(store = storeB, peerId = "peer-b")

            val rootA = engineA.createRoot("Shared Root", rootId = "shared-root")
            val rootB = engineB.createRoot("Shared Root", rootId = "shared-root")

            // Pre-partition sync
            rootA.createFolder("Pre-Partition", sortOrder = 0.0)
            rootB.tree.merge(rootA.tree.tree, rootA.tree.metadataMap, rootA.tree.getKinds())

            // Partition: A and B make independent edits
            rootA.createFolder("Only-On-A", sortOrder = 1.0)
            rootB.createFolder("Only-On-B", sortOrder = 2.0)

            // During partition, A only sees its own changes
            val childrenA = rootA.listChildren()
            assertEquals(2, childrenA.size)
            assertTrue(childrenA.any { it.name == "Pre-Partition" })
            assertTrue(childrenA.any { it.name == "Only-On-A" })

            // B sees pre-partition + its own
            val childrenB = rootB.listChildren()
            assertEquals(2, childrenB.size)
            assertTrue(childrenB.any { it.name == "Pre-Partition" })
            assertTrue(childrenB.any { it.name == "Only-On-B" })

            // Heal partition: full bidirectional merge
            rootA.tree.merge(rootB.tree.tree, rootB.tree.metadataMap, rootB.tree.getKinds())
            rootB.tree.merge(rootA.tree.tree, rootA.tree.metadataMap, rootA.tree.getKinds())

            val convergedA = rootA.listChildren()
            val convergedB = rootB.listChildren()

            assertEquals(3, convergedA.size)
            assertEquals(3, convergedB.size)
            assertTrue(convergedA.any { it.name == "Pre-Partition" })
            assertTrue(convergedA.any { it.name == "Only-On-A" })
            assertTrue(convergedA.any { it.name == "Only-On-B" })
            assertTrue(convergedB.any { it.name == "Pre-Partition" })
            assertTrue(convergedB.any { it.name == "Only-On-A" })
            assertTrue(convergedB.any { it.name == "Only-On-B" })

            engineA.close()
            engineB.close()
        }
    }

    testSuite("Folder metadata replication") {
        test("folder renames replicate and converge across peers.") {
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()

            val engineA = LavaEngine(store = storeA, peerId = "peer-a")
            val engineB = LavaEngine(store = storeB, peerId = "peer-b")

            val rootA = engineA.createRoot("Shared Root", rootId = "shared-root")
            val rootB = engineB.createRoot("Shared Root", rootId = "shared-root")

            // Initial sync
            rootA.tree.merge(rootB.tree.tree, rootB.tree.metadataMap, rootB.tree.getKinds())

            // Peer A creates a folder
            val folder = rootA.createFolder("Original", sortOrder = 0.0)
            // Sync to B
            rootB.tree.merge(rootA.tree.tree, rootA.tree.metadataMap, rootA.tree.getKinds())

            // Peer A renames the folder
            rootA.rename(folder.nodeId, "Renamed")
            // Sync rename to B
            rootB.tree.merge(rootA.tree.tree, rootA.tree.metadataMap, rootA.tree.getKinds())

            val childrenB = rootB.listChildren()
            assertEquals(1, childrenB.size)
            assertEquals("Renamed", childrenB[0].name)

            engineA.close()
            engineB.close()
        }
    }

    testSuite("Serialization round-trip") {
        test("tree state serializes and deserializes correctly for channel transport.") {
            val json = Json { ignoreUnknownKeys = true }

            val tree = ReplicatedTree<LavaNodeKind, LavaNodeMetadata>(
                replicaId = "peer-a",
                kindSerializer = LavaNodeKind.serializer(),
                metadataSerializer = LavaNodeMetadata.serializer(),
            )
            val nodeId = tree.addNode(
                parent = ReplicatedTree.ROOT_ID,
                kind = LavaNodeKind.Folder,
                metadata = LavaNodeMetadata(name = "Test", sortOrder = 0.5),
            )

            // Serialize
            val treeJson = json.encodeToString(MovableTree.serializer(LavaNodeKind.serializer()), tree.tree)
            val metaJson = json.encodeToString(
                LWWMap.serializer(String.serializer(), LavaNodeMetadata.serializer()),
                tree.metadataMap
            )
            val kindsJson = json.encodeToString(
                MapSerializer(String.serializer(), LavaNodeKind.serializer()),
                tree.getKinds()
            )

            // Deserialize
            val remoteTree = json.decodeFromString(MovableTree.serializer(LavaNodeKind.serializer()), treeJson)
            val remoteMeta = json.decodeFromString(
                LWWMap.serializer(String.serializer(), LavaNodeMetadata.serializer()),
                metaJson
            )
            val remoteKinds = json.decodeFromString(
                MapSerializer(String.serializer(), LavaNodeKind.serializer()),
                kindsJson
            )

            // Merge into a fresh tree
            val freshTree = ReplicatedTree<LavaNodeKind, LavaNodeMetadata>(
                replicaId = "peer-b",
                kindSerializer = LavaNodeKind.serializer(),
                metadataSerializer = LavaNodeMetadata.serializer(),
            )
            freshTree.merge(remoteTree, remoteMeta, remoteKinds)

            val children = freshTree.childrenOf(ReplicatedTree.ROOT_ID)
            assertEquals(1, children.size)
            assertTrue(children.contains(nodeId))
            assertEquals("Test", freshTree.getMetadata(nodeId)?.name)
        }
    }
}
