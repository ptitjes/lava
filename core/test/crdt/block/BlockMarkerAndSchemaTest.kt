package io.github.ptitjes.lava.core.crdt.block

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.crdt.AttributeMap
import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.NoBlock
import io.github.ptitjes.lava.core.crdt.QuiltedPayload
import io.github.ptitjes.lava.core.crdt.RichText
import io.github.ptitjes.lava.core.crdt.RichTextCrdt
import io.github.ptitjes.lava.core.crdt.StylePayload
import io.github.ptitjes.lava.core.crdt.span.AnchorType
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.RichTextItem
import io.github.ptitjes.lava.core.crdt.span.SpanAttributeMap
import io.github.ptitjes.lava.core.crdt.span.SpanId
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.cbor.Cbor
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Legacy v1 representation of [RichTextItem] (containing only [Text] and [Anchor])
 * used to verify backward-compatible CBOR wire/storage deserialization.
 */
@Serializable
private sealed interface LegacyRichTextItem {
    @Serializable
    @SerialName("io.github.ptitjes.lava.core.crdt.span.RichTextItem.Text")
    data class Text(val char: Char) : LegacyRichTextItem

    @Serializable
    @SerialName("io.github.ptitjes.lava.core.crdt.span.RichTextItem.Anchor")
    data class Anchor(
        val spanId: SpanId,
        val type: AnchorType,
        val expand: ExpandBehavior = ExpandBehavior.Both,
    ) : LegacyRichTextItem
}

@OptIn(ExperimentalSerializationApi::class)
val BlockMarkerAndSchemaTest by testSuite {
    val cbor = Cbor { ignoreUnknownKeys = true }

    testSuite("RichTextItem.BlockMarker and CBOR serialization") {
        test("encodes and decodes RichTextItem variants including BlockMarker with compact CBOR.") {
            val items: List<RichTextItem> = listOf(
                RichTextItem.Text('A'),
                RichTextItem.Text('\n'),
                RichTextItem.BlockMarker,
                RichTextItem.Anchor(SpanId("span-1"), AnchorType.Start, ExpandBehavior.Both),
                RichTextItem.Text('B'),
                RichTextItem.Anchor(SpanId("span-1"), AnchorType.End, ExpandBehavior.Both),
            )

            for (item in items) {
                val bytes = cbor.encodeToByteArray(RichTextItem.serializer(), item)
                assertTrue(bytes.isNotEmpty())
                val decoded = cbor.decodeFromByteArray(RichTextItem.serializer(), bytes)
                assertEquals(item, decoded)
            }

            // Compact CBOR verification: BlockMarker uses compact @SerialName("b") and an empty object payload
            val markerBytes = cbor.encodeToByteArray(RichTextItem.serializer(), RichTextItem.BlockMarker)
            assertTrue(markerBytes.size <= 8, "Expected compact BlockMarker CBOR <= 8 bytes, got ${markerBytes.size}")

            // Verify discrete FugueOp encoding/decoding for BlockMarker
            var seq = Fugue.empty<RichTextItem>()
            val (seq1, newlineOp) = seq.insertAt(ReplicaId("peer-a"), 0, RichTextItem.Text('\n'))
            seq = seq1
            val (seq2, markerOp) = seq.insertAt(ReplicaId("peer-a"), 1, RichTextItem.BlockMarker)
            seq = seq2

            assertEquals(newlineOp.id, markerOp.parent)
            val encodedMarkerOp = RichText.encodeOp(markerOp)
            val decodedMarkerOp = RichText.decodeOp(encodedMarkerOp)
            assertEquals(markerOp, decodedMarkerOp)

            // Verify full RichTextCrdt state containing Text, Anchor, and BlockMarker round-trips through CBOR
            val crdt = RichTextCrdt<NoBlock, StylePayload>(
                baseSequence = seq,
                attributes = SpanAttributeMap.of(SpanId("span-1"), StylePayload("bold")),
            )
            // BlockMarker has zero character weight: text() only includes RichTextItem.Text('\n')
            assertEquals("\n", crdt.text())
            assertEquals(1, crdt.length)

            val stateBytes = cbor.encodeToByteArray(RichTextCrdt.serializer(StylePayload.serializer()), crdt)
            val decodedCrdt = cbor.decodeFromByteArray(RichTextCrdt.serializer(StylePayload.serializer()), stateBytes)
            assertEquals(crdt, decodedCrdt)
            assertEquals(listOf(RichTextItem.Text('\n'), RichTextItem.BlockMarker), decodedCrdt.baseSequence.toList())
        }

        test("maintains backward compatibility when decoding legacy CBOR sequences without BlockMarker.") {
            val legacySeqSerializer: KSerializer<Fugue<LegacyRichTextItem>> =
                Fugue.wireSerializer(LegacyRichTextItem.serializer())
            val currentSeqSerializer: KSerializer<Fugue<RichTextItem>> =
                Fugue.wireSerializer(RichTextItem.serializer())

            var legacySeq = Fugue.empty<LegacyRichTextItem>()
            legacySeq = legacySeq.insertAt(ReplicaId("peer-legacy"), 0, LegacyRichTextItem.Text('H')).first
            legacySeq = legacySeq.insertAt(
                ReplicaId("peer-legacy"),
                1,
                LegacyRichTextItem.Anchor(SpanId("s-legacy"), AnchorType.Start, ExpandBehavior.None),
            ).first
            legacySeq = legacySeq.insertAt(ReplicaId("peer-legacy"), 2, LegacyRichTextItem.Text('i')).first
            legacySeq = legacySeq.insertAt(
                ReplicaId("peer-legacy"),
                3,
                LegacyRichTextItem.Anchor(SpanId("s-legacy"), AnchorType.End, ExpandBehavior.None),
            ).first

            val legacyBytes = cbor.encodeToByteArray(legacySeqSerializer, legacySeq)
            val upgradedSeq = cbor.decodeFromByteArray(currentSeqSerializer, legacyBytes)

            assertEquals(
                listOf<RichTextItem>(
                    RichTextItem.Text('H'),
                    RichTextItem.Anchor(SpanId("s-legacy"), AnchorType.Start, ExpandBehavior.None),
                    RichTextItem.Text('i'),
                    RichTextItem.Anchor(SpanId("s-legacy"), AnchorType.End, ExpandBehavior.None),
                ),
                upgradedSeq.toList(),
            )

            // Also verify inserting characters after '\n + BlockMarker' in RichText steps past the active BlockMarker
            var seqWithBlock = Fugue.empty<RichTextItem>()
            seqWithBlock = seqWithBlock.insertAt(ReplicaId("peer-a"), 0, RichTextItem.Text('\n')).first
            seqWithBlock = seqWithBlock.insertAt(ReplicaId("peer-a"), 1, RichTextItem.BlockMarker).first
            val rt = RichText(
                replicaId = "peer-a",
                initialFugue = seqWithBlock,
                initialAttributes = SpanAttributeMap.empty<QuiltedPayload>(),
            )
            rt.edit {
                insert(1, "X")
            }
            assertEquals(
                listOf(
                    RichTextItem.Text('\n'),
                    RichTextItem.BlockMarker,
                    RichTextItem.Text('X'),
                ),
                rt.baseSequence.toList(),
            )
        }
    }

    testSuite("AttributeMap, BlockAttributeMap, and NoBlock") {
        test("merges concurrent updates per BlockId via Quilted.piece and satisfies semilattice laws.") {
            val bHead = BlockId.HEAD
            val b1 = BlockId(FugueId(1L, ReplicaId("peer-a"), 1L))
            val b2 = BlockId(FugueId(2L, ReplicaId("peer-b"), 1L))

            val (m1, delta1) = BlockAttributeMap.empty<QuiltedPayload>()
                .put(bHead, QuiltedPayload(tags = setOf("h1"), label = "Title"))
            val (m2, delta2) = BlockAttributeMap.empty<QuiltedPayload>()
                .put(bHead, QuiltedPayload(tags = setOf("callout"), label = "Alpha"))
            val (m3, _) = BlockAttributeMap.empty<QuiltedPayload>()
                .put(b1, QuiltedPayload(tags = setOf("quote"), label = "Quote"))
            val (m4, _) = BlockAttributeMap.empty<QuiltedPayload>()
                .put(b2, QuiltedPayload(tags = setOf("code"), label = "Code"))

            // Delta homomorphism
            assertEquals(m1, BlockAttributeMap.empty<QuiltedPayload>().piece(delta1))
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

            // CBOR serialization round-trip for BlockAttributeMap and generic AttributeMap
            val mapBytes = cbor.encodeToByteArray(BlockAttributeMap.serializer(QuiltedPayload.serializer()), merged)
            val decodedMap = cbor.decodeFromByteArray(BlockAttributeMap.serializer(QuiltedPayload.serializer()), mapBytes)
            assertEquals(merged, decodedMap)

            val attrMap = AttributeMap(merged.entries)
            val attrBytes = cbor.encodeToByteArray(
                AttributeMap.serializer(BlockId.serializer(), QuiltedPayload.serializer()),
                attrMap,
            )
            val decodedAttr = cbor.decodeFromByteArray(
                AttributeMap.serializer(BlockId.serializer(), QuiltedPayload.serializer()),
                attrBytes,
            )
            assertEquals(attrMap, decodedAttr)
        }

        test("supports removeAll and purge for causal GC compaction and provides NoBlock for span-only consumers.") {
            val bHead = BlockId.HEAD
            val b1 = BlockId(FugueId(1L, ReplicaId("peer-a"), 1L))
            val b2 = BlockId(FugueId(2L, ReplicaId("peer-b"), 1L))

            val map = BlockAttributeMap(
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
            val noBlockMap = BlockAttributeMap.of(bHead, NoBlock).removeAll(setOf(b1))
            val encodedNoBlock = cbor.encodeToByteArray(BlockAttributeMap.serializer(NoBlock.serializer()), noBlockMap)
            val decodedNoBlock = cbor.decodeFromByteArray(BlockAttributeMap.serializer(NoBlock.serializer()), encodedNoBlock)
            assertEquals(noBlockMap, decodedNoBlock)
            assertEquals(NoBlock, decodedNoBlock[bHead])
        }
    }

    testSuite("Compound block schema: WrapperId, BlockKind, BlockWrapper, and BlockAttributes") {
        test("merges BlockAttributes deterministically via LWW/semilattice piece across independent registers.") {
            val peerA = ReplicaId("peer-a")
            val peerB = ReplicaId("peer-b")
            val peerC = ReplicaId("peer-c")

            val wQuote = WrapperId.mint(peerA, 1L)
            val wList = WrapperId.mint(peerB, 2L)

            val base = BlockAttributes(
                kind = BlockKind.Paragraph,
                wrappers = emptyList(),
                lamport = 1L,
                replicaId = peerA,
            )

            // Peer A updates block kind to Heading(2) at lamport 2 (keeping wrappers at lamport 1)
            val fromA = base.withKind(BlockKind.Heading(2), lamport = 2L, replicaId = peerA)

            // Peer B concurrently updates wrappers to [Blockquote(wQuote), ListItem(wList)] at lamport 2 (keeping kind at lamport 1)
            val wrappersFromB = listOf(
                BlockWrapper.Blockquote(wQuote),
                BlockWrapper.ListItem(id = wList, kind = BlockListKind.Task, checked = true),
            )
            val fromB = base.withWrappers(wrappersFromB, lamport = 2L, replicaId = peerB)

            // Peer C concurrently updates block kind to CodeBlock("kotlin") at lamport 2 (tie-broken by replicaId > peerA)
            val fromC = base.withKind(BlockKind.CodeBlock("kotlin"), lamport = 2L, replicaId = peerC)

            // Merge A and B: both independent changes are preserved!
            val mergedAB = fromA.piece(fromB)
            assertEquals(BlockKind.Heading(2), mergedAB.kind)
            assertEquals(wrappersFromB, mergedAB.wrappers)
            assertEquals(fromB.piece(fromA), mergedAB)

            // Semilattice laws across A, B, C
            assertEquals(fromA, fromA.piece(fromA))
            assertEquals(fromA.piece(fromC), fromC.piece(fromA))
            assertEquals((fromA.piece(fromB)).piece(fromC), fromA.piece(fromB.piece(fromC)))
            assertEquals(BlockKind.CodeBlock("kotlin"), fromA.piece(fromC).kind)

            // Same-stamp tie-breaking commutativity when both lamport and replicaId match
            val sameStamp1 = BlockAttributes.heading(1, lamport = 5L, replicaId = peerA)
            val sameStamp2 = BlockAttributes.heading(3, lamport = 5L, replicaId = peerA)
            assertEquals(sameStamp1.piece(sameStamp2), sameStamp2.piece(sameStamp1))
        }

        test("serializes and deserializes all BlockKind, BlockWrapper, and BlockAttributes variants in CBOR.") {
            val w1 = WrapperId.fromFugueId(FugueId(10L, ReplicaId("peer-a"), 1L))
            val w2 = WrapperId("wrap-callout-1")
            val w3 = WrapperId("wrap-list-1")

            val samples = listOf(
                BlockAttributes.DEFAULT,
                BlockAttributes.heading(
                    level = 3,
                    wrappers = listOf(BlockWrapper.Blockquote(w1)),
                    lamport = 5L,
                    replicaId = ReplicaId("peer-a"),
                ),
                BlockAttributes.codeBlock(
                    language = "kotlin",
                    wrappers = listOf(
                        BlockWrapper.Callout(id = w2, kind = BlockCalloutKind.Warning),
                        BlockWrapper.ListItem(id = w3, kind = BlockListKind.Ordered, ordinal = 2),
                    ),
                    lamport = 8L,
                    replicaId = ReplicaId("peer-b"),
                ),
                BlockAttributes(
                    kind = BlockKind.HorizontalRule,
                    wrappers = listOf(
                        BlockWrapper.ListItem(id = w3, kind = BlockListKind.Task, checked = false),
                    ),
                    lamport = 9L,
                    replicaId = ReplicaId("peer-c"),
                ),
                BlockAttributes(
                    kind = BlockKind.TableEmbed(tableId = "tbl-42"),
                    wrappers = emptyList(),
                    lamport = 10L,
                    replicaId = ReplicaId("peer-a"),
                ),
                BlockAttributes(
                    kind = BlockKind.Embed(embedId = "img-1", kind = "image"),
                    wrappers = emptyList(),
                    lamport = 11L,
                    replicaId = ReplicaId("peer-b"),
                ),
            )

            for (sample in samples) {
                val bytes = cbor.encodeToByteArray(BlockAttributes.serializer(), sample)
                val decoded = cbor.decodeFromByteArray(BlockAttributes.serializer(), bytes)
                assertEquals(sample, decoded)
            }

            // Also verify BlockAttributeMap<BlockAttributes> CBOR round-trip
            val bHead = BlockId.HEAD
            val bNext = BlockId(FugueId(1L, ReplicaId("peer-a"), 1L))
            val blockMap = BlockAttributeMap(
                mapOf(
                    bHead to samples[1],
                    bNext to samples[2],
                )
            )
            val mapBytes = cbor.encodeToByteArray(
                BlockAttributeMap.serializer(BlockAttributes.serializer()),
                blockMap,
            )
            val decodedMap = cbor.decodeFromByteArray(
                BlockAttributeMap.serializer(BlockAttributes.serializer()),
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
                BlockAttributes.paragraph(
                    wrappers = listOf(
                        BlockWrapper.Blockquote(wQuote),
                        BlockWrapper.ListItem(id = wItem1, kind = BlockListKind.Bullet),
                    ),
                ),
                BlockAttributes.paragraph(
                    wrappers = listOf(
                        BlockWrapper.Blockquote(wQuote),
                        BlockWrapper.ListItem(id = wItem1, kind = BlockListKind.Bullet),
                    ),
                ),
                BlockAttributes.paragraph(
                    wrappers = listOf(
                        BlockWrapper.Blockquote(wQuote),
                        BlockWrapper.ListItem(id = wItem2, kind = BlockListKind.Bullet),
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
                BlockWrapper.Callout(id = wCallout, kind = BlockCalloutKind.Info),
                BlockWrapper.ListItem(id = wList, kind = BlockListKind.Ordered, ordinal = 1),
            )

            val p1 = BlockAttributes.paragraph(wrappers = sharedWrappers)
            val p2 = BlockAttributes.paragraph(wrappers = sharedWrappers)
            val p3 = BlockAttributes.paragraph(wrappers = sharedWrappers)

            // Case A: First block (p1) is deleted -> remaining visible blocks are [p2, p3]
            // p2 is now at index 0 and automatically opens both containers without mutating p2's attributes!
            val afterDeleteFirst = WrapperProjection.project(listOf(p2, p3))
            assertTrue(afterDeleteFirst[0].opensContainerAt(0))
            assertTrue(afterDeleteFirst[0].opensContainerAt(1))
            assertTrue(afterDeleteFirst[1].continuesContainerAt(0))
            assertTrue(afterDeleteFirst[1].continuesContainerAt(1))

            // Case B: First block (p1) is converted to an unwrapped Heading(1) -> [Heading(1, []), p2, p3]
            // p2 immediately follows an unwrapped heading, so p2 opens the Callout and ListItem containers cleanly!
            val convertedFirst = BlockAttributes.heading(level = 1, wrappers = emptyList())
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
                BlockWrapper.Blockquote(wQuote),
                BlockWrapper.ListItem(id = wItem, kind = BlockListKind.Bullet),
            )

            // Initially 3 paragraphs in the same blockquote and list item
            val p1 = BlockAttributes.paragraph(wrappers = fullWrappers)
            // Middle paragraph is un-indented out of the list item (retaining only the outer Blockquote)
            val p2Unindented = BlockAttributes.paragraph(wrappers = listOf(BlockWrapper.Blockquote(wQuote)))
            val p3 = BlockAttributes.paragraph(wrappers = fullWrappers)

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
            val p2Unwrapped = BlockAttributes.paragraph(wrappers = emptyList())
            val projectedUnwrapped = WrapperProjection.project(listOf(p1, p2Unwrapped, p3))
            // Now p3 opens a new container at BOTH depth 0 and depth 1
            assertTrue(projectedUnwrapped[2].opensContainerAt(0))
            assertTrue(projectedUnwrapped[2].opensContainerAt(1))

            // Verify per-depth rule strictly compares wrappers[d].id
            val p2DiffOuter = BlockAttributes.paragraph(
                wrappers = listOf(
                    BlockWrapper.Blockquote(WrapperId("quote-2")),
                    BlockWrapper.ListItem(id = wItem, kind = BlockListKind.Bullet),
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

            val attrsW1 = BlockAttributes.paragraph(
                wrappers = listOf(
                    BlockWrapper.Blockquote(wQuote),
                    BlockWrapper.ListItem(id = w1, kind = BlockListKind.Bullet),
                ),
                lamport = 1L,
                replicaId = ReplicaId("peer-a"),
            )
            val attrsOther = BlockAttributes.paragraph(
                wrappers = listOf(
                    BlockWrapper.Blockquote(wQuote),
                    BlockWrapper.ListItem(id = wOther, kind = BlockListKind.Bullet),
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
