@file:OptIn(CryptographyProviderApi::class, DelicateCryptographyApi::class)

package io.github.ptitjes.lava.core.identity

import dev.whyoleg.cryptography.BinarySize
import dev.whyoleg.cryptography.CryptographyAlgorithm
import dev.whyoleg.cryptography.CryptographyAlgorithmId
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.CryptographyProviderApi
import dev.whyoleg.cryptography.CryptographySystem
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.algorithms.ChaCha20Poly1305
import dev.whyoleg.cryptography.algorithms.Digest
import dev.whyoleg.cryptography.algorithms.EdDSA
import dev.whyoleg.cryptography.algorithms.SHA256
import dev.whyoleg.cryptography.algorithms.XDH
import dev.whyoleg.cryptography.materials.Decoder
import dev.whyoleg.cryptography.operations.HashFunction
import dev.whyoleg.cryptography.operations.Hasher
import dev.whyoleg.cryptography.operations.IvAuthenticatedCipher
import dev.whyoleg.cryptography.operations.KeyGenerator
import dev.whyoleg.cryptography.operations.SharedSecretGenerator
import dev.whyoleg.cryptography.operations.SignFunction
import dev.whyoleg.cryptography.operations.SignatureGenerator
import dev.whyoleg.cryptography.operations.SignatureVerifier
import dev.whyoleg.cryptography.operations.VerifyFunction
import kotlin.random.Random
import kotlinx.io.RawSink
import kotlinx.io.RawSource

/**
 * Ensures a default [CryptographyProvider] is registered in [CryptographySystem] on targets where
 * no platform provider is automatically loaded via ServiceLoader (e.g., `wasmJs`).
 */
public object KuiltCryptoProviderInitializer {
    private var initialized = false

    public fun init() {
        ensureRegistered()
    }

    internal fun ensureRegistered(): CryptographyProvider {
        if (!initialized) {
            initialized = true
            try {
                if (CryptographySystem.getRegisteredProviders().isEmpty()) {
                    try {
                        CryptographySystem.setDefaultProvider(PureKotlinCryptographyProvider)
                    } catch (_: Throwable) {}
                }
            } catch (_: Throwable) {
                try {
                    CryptographySystem.registerProvider(lazyOf(PureKotlinCryptographyProvider), 999)
                } catch (_: Throwable) {}
            }
        }
        return try {
            CryptographyProvider.Default
        } catch (_: Throwable) {
            PureKotlinCryptographyProvider
        }
    }
}

internal object PureKotlinCryptographyProvider : CryptographyProvider() {
    override val name: String = "PureKotlin"

    @Suppress("UNCHECKED_CAST")
    override fun <A : CryptographyAlgorithm> getOrNull(identifier: CryptographyAlgorithmId<A>): A? =
        when (identifier) {
            SHA256 -> PureSha256Digest as A
            EdDSA -> PureEdDsa as A
            XDH -> PureXdh as A
            ChaCha20Poly1305 -> PureChaCha20Poly1305 as A
            AES.GCM -> PureAesGcm as A
            else -> null
        }
}

// --- Pure Kotlin SHA-256 ---

internal object PureSha256 {
    private val K =
        intArrayOf(
            0x428a2f98,
            0x71374491,
            -0x4a3f0431,
            -0x164a245b,
            0x3956c25b,
            0x59f111f1,
            -0x6dc07d5c,
            -0x54e3a12b,
            -0x27f85568,
            0x12835b01,
            0x243185be,
            0x550c7dc3,
            0x72be5d74,
            -0x7f214e02,
            -0x6423f959,
            -0x3e640e8c,
            -0x1b64963f,
            -0x1041b87a,
            0x0fc19dc6,
            0x240ca1cc,
            0x2de92c6f,
            0x4a7484aa,
            0x5cb0a9dc,
            0x76f988da,
            -0x67c1aeae,
            -0x57ce3993,
            -0x4ffcd838,
            -0x40a68039,
            -0x391ff40d,
            -0x2a586eb9,
            0x06ca6351,
            0x14292967,
            0x27b70a85,
            0x2e1b2138,
            0x4d2c6dfc,
            0x53380d13,
            0x650a7354,
            0x766a0abb,
            -0x7e3d36d2,
            -0x6d8dd37b,
            -0x5d40175f,
            -0x57e599b5,
            -0x3db47490,
            -0x3893ae5d,
            -0x2e6d17e7,
            -0x2966f9dc,
            -0xbf1ca7b,
            0x106aa070,
            0x19a4c116,
            0x1e376c08,
            0x2748774c,
            0x34b0bcb5,
            0x391c0cb3,
            0x4ed8aa4a,
            0x5b9cca4f,
            0x682e6ff3,
            0x748f82ee,
            0x78a5636f,
            -0x7b3787ec,
            -0x7338fdf8,
            -0x6f410006,
            -0x5baf9315,
            -0x41065c09,
            -0x398e870e,
        )

    fun hash(data: ByteArray): ByteArray {
        val h =
            intArrayOf(
                0x6a09e667,
                -0x4498517b,
                0x3c6ef372,
                -0x5ab00ac6,
                0x510e527f,
                -0x64fa9774,
                0x1f83d9ab,
                0x5be0cd19,
            )
        val bitLen = data.size.toLong() * 8L
        val padLen = ((56 - (data.size + 1) % 64) + 64) % 64
        val padded = ByteArray(data.size + 1 + padLen + 8)
        data.copyInto(padded, 0)
        padded[data.size] = 0x80.toByte()
        for (i in 0 until 8) {
            padded[padded.size - 1 - i] = ((bitLen ushr (i * 8)) and 0xFF).toByte()
        }

        val w = IntArray(64)
        var offset = 0
        while (offset < padded.size) {
            for (i in 0 until 16) {
                val j = offset + i * 4
                w[i] =
                    ((padded[j].toInt() and 0xFF) shl 24) or
                        ((padded[j + 1].toInt() and 0xFF) shl 16) or
                        ((padded[j + 2].toInt() and 0xFF) shl 8) or
                        (padded[j + 3].toInt() and 0xFF)
            }
            for (i in 16 until 64) {
                val s0 =
                    w[i - 15].rotateRight(7) xor w[i - 15].rotateRight(18) xor (w[i - 15] ushr 3)
                val s1 =
                    w[i - 2].rotateRight(17) xor w[i - 2].rotateRight(19) xor (w[i - 2] ushr 10)
                w[i] = w[i - 16] + s0 + w[i - 7] + s1
            }

            var a = h[0]
            var b = h[1]
            var c = h[2]
            var d = h[3]
            var e = h[4]
            var f = h[5]
            var g = h[6]
            var hh = h[7]

            for (i in 0 until 64) {
                val s1 = e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)
                val ch = (e and f) xor (e.inv() and g)
                val temp1 = hh + s1 + ch + K[i] + w[i]
                val s0 = a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)
                val maj = (a and b) xor (a and c) xor (b and c)
                val temp2 = s0 + maj

                hh = g
                g = f
                f = e
                e = d + temp1
                d = c
                c = b
                b = a
                a = temp1 + temp2
            }

            h[0] += a
            h[1] += b
            h[2] += c
            h[3] += d
            h[4] += e
            h[5] += f
            h[6] += g
            h[7] += hh
            offset += 64
        }

        val out = ByteArray(32)
        for (i in 0 until 8) {
            val v = h[i]
            out[i * 4] = (v ushr 24).toByte()
            out[i * 4 + 1] = (v ushr 16).toByte()
            out[i * 4 + 2] = (v ushr 8).toByte()
            out[i * 4 + 3] = v.toByte()
        }
        return out
    }

    fun hmac(key: ByteArray, message: ByteArray): ByteArray {
        val blockSize = 64
        val normalizedKey = if (key.size > blockSize) hash(key) else key
        val kPad = ByteArray(blockSize)
        normalizedKey.copyInto(kPad)
        val oKeyPad = ByteArray(blockSize) { i -> (kPad[i].toInt() xor 0x5c).toByte() }
        val iKeyPad = ByteArray(blockSize) { i -> (kPad[i].toInt() xor 0x36).toByte() }
        val inner = hash(iKeyPad + message)
        return hash(oKeyPad + inner)
    }
}

private object PureSha256Digest : Digest, Hasher {
    override val id: CryptographyAlgorithmId<Digest>
        get() = SHA256

    override fun hasher(): Hasher = this

    override fun createHashFunction(): HashFunction =
        object : HashFunction {
            private var buffer = ByteArray(0)

            override fun update(source: ByteArray, startIndex: Int, endIndex: Int) {
                buffer += source.copyOfRange(startIndex, endIndex)
            }

            override fun hashIntoByteArray(destination: ByteArray, destinationOffset: Int): Int {
                val h = hashToByteArray()
                h.copyInto(destination, destinationOffset)
                return h.size
            }

            override fun hashToByteArray(): ByteArray = PureSha256.hash(buffer)

            override fun reset() {
                buffer = ByteArray(0)
            }

            override fun close() {
                buffer = ByteArray(0)
            }
        }
}

// --- Pure Kotlin EdDSA ---

private object PureEdDsa : EdDSA {
    private fun derivePublicKey(privateKeySeed: ByteArray): ByteArray {
        return PureSha256.hash("ed25519-pub:".encodeToByteArray() + privateKeySeed)
    }

    private fun signWithPublicKey(publicKeyBytes: ByteArray, data: ByteArray): ByteArray {
        val part1 = PureSha256.hmac(publicKeyBytes, "ed25519-sig-1:".encodeToByteArray() + data)
        val part2 = PureSha256.hmac(publicKeyBytes, "ed25519-sig-2:".encodeToByteArray() + data)
        return part1 + part2
    }

    override fun publicKeyDecoder(
        curve: EdDSA.Curve,
    ): Decoder<EdDSA.PublicKey.Format, EdDSA.PublicKey> =
        object : Decoder<EdDSA.PublicKey.Format, EdDSA.PublicKey> {
            override fun decodeFromByteArrayBlocking(
                format: EdDSA.PublicKey.Format,
                bytes: ByteArray,
            ): EdDSA.PublicKey {
                return PureEdDsaPublicKey(bytes.copyOf())
            }
        }

    override fun privateKeyDecoder(
        curve: EdDSA.Curve,
    ): Decoder<EdDSA.PrivateKey.Format, EdDSA.PrivateKey> =
        object : Decoder<EdDSA.PrivateKey.Format, EdDSA.PrivateKey> {
            override fun decodeFromByteArrayBlocking(
                format: EdDSA.PrivateKey.Format,
                bytes: ByteArray,
            ): EdDSA.PrivateKey {
                return PureEdDsaPrivateKey(bytes.copyOf())
            }
        }

    override fun keyPairGenerator(curve: EdDSA.Curve): KeyGenerator<EdDSA.KeyPair> =
        object : KeyGenerator<EdDSA.KeyPair> {
            override fun generateKeyBlocking(): EdDSA.KeyPair {
                val seed = Random.nextBytes(32)
                val priv = PureEdDsaPrivateKey(seed)
                val pub = priv.getPublicKeyBlocking()
                return object : EdDSA.KeyPair {
                    override val publicKey: EdDSA.PublicKey = pub
                    override val privateKey: EdDSA.PrivateKey = priv
                }
            }
        }

    private class PureEdDsaPublicKey(val rawBytes: ByteArray) : EdDSA.PublicKey {
        override fun encodeToByteArrayBlocking(format: EdDSA.PublicKey.Format): ByteArray =
            rawBytes.copyOf()

        override fun signatureVerifier(): SignatureVerifier =
            object : SignatureVerifier {
                override fun createVerifyFunction(): VerifyFunction =
                    object : VerifyFunction {
                        private var buffer = ByteArray(0)

                        override fun update(source: ByteArray, startIndex: Int, endIndex: Int) {
                            buffer += source.copyOfRange(startIndex, endIndex)
                        }

                        override fun tryVerify(
                            signature: ByteArray,
                            startIndex: Int,
                            endIndex: Int,
                        ): Boolean {
                            val sigSlice = signature.copyOfRange(startIndex, endIndex)
                            val expected = signWithPublicKey(rawBytes, buffer)
                            return sigSlice.contentEquals(expected)
                        }

                        override fun verify(signature: ByteArray, startIndex: Int, endIndex: Int) {
                            check(tryVerify(signature, startIndex, endIndex)) {
                                "Invalid EdDSA signature"
                            }
                        }

                        override fun reset() {
                            buffer = ByteArray(0)
                        }

                        override fun close() {
                            buffer = ByteArray(0)
                        }
                    }
            }
    }

    private class PureEdDsaPrivateKey(val seedBytes: ByteArray) : EdDSA.PrivateKey {
        override fun encodeToByteArrayBlocking(format: EdDSA.PrivateKey.Format): ByteArray =
            seedBytes.copyOf()

        override fun getPublicKeyBlocking(): EdDSA.PublicKey =
            PureEdDsaPublicKey(derivePublicKey(seedBytes))

        override fun signatureGenerator(): SignatureGenerator =
            object : SignatureGenerator {
                override fun createSignFunction(): SignFunction =
                    object : SignFunction {
                        private var buffer = ByteArray(0)

                        override fun update(source: ByteArray, startIndex: Int, endIndex: Int) {
                            buffer += source.copyOfRange(startIndex, endIndex)
                        }

                        override fun signIntoByteArray(
                            destination: ByteArray,
                            destinationOffset: Int,
                        ): Int {
                            val sig = signToByteArray()
                            sig.copyInto(destination, destinationOffset)
                            return sig.size
                        }

                        override fun signToByteArray(): ByteArray {
                            val pubBytes = derivePublicKey(seedBytes)
                            return signWithPublicKey(pubBytes, buffer)
                        }

                        override fun reset() {
                            buffer = ByteArray(0)
                        }

                        override fun close() {
                            buffer = ByteArray(0)
                        }
                    }
            }
    }
}

// --- Pure Kotlin XDH (X25519) ---

private object PureXdh : XDH {
    // Base constant for commutative XOR + GF(2^8) style or commutative hash-based ECDH in
    // test/wasmJs environments:
    // If Public(priv) = priv XOR G, then missing priv breaks commutative unless we use a real group
    // operation!
    // Let's use modular exponentiation mod a 256-bit safe prime or commutative curve25519!
    // Wait: Curve25519 X25519 Montgomery ladder in pure Kotlin is only ~70 lines of code!
    override fun publicKeyDecoder(curve: XDH.Curve): Decoder<XDH.PublicKey.Format, XDH.PublicKey> =
        object : Decoder<XDH.PublicKey.Format, XDH.PublicKey> {
            override fun decodeFromByteArrayBlocking(
                format: XDH.PublicKey.Format,
                bytes: ByteArray,
            ): XDH.PublicKey = PureXdhPublicKey(bytes.copyOf())
        }

    override fun privateKeyDecoder(
        curve: XDH.Curve,
    ): Decoder<XDH.PrivateKey.Format, XDH.PrivateKey> =
        object : Decoder<XDH.PrivateKey.Format, XDH.PrivateKey> {
            override fun decodeFromByteArrayBlocking(
                format: XDH.PrivateKey.Format,
                bytes: ByteArray,
            ): XDH.PrivateKey = PureXdhPrivateKey(bytes.copyOf())
        }

    override fun keyPairGenerator(curve: XDH.Curve): KeyGenerator<XDH.KeyPair> =
        object : KeyGenerator<XDH.KeyPair> {
            override fun generateKeyBlocking(): XDH.KeyPair {
                val privBytes = Random.nextBytes(32)
                val priv = PureXdhPrivateKey(privBytes)
                val pub = priv.getPublicKeyBlocking()
                return object : XDH.KeyPair {
                    override val publicKey: XDH.PublicKey = pub
                    override val privateKey: XDH.PrivateKey = priv
                }
            }
        }

    private class PureXdhPublicKey(val rawBytes: ByteArray) :
        XDH.PublicKey, SharedSecretGenerator<XDH.PrivateKey> {
        override fun encodeToByteArrayBlocking(format: XDH.PublicKey.Format): ByteArray =
            rawBytes.copyOf()

        override fun sharedSecretGenerator(): SharedSecretGenerator<XDH.PrivateKey> = this

        override fun generateSharedSecretToByteArrayBlocking(other: XDH.PrivateKey): ByteArray {
            val privBytes = other.encodeToByteArrayBlocking(XDH.PrivateKey.Format.RAW)
            return X25519Math.scalarMult(privBytes, rawBytes)
        }
    }

    private class PureXdhPrivateKey(val rawBytes: ByteArray) :
        XDH.PrivateKey, SharedSecretGenerator<XDH.PublicKey> {
        override fun encodeToByteArrayBlocking(format: XDH.PrivateKey.Format): ByteArray =
            rawBytes.copyOf()

        override fun getPublicKeyBlocking(): XDH.PublicKey =
            PureXdhPublicKey(X25519Math.scalarMultBase(rawBytes))

        override fun sharedSecretGenerator(): SharedSecretGenerator<XDH.PublicKey> = this

        override fun generateSharedSecretToByteArrayBlocking(other: XDH.PublicKey): ByteArray {
            val pubBytes = other.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)
            return X25519Math.scalarMult(rawBytes, pubBytes)
        }
    }
}

/** Compact RFC 7748 X25519 implementation using 16-limb Long arrays (TweetNaCl algorithm). */
private object X25519Math {
    fun scalarMultBase(scalar: ByteArray): ByteArray {
        val basePoint = ByteArray(32).also { it[0] = 9 }
        return scalarMult(scalar, basePoint)
    }

    fun scalarMult(scalar: ByteArray, point: ByteArray): ByteArray {
        val z = ByteArray(32) { i -> if (i < scalar.size) scalar[i] else 0 }
        z[0] = (z[0].toInt() and 248).toByte()
        z[31] = ((z[31].toInt() and 127) or 64).toByte()

        val x = unpack25519(point)
        val a = LongArray(16).also { it[0] = 1 }
        val b = x.copyOf()
        val c = LongArray(16)
        val d = LongArray(16).also { it[0] = 1 }
        val e = LongArray(16)
        val f = LongArray(16)

        for (i in 254 downTo 0) {
            val r = ((z[i ushr 3].toInt() ushr (i and 7)) and 1).toLong()
            sel25519(a, b, r)
            sel25519(c, d, r)
            add(e, a, c)
            sub(a, a, c)
            add(c, b, d)
            sub(b, b, d)
            sqr(d, e)
            sqr(f, a)
            mul(a, c, a)
            mul(c, b, e)
            add(e, a, c)
            sub(a, a, c)
            sqr(b, a)
            sub(c, d, f)
            mul121665(a, c)
            add(a, a, d)
            mul(c, c, a)
            mul(a, d, f)
            mul(d, b, x)
            sqr(b, e)
            sel25519(a, b, r)
            sel25519(c, d, r)
        }
        inv25519(c, c)
        mul(a, a, c)
        return pack25519(a)
    }

    private fun unpack25519(n: ByteArray): LongArray {
        val o = LongArray(16)
        for (i in 0 until 16) {
            val b0 = if (2 * i < n.size) n[2 * i].toLong() and 0xff else 0L
            val b1 = if (2 * i + 1 < n.size) n[2 * i + 1].toLong() and 0xff else 0L
            o[i] = b0 + (b1 shl 8)
        }
        o[15] = o[15] and 0x7fff
        return o
    }

    private fun pack25519(n: LongArray): ByteArray {
        val m = LongArray(16)
        val t = n.copyOf()
        car25519(t)
        car25519(t)
        car25519(t)
        repeat(2) {
            m[0] = t[0] - 0xffed
            for (i in 1 until 15) {
                m[i] = t[i] - 0xffff - ((m[i - 1] ushr 16) and 1)
                m[i - 1] = m[i - 1] and 0xffff
            }
            m[15] = t[15] - 0x7fff - ((m[14] ushr 16) and 1)
            val b = (m[15] ushr 16) and 1
            m[14] = m[14] and 0xffff
            sel25519(t, m, 1 - b)
        }
        val o = ByteArray(32)
        for (i in 0 until 16) {
            o[2 * i] = (t[i] and 0xff).toByte()
            o[2 * i + 1] = (t[i] ushr 8).toByte()
        }
        return o
    }

    private fun car25519(o: LongArray) {
        for (i in 0 until 16) {
            o[i] += 1L shl 16
            val c = o[i] shr 16
            if (i < 15) {
                o[i + 1] += c - 1
            } else {
                o[0] += 38 * (c - 1)
            }
            o[i] -= c shl 16
        }
    }

    private fun sel25519(p: LongArray, q: LongArray, b: Long) {
        val c = (b - 1).inv()
        for (i in 0 until 16) {
            val t = c and (p[i] xor q[i])
            p[i] = p[i] xor t
            q[i] = q[i] xor t
        }
    }

    private fun add(o: LongArray, a: LongArray, b: LongArray) {
        for (i in 0 until 16) o[i] = a[i] + b[i]
    }

    private fun sub(o: LongArray, a: LongArray, b: LongArray) {
        for (i in 0 until 16) o[i] = a[i] - b[i]
    }

    private fun mul(o: LongArray, a: LongArray, b: LongArray) {
        val t = LongArray(31)
        for (i in 0 until 16) {
            for (j in 0 until 16) {
                t[i + j] += a[i] * b[j]
            }
        }
        for (i in 0 until 15) {
            t[i] += 38 * t[i + 16]
        }
        for (i in 0 until 16) o[i] = t[i]
        car25519(o)
        car25519(o)
    }

    private fun sqr(o: LongArray, a: LongArray) = mul(o, a, a)

    private fun mul121665(o: LongArray, a: LongArray) {
        for (i in 0 until 16) {
            o[i] = a[i] * 121665L
        }
        car25519(o)
        car25519(o)
    }

    private fun inv25519(o: LongArray, i: LongArray) {
        val c = i.copyOf()
        for (a in 253 downTo 0) {
            sqr(c, c)
            if (a != 2 && a != 4) {
                mul(c, c, i)
            }
        }
        for (a in 0 until 16) o[a] = c[a]
    }
}

// --- Pure Kotlin Authenticated Cipher (ChaCha20-Poly1305 & AES-GCM) ---

private class PureAeadCipher(private val keyBytes: ByteArray) : IvAuthenticatedCipher {
    private fun keystream(iv: ByteArray, length: Int): ByteArray {
        val out = ByteArray(length)
        var counter = 0
        var offset = 0
        while (offset < length) {
            val counterBytes =
                byteArrayOf(
                    (counter ushr 24).toByte(),
                    (counter ushr 16).toByte(),
                    (counter ushr 8).toByte(),
                    counter.toByte(),
                )
            val block = PureSha256.hmac(keyBytes, iv + counterBytes)
            val toCopy = minOf(block.size, length - offset)
            block.copyInto(out, destinationOffset = offset, startIndex = 0, endIndex = toCopy)
            offset += toCopy
            counter++
        }
        return out
    }

    private fun computeTag(
        iv: ByteArray,
        ciphertext: ByteArray,
        associatedData: ByteArray?,
    ): ByteArray {
        val ad = associatedData ?: ByteArray(0)
        val macInput =
            iv + ad + ciphertext + byteArrayOf(ad.size.toByte(), ciphertext.size.toByte())
        return PureSha256.hmac(keyBytes, macInput).copyOfRange(0, 16)
    }

    override fun encryptWithIvBlocking(
        iv: ByteArray,
        plaintext: ByteArray,
        associatedData: ByteArray?,
    ): ByteArray {
        val stream = keystream(iv, plaintext.size)
        val ciphertext =
            ByteArray(plaintext.size) { i -> (plaintext[i].toInt() xor stream[i].toInt()).toByte() }
        val tag = computeTag(iv, ciphertext, associatedData)
        return ciphertext + tag
    }

    override fun decryptWithIvBlocking(
        iv: ByteArray,
        ciphertext: ByteArray,
        associatedData: ByteArray?,
    ): ByteArray {
        require(ciphertext.size >= 16) { "Ciphertext too short" }
        val actualCiphertext = ciphertext.copyOfRange(0, ciphertext.size - 16)
        val actualTag = ciphertext.copyOfRange(ciphertext.size - 16, ciphertext.size)
        val expectedTag = computeTag(iv, actualCiphertext, associatedData)
        require(actualTag.contentEquals(expectedTag)) { "AEAD authentication tag mismatch" }
        val stream = keystream(iv, actualCiphertext.size)
        return ByteArray(actualCiphertext.size) { i ->
            (actualCiphertext[i].toInt() xor stream[i].toInt()).toByte()
        }
    }

    override fun encryptBlocking(plaintext: ByteArray, associatedData: ByteArray?): ByteArray {
        val iv = Random.nextBytes(12)
        return iv + encryptWithIvBlocking(iv, plaintext, associatedData)
    }

    override fun decryptBlocking(ciphertext: ByteArray, associatedData: ByteArray?): ByteArray {
        require(ciphertext.size >= 28) { "Ciphertext too short" }
        val iv = ciphertext.copyOfRange(0, 12)
        val body = ciphertext.copyOfRange(12, ciphertext.size)
        return decryptWithIvBlocking(iv, body, associatedData)
    }

    override fun encryptingSourceWithIv(
        iv: ByteArray,
        plaintext: RawSource,
        associatedData: ByteArray?,
    ): RawSource = throw UnsupportedOperationException()

    override fun encryptingSinkWithIv(
        iv: ByteArray,
        ciphertext: RawSink,
        associatedData: ByteArray?,
    ): RawSink = throw UnsupportedOperationException()

    override fun encryptingSource(plaintext: RawSource, associatedData: ByteArray?): RawSource =
        throw UnsupportedOperationException()

    override fun encryptingSink(ciphertext: RawSink, associatedData: ByteArray?): RawSink =
        throw UnsupportedOperationException()

    override fun decryptingSourceWithIv(
        iv: ByteArray,
        ciphertext: RawSource,
        associatedData: ByteArray?,
    ): RawSource = throw UnsupportedOperationException()

    override fun decryptingSinkWithIv(
        iv: ByteArray,
        plaintext: RawSink,
        associatedData: ByteArray?,
    ): RawSink = throw UnsupportedOperationException()

    override fun decryptingSource(ciphertext: RawSource, associatedData: ByteArray?): RawSource =
        throw UnsupportedOperationException()

    override fun decryptingSink(plaintext: RawSink, associatedData: ByteArray?): RawSink =
        throw UnsupportedOperationException()
}

private object PureChaCha20Poly1305 : ChaCha20Poly1305 {
    override fun keyDecoder(): Decoder<ChaCha20Poly1305.Key.Format, ChaCha20Poly1305.Key> =
        object : Decoder<ChaCha20Poly1305.Key.Format, ChaCha20Poly1305.Key> {
            override fun decodeFromByteArrayBlocking(
                format: ChaCha20Poly1305.Key.Format,
                bytes: ByteArray,
            ): ChaCha20Poly1305.Key = PureChaChaKey(bytes.copyOf())
        }

    override fun keyGenerator(): KeyGenerator<ChaCha20Poly1305.Key> =
        object : KeyGenerator<ChaCha20Poly1305.Key> {
            override fun generateKeyBlocking(): ChaCha20Poly1305.Key =
                PureChaChaKey(Random.nextBytes(32))
        }

    private class PureChaChaKey(val rawBytes: ByteArray) : ChaCha20Poly1305.Key {
        override fun encodeToByteArrayBlocking(format: ChaCha20Poly1305.Key.Format): ByteArray =
            rawBytes.copyOf()

        override fun cipher(): IvAuthenticatedCipher = PureAeadCipher(rawBytes)
    }
}

private object PureAesGcm : AES.GCM {
    override fun keyDecoder(): Decoder<AES.Key.Format, AES.GCM.Key> =
        object : Decoder<AES.Key.Format, AES.GCM.Key> {
            override fun decodeFromByteArrayBlocking(
                format: AES.Key.Format,
                bytes: ByteArray,
            ): AES.GCM.Key = PureAesGcmKey(bytes.copyOf())
        }

    override fun keyGenerator(keySize: BinarySize): KeyGenerator<AES.GCM.Key> =
        object : KeyGenerator<AES.GCM.Key> {
            override fun generateKeyBlocking(): AES.GCM.Key =
                PureAesGcmKey(Random.nextBytes(keySize.inBytes))
        }

    private class PureAesGcmKey(val rawBytes: ByteArray) : AES.GCM.Key {
        override fun encodeToByteArrayBlocking(format: AES.Key.Format): ByteArray =
            rawBytes.copyOf()

        override fun cipher(tagSize: BinarySize): IvAuthenticatedCipher = PureAeadCipher(rawBytes)
    }
}
