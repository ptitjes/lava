package io.github.ptitjes.lava.net

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private class FakeSeamEntry(
    val selfId: String,
    val sessionName: String,
    val roomKey: String?,
    val instanceId: String,
    var closed: Boolean = false,
)

private const val NORMAL_CODE: Short = 1000
private const val TRY_AGAIN_LATER_CODE: Short = 1013
private const val ABNORMAL_CODE: Short = 1006

val MdnsEndpointPolicyCommonTest by testSuite {
    testSuite("Seam reuse matching") {
        test("reuses an open seam with matching selfId, sessionName, and normalized roomKey.") {
            val existing =
                FakeSeamEntry(
                    selfId = "kp-peer-1",
                    sessionName = "lava:user:alice",
                    roomKey = null,
                    instanceId = "inst-1",
                )
            val closedSame =
                FakeSeamEntry(
                    selfId = "kp-peer-1",
                    sessionName = "lava:user:alice",
                    roomKey = "",
                    instanceId = "inst-0",
                    closed = true,
                )
            val differentSelf =
                FakeSeamEntry(
                    selfId = "kp-peer-2",
                    sessionName = "lava:user:alice",
                    roomKey = "",
                    instanceId = "inst-2",
                )
            val differentRoom =
                FakeSeamEntry(
                    selfId = "kp-peer-1",
                    sessionName = "lava:user:alice",
                    roomKey = "room-b",
                    instanceId = "inst-3",
                )

            val match =
                findReusableMdnsSeam(
                    seams = listOf(closedSame, differentSelf, differentRoom, existing),
                    selfId = "kp-peer-1",
                    sessionName = "lava:user:alice",
                    roomKey = "",
                    isClosed = { it.closed },
                    keyOf = { MdnsSeamKey(it.selfId, it.sessionName, it.roomKey) },
                )
            assertSame(existing, match)
            assertEquals("inst-1", checkNotNull(match).instanceId)

            existing.closed = true
            val afterClose =
                findReusableMdnsSeam(
                    seams = listOf(closedSame, existing),
                    selfId = "kp-peer-1",
                    sessionName = "lava:user:alice",
                    roomKey = null,
                    isClosed = { it.closed },
                    keyOf = { MdnsSeamKey(it.selfId, it.sessionName, it.roomKey) },
                )
            assertNull(afterClose)

            val replacement =
                FakeSeamEntry(
                    selfId = "kp-peer-1",
                    sessionName = "lava:user:alice",
                    roomKey = null,
                    instanceId = "inst-4",
                )
            assertNotSame(existing, replacement)
        }

        test("treats null and empty room keys as equal without conflating non-empty keys.") {
            assertTrue(roomKeysMatch(null, null))
            assertTrue(roomKeysMatch(null, ""))
            assertTrue(roomKeysMatch("", null))
            assertTrue(roomKeysMatch("room-1", "room-1"))
            assertFalse(roomKeysMatch("room-1", "room-2"))
            assertFalse(roomKeysMatch("room-1", null))
            assertFalse(roomKeysMatch("room-1", ""))
        }
    }

    testSuite("Supersession close and retired instance policy") {
        test("does not redial on Superseded by new instance session.") {
            assertFalse(
                shouldRedialAfterClose(
                    code = NORMAL_CODE,
                    message = MDNS_CLOSE_SUPERSEDED_INSTANCE,
                    normalCode = NORMAL_CODE,
                    tryAgainLaterCode = TRY_AGAIN_LATER_CODE,
                ),
            )
            assertFalse(
                shouldRedialAfterClose(
                    code = ABNORMAL_CODE,
                    message = MDNS_CLOSE_SUPERSEDED_INSTANCE,
                    normalCode = NORMAL_CODE,
                    tryAgainLaterCode = TRY_AGAIN_LATER_CODE,
                ),
            )
        }

        test("preserves redial for transport drops, abnormal closes, tie-breaks, and deduplication.") {
            assertTrue(
                shouldRedialAfterClose(
                    code = null,
                    message = null,
                    normalCode = NORMAL_CODE,
                    tryAgainLaterCode = TRY_AGAIN_LATER_CODE,
                ),
            )
            assertTrue(
                shouldRedialAfterClose(
                    code = ABNORMAL_CODE,
                    message = "Connection reset",
                    normalCode = NORMAL_CODE,
                    tryAgainLaterCode = TRY_AGAIN_LATER_CODE,
                ),
            )
            assertTrue(
                shouldRedialAfterClose(
                    code = NORMAL_CODE,
                    message = MDNS_CLOSE_SUPERSEDED_TIE_BREAK,
                    normalCode = NORMAL_CODE,
                    tryAgainLaterCode = TRY_AGAIN_LATER_CODE,
                ),
            )
            assertTrue(
                shouldRedialAfterClose(
                    code = NORMAL_CODE,
                    message = MDNS_CLOSE_DEDUPLICATED,
                    normalCode = NORMAL_CODE,
                    tryAgainLaterCode = TRY_AGAIN_LATER_CODE,
                ),
            )
            assertFalse(
                shouldRedialAfterClose(
                    code = NORMAL_CODE,
                    message = "Seam closed",
                    normalCode = NORMAL_CODE,
                    tryAgainLaterCode = TRY_AGAIN_LATER_CODE,
                ),
            )
            assertFalse(
                shouldRedialAfterClose(
                    code = TRY_AGAIN_LATER_CODE,
                    message = "No hosted session available",
                    normalCode = NORMAL_CODE,
                    tryAgainLaterCode = TRY_AGAIN_LATER_CODE,
                ),
            )
        }

        test("rejects retired incoming instance IDs while allowing null or fresh instance IDs.") {
            val retired = setOf("old-inst-1", "old-inst-2")
            assertFalse(shouldAcceptIncomingInstance("old-inst-1", retired))
            assertTrue(shouldAcceptIncomingInstance("new-inst-3", retired))
            assertTrue(shouldAcceptIncomingInstance(null, retired))
        }
    }
}
