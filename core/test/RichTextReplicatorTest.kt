package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.RichText
import io.github.ptitjes.lava.core.crdt.block.BlockAttributes
import io.github.ptitjes.lava.core.crdt.block.BlockKind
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
                val rt = RichText<BlockAttributes, MDLDPayload>(
                    replicaId = "peer-a",
                    defaultBlockAttributes = BlockAttributes.DEFAULT,
                )
                val replicator = DocumentReplicator(
                    docId = "doc-123",
                    document = rt,
                    room = roomA,
                    blockSerializer = BlockAttributes.serializer(),
                    spanSerializer = MDLDPayload.serializer(),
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
                val rtA = RichText<BlockAttributes, MDLDPayload>(
                    replicaId = "peer-a",
                    defaultBlockAttributes = BlockAttributes.DEFAULT,
                )
                val rtB = RichText<BlockAttributes, MDLDPayload>(
                    replicaId = "peer-b",
                    defaultBlockAttributes = BlockAttributes.DEFAULT,
                )

                val repA = DocumentReplicator("doc-1", rtA, roomA, BlockAttributes.serializer(), MDLDPayload.serializer(), scope)
                val repB = DocumentReplicator("doc-1", rtB, roomB, BlockAttributes.serializer(), MDLDPayload.serializer(), scope)

                wireFakeRooms(roomA, roomB, repA.channelId, scope)

                // Peer A writes text, updates block attributes, and adds a semantic span via transactional edit
                rtA.edit {
                    insert(0, "Knowledge Graph")
                    updateBlock(BlockId.HEAD, BlockAttributes.heading(1))
                    addSpan(
                        range = 0..<15,
                        attributes = MDLDPayload(
                            iri = "http://example.org/KnowledgeGraph",
                            classes = setOf("schema:Dataset"),
                            label = "Knowledge Graph Entity",
                        ),
                        expand = ExpandBehavior.None,
                        spanId = SpanId("span-kg"),
                    )
                }

                until(5.seconds) {
                    rtB.text() == "Knowledge Graph" &&
                        rtB.spanById(SpanId("span-kg")) != null &&
                        rtB.blockByIndex(0).attributes.kind == BlockKind.Heading(1)
                }

                assertEquals("Knowledge Graph", rtB.text())
                val payloadB = rtB.spanById(SpanId("span-kg"))?.payload
                assertNotNull(payloadB)
                assertEquals("http://example.org/KnowledgeGraph", payloadB.iri)
                assertEquals(setOf("schema:Dataset"), payloadB.classes)

                // Peer B updates formatting attributes and types more text
                rtB.edit {
                    updateSpan(
                        SpanId("span-kg"),
                        MDLDPayload(
                            iri = "http://example.org/KnowledgeGraph",
                            predicates = listOf(MDLDPredicate("http://schema.org/status", "Active")),
                            classes = setOf("schema:Dataset", "schema:Semilattice"),
                        ),
                    )
                    insert(length, "!")
                }

                until(5.seconds) { rtA.text() == "Knowledge Graph!" && rtA.spanById(SpanId("span-kg"))?.payload?.classes?.contains("schema:Semilattice") == true }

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
