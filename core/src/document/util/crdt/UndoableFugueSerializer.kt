package io.github.ptitjes.lava.core.document.util.crdt

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.encoding.decodeStructure
import kotlinx.serialization.encoding.encodeStructure
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId

/** Custom [KSerializer] for [UndoableFugue]. */
public class UndoableFugueSerializer<V : Any>(
    valueSerializer: KSerializer<V>,
) : KSerializer<UndoableFugue<V>> {

    private val sequenceSerializer = Fugue.wireSerializer(valueSerializer)
    private val deletionsSerializer = ReversibleDeletionsSerializer(FugueId.serializer())

    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor("io.github.ptitjes.lava.core.document.util.crdt.UndoableFugue") {
            element("baseSequence", sequenceSerializer.descriptor)
            element("deletions", deletionsSerializer.descriptor, isOptional = true)
        }

    override fun serialize(encoder: Encoder, value: UndoableFugue<V>) {
        encoder.encodeStructure(descriptor) {
            encodeSerializableElement(descriptor, 0, sequenceSerializer, value.baseSequence)
            if (value.deletions.records.isNotEmpty()) {
                encodeSerializableElement(descriptor, 1, deletionsSerializer, value.deletions)
            }
        }
    }

    override fun deserialize(decoder: Decoder): UndoableFugue<V> {
        return decoder.decodeStructure(descriptor) {
            var baseSeq: Fugue<V>? = null
            var del: ReversibleDeletions<FugueId>? = null

            while (true) {
                when (val index = decodeElementIndex(descriptor)) {
                    CompositeDecoder.DECODE_DONE -> break
                    0 -> baseSeq = decodeSerializableElement(descriptor, 0, sequenceSerializer)
                    1 -> del = decodeSerializableElement(descriptor, 1, deletionsSerializer)
                    else -> error("Unexpected index: $index")
                }
            }

            val finalBase = baseSeq ?: Fugue.empty()
            val finalDel = del ?: ReversibleDeletions.empty()

            UndoableFugue(
                baseSequence = finalBase,
                deletions = finalDel,
            )
        }
    }
}
