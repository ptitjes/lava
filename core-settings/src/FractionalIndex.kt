package io.github.ptitjes.lava.core.settings

/**
 * Arbitrary-precision lexicographic fractional-index key generator.
 *
 * Keys use the ASCII-sorted base-62 alphabet `0-9A-Za-z`. Any generated key is guaranteed to
 * compare strictly greater than `lower` and strictly less than `upper` using standard
 * lexicographical `String` comparison (`<`).
 */
internal object FractionalIndex {
    private const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    private const val BASE = ALPHABET.length // 62
    private const val MID_CHAR = ALPHABET[BASE / 2] // 'V'

    fun initial(): String = MID_CHAR.toString()

    fun before(upper: String): String = between(lower = null, upper = upper)

    fun after(lower: String): String = between(lower = lower, upper = null)

    fun between(lower: String?, upper: String?): String {
        if (lower == null && upper == null) return initial()
        if (lower != null && upper != null) {
            require(lower < upper) {
                "Lower bound '$lower' must be strictly less than upper bound '$upper'"
            }
        }

        val result = StringBuilder()
        var index = 0
        var lowerConstrains = lower != null
        var upperConstrains = upper != null

        while (true) {
            val ca =
                if (lowerConstrains && index < lower!!.length) {
                    charToDigit(lower[index])
                } else {
                    0
                }
            val cb =
                if (upperConstrains && index < upper!!.length) {
                    charToDigit(upper[index])
                } else {
                    BASE
                }

            if (ca + 1 < cb) {
                val mid = (ca + cb) / 2
                result.append(ALPHABET[mid])
                return result.toString()
            }

            // ca == cb or ca + 1 == cb: we must emit ca and continue to the next digit.
            result.append(ALPHABET[ca])
            if (ca < cb) {
                // Once we emit a digit strictly less than upper's digit at this position,
                // any suffix will remain strictly less than upper.
                upperConstrains = false
            }
            index++
        }
    }

    private fun charToDigit(c: Char): Int {
        val idx = ALPHABET.indexOf(c)
        require(idx >= 0) { "Invalid fractional index character: '$c'" }
        return idx
    }
}
