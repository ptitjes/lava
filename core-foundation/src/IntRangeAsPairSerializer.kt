package io.github.ptitjes.lava.core.foundation

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.PairSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

public object IntRangeAsPairSerializer : KSerializer<IntRange> {
    private val delegate = PairSerializer(Int.serializer(), Int.serializer())
    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun serialize(
        encoder: Encoder,
        value: IntRange,
    ) {
        delegate.serialize(encoder, Pair(value.first, value.last))
    }

    override fun deserialize(decoder: Decoder): IntRange {
        val (first, last) = delegate.deserialize(decoder)
        return first..last
    }
}
