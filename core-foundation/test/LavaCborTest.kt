package io.github.ptitjes.lava.core.foundation

import de.infix.testBalloon.framework.core.testSuite
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.cbor.Cbor
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@Serializable
private data class ByteArrayPayload(
    val data: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ByteArrayPayload) return false
        return data.contentEquals(other.data)
    }

    override fun hashCode(): Int = data.contentHashCode()
}

@Serializable
private data class PayloadWithExtraField(
    val name: String,
    val extra: Int = 0,
)

@Serializable
private data class PayloadBase(
    val name: String,
)

@OptIn(ExperimentalSerializationApi::class)
val LavaCborTest by testSuite {
    test("encodes ByteArray as compact CBOR byte string instead of integer array.") {
        val raw = ByteArray(128) { it.toByte() }
        val payload = ByteArrayPayload(raw)

        val lavaEncoded = LavaCbor.encodeToByteArray(ByteArrayPayload.serializer(), payload)
        val defaultEncoded = Cbor.encodeToByteArray(ByteArrayPayload.serializer(), payload)

        // Default Cbor encodes ByteArray as array of integers (1.94x-2x expansion).
        // LavaCbor with alwaysUseByteString = true encodes as a single CBOR byte string header + raw bytes.
        assertTrue(
            lavaEncoded.size < defaultEncoded.size,
            "LavaCbor bytes (${lavaEncoded.size}) should be significantly smaller than default Cbor (${defaultEncoded.size})",
        )
        // CBOR byte string for 128 bytes starts with 0x58 (major type 2, 1-byte length 128)
        // Total size for map(1 key ("data") -> byte string(128)) is ~135 bytes vs ~260+ bytes for integer array
        assertTrue(
            lavaEncoded.size <= raw.size + 10,
            "LavaCbor encoded size (${lavaEncoded.size}) should be close to raw size (${raw.size})",
        )

        val decoded = LavaCbor.decodeFromByteArray(ByteArrayPayload.serializer(), lavaEncoded)
        assertContentEquals(payload.data, decoded.data)
    }

    test("ignores unknown keys during decoding.") {
        val withExtra = PayloadWithExtraField(name = "test-node", extra = 42)
        val bytes = LavaCbor.encodeToByteArray(PayloadWithExtraField.serializer(), withExtra)

        val decodedBase = LavaCbor.decodeFromByteArray(PayloadBase.serializer(), bytes)
        assertEquals("test-node", decodedBase.name)
    }
}
