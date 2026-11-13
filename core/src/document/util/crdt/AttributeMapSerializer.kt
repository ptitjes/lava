package io.github.ptitjes.lava.core.document.util.crdt

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import us.tractat.kuilt.crdt.Quilted

public class AttributeMapSerializer<K, V : Quilted<V>>(
    keySerializer: KSerializer<K>,
    valueSerializer: KSerializer<V>,
) : KSerializer<AttributeMap<K, V>> {
    private val mapSerializer = MapSerializer(keySerializer, valueSerializer)
    override val descriptor: SerialDescriptor = mapSerializer.descriptor

    override fun serialize(encoder: Encoder, value: AttributeMap<K, V>) {
        mapSerializer.serialize(encoder, value.entries)
    }

    override fun deserialize(decoder: Decoder): AttributeMap<K, V> {
        val map = mapSerializer.deserialize(decoder)
        return AttributeMap(map)
    }
}
