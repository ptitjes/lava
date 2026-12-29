package io.github.ptitjes.lava.core.text

import io.github.ptitjes.lava.core.text.crdt.ReversibleDeletions
import io.github.ptitjes.lava.core.text.crdt.ReversibleDeletionsSerializer
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.encoding.decodeStructure
import kotlinx.serialization.encoding.encodeStructure
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId

/** Custom [KSerializer] for [TextCrdt]. */
internal object TextCrdtSerializer : KSerializer<TextCrdt> {
    private val sequenceSerializer: KSerializer<Fugue<Char>> =
        Fugue.wireSerializer(Char.serializer())
    private val deletionsSerializer: KSerializer<ReversibleDeletions<FugueId>> =
        ReversibleDeletionsSerializer(FugueId.serializer())

    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor("io.github.ptitjes.lava.core.text.TextCrdt") {
            element("sequence", sequenceSerializer.descriptor)
            element("peerDeletions", deletionsSerializer.descriptor, isOptional = true)
            element("baseSequence", sequenceSerializer.descriptor, isOptional = true)
        }

    override fun serialize(encoder: Encoder, value: TextCrdt) {
        encoder.encodeStructure(descriptor) {
            encodeSerializableElement(descriptor, 0, sequenceSerializer, value.baseSequence)
            if (value.deletions.records.isNotEmpty()) {
                encodeSerializableElement(descriptor, 1, deletionsSerializer, value.deletions)
            }
        }
    }

    override fun deserialize(decoder: Decoder): TextCrdt {
        return decoder.decodeStructure(descriptor) {
            var seq: Fugue<Char>? = null
            var del: ReversibleDeletions<FugueId>? = null
            var baseSeq: Fugue<Char>? = null

            while (true) {
                when (val index = decodeElementIndex(descriptor)) {
                    CompositeDecoder.DECODE_DONE -> break
                    0 -> seq = decodeSerializableElement(descriptor, 0, sequenceSerializer)
                    1 -> del = decodeSerializableElement(descriptor, 1, deletionsSerializer)
                    2 -> baseSeq = decodeSerializableElement(descriptor, 2, sequenceSerializer)
                    else -> error("Unexpected index: $index")
                }
            }

            val finalBase =
                baseSeq
                    ?: seq
                    ?: throw SerializationException(
                        "Invalid TextCrdt payload: missing 'sequence' or 'baseSequence' field.",
                    )
            val finalDel = del ?: ReversibleDeletions.empty()

            TextCrdt(
                baseSequence = finalBase,
                deletions = finalDel,
            )
        }
    }
}
