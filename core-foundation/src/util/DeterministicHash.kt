package io.github.ptitjes.lava.core.foundation.util

import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Contract for types that contribute canonical, platform-independent fields to a 64-bit digest
 * without calling JVM/ART [Any.hashCode] or [Enum.hashCode].
 */
public interface DeterministicHashable {
    public fun hashInto(hasher: DeterministicHasher)
}

/**
 * Streaming 64-bit FNV-1a hasher finalized with [splitMix64].
 *
 * All encodings are explicit (little-endian primitives, length-prefixed UTF-8 strings and byte
 * arrays, enum [Enum.name], and domain-tagged polymorphic values) so digests match identically
 * across process restarts, JVM desktop, Android ART, iOS, and WasmJS.
 */
public class DeterministicHasher(seed: Long = 0L) {
    private var hash: ULong = FNV1A_64_OFFSET_BASIS xor seed.toULong()

    public fun updateByte(value: Byte) {
        hash = hash xor value.toUByte().toULong()
        hash *= FNV1A_64_PRIME
    }

    public fun updateBoolean(value: Boolean) {
        updateByte(if (value) 1 else 0)
    }

    public fun updateInt(value: Int) {
        updateByte((value and 0xFF).toByte())
        updateByte(((value ushr 8) and 0xFF).toByte())
        updateByte(((value ushr 16) and 0xFF).toByte())
        updateByte(((value ushr 24) and 0xFF).toByte())
    }

    public fun updateLong(value: Long) {
        updateByte((value and 0xFFL).toByte())
        updateByte(((value ushr 8) and 0xFFL).toByte())
        updateByte(((value ushr 16) and 0xFFL).toByte())
        updateByte(((value ushr 24) and 0xFFL).toByte())
        updateByte(((value ushr 32) and 0xFFL).toByte())
        updateByte(((value ushr 40) and 0xFFL).toByte())
        updateByte(((value ushr 48) and 0xFFL).toByte())
        updateByte(((value ushr 56) and 0xFFL).toByte())
    }

    public fun updateBytes(bytes: ByteArray) {
        updateInt(bytes.size)
        for (b in bytes) {
            updateByte(b)
        }
    }

    public fun updateString(value: String) {
        updateBytes(value.encodeToByteArray())
    }

    public fun updateEnum(value: Enum<*>) {
        updateString(value.name)
    }

    public fun updateReplicaId(id: ReplicaId) {
        updateString(id.value)
    }

    public fun updateFugueId(id: FugueId) {
        updateLong(id.lamport)
        updateReplicaId(id.replicaId)
        updateLong(id.seq)
    }

    /**
     * Feed a domain-tagged [value] deterministically.
     *
     * Collections are hashed order-independently for [Set] and [Map], and in element order for
     * [List]. Unknown types throw [IllegalArgumentException] instead of silently falling back to
     * [Any.hashCode].
     */
    public fun updateValue(value: Any?) {
        when {
            value == null -> updateByte(TAG_NULL)
            value is DeterministicHashable -> {
                updateByte(TAG_HASHABLE)
                value.hashInto(this)
            }
            value is Enum<*> -> {
                updateByte(TAG_ENUM)
                updateEnum(value)
            }
            updateScalar(this, value) -> Unit
            updateNumericOrChar(this, value) -> Unit
            updateCrdtId(this, value) -> Unit
            updateCollection(this, value) -> Unit
            else ->
                throw IllegalArgumentException(
                    "No deterministic hash defined for type ${value::class}",
                )
        }
    }

    public fun finish(): Long = splitMix64(hash.toLong())
}

private const val TAG_NULL: Byte = 0
private const val TAG_HASHABLE: Byte = 1
private const val TAG_ENUM: Byte = 2
private const val TAG_BOOLEAN: Byte = 3
private const val TAG_BYTE: Byte = 4
private const val TAG_SHORT: Byte = 5
private const val TAG_INT: Byte = 6
private const val TAG_LONG: Byte = 7
private const val TAG_FLOAT: Byte = 8
private const val TAG_DOUBLE: Byte = 9
private const val TAG_CHAR: Byte = 10
private const val TAG_STRING: Byte = 11
private const val TAG_BYTES: Byte = 12
private const val TAG_REPLICA_ID: Byte = 13
private const val TAG_FUGUE_ID: Byte = 14
private const val TAG_DOT: Byte = 15
private const val TAG_LIST: Byte = 16
private const val TAG_SET: Byte = 17
private const val TAG_MAP: Byte = 18
private const val MAP_MIX_PRIME: Long = -7046029254386353131L // 0x9E3779B97F4A7C15L

private fun updateScalar(hasher: DeterministicHasher, value: Any): Boolean =
    when (value) {
        is Boolean -> {
            hasher.updateByte(TAG_BOOLEAN)
            hasher.updateBoolean(value)
            true
        }
        is Byte -> {
            hasher.updateByte(TAG_BYTE)
            hasher.updateByte(value)
            true
        }
        is Int -> {
            hasher.updateByte(TAG_INT)
            hasher.updateInt(value)
            true
        }
        is Long -> {
            hasher.updateByte(TAG_LONG)
            hasher.updateLong(value)
            true
        }
        is String -> {
            hasher.updateByte(TAG_STRING)
            hasher.updateString(value)
            true
        }
        is ByteArray -> {
            hasher.updateByte(TAG_BYTES)
            hasher.updateBytes(value)
            true
        }
        else -> false
    }

private fun updateNumericOrChar(hasher: DeterministicHasher, value: Any): Boolean =
    when (value) {
        is Short -> {
            hasher.updateByte(TAG_SHORT)
            val bits = value.toInt()
            hasher.updateByte((bits and 0xFF).toByte())
            hasher.updateByte(((bits ushr 8) and 0xFF).toByte())
            true
        }
        is Float -> {
            hasher.updateByte(TAG_FLOAT)
            hasher.updateInt((if (value == 0.0f) 0.0f else value).toRawBits())
            true
        }
        is Double -> {
            hasher.updateByte(TAG_DOUBLE)
            hasher.updateLong((if (value == 0.0) 0.0 else value).toRawBits())
            true
        }
        is Char -> {
            hasher.updateByte(TAG_CHAR)
            val bits = value.code
            hasher.updateByte((bits and 0xFF).toByte())
            hasher.updateByte(((bits ushr 8) and 0xFF).toByte())
            true
        }
        else -> false
    }

private fun updateCrdtId(hasher: DeterministicHasher, value: Any): Boolean =
    when (value) {
        is ReplicaId -> {
            hasher.updateByte(TAG_REPLICA_ID)
            hasher.updateReplicaId(value)
            true
        }
        is FugueId -> {
            hasher.updateByte(TAG_FUGUE_ID)
            hasher.updateFugueId(value)
            true
        }
        is Dot -> {
            hasher.updateByte(TAG_DOT)
            hasher.updateReplicaId(value.replica)
            hasher.updateLong(value.seq)
            true
        }
        else -> false
    }

private fun updateCollection(hasher: DeterministicHasher, value: Any): Boolean =
    when (value) {
        is List<*> -> {
            hasher.updateByte(TAG_LIST)
            hasher.updateInt(value.size)
            for (element in value) {
                hasher.updateValue(element)
            }
            true
        }
        is Set<*> -> {
            hasher.updateByte(TAG_SET)
            hasher.updateInt(value.size)
            var acc = 0L
            for (element in value) {
                acc += splitMix64(deterministicHash64(element))
            }
            hasher.updateLong(acc)
            true
        }
        is Map<*, *> -> {
            hasher.updateByte(TAG_MAP)
            hasher.updateInt(value.size)
            var acc = 0L
            for ((k, v) in value) {
                val kh = splitMix64(deterministicHash64(k))
                val vh = splitMix64(deterministicHash64(v))
                acc += splitMix64(kh xor (vh * MAP_MIX_PRIME))
            }
            hasher.updateLong(acc)
            true
        }
        else -> false
    }

/** Compute a deterministic 64-bit hash of [value] without calling [Any.hashCode]. */
public fun deterministicHash64(value: Any?): Long {
    val hasher = DeterministicHasher()
    hasher.updateValue(value)
    return hasher.finish()
}

/** Compute a deterministic 64-bit hash using a streaming [DeterministicHasher]. */
public inline fun deterministicHash64(
    seed: Long = 0L,
    block: DeterministicHasher.() -> Unit,
): Long {
    val hasher = DeterministicHasher(seed)
    hasher.block()
    return hasher.finish()
}
