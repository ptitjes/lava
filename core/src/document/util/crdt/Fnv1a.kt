package io.github.ptitjes.lava.core.document.util.crdt

private const val FNV1A_64_OFFSET_BASIS: ULong = 0xcbf29ce484222325uL
private const val FNV1A_64_PRIME: ULong = 0x100000001b3uL

/** Compute the 64-bit FNV-1a hash of [bytes]. */
public fun fnv1a64(bytes: ByteArray): Long {
    var hash = FNV1A_64_OFFSET_BASIS
    for (b in bytes) {
        hash = hash xor b.toUByte().toULong()
        hash *= FNV1A_64_PRIME
    }
    return hash.toLong()
}
