package io.github.ptitjes.lava.core.identity

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.SHA256
import dev.whyoleg.cryptography.random.CryptographyRandom
import us.tractat.kuilt.identity.DeviceKey
import us.tractat.kuilt.identity.RecordedRecovery

/** Exception thrown when a recovery phrase fails validation. */
public class RecoveryPhraseException(message: String) : IllegalArgumentException(message)

/**
 * 24-word BIP-39-style Recovery Phrase representing 256 bits of entropy plus an 8-bit SHA-256
 * checksum.
 */
public class RecoveryPhrase
private constructor(
    public val words: List<String>,
) {
    /** Space-separated 24-word recovery phrase string. */
    public val phrase: String
        get() = words.joinToString(" ")

    /** Extract the 32-byte (256-bit) entropy encoded by this recovery phrase. */
    public fun toEntropy(): ByteArray {
        val bits = IntArray(TOTAL_BITS)
        for (i in words.indices) {
            val index =
                Bip39Wordlist.wordToIndex[words[i]]
                    ?: throw RecoveryPhraseException("Unknown word in recovery phrase: ${words[i]}")
            for (bit in 0 until BITS_PER_WORD) {
                bits[i * BITS_PER_WORD + bit] = (index ushr (BITS_PER_WORD - 1 - bit)) and 1
            }
        }
        val entropy = ByteArray(ENTROPY_BYTES)
        for (byteIdx in 0 until ENTROPY_BYTES) {
            var b = 0
            for (bit in 0 until 8) {
                b = (b shl 1) or bits[byteIdx * 8 + bit]
            }
            entropy[byteIdx] = b.toByte()
        }
        return entropy
    }

    /** Deterministically derive the 32-byte Ed25519 private key seed from this recovery phrase. */
    @Deprecated(
        "Legacy Ed25519 seed derivation. Replaced by P-256 derivation under Inception salt.",
    )
    public suspend fun deriveEd25519Seed(): ByteArray {
        val domainSeparator = "lava-ed25519-master-v1".encodeToByteArray()
        val input = domainSeparator + toEntropy()
        return CryptographyProvider.Default.get(SHA256).hasher().hash(input)
    }

    /** Deterministically derive a P-256 [DeviceKey] blinded under [salt] for Persona recovery. */
    public suspend fun deriveP256DeviceKey(salt: ByteArray): DeviceKey =
        P256RecoveryKeyDerivation.deriveDeviceKey(toEntropy(), salt)

    /** Deterministically derive a [RecordedRecovery.P256] commitment blinded under [salt]. */
    public suspend fun deriveRecordedRecovery(salt: ByteArray): RecordedRecovery.P256 =
        P256RecoveryKeyDerivation.deriveRecordedRecovery(toEntropy(), salt)

    override fun equals(other: Any?): Boolean =
        this === other || (other is RecoveryPhrase && words == other.words)

    override fun hashCode(): Int = words.hashCode()

    override fun toString(): String = "RecoveryPhrase(words=***)"

    public companion object {
        public const val WORD_COUNT: Int = 24
        public const val ENTROPY_BYTES: Int = 32
        private const val BITS_PER_WORD: Int = 11
        private const val CHECKSUM_BITS: Int = 8
        private const val TOTAL_BITS: Int = ENTROPY_BYTES * 8 + CHECKSUM_BITS

        /** Generate a new random 24-word [RecoveryPhrase] with 256 bits of entropy. */
        public suspend fun generate(): RecoveryPhrase {
            val entropy = CryptographyRandom.nextBytes(ENTROPY_BYTES)
            return fromEntropy(entropy)
        }

        /** Create a [RecoveryPhrase] from 32 bytes (256 bits) of entropy. */
        public suspend fun fromEntropy(entropy: ByteArray): RecoveryPhrase {
            require(entropy.size == ENTROPY_BYTES) {
                "Entropy must be $ENTROPY_BYTES bytes, got ${entropy.size}"
            }
            val hash = CryptographyProvider.Default.get(SHA256).hasher().hash(entropy)
            val checksumByte = hash[0]

            val bits = IntArray(TOTAL_BITS)
            for (byteIdx in 0 until ENTROPY_BYTES) {
                val b = entropy[byteIdx].toInt() and 0xFF
                for (bit in 0 until 8) {
                    bits[byteIdx * 8 + bit] = (b ushr (7 - bit)) and 1
                }
            }
            val cs = checksumByte.toInt() and 0xFF
            for (bit in 0 until CHECKSUM_BITS) {
                bits[ENTROPY_BYTES * 8 + bit] = (cs ushr (7 - bit)) and 1
            }

            val words =
                List(WORD_COUNT) { wordIdx ->
                    var index = 0
                    for (bit in 0 until BITS_PER_WORD) {
                        index = (index shl 1) or bits[wordIdx * BITS_PER_WORD + bit]
                    }
                    Bip39Wordlist.words[index]
                }
            return RecoveryPhrase(words)
        }

        /**
         * Parse and validate a space-separated 24-word recovery phrase.
         *
         * @throws RecoveryPhraseException if the word count, vocabulary, or checksum is invalid.
         */
        public suspend fun parse(phrase: String): RecoveryPhrase {
            val normalized = phrase.trim()
            val words =
                if (normalized.isEmpty()) emptyList()
                else normalized.split(Regex("\\s+")).map { it.lowercase() }
            return fromWords(words)
        }

        /**
         * Validate a list of 24 recovery phrase words.
         *
         * @throws RecoveryPhraseException if the word count, vocabulary, or checksum is invalid.
         */
        @Suppress("ThrowsCount")
        public suspend fun fromWords(words: List<String>): RecoveryPhrase {
            if (words.size != WORD_COUNT) {
                throw RecoveryPhraseException(
                    "Invalid recovery phrase word count: expected $WORD_COUNT words, got ${words.size}",
                )
            }

            val normalizedWords = words.map { it.trim().lowercase() }
            val unknownWords = normalizedWords.filter { it !in Bip39Wordlist.wordToIndex }
            if (unknownWords.isNotEmpty()) {
                throw RecoveryPhraseException(
                    "Unknown word(s) in recovery phrase: ${unknownWords.joinToString(", ")}",
                )
            }

            val candidate = RecoveryPhrase(normalizedWords)
            val entropy = candidate.toEntropy()
            val expectedHash = CryptographyProvider.Default.get(SHA256).hasher().hash(entropy)
            val expectedChecksum = expectedHash[0].toInt() and 0xFF

            val lastWordIndex = Bip39Wordlist.wordToIndex.getValue(normalizedWords.last())
            val actualChecksum = lastWordIndex and 0xFF
            if (actualChecksum != expectedChecksum) {
                throw RecoveryPhraseException("Invalid recovery phrase checksum")
            }

            return candidate
        }
    }
}
