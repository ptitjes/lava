package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.crdt.RichText
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.SpanId
import io.github.ptitjes.lava.core.format.mdld.MDLDPayload
import io.github.ptitjes.lava.core.format.mdld.MDLDPredicate
import io.github.ptitjes.lava.core.sync.DocumentReplicator
import io.kotest.assertions.nondeterministic.until
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.session.test.FakeRoom
import us.tractat.kuilt.session.test.fakeRoomPair
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.seconds

val RichTextReplicatorTest by testSuite {

    testSuite("RichTextReplicator atomic replication") {
        test("binds to dedicated Content Channel lava:doc:<docId>:content within Room.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val (roomA, _) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val rt = RichText<MDLDPayload>(replicaId = "peer-a")
                val replicator = DocumentReplicator(
                    docId = "doc-123",
                    document = rt,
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

                val repA = DocumentReplicator("doc-1", rtA, roomA, MDLDPayload.serializer(), scope)
                val repB = DocumentReplicator("doc-1", rtB, roomB, MDLDPayload.serializer(), scope)

                wireFakeRooms(roomA, roomB, repA.channelId, scope)

                // Peer A writes text and adds a semantic span
                val text = "Knowledge Graph"
                for (ch in text) {
                    rtA.insertChar(rtA.length, ch)
                }
                rtA.insertAnchorPair(
                    spanId = SpanId("span-kg"),
                    start = 0,
                    end = 15,
                    payload = MDLDPayload(
                        iri = "http://example.org/KnowledgeGraph",
                        classes = setOf("schema:Dataset"),
                        label = "Knowledge Graph Entity",
                    ),
                    expand = ExpandBehavior.None,
                )

                until(5.seconds) { rtB.text() == "Knowledge Graph" && rtB.getPayload(SpanId("span-kg")) != null }

                assertEquals("Knowledge Graph", rtB.text())
                val payloadB = rtB.getPayload(SpanId("span-kg"))
                assertNotNull(payloadB)
                assertEquals("http://example.org/KnowledgeGraph", payloadB.iri)
                assertEquals(setOf("schema:Dataset"), payloadB.classes)

                // Peer B updates formatting attributes and types more text
                rtB.updateSpanPayload(
                    SpanId("span-kg"),
                    MDLDPayload(
                        iri = "http://example.org/KnowledgeGraph",
                        predicates = listOf(MDLDPredicate("http://schema.org/status", "Active")),
                        classes = setOf("schema:Dataset", "schema:Semilattice"),
                    ),
                )
                rtB.insertChar(rtB.length, '!')

                until(5.seconds) { rtA.text() == "Knowledge Graph!" && rtA.getPayload(SpanId("span-kg"))?.classes?.contains("schema:Semilattice") == true }

                assertEquals(rtA.text(), rtB.text())
                assertEquals(rtA.currentState, rtB.currentState)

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
