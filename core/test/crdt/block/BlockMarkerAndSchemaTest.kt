package io.github.ptitjes.lava.core.crdt.block

import de.infix.testBalloon.framework.core.testSuite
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
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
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
}
