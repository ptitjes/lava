package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.ext.richtext.AnchorType
import us.tractat.kuilt.ext.richtext.ExpandBehavior
import us.tractat.kuilt.ext.richtext.RichText
import us.tractat.kuilt.ext.richtext.RichTextItem
import us.tractat.kuilt.session.test.FakeRoom
import us.tractat.kuilt.session.test.fakeRoomPair
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

val RichTextReplicatorTest by testSuite {

    testSuite("RichTextReplicator atomic replication") {
        test("binds to dedicated Content Channel lava:doc:<docId>:content within Room.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val (roomA, _) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val rt = RichText<MDLDPayload>(replicaId = "peer-a")
                val replicator = RichTextReplicator(
                    docId = "doc-123",
                    richText = rt,
                    room = roomA,
                    payloadSerializer = MDLDPayload.serializer(),
                    scope = scope,
                )

                assertEquals("lava:doc:doc-123:content", replicator.channelId)
                assertNotNull(replicator.quilter)
                replicator.close()
            } finally {
                testJob.cancel()
            }
        }

        test("replicates composite document state atomically across peers.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val rtA = RichText<MDLDPayload>(replicaId = "peer-a")
                val rtB = RichText<MDLDPayload>(replicaId = "peer-b")

                val repA = RichTextReplicator("doc-1", rtA, roomA, MDLDPayload.serializer(), scope)
                val repB = RichTextReplicator("doc-1", rtB, roomB, MDLDPayload.serializer(), scope)

                wireFakeRooms(roomA, roomB, repA.channelId, scope)

                // Peer A writes text and adds a semantic span
                val text = "Knowledge Graph"
                for (ch in text) {
                    rtA.insertChar(rtA.unicodeLength(), ch)
                }
                rtA.insertAnchorPair(
                    spanId = "span-kg",
                    startUnicode = 0,
                    endUnicode = 15,
                    payload = MDLDPayload(
                        iri = "http://example.org/KnowledgeGraph",
                        classes = setOf("schema:Dataset"),
                        label = "Knowledge Graph Entity",
                    ),
                    expand = ExpandBehavior.None,
                )

                repA.broadcastFullState()

                waitUntil { rtB.text() == "Knowledge Graph" && rtB.getPayload("span-kg") != null }

                assertEquals("Knowledge Graph", rtB.text())
                val payloadB = rtB.getPayload("span-kg")
                assertNotNull(payloadB)
                assertEquals("http://example.org/KnowledgeGraph", payloadB.iri)
                assertEquals(setOf("schema:Dataset"), payloadB.classes)

                // Peer B updates formatting attributes and types more text
                rtB.updateAnchorPayload(
                    "span-kg",
                    MDLDPayload(
                        iri = "http://example.org/KnowledgeGraph",
                        predicates = listOf(MDLDPredicate("http://schema.org/status", "Active")),
                        classes = setOf("schema:Dataset", "schema:Semilattice"),
                    ),
                )
                rtB.insertChar(rtB.unicodeLength(), '!')

                repB.broadcastFullState()

                waitUntil { rtA.text() == "Knowledge Graph!" && rtA.getPayload("span-kg")?.classes?.contains("schema:Semilattice") == true }

                assertEquals(rtA.text(), rtB.text())
                assertEquals(rtA.state, rtB.state)

                repA.close()
                repB.close()
            } finally {
                testJob.cancel()
            }
        }
    }
}

private fun wireFakeRooms(roomA: FakeRoom, roomB: FakeRoom, channelId: String, scope: CoroutineScope): Job {
    val job = SupervisorJob()
    val fScope = CoroutineScope(scope.coroutineContext + job)

    fScope.launch {
        roomA.incoming.collect { frame ->
            roomA.channelOrNull(channelId)?.deliver(frame.sender, frame.payload)
        }
    }
    fScope.launch {
        roomB.incoming.collect { frame ->
            roomB.channelOrNull(channelId)?.deliver(frame.sender, frame.payload)
        }
    }

    return job
}

private suspend fun waitUntil(timeoutMs: Long = 5000, condition: () -> Boolean) {
    val mark = TimeSource.Monotonic.markNow()
    while (mark.elapsedNow().inWholeMilliseconds < timeoutMs) {
        if (condition()) return
        delay(25)
    }
    assertTrue(condition(), "Condition was not satisfied within ${timeoutMs}ms")
}
