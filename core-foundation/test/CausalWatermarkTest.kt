package io.github.ptitjes.lava.core.foundation.sync

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

val CausalWatermarkTest by testSuite {
    testSuite("Deterministic stateRoot computation") {
        test("empty watermark returns 0L") {
            val empty = CausalWatermark()
            assertEquals(0L, empty.stateRoot())
        }

        test("non-empty watermark produces non-zero stateRoot") {
            val peer1 = ReplicaId("peer-1")
            val wm =
                CausalWatermark(
                    delivered = VersionVector(mapOf(peer1 to 5L)),
                    compactDigest = 12345L,
                )
            assertNotEquals(0L, wm.stateRoot())
        }

        test("order independent over replica maps") {
            val peerA = ReplicaId("peer-a")
            val peerB = ReplicaId("peer-b")
            val peerC = ReplicaId("peer-c")

            // Create watermarks with different map iteration orders
            val map1 = linkedMapOf(peerA to 10L, peerB to 20L, peerC to 30L)
            val map2 = linkedMapOf(peerC to 30L, peerA to 10L, peerB to 20L)

            val delMap1 = linkedMapOf(peerA to 1L, peerB to 2L)
            val delMap2 = linkedMapOf(peerB to 2L, peerA to 1L)

            val attrMap1 = linkedMapOf(peerB to 100L, peerC to 200L)
            val attrMap2 = linkedMapOf(peerC to 200L, peerB to 100L)

            val wmA =
                CausalWatermark(
                    delivered = VersionVector(map1),
                    compactDigest = 42L,
                    deletionLamports = delMap1,
                    deletionsDigest = 99L,
                    attributeLamports = attrMap1,
                    blockAttrsDigest = 1000L,
                    spanAttrsDigest = 2000L,
                )

            val wmB =
                CausalWatermark(
                    delivered = VersionVector(map2),
                    compactDigest = 42L,
                    deletionLamports = delMap2,
                    deletionsDigest = 99L,
                    attributeLamports = attrMap2,
                    blockAttrsDigest = 1000L,
                    spanAttrsDigest = 2000L,
                )

            assertEquals(wmA.stateRoot(), wmB.stateRoot())
        }

        test("sensitive to changes in any of the 7 fields") {
            val base =
                CausalWatermark(
                    delivered = VersionVector(mapOf(ReplicaId("peer-1") to 10L)),
                    compactDigest = 100L,
                    deletionLamports = mapOf(ReplicaId("peer-1") to 5L),
                    deletionsDigest = 200L,
                    attributeLamports = mapOf(ReplicaId("peer-1") to 3L),
                    blockAttrsDigest = 300L,
                    spanAttrsDigest = 400L,
                )
            val baseRoot = base.stateRoot()

            val diffDelivered =
                base.copy(delivered = VersionVector(mapOf(ReplicaId("peer-1") to 11L)))
            val diffCompact = base.copy(compactDigest = 101L)
            val diffDelLamports =
                base.copy(deletionLamports = mapOf(ReplicaId("peer-1") to 6L))
            val diffDelDigest = base.copy(deletionsDigest = 201L)
            val diffAttrLamports =
                base.copy(attributeLamports = mapOf(ReplicaId("peer-1") to 4L))
            val diffBlockDigest = base.copy(blockAttrsDigest = 301L)
            val diffSpanDigest = base.copy(spanAttrsDigest = 401L)

            assertNotEquals(baseRoot, diffDelivered.stateRoot())
            assertNotEquals(baseRoot, diffCompact.stateRoot())
            assertNotEquals(baseRoot, diffDelLamports.stateRoot())
            assertNotEquals(baseRoot, diffDelDigest.stateRoot())
            assertNotEquals(baseRoot, diffAttrLamports.stateRoot())
            assertNotEquals(baseRoot, diffBlockDigest.stateRoot())
            assertNotEquals(baseRoot, diffSpanDigest.stateRoot())
        }
    }
}
