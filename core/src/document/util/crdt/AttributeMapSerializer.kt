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
        val sortedEntries =
            if (value.entries.size <= 1) {
                value.entries
            } else {
                val firstKey = value.entries.keys.first()
                if (firstKey is Comparable<*>) {
                    @Suppress("UNCHECKED_CAST")
                    value.entries.entries
                        .sortedWith(compareBy { it.key as Comparable<Any> })
                        .associate { it.toPair() }
                } else {
                    value.entries
                }
            }
        mapSerializer.serialize(encoder, sortedEntries)
    }

    override fun deserialize(decoder: Decoder): AttributeMap<K, V> {
        val map = mapSerializer.deserialize(decoder)
        return AttributeMap(map)
    }
}
