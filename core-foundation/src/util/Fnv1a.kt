package io.github.ptitjes.lava.core.foundation.util

private const val FNV_OFFSET_BASIS_64: ULong = 0xcbf29ce484222325uL
private const val FNV_PRIME_64: ULong = 0x100000001b3uL

public fun fnv1a64(input: String): ULong {
    var hash = FNV_OFFSET_BASIS_64
    for (char in input) {
        val code = char.code
        hash = (hash xor (code and 0xFF).toULong()) * FNV_PRIME_64
        hash = (hash xor ((code ushr 8) and 0xFF).toULong()) * FNV_PRIME_64
    }
    return hash
}
