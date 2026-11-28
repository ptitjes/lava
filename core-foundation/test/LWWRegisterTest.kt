package io.github.ptitjes.lava.core.foundation

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

val LWWRegisterTest by testSuite {
    test("merge selects highest timestamp or deterministic peerId tie-breaker") {
        val r1 = LWWRegister(value = "v1", timestamp = 100L, peerId = "peerA")
        val r2 = LWWRegister(value = "v2", timestamp = 200L, peerId = "peerB")
        val r3 = LWWRegister(value = "v3", timestamp = 100L, peerId = "peerB")

        assertEquals(r2, r1.merge(r2))
        assertEquals(r2, r2.merge(r1))

        assertEquals(r3, r1.merge(r3))
        assertEquals(r3, r3.merge(r1))
    }

    test("CollaboratorPalette deterministically assigns colors based on peerId hash") {
        val color1 = CollaboratorPalette.colorForPeer("alice")
        val color2 = CollaboratorPalette.colorForPeer("alice")
        val color3 = CollaboratorPalette.colorForPeer("bob")

        assertEquals(color1, color2)
        assertTrue(CollaboratorPalette.COLORS.contains(color1))
        assertTrue(CollaboratorPalette.COLORS.contains(color3))
    }

    test("IntRangeAsPairSerializer serializes and deserializes IntRange") {
        val json = Json
        val range = 5..15
        val serialized = json.encodeToString(IntRangeAsPairSerializer, range)
        val deserialized = json.decodeFromString(IntRangeAsPairSerializer, serialized)
        assertEquals(range, deserialized)
    }
}
