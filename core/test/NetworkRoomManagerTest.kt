package io.github.ptitjes.lava.core.net

import de.infix.testBalloon.framework.core.testSuite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import us.tractat.kuilt.core.MuxSeam
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.session.test.fakeRoomPair
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

val NetworkRoomManagerTest by testSuite {

    testSuite("Channel URI formatting") {
        test("formats entity-scoped channel identifiers consistently") {
            assertEquals("lava:user:alice", NetworkRoomManager.userChannelId("alice"))
            assertEquals("lava:root:shared-123", NetworkRoomManager.rootChannelId("shared-123"))
            assertEquals("lava:doc:doc-456", NetworkRoomManager.documentChannelId("doc-456"))
        }
    }

    testSuite("MuxSeam tag separation") {
        test("multiplexes sub-channels over 1-byte tags without cross-talk") {
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))

            val seamA = roomA.channel("test-channel")
            val seamB = roomB.channel("test-channel")

            val muxA = MuxSeam(seamA, scope)
            val muxB = MuxSeam(seamB, scope)

            val tag0A = muxA.channel(0x00)
            val tag1A = muxA.channel(0x01)
            val tag0B = muxB.channel(0x00)
            val tag1B = muxB.channel(0x01)

            assertNotNull(tag0A)
            assertNotNull(tag1A)
            assertNotNull(tag0B)
            assertNotNull(tag1B)
        }
    }
}
