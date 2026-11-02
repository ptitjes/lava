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
            val crdt = RichTextCrdt(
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

            // Also verify inserting characters after '\n + BlockMarker' steps past the active BlockMarker
            var seqWithBlock = Fugue.empty<RichTextItem>()
            seqWithBlock = seqWithBlock.insertAt(ReplicaId("peer-a"), 0, RichTextItem.Text('\n')).first
            seqWithBlock = seqWithBlock.insertAt(ReplicaId("peer-a"), 1, RichTextItem.BlockMarker).first
            val crdt = RichTextCrdt<QuiltedPayload>(baseSequence = seqWithBlock)
            val afterInsert = crdt.insertChar(ReplicaId("peer-a"), 1, 'X').state
            assertEquals(
                listOf(
                    RichTextItem.Text('\n'),
                    RichTextItem.BlockMarker,
                    RichTextItem.Text('X'),
                ),
                afterInsert.baseSequence.toList(),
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
}
