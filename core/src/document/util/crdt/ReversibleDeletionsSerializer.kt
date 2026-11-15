package io.github.ptitjes.lava.core.document.util.crdt

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.encoding.decodeStructure
import kotlinx.serialization.encoding.encodeStructure
import us.tractat.kuilt.crdt.ReplicaId

/** Custom serializer for [ReversibleDeletions]. */
public class ReversibleDeletionsSerializer<Id : Comparable<Id>>(
    private val idSerializer: KSerializer<Id>,
) : KSerializer<ReversibleDeletions<Id>> {

    private val mapSerializer: KSerializer<Map<Id, Map<ReplicaId, DeletionRecord>>> =
        MapSerializer(
            idSerializer,
            MapSerializer(
                ReplicaId.serializer(),
                DeletionRecord.serializer(),
            ),
        )

    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor(
            "io.github.ptitjes.lava.core.document.util.crdt.ReversibleDeletions",
        ) {
            element("records", mapSerializer.descriptor)
        }

    override fun serialize(encoder: Encoder, value: ReversibleDeletions<Id>) {
        val sortedRecords =
            value.records.entries
                .sortedBy { it.key }
                .associate { (id, inner) ->
                    id to inner.entries.sortedBy { it.key }.associate { it.toPair() }
                }
        encoder.encodeStructure(descriptor) {
            encodeSerializableElement(descriptor, 0, mapSerializer, sortedRecords)
        }
    }

    override fun deserialize(decoder: Decoder): ReversibleDeletions<Id> {
        return decoder.decodeStructure(descriptor) {
            var records: Map<Id, Map<ReplicaId, DeletionRecord>> = emptyMap()
            while (true) {
                when (val index = decodeElementIndex(descriptor)) {
                    CompositeDecoder.DECODE_DONE -> break
                    0 -> records = decodeSerializableElement(descriptor, 0, mapSerializer)
                    else -> error("Unexpected index: $index")
                }
            }
            ReversibleDeletions(records)
        }
    }
}
