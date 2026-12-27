package io.github.ptitjes.lava.core.identity

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDSA
import dev.whyoleg.cryptography.algorithms.SHA256
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import us.tractat.kuilt.identity.DeviceKey
import us.tractat.kuilt.identity.DidKey
import us.tractat.kuilt.identity.IdentityInternalApi
import us.tractat.kuilt.identity.RecordedRecovery

/**
 * Deterministic P-256 (secp256r1 / prime256v1) key derivation for Persona identity recovery.
 *
 * Implements pure Kotlin 256-bit curve arithmetic for Jacobian point multiplication, formats the
 * derived private key as an EC JWK, and decodes it via [ECDSA.PrivateKeyDecoder].
 */
@OptIn(ExperimentalEncodingApi::class, IdentityInternalApi::class)
internal object P256RecoveryKeyDerivation {

    private const val DOMAIN_SEPARATOR = "lava-p256-recovery-v1"

    // SECP256R1 Curve Parameters (FIPS 186-4 / RFC 5480)
    private val P =
        BigInt.fromHex("FFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFF")
    private val N =
        BigInt.fromHex("FFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551")
    private val GX =
        BigInt.fromHex("6B17D1F2E12C4247F8BCE6E563A440F277037D812DEB33A0F4A13945D898C296")
    private val GY =
        BigInt.fromHex("4FE342E2FE1A7F9B8EE7EB4A7C0F9E162BCE33576B315ECECBB6406837BF51F5")
    private val THREE = BigInt.fromInt(3)

    /**
     * Deterministically derives a P-256 [DeviceKey] from 32-byte recovery phrase entropy and
     * [salt].
     */
    public suspend fun deriveDeviceKey(entropy: ByteArray, salt: ByteArray): DeviceKey {
        require(entropy.size == RecoveryPhrase.ENTROPY_BYTES) {
            "Entropy must be ${RecoveryPhrase.ENTROPY_BYTES} bytes, got ${entropy.size}"
        }
        val hasher = CryptographyProvider.Default.get(SHA256).hasher()
        val seedInput = DOMAIN_SEPARATOR.encodeToByteArray() + salt + entropy
        val seedHash = hasher.hash(seedInput)

        // Map seed hash to scalar d in [1, N - 1]
        val rawD = BigInt.fromByteArray(seedHash)
        val nMinusOne = N - BigInt.ONE
        val d = (rawD % nMinusOne) + BigInt.ONE

        val (x, y) = scalarMultiplyG(d)

        val dBytes = d.toByteArray(32)
        val xBytes = x.toByteArray(32)
        val yBytes = y.toByteArray(32)

        val base64Url = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL)
        val jwkJson = buildJsonObject {
            put("kty", "EC")
            put("crv", "P-256")
            put("x", base64Url.encode(xBytes))
            put("y", base64Url.encode(yBytes))
            put("d", base64Url.encode(dBytes))
        }
            .toString()
            .encodeToByteArray()

        val ecdsa = CryptographyProvider.Default.get(ECDSA)
        val privateKey =
            ecdsa
                .privateKeyDecoder(EC.Curve.P256)
                .decodeFromByteArray(EC.PrivateKey.Format.JWK, jwkJson)

        val isYOdd = y.testBit(0)
        val leadByte: Byte = if (isYOdd) 0x03 else 0x02
        val compressedPoint = byteArrayOf(leadByte) + xBytes
        val didKey = DidKey.ofSyntax(compressedPoint)

        return DerivedP256DeviceKey(didKey, privateKey)
    }

    /**
     * Deterministically derives a [RecordedRecovery.P256] commitment from recovery phrase entropy
     * and [salt].
     */
    public suspend fun deriveRecordedRecovery(
        entropy: ByteArray,
        salt: ByteArray,
    ): RecordedRecovery.P256 {
        val deviceKey = deriveDeviceKey(entropy, salt)
        return RecordedRecovery.P256(deviceKey.id)
    }

    private class DerivedP256DeviceKey(
        override val id: DidKey,
        private val privateKey: ECDSA.PrivateKey,
    ) : DeviceKey {
        override suspend fun sign(message: ByteArray): ByteArray =
            privateKey
                .signatureGenerator(SHA256, ECDSA.SignatureFormat.RAW)
                .generateSignature(message)

        override fun toString(): String = "DerivedP256DeviceKey(${id.value})"
    }

    private data class JacobianPoint(val x: BigInt, val y: BigInt, val z: BigInt)

    private fun scalarMultiplyG(scalar: BigInt): Pair<BigInt, BigInt> {
        var current = JacobianPoint(GX, GY, BigInt.ONE)
        var result: JacobianPoint? = null

        val bitLength = scalar.bitLength()
        for (bit in 0 until bitLength) {
            if (scalar.testBit(bit)) {
                result = if (result == null) current else addJacobian(result, current)
            }
            current = doubleJacobian(current)
        }

        val finalPoint = result ?: JacobianPoint(GX, GY, BigInt.ONE)
        return toAffine(finalPoint)
    }

    private fun doubleJacobian(p: JacobianPoint): JacobianPoint {
        if (p.z.isZero() || p.y.isZero()) {
            return JacobianPoint(BigInt.ZERO, BigInt.ONE, BigInt.ZERO)
        }

        // A = X1^2 mod P
        val a = p.x.modSq(P)
        // B = Y1^2 mod P
        val b = p.y.modSq(P)
        // C = B^2 mod P
        val c = b.modSq(P)
        // D = 4 * X1 * B mod P
        val d = (BigInt.fromInt(4).modMul(p.x, P)).modMul(b, P)
        // E = 3 * (X1 - Z1^2) * (X1 + Z1^2) mod P
        val zSq = p.z.modSq(P)
        val term1 = p.x.modSub(zSq, P)
        val term2 = p.x.modAdd(zSq, P)
        val e = THREE.modMul(term1.modMul(term2, P), P)
        // X3 = E^2 - 2 * D mod P
        val twoD = d.modAdd(d, P)
        val x3 = e.modSq(P).modSub(twoD, P)
        // Y3 = E * (D - X3) - 8 * C mod P
        val eightC = BigInt.fromInt(8).modMul(c, P)
        val y3 = e.modMul(d.modSub(x3, P), P).modSub(eightC, P)
        // Z3 = 2 * Y1 * Z1 mod P
        val z3 = BigInt.TWO.modMul(p.y, P).modMul(p.z, P)

        return JacobianPoint(x3, y3, z3)
    }

    private fun addJacobian(p: JacobianPoint, q: JacobianPoint): JacobianPoint {
        if (p.z.isZero()) return q
        if (q.z.isZero()) return p

        val z1Sq = p.z.modSq(P)
        val z2Sq = q.z.modSq(P)

        val u1 = p.x.modMul(z2Sq, P)
        val u2 = q.x.modMul(z1Sq, P)

        val s1 = p.y.modMul(q.z.modMul(z2Sq, P), P)
        val s2 = q.y.modMul(p.z.modMul(z1Sq, P), P)

        if (u1 == u2) {
            return if (s1 == s2) doubleJacobian(p)
            else JacobianPoint(BigInt.ZERO, BigInt.ONE, BigInt.ZERO)
        }

        val h = u2.modSub(u1, P)
        val r = s2.modSub(s1, P)

        val hSq = h.modSq(P)
        val hCube = h.modMul(hSq, P)
        val v = u1.modMul(hSq, P)

        val twoV = v.modAdd(v, P)
        val x3 = r.modSq(P).modSub(hCube, P).modSub(twoV, P)

        val vMinusX3 = v.modSub(x3, P)
        val s1HCube = s1.modMul(hCube, P)
        val y3 = r.modMul(vMinusX3, P).modSub(s1HCube, P)

        val z3 = p.z.modMul(q.z, P).modMul(h, P)

        return JacobianPoint(x3, y3, z3)
    }

    private fun toAffine(p: JacobianPoint): Pair<BigInt, BigInt> {
        val pMinus2 = P - BigInt.TWO
        val zInv = p.z.modPow(pMinus2, P)
        val zInvSq = zInv.modSq(P)
        val zInvCube = zInvSq.modMul(zInv, P)

        val x = p.x.modMul(zInvSq, P)
        val y = p.y.modMul(zInvCube, P)
        return Pair(x, y)
    }

    /**
     * Self-contained non-negative big integer for 256-512 bit curve arithmetic. Stored as 32-bit
     * unsigned limbs in little-endian order.
     */
    @Suppress("TooManyFunctions")
    internal class BigInt(val limbs: IntArray) : Comparable<BigInt> {

        fun isZero(): Boolean = limbs.isEmpty() || limbs.all { it == 0 }

        fun testBit(index: Int): Boolean {
            val limbIndex = index / 32
            val bitIndex = index % 32
            if (limbIndex >= limbs.size) return false
            return ((limbs[limbIndex].toLong() and 0xFFFFFFFFL) and (1L shl bitIndex)) != 0L
        }

        fun bitLength(): Int {
            for (i in limbs.size - 1 downTo 0) {
                val limb = limbs[i].toLong() and 0xFFFFFFFFL
                if (limb != 0L) {
                    return i * 32 + (64 - limb.countLeadingZeroBits())
                }
            }
            return 0
        }

        override fun compareTo(other: BigInt): Int {
            val maxLen = maxOf(limbs.size, other.limbs.size)
            for (i in maxLen - 1 downTo 0) {
                val a = if (i < limbs.size) limbs[i].toLong() and 0xFFFFFFFFL else 0L
                val b = if (i < other.limbs.size) other.limbs[i].toLong() and 0xFFFFFFFFL else 0L
                if (a != b) return a.compareTo(b)
            }
            return 0
        }

        override fun equals(other: Any?): Boolean = other is BigInt && compareTo(other) == 0

        override fun hashCode(): Int = trimmedLimbs().contentHashCode()

        operator fun plus(other: BigInt): BigInt {
            val maxLen = maxOf(limbs.size, other.limbs.size)
            val result = IntArray(maxLen + 1)
            var carry = 0L
            for (i in 0 until maxLen) {
                val a = if (i < limbs.size) limbs[i].toLong() and 0xFFFFFFFFL else 0L
                val b = if (i < other.limbs.size) other.limbs[i].toLong() and 0xFFFFFFFFL else 0L
                val sum = a + b + carry
                result[i] = sum.toInt()
                carry = sum ushr 32
            }
            result[maxLen] = carry.toInt()
            return BigInt(result).trimmed()
        }

        operator fun minus(other: BigInt): BigInt {
            require(this >= other) { "BigInt subtraction underflow" }
            val result = IntArray(limbs.size)
            var borrow = 0L
            for (i in limbs.indices) {
                val a = limbs[i].toLong() and 0xFFFFFFFFL
                val b = if (i < other.limbs.size) other.limbs[i].toLong() and 0xFFFFFFFFL else 0L
                val diff = a - b - borrow
                if (diff < 0) {
                    result[i] = (diff + (1L shl 32)).toInt()
                    borrow = 1L
                } else {
                    result[i] = diff.toInt()
                    borrow = 0L
                }
            }
            return BigInt(result).trimmed()
        }

        operator fun times(other: BigInt): BigInt {
            if (isZero() || other.isZero()) return ZERO
            val result = LongArray(limbs.size + other.limbs.size)
            for (i in limbs.indices) {
                val a = limbs[i].toLong() and 0xFFFFFFFFL
                var carry = 0L
                for (j in other.limbs.indices) {
                    val b = other.limbs[j].toLong() and 0xFFFFFFFFL
                    val cur = result[i + j] + (a * b) + carry
                    result[i + j] = cur and 0xFFFFFFFFL
                    carry = cur ushr 32
                }
                result[i + other.limbs.size] += carry
            }
            val intResult = IntArray(result.size) { result[it].toInt() }
            return BigInt(intResult).trimmed()
        }

        operator fun rem(modulus: BigInt): BigInt {
            require(!modulus.isZero()) { "Division by zero" }
            if (this < modulus) return this
            var rem = ZERO
            val bits = bitLength()
            for (i in bits - 1 downTo 0) {
                rem = rem.shiftLeft1()
                if (testBit(i)) {
                    rem = rem + ONE
                }
                if (rem >= modulus) {
                    rem = rem - modulus
                }
            }
            return rem
        }

        fun modAdd(other: BigInt, m: BigInt): BigInt {
            val sum = this + other
            return if (sum >= m) sum - m else sum
        }

        fun modSub(other: BigInt, m: BigInt): BigInt {
            return if (this >= other) this - other else (this + m) - other
        }

        fun modMul(other: BigInt, m: BigInt): BigInt = (this * other) % m

        fun modSq(m: BigInt): BigInt = (this * this) % m

        fun modPow(exponent: BigInt, m: BigInt): BigInt {
            var result = ONE
            var base = this % m
            val bits = exponent.bitLength()
            for (i in 0 until bits) {
                if (exponent.testBit(i)) {
                    result = result.modMul(base, m)
                }
                base = base.modSq(m)
            }
            return result
        }

        private fun shiftLeft1(): BigInt {
            if (isZero()) return ZERO
            val result = IntArray(limbs.size + 1)
            var carry = 0
            for (i in limbs.indices) {
                val limb = limbs[i].toLong() and 0xFFFFFFFFL
                val shifted = (limb shl 1) or carry.toLong()
                result[i] = shifted.toInt()
                carry = (shifted ushr 32).toInt()
            }
            result[limbs.size] = carry
            return BigInt(result).trimmed()
        }

        fun toByteArray(size: Int): ByteArray {
            val result = ByteArray(size)
            for (i in 0 until size) {
                val limbIndex = i / 4
                val byteInLimb = i % 4
                val byteVal =
                    if (limbIndex < limbs.size) {
                        ((limbs[limbIndex] ushr (byteInLimb * 8)) and 0xFF).toByte()
                    } else {
                        0.toByte()
                    }
                result[size - 1 - i] = byteVal
            }
            return result
        }

        private fun trimmedLimbs(): IntArray {
            var len = limbs.size
            while (len > 0 && limbs[len - 1] == 0) len--
            return if (len == limbs.size) limbs else limbs.copyOf(len)
        }

        private fun trimmed(): BigInt = BigInt(trimmedLimbs())

        companion object {
            val ZERO = BigInt(IntArray(0))
            val ONE = BigInt(intArrayOf(1))
            val TWO = BigInt(intArrayOf(2))

            fun fromInt(v: Int): BigInt = BigInt(intArrayOf(v))

            fun fromByteArray(bytes: ByteArray): BigInt {
                val limbCount = (bytes.size + 3) / 4
                val limbs = IntArray(limbCount)
                for (i in bytes.indices) {
                    val byteVal = bytes[bytes.size - 1 - i].toInt() and 0xFF
                    val limbIndex = i / 4
                    val byteInLimb = i % 4
                    limbs[limbIndex] = limbs[limbIndex] or (byteVal shl (byteInLimb * 8))
                }
                return BigInt(limbs).trimmed()
            }

            fun fromHex(hex: String): BigInt {
                val clean = hex.trim()
                val byteCount = (clean.length + 1) / 2
                val bytes = ByteArray(byteCount)
                for (i in 0 until byteCount) {
                    val end = clean.length - i * 2
                    val start = maxOf(0, end - 2)
                    bytes[byteCount - 1 - i] = clean.substring(start, end).toInt(16).toByte()
                }
                return fromByteArray(bytes)
            }
        }
    }
}
