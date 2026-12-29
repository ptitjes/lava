package io.github.ptitjes.lava.core.foundation

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.util.DeterministicHashable
import io.github.ptitjes.lava.core.foundation.util.DeterministicHasher
import io.github.ptitjes.lava.core.foundation.util.deterministicHash64
import io.github.ptitjes.lava.core.foundation.util.splitMix64
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId

private enum class HashTestEnum {
    Alpha,
    Beta,
    Gamma,
}

private class UnsupportedHashType

private class CustomHashable(val label: String, val count: Int) : DeterministicHashable {
    override fun hashInto(hasher: DeterministicHasher) {
        hasher.updateString(label)
        hasher.updateInt(count)
    }
}

val DeterministicHashTest by testSuite {
    test("hashes enums from canonical name rather than identity hashCode.") {
        val fromEnum = deterministicHash64(HashTestEnum.Beta)
        val explicit = deterministicHash64 {
            updateByte(2) // TAG_ENUM
            updateString("Beta")
        }
        assertEquals(explicit, fromEnum)
        assertNotEquals(deterministicHash64(HashTestEnum.Alpha), fromEnum)
        assertNotEquals(deterministicHash64(HashTestEnum.Gamma), fromEnum)
    }

    test("hashes Set and Map order-independently and List order-sensitively.") {
        val set1 = linkedSetOf(HashTestEnum.Alpha, HashTestEnum.Beta, HashTestEnum.Gamma)
        val set2 = linkedSetOf(HashTestEnum.Gamma, HashTestEnum.Alpha, HashTestEnum.Beta)
        assertEquals(deterministicHash64(set1), deterministicHash64(set2))

        val map1 = linkedMapOf("a" to HashTestEnum.Alpha, "b" to HashTestEnum.Beta)
        val map2 = linkedMapOf("b" to HashTestEnum.Beta, "a" to HashTestEnum.Alpha)
        assertEquals(deterministicHash64(map1), deterministicHash64(map2))

        val list1 = listOf(HashTestEnum.Alpha, HashTestEnum.Beta)
        val list2 = listOf(HashTestEnum.Beta, HashTestEnum.Alpha)
        assertNotEquals(deterministicHash64(list1), deterministicHash64(list2))
    }

    test("domain-tags values so distinct types do not collide trivially.") {
        assertNotEquals(deterministicHash64(null), deterministicHash64(""))
        assertNotEquals(deterministicHash64(0), deterministicHash64(false))
        assertNotEquals(deterministicHash64(listOf("a")), deterministicHash64(setOf("a")))
        assertNotEquals(deterministicHash64(0), deterministicHash64(0L))
        assertEquals(deterministicHash64(-0.0f), deterministicHash64(0.0f))
        assertEquals(deterministicHash64(-0.0), deterministicHash64(0.0))
    }

    test("hashes DeterministicHashable, ReplicaId, FugueId, Dot, and ByteArray.") {
        val r = ReplicaId("peer-a")
        val id = FugueId(lamport = 10L, replicaId = r, seq = 42L)
        val dot = Dot(r, 7L)
        assertEquals(
            deterministicHash64(CustomHashable("x", 3)),
            deterministicHash64(CustomHashable("x", 3)),
        )
        assertNotEquals(
            deterministicHash64(CustomHashable("x", 3)),
            deterministicHash64(CustomHashable("x", 4)),
        )
        assertNotEquals(deterministicHash64(r), deterministicHash64(ReplicaId("peer-b")))
        assertNotEquals(deterministicHash64(id), deterministicHash64(FugueId(10L, r, 43L)))
        assertNotEquals(deterministicHash64(id), deterministicHash64(FugueId(11L, r, 42L)))
        assertNotEquals(deterministicHash64(dot), deterministicHash64(Dot(r, 8L)))
        assertEquals(
            deterministicHash64(byteArrayOf(1, 2, 3)),
            deterministicHash64(byteArrayOf(1, 2, 3)),
        )
        assertNotEquals(
            deterministicHash64(byteArrayOf(1, 2, 3)),
            deterministicHash64(byteArrayOf(1, 2, 4)),
        )
        assertEquals(splitMix64(123L), splitMix64(123L))
    }

    test("fails fast on unknown types instead of calling Any.hashCode().") {
        assertFailsWith<IllegalArgumentException> {
            deterministicHash64(UnsupportedHashType())
        }
    }
}
