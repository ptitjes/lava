package io.github.ptitjes.lava.core.text

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.LavaCbor
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.ExpandBehavior
import io.github.ptitjes.lava.core.text.base.NoBlock
import io.github.ptitjes.lava.core.text.base.RichTextItem
import io.github.ptitjes.lava.core.text.base.SpanAnchorType
import io.github.ptitjes.lava.core.text.base.SpanId
import io.github.ptitjes.lava.core.text.md.MdBlock
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.text.md.MdCalloutKind
import io.github.ptitjes.lava.core.text.md.MdListKind
import io.github.ptitjes.lava.core.text.md.WrapperId
import io.github.ptitjes.lava.core.text.md.WrapperProjection
import io.github.ptitjes.lava.core.text.crdt.AttributeMap
import kotlinx.serialization.ExperimentalSerializationApi
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalSerializationApi::class)
val BlockBreakAndSchemaTest by testSuite {
    val cbor = LavaCbor

    testSuite("RichTextItem.BlockBreak and CBOR serialization") {
        test("encodes and decodes RichTextItem variants including BlockBreak with CBOR.") {
            val items: List<RichTextItem> = listOf(
                RichTextItem.Text('A'),
                RichTextItem.Text('\n'),
                RichTextItem.BlockBreak,
                RichTextItem.SpanAnchor(SpanId("span-1"), SpanAnchorType.Start, ExpandBehavior.Both),
                RichTextItem.Text('B'),
                RichTextItem.SpanAnchor(SpanId("span-1"), SpanAnchorType.End, ExpandBehavior.Both),
            )

            for (item in items) {
                val bytes = cbor.encodeToByteArray(RichTextItem.serializer(), item)
                assertTrue(bytes.isNotEmpty())
                val decoded = cbor.decodeFromByteArray(RichTextItem.serializer(), bytes)
                assertEquals(item, decoded)
            }

            // Verify compact discriminator size (short @SerialName vs full FQN which is > 55 bytes)
            val textBytes = cbor.encodeToByteArray(RichTextItem.serializer(), RichTextItem.Text('A'))
            assertTrue(textBytes.size < 15, "Serialized Text item should be < 15 bytes, got ${textBytes.size}")
            val breakBytes = cbor.encodeToByteArray(RichTextItem.serializer(), RichTextItem.BlockBreak)
            assertTrue(breakBytes.size < 15, "Serialized BlockBreak item should be < 15 bytes, got ${breakBytes.size}")

            // Verify discrete FugueOp encoding/decoding for BlockBreak
            var seq = Fugue.empty<RichTextItem>()
            val (seq1, breakOp) = seq.insertAt(ReplicaId("peer-a"), 0, RichTextItem.BlockBreak)
            seq = seq1

            val encodedBreakOp = RichTextCrdt.encodeOp(breakOp)
            val decodedBreakOp = RichTextCrdt.decodeOp(encodedBreakOp)
            assertEquals(breakOp, decodedBreakOp)

            // Verify full RichTextCrdt state containing Text, Anchor, and BlockBreak round-trips through CBOR
            val crdt = RichTextCrdt<NoBlock, StylePayload>(
                baseSequence = seq,
                spanAttributes = AttributeMap.of(SpanId("span-1"), StylePayload("bold")),
            )
            // BlockBreak visible character is '\n'
            assertEquals("\n", crdt.text())
            assertEquals(1, crdt.length)

            val stateBytes = cbor.encodeToByteArray(RichTextCrdt.serializer(NoBlock.serializer(), StylePayload.serializer()), crdt)
            val decodedCrdt = cbor.decodeFromByteArray(RichTextCrdt.serializer(NoBlock.serializer(), StylePayload.serializer()), stateBytes)
            assertEquals(crdt, decodedCrdt)
            assertEquals(listOf(RichTextItem.BlockBreak), decodedCrdt.baseSequence.toList())
        }

        test("allows inserting characters after BlockBreak in RichText.") {
            var seqWithBlock = Fugue.empty<RichTextItem>()
            seqWithBlock = seqWithBlock.insertAt(ReplicaId("peer-a"), 0, RichTextItem.BlockBreak).first
            val rt = RichText(
                replicaId = "peer-a",
                initialState = RichTextCrdt(baseSequence = seqWithBlock),
                defaultBlockAttributes = NoBlock,
            )
            rt.edit {
                insert(1, "X")
            }
            assertEquals(
                listOf(
                    RichTextItem.BlockBreak,
                    RichTextItem.Text('X'),
                ),
                rt.currentState.baseSequence.toList(),
            )
        }
    }

    testSuite("AttributeMap and NoBlock") {
        test("merges concurrent updates per BlockId via Quilted.piece and satisfies semilattice laws.") {
            val bHead = BlockId.HEAD
            val b1 = BlockId(FugueId(1L, ReplicaId("peer-a"), 1L))
            val b2 = BlockId(FugueId(2L, ReplicaId("peer-b"), 1L))

            val (m1, delta1) = AttributeMap.empty<BlockId, QuiltedPayload>()
                .put(bHead, QuiltedPayload(tags = setOf("h1"), label = "Title"))
            val (m2, delta2) = AttributeMap.empty<BlockId, QuiltedPayload>()
                .put(bHead, QuiltedPayload(tags = setOf("callout"), label = "Alpha"))
            val (m3, _) = AttributeMap.empty<BlockId, QuiltedPayload>()
                .put(b1, QuiltedPayload(tags = setOf("quote"), label = "Quote"))
            val (m4, _) = AttributeMap.empty<BlockId, QuiltedPayload>()
                .put(b2, QuiltedPayload(tags = setOf("code"), label = "Code"))

            // Delta homomorphism
            assertEquals(m1, AttributeMap.empty<BlockId, QuiltedPayload>().piece(delta1))
            assertEquals(m1.piece(m2), m1.piece(delta2))

            val merged = m1.piece(m2).piece(m3).piece(m4)
            assertEquals(setOf("h1", "callout"), merged[bHead]?.tags)
            assertEquals("Alpha", merged[bHead]?.label)
            assertEquals(setOf("quote"), merged[b1]?.tags)
            assertEquals(setOf("code"), merged[b2]?.tags)

            // Semilattice laws: idempotence, commutativity, associativity
            assertEquals(m1, m1.piece(m1))
            assertEquals(m1.piece(m2), m2.piece(m1))
            assertEquals((m1.piece(m2)).piece(m3), m1.piece(m2.piece(m3)))

            // CBOR serialization round-trip for AttributeMap<BlockId, QuiltedPayload>
            val attrBytes = cbor.encodeToByteArray(
                AttributeMap.serializer(BlockId.serializer(), QuiltedPayload.serializer()),
                merged,
            )
            val decodedAttr = cbor.decodeFromByteArray(
                AttributeMap.serializer(BlockId.serializer(), QuiltedPayload.serializer()),
                attrBytes,
            )
            assertEquals(merged, decodedAttr)
        }

        test("supports removeAll for causal GC compaction and provides NoBlock for span-only consumers.") {
            val bHead = BlockId.HEAD
            val b1 = BlockId(FugueId(1L, ReplicaId("peer-a"), 1L))
            val b2 = BlockId(FugueId(2L, ReplicaId("peer-b"), 1L))

            val map = AttributeMap(
                mapOf(
                    bHead to QuiltedPayload(tags = setOf("p")),
                    b1 to QuiltedPayload(tags = setOf("h1")),
                    b2 to QuiltedPayload(tags = setOf("h2")),
                )
            )
            assertEquals(3, map.size)
            assertTrue(map.containsKey(b1))

            val afterRemoveAll = map.removeAll(listOf(b1, BlockId(FugueId(99L, ReplicaId("peer-z"), 1L))))
            assertEquals(2, afterRemoveAll.size)
            assertFalse(afterRemoveAll.containsKey(b1))
            assertNull(afterRemoveAll[b1])
            assertTrue(afterRemoveAll.containsKey(bHead))
            assertTrue(afterRemoveAll.containsKey(b2))

            // Removing empty or non-existent keys returns identical instance
            val unchanged = afterRemoveAll.removeAll(emptySet())
            assertTrue(unchanged === afterRemoveAll)

            // Verify NoBlock semilattice and CBOR serialization
            assertEquals(NoBlock, NoBlock.piece(NoBlock))
            assertTrue(NoBlock.causalDots().isEmpty())
            val noBlockMap = AttributeMap.of(bHead, NoBlock).removeAll(setOf(b1))
            val encodedNoBlock = cbor.encodeToByteArray(
                AttributeMap.serializer(BlockId.serializer(), NoBlock.serializer()),
                noBlockMap,
            )
            val decodedNoBlock = cbor.decodeFromByteArray(
                AttributeMap.serializer(BlockId.serializer(), NoBlock.serializer()),
                encodedNoBlock,
            )
            assertEquals(noBlockMap, decodedNoBlock)
            assertEquals(NoBlock, decodedNoBlock[bHead])
        }
    }

    testSuite("Compound block schema: WrapperId, MdBlockKind, MdBlockWrapper, and MdBlock") {
        test("merges MdBlock deterministically via LWW/semilattice piece across independent registers.") {
            val peerA = ReplicaId("peer-a")
            val peerB = ReplicaId("peer-b")
            val peerC = ReplicaId("peer-c")

            val wQuote = WrapperId.mint(peerA, 1L)
            val wList = WrapperId.mint(peerB, 2L)

            val base = MdBlock(
                kind = MdBlockKind.Paragraph,
                wrappers = emptyList(),
                lamport = 1L,
                replicaId = peerA,
            )

            // Peer A updates block kind to Heading(2) at lamport 2 (keeping wrappers at lamport 1)
            val fromA = base.withKind(MdBlockKind.Heading(2), lamport = 2L, replicaId = peerA)

            // Peer B concurrently updates wrappers to [Blockquote(wQuote), ListItem(wList)] at lamport 2 (keeping kind at lamport 1)
            val wrappersFromB = listOf(
                MdBlockWrapper.Blockquote(wQuote),
                MdBlockWrapper.ListItem(id = wList, kind = MdListKind.Task, checked = true),
            )
            val fromB = base.withWrappers(wrappersFromB, lamport = 2L, replicaId = peerB)

            // Peer C concurrently updates block kind to CodeBlock("kotlin") at lamport 2 (tie-broken by replicaId > peerA)
            val fromC = base.withKind(MdBlockKind.CodeBlock("kotlin"), lamport = 2L, replicaId = peerC)

            // Merge A and B: both independent changes are preserved!
            val mergedAB = fromA.piece(fromB)
            assertEquals(MdBlockKind.Heading(2), mergedAB.kind)
            assertEquals(wrappersFromB, mergedAB.wrappers)
            assertEquals(fromB.piece(fromA), mergedAB)

            // Semilattice laws across A, B, C
            assertEquals(fromA, fromA.piece(fromA))
            assertEquals(fromA.piece(fromC), fromC.piece(fromA))
            assertEquals((fromA.piece(fromB)).piece(fromC), fromA.piece(fromB.piece(fromC)))
            assertEquals(MdBlockKind.CodeBlock("kotlin"), fromA.piece(fromC).kind)

            // Same-stamp tie-breaking commutativity when both lamport and replicaId match
            val sameStamp1 = MdBlock.heading(1, lamport = 5L, replicaId = peerA)
            val sameStamp2 = MdBlock.heading(3, lamport = 5L, replicaId = peerA)
            assertEquals(sameStamp1.piece(sameStamp2), sameStamp2.piece(sameStamp1))
        }

        test("serializes and deserializes all MdBlockKind, MdBlockWrapper, and MdBlock variants in CBOR.") {
            val w1 = WrapperId.fromFugueId(FugueId(10L, ReplicaId("peer-a"), 1L))
            val w2 = WrapperId("wrap-callout-1")
            val w3 = WrapperId("wrap-list-1")

            val samples = listOf(
                MdBlock.DEFAULT,
                MdBlock.heading(
                    level = 3,
                    wrappers = listOf(MdBlockWrapper.Blockquote(w1)),
                    lamport = 5L,
                    replicaId = ReplicaId("peer-a"),
                ),
                MdBlock.codeBlock(
                    language = "kotlin",
                    wrappers = listOf(
                        MdBlockWrapper.Callout(id = w2, kind = MdCalloutKind.Warning),
                        MdBlockWrapper.ListItem(id = w3, kind = MdListKind.Ordered, ordinal = 2),
                    ),
                    lamport = 8L,
                    replicaId = ReplicaId("peer-b"),
                ),
                MdBlock(
                    kind = MdBlockKind.HorizontalRule,
                    wrappers = listOf(
                        MdBlockWrapper.ListItem(id = w3, kind = MdListKind.Task, checked = false),
                    ),
                    lamport = 9L,
                    replicaId = ReplicaId("peer-c"),
                ),
                MdBlock(
                    kind = MdBlockKind.TableEmbed(tableId = "tbl-42"),
                    wrappers = emptyList(),
                    lamport = 10L,
                    replicaId = ReplicaId("peer-a"),
                ),
                MdBlock(
                    kind = MdBlockKind.Embed(embedId = "img-1", kind = "image"),
                    wrappers = emptyList(),
                    lamport = 11L,
                    replicaId = ReplicaId("peer-b"),
                ),
            )

            for (sample in samples) {
                val bytes = cbor.encodeToByteArray(MdBlock.serializer(), sample)
                val decoded = cbor.decodeFromByteArray(MdBlock.serializer(), bytes)
                assertEquals(sample, decoded)
            }

            // Also verify AttributeMap<BlockId, MdBlock> CBOR round-trip
            val bHead = BlockId.HEAD
            val bNext = BlockId(FugueId(1L, ReplicaId("peer-a"), 1L))
            val blockMap = AttributeMap(
                mapOf(
                    bHead to samples[1],
                    bNext to samples[2],
                )
            )
            val mapBytes = cbor.encodeToByteArray(
                AttributeMap.serializer(BlockId.serializer(), MdBlock.serializer()),
                blockMap,
            )
            val decodedMap = cbor.decodeFromByteArray(
                AttributeMap.serializer(BlockId.serializer(), MdBlock.serializer()),
                mapBytes,
            )
            assertEquals(blockMap, decodedMap)
        }
    }

    testSuite("Contiguous equivalence-class WrapperId projection") {
        test("projects multi-paragraph list items and nested blockquotes/callouts by comparing wrappers[d].id.") {
            val wQuote = WrapperId("quote-1")
            val wItem1 = WrapperId("item-1")
            val wItem2 = WrapperId("item-2")

            // Block 0: > - First bullet, para 1 (opens quote-1 at depth 0, opens item-1 at depth 1)
            // Block 1: >   First bullet, para 2 (continues quote-1 at depth 0, continues item-1 at depth 1)
            // Block 2: > - Second bullet, para 1 (continues quote-1 at depth 0, opens item-2 at depth 1)
            val blocks = listOf(
                MdBlock.paragraph(
                    wrappers = listOf(
                        MdBlockWrapper.Blockquote(wQuote),
                        MdBlockWrapper.ListItem(id = wItem1, kind = MdListKind.Bullet),
                    ),
                ),
                MdBlock.paragraph(
                    wrappers = listOf(
                        MdBlockWrapper.Blockquote(wQuote),
                        MdBlockWrapper.ListItem(id = wItem1, kind = MdListKind.Bullet),
                    ),
                ),
                MdBlock.paragraph(
                    wrappers = listOf(
                        MdBlockWrapper.Blockquote(wQuote),
                        MdBlockWrapper.ListItem(id = wItem2, kind = MdListKind.Bullet),
                    ),
                ),
            )

            val projected = WrapperProjection.project(blocks)
            assertEquals(3, projected.size)

            // Block 0 opens both depth 0 and depth 1
            assertEquals(0, projected[0].sharedPrefixDepth)
            assertTrue(projected[0].opensContainerAt(0))
            assertFalse(projected[0].continuesContainerAt(0))
            assertTrue(projected[0].opensContainerAt(1))
            assertFalse(projected[0].continuesContainerAt(1))

            // Block 1 continues both depth 0 (quote-1) and depth 1 (item-1)
            assertEquals(2, projected[1].sharedPrefixDepth)
            assertFalse(projected[1].opensContainerAt(0))
            assertTrue(projected[1].continuesContainerAt(0))
            assertFalse(projected[1].opensContainerAt(1))
            assertTrue(projected[1].continuesContainerAt(1))

            // Block 2 continues depth 0 (quote-1) but opens a new container at depth 1 (item-2)
            assertEquals(1, projected[2].sharedPrefixDepth)
            assertFalse(projected[2].opensContainerAt(0))
            assertTrue(projected[2].continuesContainerAt(0))
            assertTrue(projected[2].opensContainerAt(1))
            assertFalse(projected[2].continuesContainerAt(1))
        }

        test("prevents orphaned first blocks when leading block is deleted or converted to unwrapped heading.") {
            val wCallout = WrapperId("callout-1")
            val wList = WrapperId("list-1")
            val sharedWrappers = listOf(
                MdBlockWrapper.Callout(id = wCallout, kind = MdCalloutKind.Info),
                MdBlockWrapper.ListItem(id = wList, kind = MdListKind.Ordered, ordinal = 1),
            )

            val p1 = MdBlock.paragraph(wrappers = sharedWrappers)
            val p2 = MdBlock.paragraph(wrappers = sharedWrappers)
            val p3 = MdBlock.paragraph(wrappers = sharedWrappers)

            // Case A: First block (p1) is deleted -> remaining visible blocks are [p2, p3]
            // p2 is now at index 0 and automatically opens both containers without mutating p2's attributes!
            val afterDeleteFirst = WrapperProjection.project(listOf(p2, p3))
            assertTrue(afterDeleteFirst[0].opensContainerAt(0))
            assertTrue(afterDeleteFirst[0].opensContainerAt(1))
            assertTrue(afterDeleteFirst[1].continuesContainerAt(0))
            assertTrue(afterDeleteFirst[1].continuesContainerAt(1))

            // Case B: First block (p1) is converted to an unwrapped Heading(1) -> [Heading(1, []), p2, p3]
            // p2 immediately follows an unwrapped heading, so p2 opens the Callout and ListItem containers cleanly!
            val convertedFirst = MdBlock.heading(level = 1, wrappers = emptyList())
            val afterConvertFirst = WrapperProjection.project(listOf(convertedFirst, p2, p3))
            assertTrue(afterConvertFirst[0].steps.isEmpty())
            assertTrue(afterConvertFirst[1].opensContainerAt(0))
            assertTrue(afterConvertFirst[1].opensContainerAt(1))
            assertTrue(afterConvertFirst[2].continuesContainerAt(0))
            assertTrue(afterConvertFirst[2].continuesContainerAt(1))
        }

        test("splits container cleanly when middle block is un-indented or unwrapped.") {
            val wQuote = WrapperId("quote-1")
            val wItem = WrapperId("item-1")
            val fullWrappers = listOf(
                MdBlockWrapper.Blockquote(wQuote),
                MdBlockWrapper.ListItem(id = wItem, kind = MdListKind.Bullet),
            )

            // Initially 3 paragraphs in the same blockquote and list item
            val p1 = MdBlock.paragraph(wrappers = fullWrappers)
            // Middle paragraph is un-indented out of the list item (retaining only the outer Blockquote)
            val p2Unindented = MdBlock.paragraph(wrappers = listOf(MdBlockWrapper.Blockquote(wQuote)))
            val p3 = MdBlock.paragraph(wrappers = fullWrappers)

            val projected = WrapperProjection.project(listOf(p1, p2Unindented, p3))

            // p1 opens quote-1 (depth 0) and item-1 (depth 1)
            assertTrue(projected[0].opensContainerAt(0))
            assertTrue(projected[0].opensContainerAt(1))

            // p2 continues quote-1 (depth 0) and has no depth 1 wrapper
            assertEquals(1, projected[1].steps.size)
            assertTrue(projected[1].continuesContainerAt(0))

            // p3 continues quote-1 (depth 0), but because p2 did not have item-1 at depth 1,
            // p3 opens a new list item container at depth 1 even though it still carries wItem!
            assertFalse(projected[2].opensContainerAt(0))
            assertTrue(projected[2].continuesContainerAt(0))
            assertTrue(projected[2].opensContainerAt(1))
            assertFalse(projected[2].continuesContainerAt(1))

            // What if the middle paragraph is completely unwrapped (empty wrappers)?
            val p2Unwrapped = MdBlock.paragraph(wrappers = emptyList())
            val projectedUnwrapped = WrapperProjection.project(listOf(p1, p2Unwrapped, p3))
            // Now p3 opens a new container at BOTH depth 0 and depth 1
            assertTrue(projectedUnwrapped[2].opensContainerAt(0))
            assertTrue(projectedUnwrapped[2].opensContainerAt(1))

            // Verify per-depth rule strictly compares wrappers[d].id
            val p2DiffOuter = MdBlock.paragraph(
                wrappers = listOf(
                    MdBlockWrapper.Blockquote(WrapperId("quote-2")),
                    MdBlockWrapper.ListItem(id = wItem, kind = MdListKind.Bullet),
                )
            )
            val projectedDiffOuter = WrapperProjection.project(listOf(p1, p2DiffOuter))
            assertEquals(0, projectedDiffOuter[1].sharedPrefixDepth)
            assertTrue(projectedDiffOuter[1].opensContainerAt(0))
            assertTrue(projectedDiffOuter[1].continuesContainerAt(1))
        }

        test("rebinds contiguous trailing continuation blocks to new WrapperId on split.") {
            val wQuote = WrapperId("quote-1")
            val w1 = WrapperId("list-item-1")
            val w2 = WrapperId("list-item-2")
            val wOther = WrapperId("list-item-other")

            val b0 = BlockId.HEAD
            val b1 = BlockId(FugueId(1L, ReplicaId("peer-a"), 1L))
            val b2 = BlockId(FugueId(2L, ReplicaId("peer-a"), 2L))
            val b3 = BlockId(FugueId(3L, ReplicaId("peer-a"), 3L))

            val attrsW1 = MdBlock.paragraph(
                wrappers = listOf(
                    MdBlockWrapper.Blockquote(wQuote),
                    MdBlockWrapper.ListItem(id = w1, kind = MdListKind.Bullet),
                ),
                lamport = 1L,
                replicaId = ReplicaId("peer-a"),
            )
            val attrsOther = MdBlock.paragraph(
                wrappers = listOf(
                    MdBlockWrapper.Blockquote(wQuote),
                    MdBlockWrapper.ListItem(id = wOther, kind = MdListKind.Bullet),
                ),
                lamport = 1L,
                replicaId = ReplicaId("peer-a"),
            )

            // Suppose b0, b1, b2 share w1 at depth 1, and b3 has wOther.
            // Splitting after b0 mints w2 for b1 and updates contiguous trailing blocks (b1, b2) from w1 to w2,
            // stopping before b3.
            val blocks = listOf(
                b0 to attrsW1,
                b1 to attrsW1,
                b2 to attrsW1,
                b3 to attrsOther,
            )

            val updates = WrapperProjection.rebindTrailingContiguousWrappers(
                blocks = blocks,
                startBlockIndex = 1,
                depth = 1,
                oldWrapperId = w1,
                newWrapperId = w2,
                lamport = 10L,
                replicaId = ReplicaId("peer-a"),
            )

            assertEquals(2, updates.size)
            assertEquals(b1, updates[0].first)
            assertEquals(w2, updates[0].second.wrappers[1].id)
            assertEquals(wQuote, updates[0].second.wrappers[0].id)
            assertEquals(b2, updates[1].first)
            assertEquals(w2, updates[1].second.wrappers[1].id)
        }
    }
}
