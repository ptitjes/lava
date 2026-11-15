package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.text.RichText
import io.github.ptitjes.lava.core.document.text.base.BlockId
import io.github.ptitjes.lava.core.document.text.base.ExpandBehavior
import io.github.ptitjes.lava.core.document.text.base.SpanId
import io.github.ptitjes.lava.core.document.text.md.MdBlock
import io.github.ptitjes.lava.core.document.text.md.MdBlockKind
import io.github.ptitjes.lava.core.document.text.mdld.MdLdClassSpec
import io.github.ptitjes.lava.core.document.text.mdld.MdLdPayload
import io.github.ptitjes.lava.core.document.text.mdld.MdLdPredicateSpec
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.sync.DocumentReplicator
import io.kotest.assertions.nondeterministic.until
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.ReplicaId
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
                val rt = RichText<MdBlock, MdLdPayload>(
                    replicaId = ReplicaId("peer-a"),
                    defaultBlockAttributes = MdBlock.DEFAULT,
                )
                val replicator = DocumentReplicator(
                    docId = DocId("doc-123"),
                    document = rt,
                    room = roomA,
                    blockSerializer = MdBlock.serializer(),
                    spanSerializer = MdLdPayload.serializer(),
                    scope = scope,
                )

                assertEquals("lava:doc:doc-123:content", replicator.channelId)
                assertNotNull(replicator.quilter)
            } finally {
                testJob.cancel()
            }
        }

        test("replicates composite document state atomically across peers.") {
            val testJob = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + testJob)
            try {
                val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))
                val rtA = RichText<MdBlock, MdLdPayload>(
                    replicaId = ReplicaId("peer-a"),
                    defaultBlockAttributes = MdBlock.DEFAULT,
                )
                val rtB = RichText<MdBlock, MdLdPayload>(
                    replicaId = ReplicaId("peer-b"),
                    defaultBlockAttributes = MdBlock.DEFAULT,
                )

                val repA = DocumentReplicator(DocId("doc-1"), rtA, roomA, MdBlock.serializer(), MdLdPayload.serializer(), scope)
                val repB = DocumentReplicator(DocId("doc-1"), rtB, roomB, MdBlock.serializer(), MdLdPayload.serializer(), scope)

                wireFakeRooms(roomA, roomB, repA.channelId, scope)

                // Peer A writes text, updates block attributes, and adds a semantic span via transactional edit
                rtA.edit {
                    insert(0, "Knowledge Graph")
                    updateBlock(BlockId.HEAD, MdBlock.heading(1))
                    addSpan(
                        range = 0..<15,
                        attributes = MdLdPayload(
                            iri = "http://example.org/KnowledgeGraph",
                            typeSpecs = setOf(MdLdClassSpec("schema:Dataset")),
                            label = "Knowledge Graph Entity",
                        ),
                        expand = ExpandBehavior.None,
                        spanId = SpanId("span-kg"),
                    )
                }

                until(5.seconds) {
                    rtB.currentView.text() == "Knowledge Graph" &&
                        rtB.currentView.spanById(SpanId("span-kg")) != null &&
                        rtB.currentView.blockByIndex(0).attributes.kind == MdBlockKind.Heading(1)
                }

                assertEquals("Knowledge Graph", rtB.currentView.text())
                val payloadB = rtB.currentView.spanById(SpanId("span-kg"))?.payload
                assertNotNull(payloadB)
                assertEquals("http://example.org/KnowledgeGraph", payloadB.iri)
                assertEquals(setOf("schema:Dataset"), payloadB.classes)

                // Peer B updates formatting attributes and types more text
                rtB.edit {
                    updateSpan(
                        SpanId("span-kg"),
                        MdLdPayload(
                            iri = "http://example.org/KnowledgeGraph",
                            predicates = listOf(MdLdPredicateSpec(predicate = "http://schema.org/status", explicitObject = "Active")),
                            typeSpecs = setOf(MdLdClassSpec("schema:Dataset"), MdLdClassSpec("schema:Semilattice")),
                        ),
                    )
                    insert(length, "!")
                }

                until(5.seconds) { rtA.currentView.text() == "Knowledge Graph!" && rtA.currentView.spanById(SpanId("span-kg"))?.payload?.classes?.contains("schema:Semilattice") == true }

                assertEquals(rtA.currentView.text(), rtB.currentView.text())
                assertEquals(rtA.currentState, rtB.currentState)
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
