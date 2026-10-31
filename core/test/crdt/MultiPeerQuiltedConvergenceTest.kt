package io.github.ptitjes.lava.core.crdt

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.SpanId
import io.github.ptitjes.lava.core.format.mdld.MDLDPayload
import io.github.ptitjes.lava.core.format.mdld.MDLDPredicate
import io.github.ptitjes.lava.core.tree.LavaNodeKind
import io.github.ptitjes.lava.core.tree.LavaNodeMetadata
import io.github.ptitjes.lava.core.tree.ReplicatedTree
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val MultiPeerQuiltedConvergenceTest by testSuite {

    testSuite("Unified Quilted convergence across tree hierarchy, metadata, and rich text") {
        test("concurrent mutations across tree hierarchy, metadata, and rich text spans converge without data loss.") {
            // Peers A, B, and C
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
            val treeC = ReplicatedTree<LavaNodeKind, LavaNodeMetadata>(
                replicaId = "peer-c",
                kindSerializer = LavaNodeKind.serializer(),
                metadataSerializer = LavaNodeMetadata.serializer(),
            )

            // 1. Initial shared structure created by Peer A
            val folder1 = treeA.addNode(
                parent = ReplicatedTree.ROOT_ID,
                kind = LavaNodeKind.Folder,
                metadata = LavaNodeMetadata(name = "Workspace", sortOrder = 0.0),
            )
            val docRef = treeA.addNode(
                parent = folder1,
                kind = LavaNodeKind.DocRef("doc-1", "lava:type:markdown-ld"),
                metadata = LavaNodeMetadata(name = "Design Doc", sortOrder = 0.0),
            )

            // Initial sync to B and C
            treeB.piece(treeA)
            treeC.piece(treeA)

            // 2. Concurrent tree and metadata operations:
            // Peer A adds a subfolder and moves docRef into it
            val subfolderA = treeA.addNode(
                parent = folder1,
                kind = LavaNodeKind.Folder,
                metadata = LavaNodeMetadata(name = "Architecture", sortOrder = 1.0),
            )
            treeA.move(docRef, subfolderA)

            // Peer B concurrently updates metadata on folder1 and adds an archive folder
            treeB.updateMetadata(folder1, LavaNodeMetadata(name = "Workspace (Updated by B)", sortOrder = 0.5))
            val subfolderB = treeB.addNode(
                parent = folder1,
                kind = LavaNodeKind.Folder,
                metadata = LavaNodeMetadata(name = "Archive", sortOrder = 2.0),
            )

            // Peer C concurrently renames docRef and updates its sort order
            treeC.updateMetadata(docRef, LavaNodeMetadata(name = "Design Doc v2", sortOrder = 3.0))

            // 3. Concurrent rich text document operations on doc-1:
            val richTextA = RichText<MDLDPayload>(replicaId = "peer-a")
            val richTextB = RichText<MDLDPayload>(replicaId = "peer-b")
            val richTextC = RichText<MDLDPayload>(replicaId = "peer-c")

            // Shared initial text
            val initialText = "Lava CRDT Core"
            for (ch in initialText) {
                richTextA.insertChar(richTextA.length, ch)
            }
            richTextA.insertAnchorPair(
                spanId = SpanId("span-entity"),
                start = 5,
                end = 9,
                payload = MDLDPayload(
                    iri = "http://example.org/CRDT",
                    classes = setOf("schema:Concept"),
                    label = "Conflict-free Replicated Data Type",
                ),
                expand = ExpandBehavior.None,
            )

            richTextB.piece(richTextA)
            richTextC.piece(richTextA)

            // Concurrent rich-text mutations during partition:
            // Peer A appends text and adds a new predicate to the entity span
            val textToAppendA = " with Quilted"
            for (ch in textToAppendA) {
                richTextA.insertChar(richTextA.length, ch)
            }
            richTextA.updateSpanPayload(
                SpanId("span-entity"),
                MDLDPayload(
                    iri = "http://example.org/CRDT",
                    predicates = listOf(MDLDPredicate("http://schema.org/category", "System")),
                    classes = setOf("schema:Concept", "schema:CRDT"),
                )
            )

            // Peer B prepends text and adds another class and predicate
            richTextB.insertChar(0, '#')
            richTextB.insertChar(1, ' ')
            richTextB.updateSpanPayload(
                SpanId("span-entity"),
                MDLDPayload(
                    iri = "http://example.org/CRDT",
                    predicates = listOf(
                        MDLDPredicate("http://schema.org/category", "System"),
                        MDLDPredicate("http://schema.org/status", "Active"),
                    ),
                    classes = setOf("schema:Concept", "schema:CRDT", "schema:Semilattice"),
                )
            )

            // Peer C inserts a separate annotation span around "Core"
            // Note: in initialText "Lava CRDT Core", "Core" was at 10..14
            richTextC.insertAnchorPair(
                spanId = SpanId("span-core"),
                start = 10,
                end = 14,
                payload = MDLDPayload(iri = "http://example.org/Core", label = "Core Engine"),
                expand = ExpandBehavior.Both,
            )

            // 4. Heal partitions across all peers via pairwise piece exchange:
            // Sync tree state: A -> B, B -> C, C -> A, and verify full mesh convergence
            treeB.piece(treeA)
            treeC.piece(treeB)
            treeA.piece(treeC)
            treeB.piece(treeA)

            assertEquals(treeA.state, treeB.state)
            assertEquals(treeB.state, treeC.state)

            // Verify tree convergence properties without data loss:
            assertTrue(treeA.contains(folder1))
            assertTrue(treeA.contains(docRef))
            assertTrue(treeA.contains(subfolderA))
            assertTrue(treeA.contains(subfolderB))
            assertEquals(subfolderA, treeA.parentOf(docRef))
            assertEquals("Workspace (Updated by B)", treeA.getMetadata(folder1)?.name)
            assertEquals("Design Doc v2", treeA.getMetadata(docRef)?.name)

            // Sync rich text state: A -> B, B -> C, C -> A, and back
            richTextB.piece(richTextA)
            richTextC.piece(richTextB)
            richTextA.piece(richTextC)
            richTextB.piece(richTextA)

            // Verify rich text convergence properties without data loss:
            assertEquals(richTextA.text(), richTextB.text())
            assertEquals(richTextB.text(), richTextC.text())
            assertTrue(richTextA.text().contains("CRDT"))
            assertTrue(richTextA.text().contains("with Quilted"))
            assertTrue(richTextA.text().startsWith("# "))

            val spansA = richTextA.spans().associateBy { it.spanId.value }
            val spansB = richTextB.spans().associateBy { it.spanId.value }
            val spansC = richTextC.spans().associateBy { it.spanId.value }

            assertEquals(spansA.keys, spansB.keys)
            assertEquals(spansB.keys, spansC.keys)
            assertTrue(spansA.containsKey("span-entity"))
            assertTrue(spansA.containsKey("span-core"))

            val entityPayloadA = spansA["span-entity"]!!.payload
            val entityPayloadB = spansB["span-entity"]!!.payload
            assertEquals(entityPayloadA, entityPayloadB)

            // Attributes from A and B were merged deterministically via Quilted:
            assertEquals("http://example.org/CRDT", entityPayloadA.iri)
            assertTrue(entityPayloadA.classes.contains("schema:Concept"))
            assertTrue(entityPayloadA.classes.contains("schema:CRDT"))
            assertTrue(entityPayloadA.classes.contains("schema:Semilattice"))
            assertEquals(2, entityPayloadA.predicates.size)
        }
    }
}
