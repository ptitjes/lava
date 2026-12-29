package io.github.ptitjes.lava.core.text

import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.RichTextItem
import io.github.ptitjes.lava.core.text.base.SpanId
import io.github.ptitjes.lava.core.text.crdt.AttributeMap
import io.github.ptitjes.lava.core.text.crdt.ReversibleDeletions
import io.github.ptitjes.lava.core.text.crdt.ReversibleDeletionsSerializer
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.encoding.decodeStructure
import kotlinx.serialization.encoding.encodeStructure
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.Quilted

internal class RichTextCrdtSerializer<Block : Quilted<Block>, Span : Quilted<Span>>(
    blockSerializer: KSerializer<Block>,
    spanSerializer: KSerializer<Span>,
) : KSerializer<RichTextCrdt<Block, Span>> {
    private val sequenceSerializer = Fugue.wireSerializer(RichTextItem.serializer())
    private val spanAttributesSerializer =
        AttributeMap.serializer(SpanId.serializer(), spanSerializer)
    private val deletionsSerializer = ReversibleDeletionsSerializer(FugueId.serializer())
    private val blockAttributesSerializer =
        AttributeMap.serializer(BlockId.serializer(), blockSerializer)

    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor("io.github.ptitjes.lava.core.text.RichTextCrdt") {
            element("sequence", sequenceSerializer.descriptor)
            element("attributes", spanAttributesSerializer.descriptor)
            element("peerDeletions", deletionsSerializer.descriptor, isOptional = true)
            element("baseSequence", sequenceSerializer.descriptor, isOptional = true)
            element("blockAttributes", blockAttributesSerializer.descriptor, isOptional = true)
        }

    override fun serialize(encoder: Encoder, value: RichTextCrdt<Block, Span>) {
        encoder.encodeStructure(descriptor) {
            encodeSerializableElement(descriptor, 0, sequenceSerializer, value.baseSequence)
            encodeSerializableElement(descriptor, 1, spanAttributesSerializer, value.spanAttributes)
            if (value.deletions.isNotEmpty()) {
                encodeSerializableElement(descriptor, 2, deletionsSerializer, value.deletions)
            }
            if (value.blockAttributes.isNotEmpty()) {
                encodeSerializableElement(
                    descriptor,
                    4,
                    blockAttributesSerializer,
                    value.blockAttributes,
                )
            }
        }
    }

    override fun deserialize(decoder: Decoder): RichTextCrdt<Block, Span> {
        return decoder.decodeStructure(descriptor) {
            var seq: Fugue<RichTextItem>? = null
            var spanAttr: AttributeMap<SpanId, Span>? = null
            var del: ReversibleDeletions<FugueId>? = null
            var baseSeq: Fugue<RichTextItem>? = null
            var blockAttr: AttributeMap<BlockId, Block>? = null

            while (true) {
                when (val index = decodeElementIndex(descriptor)) {
                    CompositeDecoder.DECODE_DONE -> break
                    0 -> seq = decodeSerializableElement(descriptor, 0, sequenceSerializer)
                    1 ->
                        spanAttr =
                            decodeSerializableElement(descriptor, 1, spanAttributesSerializer)
                    2 -> del = decodeSerializableElement(descriptor, 2, deletionsSerializer)
                    3 -> baseSeq = decodeSerializableElement(descriptor, 3, sequenceSerializer)
                    4 ->
                        blockAttr =
                            decodeSerializableElement(descriptor, 4, blockAttributesSerializer)
                    else -> error("Unexpected index: $index")
                }
            }

            val finalBase =
                baseSeq
                    ?: seq
                    ?: throw SerializationException(
                        "Invalid RichTextCrdt payload: missing 'sequence' or 'baseSequence' field.",
                    )
            val finalDel = del ?: ReversibleDeletions.empty()
            val finalSpanAttr = spanAttr ?: AttributeMap.empty()
            val finalBlockAttr = blockAttr ?: AttributeMap.empty()

            RichTextCrdt(
                baseSequence = finalBase,
                blockAttributes = finalBlockAttr,
                spanAttributes = finalSpanAttr,
                deletions = finalDel,
            )
        }
    }
}
