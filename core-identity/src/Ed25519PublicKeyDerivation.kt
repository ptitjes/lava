package io.github.ptitjes.lava.core.identity

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.SHA512

/**
 * Pure-Kotlin RFC 8032 Ed25519 public key derivation from a 32-byte private key seed.
 *
 * Used because the default JDK cryptography provider does not support `PrivateKey.getPublicKey()`
 * for Ed25519 without BouncyCastle.
 */
@Suppress("TooManyFunctions")
internal object Ed25519PublicKeyDerivation {
    // Field prime p = 2^255 - 19 represented as 10 26/25-bit limbs (radix 2^25.5) or 16 16-bit
    // limbs.
    // Using 16-bit signed limbs (LongArray(16)) for simplicity and overflow-free arithmetic.
    private val D =
        longArrayOf(
            0x78a3,
            0x1359,
            0x4dca,
            0x75eb,
            0xd8ab,
            0x4141,
            0x0a4d,
            0x0070,
            0xe898,
            0x7779,
            0x4079,
            0x8cc7,
            0xfe73,
            0x2b6f,
            0x6cee,
            0x5203,
        )

    private val D2 =
        longArrayOf(
            0xf159,
            0x26b2,
            0x9b94,
            0xebd6,
            0xb156,
            0x8283,
            0x149a,
            0x00e0,
            0xd130,
            0xeef3,
            0x80f2,
            0x198e,
            0xfce7,
            0x56df,
            0xd9dc,
            0x2406,
        )

    // Base point B = (Bx, By)
    private val BX =
        longArrayOf(
            0xd51a,
            0x8f25,
            0x2d60,
            0xc956,
            0xa7b2,
            0x9525,
            0xc760,
            0x692c,
            0xdc5c,
            0xfdd6,
            0xe231,
            0xc0a4,
            0x53fe,
            0xcd6e,
            0x36d3,
            0x2169,
        )

    private val BY =
        longArrayOf(
            0x6658,
            0x6666,
            0x6666,
            0x6666,
            0x6666,
            0x6666,
            0x6666,
            0x6666,
            0x6666,
            0x6666,
            0x6666,
            0x6666,
            0x6666,
            0x6666,
            0x6666,
            0x6666,
        )

    private val ONE = LongArray(16).apply { this[0] = 1L }

    suspend fun derivePublicKey(seed: ByteArray): ByteArray {
        require(seed.size == 32) { "Ed25519 seed must be 32 bytes, got ${seed.size}" }
        val h = CryptographyProvider.Default.get(SHA512).hasher().hash(seed)
        val a = h.copyOfRange(0, 32)
        a[0] = (a[0].toInt() and 248).toByte()
        a[31] = (a[31].toInt() and 127).toByte()
        a[31] = (a[31].toInt() or 64).toByte()

        val p = scalarMultBase(a)
        return packPoint(p)
    }

    // Extended coordinates: (x, y, z, t) where X=x/z, Y=y/z, X*Y=t/z
    private class ExtPoint(
        val x: LongArray = LongArray(16),
        val y: LongArray = LongArray(16),
        val z: LongArray = LongArray(16),
        val t: LongArray = LongArray(16),
    )

    private fun scalarMultBase(scalar: ByteArray): ExtPoint {
        val r = ExtPoint(y = ONE.copyOf(), z = ONE.copyOf())
        val base = ExtPoint(x = BX.copyOf(), y = BY.copyOf(), z = ONE.copyOf(), t = mul(BX, BY))

        // Double-and-add from MSB (bit 255) down to bit 0
        for (i in 255 downTo 0) {
            pointDouble(r)
            val bit = (scalar[i ushr 3].toInt() ushr (i and 7)) and 1
            if (bit == 1) {
                pointAdd(r, base)
            }
        }
        return r
    }

    private fun pointDouble(p: ExtPoint) {
        val a = sqr(p.x)
        val b = sqr(p.y)
        val c = sqr(p.z).also { addAssign(it, it) }
        val d = sub(LongArray(16), a) // -a (since a_curve = -1)
        val e = sub(sqr(add(p.x, p.y)), add(a, b))
        val g = add(d, b)
        val f = sub(g, c)
        val h = sub(d, b)

        mul(e, f).copyInto(p.x)
        mul(g, h).copyInto(p.y)
        mul(f, g).copyInto(p.z)
        mul(e, h).copyInto(p.t)
    }

    private fun pointAdd(p: ExtPoint, q: ExtPoint) {
        val a = mul(sub(p.y, p.x), sub(q.y, q.x))
        val b = mul(add(p.y, p.x), add(q.y, q.x))
        val c = mul(mul(p.t, q.t), D2)
        val d = mul(p.z, q.z).also { addAssign(it, it) }
        val e = sub(b, a)
        val f = sub(d, c)
        val g = add(d, c)
        val h = add(b, a)

        mul(e, f).copyInto(p.x)
        mul(g, h).copyInto(p.y)
        mul(f, g).copyInto(p.z)
        mul(e, h).copyInto(p.t)
    }

    private fun packPoint(p: ExtPoint): ByteArray {
        val zi = inv(p.z)
        val x = mul(p.x, zi)
        val y = mul(p.y, zi)
        val out = pack25519(y)
        val xBytes = pack25519(x)
        out[31] = (out[31].toInt() xor ((xBytes[0].toInt() and 1) shl 7)).toByte()
        return out
    }

    private fun add(a: LongArray, b: LongArray): LongArray = LongArray(16) { a[it] + b[it] }

    private fun addAssign(a: LongArray, b: LongArray) {
        for (i in 0 until 16) a[i] += b[i]
    }

    private fun sub(a: LongArray, b: LongArray): LongArray = LongArray(16) { a[it] - b[it] }

    private fun sqr(a: LongArray): LongArray = mul(a, a)

    private fun mul(a: LongArray, b: LongArray): LongArray {
        val t = LongArray(31)
        for (i in 0 until 16) {
            for (j in 0 until 16) {
                t[i + j] += a[i] * b[j]
            }
        }
        for (i in 0 until 15) {
            t[i] += 38L * t[i + 16]
        }
        val out = LongArray(16) { t[it] }
        car25519(out)
        car25519(out)
        return out
    }

    private fun car25519(o: LongArray) {
        for (i in 0 until 16) {
            o[i] += 1L shl 16
            val c = o[i] shr 16
            o[(i + 1) * (if (i < 15) 1 else 0)] += c - 1 + 37L * (c - 1) * (if (i == 15) 1 else 0)
            o[i] -= c shl 16
        }
    }

    private fun inv(z: LongArray): LongArray {
        var c = z.copyOf()
        for (a in 253 downTo 0) {
            c = sqr(c)
            if (a != 2 && a != 4) {
                c = mul(c, z)
            }
        }
        return c
    }

    private fun pack25519(n: LongArray): ByteArray {
        val t = n.copyOf()
        car25519(t)
        car25519(t)
        car25519(t)
        val m = LongArray(16)
        for (j in 0 until 2) {
            m[0] = t[0] - 0xffed
            for (i in 1 until 15) {
                m[i] = t[i] - 0xffff - ((m[i - 1] shr 16) and 1)
                m[i - 1] = m[i - 1] and 0xffff
            }
            m[15] = t[15] - 0x7fff - ((m[14] shr 16) and 1)
            val b = (m[15] shr 16) and 1
            m[14] = m[14] and 0xffff
            sel25519(t, m, b)
        }
        val out = ByteArray(32)
        for (i in 0 until 16) {
            out[2 * i] = (t[i] and 0xff).toByte()
            out[2 * i + 1] = (t[i] shr 8).toByte()
        }
        return out
    }

    private fun sel25519(p: LongArray, q: LongArray, b: Long) {
        val c = b - 1
        for (i in 0 until 16) {
            val t = c and (p[i] xor q[i])
            p[i] = p[i] xor t
            q[i] = q[i] xor t
        }
    }
}
