package io.github.ptitjes.lava.core.foundation.util

internal const val FNV1A_64_OFFSET_BASIS: ULong = 0xcbf29ce484222325uL
internal const val FNV1A_64_PRIME: ULong = 0x100000001b3uL

/** Compute the 64-bit FNV-1a hash of [bytes]. */
public fun fnv1a64(bytes: ByteArray): Long {
    var hash = FNV1A_64_OFFSET_BASIS
    for (b in bytes) {
        hash = hash xor b.toUByte().toULong()
        hash *= FNV1A_64_PRIME
    }
    return hash.toLong()
}

/** Mix a 64-bit integer with the SplitMix64 finalizer for strong avalanche across platforms. */
public fun splitMix64(z0: Long): Long {
    var z = z0 + -7046029254386353131L // 0x9E3779B97F4A7C15L
    z = (z xor (z ushr 30)) * -4658895280553007687L // 0xBF58476D1CE4E5B9L
    z = (z xor (z ushr 27)) * -7723592293110705685L // 0x94D049BB133111EBL
    return z xor (z ushr 31)
}
