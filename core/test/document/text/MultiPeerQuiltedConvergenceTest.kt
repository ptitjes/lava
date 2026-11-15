package io.github.ptitjes.lava.core.document.text

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.text.base.BlockId
import io.github.ptitjes.lava.core.document.text.base.ExpandBehavior
import io.github.ptitjes.lava.core.document.text.base.SpanId
import io.github.ptitjes.lava.core.document.text.md.MdBlock
import io.github.ptitjes.lava.core.document.text.mdld.MdLdClassSpec
import io.github.ptitjes.lava.core.document.text.mdld.MdLdPayload
import io.github.ptitjes.lava.core.document.text.mdld.MdLdPredicateSpec
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.tree.LavaNodeKind
import io.github.ptitjes.lava.core.tree.LavaNodeMetadata
import io.github.ptitjes.lava.core.tree.ReplicatedTree
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val MultiPeerQuiltedConvergenceTest by testSuite {

    testSuite("Unified Quilted convergence across tree hierarchy, metadata, and rich text") {
        test("concurrent mutations across tree hierarchy, metadata, and rich text spans converge without data loss.") {
            // Peers A, B, and C
            val treeA = ReplicatedTree<LavaNodeKind, LavaNodeMetadata>(
                replicaId = ReplicaId("peer-a"),
                kindSerializer = LavaNodeKind.serializer(),
                metadataSerializer = LavaNodeMetadata.serializer(),
            )
            val treeB = ReplicatedTree<LavaNodeKind, LavaNodeMetadata>(
                replicaId = ReplicaId("peer-b"),
                kindSerializer = LavaNodeKind.serializer(),
                metadataSerializer = LavaNodeMetadata.serializer(),
            )
            val treeC = ReplicatedTree<LavaNodeKind, LavaNodeMetadata>(
                replicaId = ReplicaId("peer-c"),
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
                kind = LavaNodeKind.DocRef(DocId("doc-1"), DocTypeIds.MarkdownLd),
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
            val richTextA = RichText<MdBlock, MdLdPayload>(
                replicaId = ReplicaId("peer-a"),
                defaultBlockAttributes = MdBlock.DEFAULT,
            )
            val richTextB = RichText<MdBlock, MdLdPayload>(
                replicaId = ReplicaId("peer-b"),
                defaultBlockAttributes = MdBlock.DEFAULT,
            )
            val richTextC = RichText<MdBlock, MdLdPayload>(
                replicaId = ReplicaId("peer-c"),
                defaultBlockAttributes = MdBlock.DEFAULT,
            )

            // Shared initial text
            richTextA.edit {
                insert(0, "Lava CRDT Core")
                updateBlock(BlockId.HEAD, MdBlock.heading(1))
                addSpan(
                    range = 5..<9,
                    attributes = MdLdPayload(
                        iri = "http://example.org/CRDT",
                        typeSpecs = setOf(MdLdClassSpec("schema:Concept")),
                        label = "Conflict-free Replicated Data Type",
                    ),
                    expand = ExpandBehavior.None,
                    spanId = SpanId("span-entity"),
                )
            }

            richTextB.piece(richTextA)
            richTextC.piece(richTextA)

            // Concurrent rich-text mutations during partition:
            // Peer A appends text and adds a new predicate to the entity span
            richTextA.edit {
                insert(length, " with Quilted")
                updateSpan(
                    SpanId("span-entity"),
                    MdLdPayload(
                        iri = "http://example.org/CRDT",
                        predicates = listOf(MdLdPredicateSpec("http://schema.org/category", explicitObject = "System")),
                        typeSpecs = setOf(MdLdClassSpec("schema:Concept"), MdLdClassSpec("schema:CRDT")),
                    ),
                )
            }

            // Peer B prepends text and adds another class and predicate
            richTextB.edit {
                insert(0, "# ")
                updateSpan(
                    SpanId("span-entity"),
                    MdLdPayload(
                        iri = "http://example.org/CRDT",
                        predicates = listOf(
                            MdLdPredicateSpec("http://schema.org/category", explicitObject = "System"),
                            MdLdPredicateSpec("http://schema.org/status", explicitObject = "Active"),
                        ),
                        typeSpecs = setOf(
                            MdLdClassSpec("schema:Concept"),
                            MdLdClassSpec("schema:CRDT"),
                            MdLdClassSpec("schema:Semilattice"),
                        ),
                    ),
                )
            }

            // Peer C inserts a separate annotation span around "Core"
            // Note: in initialText "Lava CRDT Core", "Core" was at 10..14
            richTextC.edit {
                addSpan(
                    range = 10..<14,
                    attributes = MdLdPayload(iri = "http://example.org/Core", label = "Core Engine"),
                    expand = ExpandBehavior.Both,
                    spanId = SpanId("span-core"),
                )
            }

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
            assertEquals(richTextA.currentView.text(), richTextB.currentView.text())
            assertEquals(richTextB.currentView.text(), richTextC.currentView.text())
            assertTrue(richTextA.currentView.text().contains("CRDT"))
            assertTrue(richTextA.currentView.text().contains("with Quilted"))
            assertTrue(richTextA.currentView.text().startsWith("# "))

            val spansA = richTextA.currentView.spans.associateBy { it.spanId.value }
            val spansB = richTextB.currentView.spans.associateBy { it.spanId.value }
            val spansC = richTextC.currentView.spans.associateBy { it.spanId.value }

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
