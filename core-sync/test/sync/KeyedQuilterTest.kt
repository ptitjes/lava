package io.github.ptitjes.lava.core.sync

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.sync.CausalWatermark
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import kotlin.coroutines.CoroutineContext
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import io.kotest.assertions.nondeterministic.until
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.cbor.Cbor
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.MuxSeam
import us.tractat.kuilt.core.Pattern
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.core.SeamState
import us.tractat.kuilt.core.Swatch
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.quilter.CutFrontier
import io.github.ptitjes.lava.core.foundation.sync.DefaultKeyedQuiltCbor
import io.github.ptitjes.lava.core.foundation.sync.EntityBinding
import io.github.ptitjes.lava.core.foundation.sync.EntitySyncSummary
import io.github.ptitjes.lava.core.foundation.sync.KeyedEntityProvider
import io.github.ptitjes.lava.core.foundation.sync.TypedEntityBinding

@Serializable
private data class TestSetState(
    val items: Set<String> = emptySet(),
    val delivered: Map<String, Long> = emptyMap(),
) : Quilted<TestSetState> {
    override fun piece(other: TestSetState): TestSetState {
        val mergedItems = items + other.items
        val mergedDelivered = delivered.toMutableMap()
        for ((k, v) in other.delivered) {
            val prev = mergedDelivered[k] ?: 0L
            if (v > prev) mergedDelivered[k] = v
        }
        return TestSetState(mergedItems, mergedDelivered)
    }

    fun toWatermark(): CausalWatermark =
        CausalWatermark(
            delivered = VersionVector(delivered.mapKeys { ReplicaId(it.key) }),
        )

    fun stateRoot(): Long {
        var h = 0L
        for (item in items) {
            h = h xor item.hashCode().toLong()
        }
        return h
    }
}

private class TestEntityStore(
    private val priorities: Map<String, Int> = emptyMap(),
    private val onMerge: ((String) -> Unit)? = null,
    private val onCompact: ((String, CutFrontier) -> ByteArray?)? = null,
) : KeyedEntityProvider<String> {
    val states = mutableMapOf<String, TestSetState>()
    val compactedCuts = mutableListOf<Pair<String, CutFrontier>>()
    var listSummariesCalls = 0
    var openBindingCalls = 0

    fun get(key: String): TestSetState = states[key] ?: TestSetState()

    fun putLocal(key: String, item: String, replica: ReplicaId, seq: Long): ByteArray {
        val prev = get(key)
        val delta = TestSetState(setOf(item), mapOf(replica.value to seq))
        states[key] = prev.piece(delta)
        return DefaultKeyedQuiltCbor.encodeToByteArray(TestSetState.serializer(), delta)
    }

    override fun listSummaries(): Map<String, EntitySyncSummary> {
        listSummariesCalls++
        return states.mapValues { (k, s) ->
            EntitySyncSummary(
                priority = priorities[k] ?: 2,
                watermark = s.toWatermark(),
                stateRoot = s.stateRoot(),
            )
        }
    }

    override suspend fun openBinding(key: String): EntityBinding {
        openBindingCalls++
        return TypedEntityBinding(
            serializer = TestSetState.serializer(),
            getState = { get(key) },
            mergeState = { incoming ->
                val prev = get(key)
                val merged = prev.piece(incoming)
                states[key] = merged
                onMerge?.invoke(key)
                merged != prev
            },
            computeSummary = { s ->
                EntitySyncSummary(
                    priority = priorities[key] ?: 2,
                    watermark = s.toWatermark(),
                    stateRoot = s.stateRoot(),
                )
            },
            compactState = { _, cut ->
                compactedCuts.add(key to cut)
                val bytes = onCompact?.invoke(key, cut)
                if (bytes != null) {
                    DefaultKeyedQuiltCbor.decodeFromByteArray(TestSetState.serializer(), bytes)
                } else {
                    null
                }
            },
        )
    }
}

private suspend fun awaitUntil(timeoutMs: Long = 10_000L, condition: () -> Boolean) {
    until(timeoutMs.milliseconds) {
        condition()
    }
}

@OptIn(ExperimentalSerializationApi::class)
val KeyedQuilterTest by testSuite {
    testSuite("KeyedQuiltMessage CBOR serialization") {
        test("roundtrips all message variants cleanly in CBOR.") {
            val cbor = DefaultKeyedQuiltCbor
            val serializer = KeyedQuiltMessage.serializer(String.serializer())
            val replica = ReplicaId("r1")
            val vv = VersionVector(mapOf(replica to 3L))
            val summary = EntitySyncSummary(priority = 1, watermark = CausalWatermark(delivered = vv), stateRoot = 42L)

            val messages: List<KeyedQuiltMessage<String>> =
                listOf(
                    KeyedQuiltMessage.Delta("doc:1", replica, 1L, byteArrayOf(1, 2, 3)),
                    KeyedQuiltMessage.AckBatch(listOf(KeySeqAck("doc:1", replica, 1L))),
                    KeyedQuiltMessage.Resend("doc:1", replica, 1L),
                    KeyedQuiltMessage.CollectionDigest(12345L, mapOf("tree" to summary)),
                    KeyedQuiltMessage.KeyDigestRequest(listOf("doc:1")),
                    KeyedQuiltMessage.KeyDigest(mapOf("doc:1" to summary)),
                    KeyedQuiltMessage.SyncRequest("doc:1", 2, CausalWatermark(delivered = vv)),
                    KeyedQuiltMessage.SyncResponse("doc:1", 2, byteArrayOf(4, 5), isFullState = true),
                    KeyedQuiltMessage.Delivered(mapOf("doc:1" to vv)),
                    KeyedQuiltMessage.DeliveredRequest(listOf("doc:1")),
                )

            for (msg in messages) {
                val bytes = cbor.encodeToByteArray(serializer, msg)
                val decoded = cbor.decodeFromByteArray(serializer, bytes)
                assertEquals(msg, decoded)
            }
        }
    }

    testSuite("KeyedQuilter replication") {
        test("converges concurrent multi-peer mutations over InMemoryMeshLoom and MuxSeam.") {
            InMemoryMeshLoom.reset()
            val scope = CoroutineScope(SupervisorJob())
            try {
                val loomA = InMemoryMeshLoom(PeerId("peer-a"))
                val loomB = InMemoryMeshLoom(PeerId("peer-b"))
                val pattern = Pattern("test-room", roomKey = "room-1")
                val muxA = MuxSeam(loomA.weave(Rendezvous.New(pattern)), scope)
                val muxB = MuxSeam(loomB.weave(Rendezvous.New(pattern)), scope)

                val storeA = TestEntityStore()
                val storeB = TestEntityStore()
                val config = KeyedQuilterConfig(antiEntropyInterval = 100.milliseconds)

                val qA = KeyedQuilter(ReplicaId("a"), muxA, String.serializer(), storeA, scope = scope, config = config)
                val qB = KeyedQuilter(ReplicaId("b"), muxB, String.serializer(), storeB, scope = scope, config = config)
                delay(20.milliseconds)

                val dA1 = storeA.putLocal("doc:1", "alpha", ReplicaId("a"), 1L)
                val dB1 = storeB.putLocal("doc:1", "beta", ReplicaId("b"), 1L)
                val dA2 = storeA.putLocal("doc:2", "gamma", ReplicaId("a"), 1L)

                qA.apply("doc:1", dA1)
                qB.apply("doc:1", dB1)
                qA.apply("doc:2", dA2)

                awaitUntil {
                    storeA.get("doc:1").items == setOf("alpha", "beta") &&
                        storeB.get("doc:1").items == setOf("alpha", "beta") &&
                        storeB.get("doc:2").items == setOf("gamma")
                }

                assertEquals(qA.currentCollectionRoot(), qB.currentCollectionRoot())
                qA.close()
                qB.close()
            } finally {
                scope.cancel()
                InMemoryMeshLoom.reset()
            }
        }

        test("heals packet loss gaps per (ReplicaId, K) without cross-key head-of-line blocking.") {
            InMemoryMeshLoom.reset()
            val scope = CoroutineScope(SupervisorJob())
            try {
                val loomA = InMemoryMeshLoom(PeerId("peer-a"))
                val loomB = InMemoryMeshLoom(PeerId("peer-b"))
                val pattern = Pattern("test-room", roomKey = "room-gap")
                val rawA = loomA.weave(Rendezvous.New(pattern))
                val rawB = loomB.weave(Rendezvous.New(pattern))

                // Wrap rawA to drop the very first Delta for doc:1 (seq=1) once
                var droppedFirstDoc1 = false
                val droppingA =
                    object : Seam by rawA {
                        override suspend fun broadcast(payload: ByteArray) {
                            if (!droppedFirstDoc1 && payload.isNotEmpty() && payload[0] == 0x00.toByte()) {
                                val msg =
                                    DefaultKeyedQuiltCbor.decodeFromByteArray(
                                        KeyedQuiltMessage.serializer(String.serializer()),
                                        payload.copyOfRange(1, payload.size),
                                    )
                                if (msg is KeyedQuiltMessage.Delta && msg.key == "doc:1" && msg.seq == 1L) {
                                    droppedFirstDoc1 = true
                                    return
                                }
                            }
                            rawA.broadcast(payload)
                        }
                    }

                val muxA = MuxSeam(droppingA, scope)
                val muxB = MuxSeam(rawB, scope)

                val storeA = TestEntityStore()
                val storeB = TestEntityStore()
                val config = KeyedQuilterConfig(antiEntropyInterval = 5.seconds)

                val qA = KeyedQuilter(ReplicaId("a"), muxA, String.serializer(), storeA, scope = scope, config = config)
                val qB = KeyedQuilter(ReplicaId("b"), muxB, String.serializer(), storeB, scope = scope, config = config)
                delay(20.milliseconds)

                // Emit doc:1 seq 1 (dropped), doc:2 seq 1 (delivered immediately), doc:1 seq 2 (triggers Resend(1))
                qA.apply("doc:1", storeA.putLocal("doc:1", "one", ReplicaId("a"), 1L))
                qA.apply("doc:2", storeA.putLocal("doc:2", "two-immediately", ReplicaId("a"), 1L))

                awaitUntil { storeB.get("doc:2").items == setOf("two-immediately") }

                // Now send doc:1 seq 2; peer B should buffer it, send Resend(doc:1, 1), and heal both 1 & 2
                qA.apply("doc:1", storeA.putLocal("doc:1", "two", ReplicaId("a"), 2L))

                awaitUntil { storeB.get("doc:1").items == setOf("one", "two") }

                qA.close()
                qB.close()
            } finally {
                scope.cancel()
                InMemoryMeshLoom.reset()
            }
        }

        test("falls back to SyncResponse when Resend hits an evicted pendingDeltas sequence.") {
            InMemoryMeshLoom.reset()
            val scope = CoroutineScope(SupervisorJob())
            try {
                val loomA = InMemoryMeshLoom(PeerId("peer-a"))
                val loomB = InMemoryMeshLoom(PeerId("peer-b"))
                val pattern = Pattern("test-room", roomKey = "room-evict")
                val rawA = loomA.weave(Rendezvous.New(pattern))
                val rawB = loomB.weave(Rendezvous.New(pattern))

                var dropSeq1To3 = true
                val filteringA =
                    object : Seam by rawA {
                        override suspend fun broadcast(payload: ByteArray) {
                            if (dropSeq1To3 && payload.isNotEmpty() && payload[0] == 0x00.toByte()) {
                                val msg =
                                    DefaultKeyedQuiltCbor.decodeFromByteArray(
                                        KeyedQuiltMessage.serializer(String.serializer()),
                                        payload.copyOfRange(1, payload.size),
                                    )
                                if (msg is KeyedQuiltMessage.Delta && msg.seq <= 3L) {
                                    return
                                }
                            }
                            rawA.broadcast(payload)
                        }
                    }

                val muxA = MuxSeam(filteringA, scope)
                val muxB = MuxSeam(rawB, scope)

                val storeA = TestEntityStore()
                val storeB = TestEntityStore()
                val config =
                    KeyedQuilterConfig(
                        maxPendingDeltaEntries = 2,
                        antiEntropyInterval = 5.seconds,
                    )

                val qA = KeyedQuilter(ReplicaId("a"), muxA, String.serializer(), storeA, scope = scope, config = config)
                val qB = KeyedQuilter(ReplicaId("b"), muxB, String.serializer(), storeB, scope = scope, config = config)
                delay(20.milliseconds)

                // Send 4 deltas; 1..3 are dropped on wire, and 1..2 are evicted from pendingDeltas
                for (i in 1..4) {
                    if (i == 4) dropSeq1To3 = false
                    qA.apply("doc:1", storeA.putLocal("doc:1", "item-$i", ReplicaId("a"), i.toLong()))
                }

                awaitUntil {
                    storeB.get("doc:1").items == setOf("item-1", "item-2", "item-3", "item-4")
                }

                qA.close()
                qB.close()
            } finally {
                scope.cancel()
                InMemoryMeshLoom.reset()
            }
        }

        test("catches up Priority 0 and 1 singletons before Priority 2 documents via CollectionDigest.") {
            InMemoryMeshLoom.reset()
            val scope = CoroutineScope(SupervisorJob())
            try {
                val loomA = InMemoryMeshLoom(PeerId("peer-a"))
                val loomB = InMemoryMeshLoom(PeerId("peer-b"))
                val pattern = Pattern("test-room", roomKey = "room-prio")
                val muxA = MuxSeam(loomA.weave(Rendezvous.New(pattern)), scope)
                val muxB = MuxSeam(loomB.weave(Rendezvous.New(pattern)), scope)

                val priorities = mapOf("access" to 0, "tree" to 1, "doc:1" to 2)
                val mergeOrder = mutableListOf<String>()
                val storeA = TestEntityStore(priorities = priorities)
                val storeB =
                    TestEntityStore(
                        priorities = priorities,
                        onMerge = { key ->
                            if (key !in mergeOrder) mergeOrder.add(key)
                        },
                    )

                storeA.putLocal("doc:1", "d1", ReplicaId("a"), 1L)
                storeA.putLocal("tree", "t1", ReplicaId("a"), 1L)
                storeA.putLocal("access", "a1", ReplicaId("a"), 1L)

                val config =
                    KeyedQuilterConfig(
                        antiEntropyInterval = 50.milliseconds,
                        maxConcurrentInboundSyncs = 1,
                        maxConcurrentOutboundSyncs = 1,
                    )

                val qA = KeyedQuilter(ReplicaId("a"), muxA, String.serializer(), storeA, scope = scope, config = config)
                val qB = KeyedQuilter(ReplicaId("b"), muxB, String.serializer(), storeB, scope = scope, config = config)
                delay(20.milliseconds)

                awaitUntil {
                    storeB.get("access").items == setOf("a1") &&
                        storeB.get("tree").items == setOf("t1") &&
                        storeB.get("doc:1").items == setOf("d1")
                }

                assertTrue(mergeOrder.indexOf("access") < mergeOrder.indexOf("doc:1"))
                assertTrue(mergeOrder.indexOf("tree") < mergeOrder.indexOf("doc:1"))

                qA.close()
                qB.close()
            } finally {
                scope.cancel()
                InMemoryMeshLoom.reset()
            }
        }

        test("drives CutFrontier compaction via dirty-batch Delivered gossip and DeliveredRequest.") {
            InMemoryMeshLoom.reset()
            val scope = CoroutineScope(SupervisorJob())
            try {
                val loomA = InMemoryMeshLoom(PeerId("peer-a"))
                val loomB = InMemoryMeshLoom(PeerId("peer-b"))
                val pattern = Pattern("test-room", roomKey = "room-gc")
                val muxA = MuxSeam(loomA.weave(Rendezvous.New(pattern)), scope)
                val muxB = MuxSeam(loomB.weave(Rendezvous.New(pattern)), scope)

                val storeA = TestEntityStore()
                val storeB = TestEntityStore()
                val config = KeyedQuilterConfig(deliveredGossipInterval = 50.milliseconds)

                val qA = KeyedQuilter(ReplicaId("a"), muxA, String.serializer(), storeA, scope = scope, config = config)
                val qB = KeyedQuilter(ReplicaId("b"), muxB, String.serializer(), storeB, scope = scope, config = config)
                delay(20.milliseconds)

                qA.apply("doc:1", storeA.putLocal("doc:1", "v1", ReplicaId("a"), 1L))
                awaitUntil { storeB.get("doc:1").items == setOf("v1") }

                // Cold-peer DeliveredRequest lookup + gossip should advance CutFrontier on both peers
                qA.requestDelivered(PeerId("peer-b"), listOf("doc:1"))
                qB.triggerDeliveredGossip()

                awaitUntil {
                    storeA.compactedCuts.any { (k, cut) ->
                        k == "doc:1" && cut.stableCut[ReplicaId("a")] >= 1L
                    }
                }

                qA.close()
                qB.close()
            } finally {
                scope.cancel()
                InMemoryMeshLoom.reset()
            }
        }

        test("preserves each buffered delta CommitSignature in sequence order during out-of-order delivery.") {
            InMemoryMeshLoom.reset()
            val scope = CoroutineScope(SupervisorJob())
            try {
                val loomA = InMemoryMeshLoom(PeerId("peer-ooo-a"))
                val loomB = InMemoryMeshLoom(PeerId("peer-ooo-b"))
                val pattern = Pattern("test-room", roomKey = "room-ooo-sig")
                val rawA = loomA.weave(Rendezvous.New(pattern))
                val rawB = loomB.weave(Rendezvous.New(pattern))

                // Hold seq=1 on broadcast until seq=2 and seq=3 have arrived and buffered in pendingInbound.
                var dropSeq1 = true
                val holdingA =
                    object : Seam by rawA {
                        override suspend fun broadcast(payload: ByteArray) {
                            if (dropSeq1 && payload.isNotEmpty() && payload[0] == 0x00.toByte()) {
                                val msg =
                                    DefaultKeyedQuiltCbor.decodeFromByteArray(
                                        KeyedQuiltMessage.serializer(String.serializer()),
                                        payload.copyOfRange(1, payload.size),
                                    )
                                if (msg is KeyedQuiltMessage.Delta && msg.key == "doc:ooo" && msg.seq == 1L) {
                                    return
                                }
                            }
                            rawA.broadcast(payload)
                        }
                    }

                val muxA = MuxSeam(holdingA, scope)
                val muxB = MuxSeam(rawB, scope)
                val storeA = TestEntityStore()
                val storeB = TestEntityStore()
                val config = KeyedQuilterConfig(antiEntropyInterval = 30.seconds)

                val sig1 = CommitSignature("author-1", "key-1", byteArrayOf(1, 1))
                val sig2 = CommitSignature("author-2", "key-2", byteArrayOf(2, 2))
                val sig3 = CommitSignature("author-3", "key-3", byteArrayOf(3, 3))
                val outboundSigs = ArrayDeque(listOf(sig1, sig2, sig3))
                val mergedSignatures = mutableListOf<CommitSignature?>()

                val qA =
                    KeyedQuilter(
                        ReplicaId("a"),
                        muxA,
                        String.serializer(),
                        storeA,
                        scope = scope,
                        config = config,
                        signOutbound = { _, _ -> outboundSigs.removeFirstOrNull() },
                    )
                val qB =
                    KeyedQuilter(
                        ReplicaId("b"),
                        muxB,
                        String.serializer(),
                        storeB,
                        scope = scope,
                        config = config,
                        onInboundMerged = { _, _, _, signature ->
                            mergedSignatures.add(signature)
                        },
                    )
                delay(20.milliseconds)

                // seq 1 dropped; seq 2 and seq 3 arrive out of order and buffer in pendingInbound, then Resend(1) heals seq 1.
                qA.apply("doc:ooo", storeA.putLocal("doc:ooo", "one", ReplicaId("a"), 1L))
                qA.apply("doc:ooo", storeA.putLocal("doc:ooo", "two", ReplicaId("a"), 2L))
                dropSeq1 = false
                qA.apply("doc:ooo", storeA.putLocal("doc:ooo", "three", ReplicaId("a"), 3L))

                awaitUntil {
                    storeB.get("doc:ooo").items == setOf("one", "two", "three") &&
                        mergedSignatures.size == 3
                }

                assertEquals(listOf<CommitSignature?>(sig1, sig2, sig3), mergedSignatures)

                qA.close()
                qB.close()
            } finally {
                scope.cancel()
                InMemoryMeshLoom.reset()
            }
        }
    }

    testSuite("Idle loops and empty-peer anti-entropy") {
        @OptIn(ExperimentalCoroutinesApi::class, InternalCoroutinesApi::class)
        test("skips anti-entropy broadcasts and summary refreshes when no remote peers are present.") {
            val scheduler = TestCoroutineScheduler()
            val baseDispatcher = StandardTestDispatcher(scheduler)
            val dispatcher = CountingDispatcher(baseDispatcher, baseDispatcher as Delay)
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val selfId = PeerId("peer-self")
            val seam = RecordingSeam(selfId = selfId, initialPeers = emptySet())
            val mux = MuxSeam(seam, scope)
            val store = TestEntityStore()
            store.putLocal("doc:1", "alpha", ReplicaId("self"), 1L)
            val quilter =
                KeyedQuilter(
                    selfReplicaId = ReplicaId("self"),
                    muxSeam = mux,
                    keySerializer = String.serializer(),
                    provider = store,
                    scope = scope,
                    dispatcher = dispatcher,
                )
            try {
                scheduler.runCurrent()
                store.listSummariesCalls = 0
                store.openBindingCalls = 0
                seam.broadcasts.clear()
                seam.sends.clear()
                dispatcher.dispatchCount = 0

                scheduler.advanceTimeBy(60.seconds)
                scheduler.runCurrent()

                assertEquals(0, store.listSummariesCalls)
                assertEquals(0, store.openBindingCalls)
                assertEquals(0, seam.broadcasts.size)
                assertEquals(0, seam.sends.size)
                assertEquals(0, dispatcher.dispatchCount)

                // A room containing only selfId still has no remote peers.
                seam.peersFlow.value = setOf(selfId)
                scheduler.runCurrent()
                store.listSummariesCalls = 0
                seam.broadcasts.clear()
                dispatcher.dispatchCount = 0

                scheduler.advanceTimeBy(60.seconds)
                scheduler.runCurrent()

                assertEquals(0, store.listSummariesCalls)
                assertEquals(0, store.openBindingCalls)
                assertEquals(0, seam.broadcasts.size)
                assertEquals(0, seam.sends.size)
                assertEquals(0, dispatcher.dispatchCount)
            } finally {
                quilter.close()
                scope.cancel()
            }
        }

        @OptIn(ExperimentalCoroutinesApi::class, InternalCoroutinesApi::class)
        test("starts anti-entropy when a remote peer joins and stops when it leaves.") {
            val scheduler = TestCoroutineScheduler()
            val baseDispatcher = StandardTestDispatcher(scheduler)
            val dispatcher = CountingDispatcher(baseDispatcher, baseDispatcher as Delay)
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val selfId = PeerId("peer-self")
            val peerB = PeerId("peer-b")
            val peerC = PeerId("peer-c")
            val seam = RecordingSeam(selfId = selfId, initialPeers = setOf(selfId))
            val mux = MuxSeam(seam, scope)
            val store = TestEntityStore()
            store.putLocal("doc:1", "alpha", ReplicaId("self"), 1L)
            val quilter =
                KeyedQuilter(
                    selfReplicaId = ReplicaId("self"),
                    muxSeam = mux,
                    keySerializer = String.serializer(),
                    provider = store,
                    scope = scope,
                    dispatcher = dispatcher,
                    config = KeyedQuilterConfig(antiEntropyInterval = 500.milliseconds),
                )
            try {
                scheduler.runCurrent()
                store.listSummariesCalls = 0
                seam.broadcasts.clear()

                scheduler.advanceTimeBy(5.seconds)
                scheduler.runCurrent()
                assertEquals(0, store.listSummariesCalls)
                assertEquals(0, seam.broadcasts.size)

                // Peer B joins -> immediate CollectionDigest
                seam.peersFlow.value = setOf(selfId, peerB)
                scheduler.runCurrent()
                assertEquals(1, store.listSummariesCalls)
                assertEquals(1, seam.broadcasts.size)
                assertTrue(decodeMuxMessage(seam.broadcasts.last()) is KeyedQuiltMessage.CollectionDigest)

                // Periodic anti-entropy fires while peer B is connected
                scheduler.advanceTimeBy(500.milliseconds)
                scheduler.runCurrent()
                assertEquals(2, store.listSummariesCalls)
                assertEquals(2, seam.broadcasts.size)

                // Peer B leaves -> anti-entropy pauses with zero wakeups
                seam.peersFlow.value = setOf(selfId)
                scheduler.runCurrent()
                val refreshesAfterLeave = store.listSummariesCalls
                val broadcastsAfterLeave = seam.broadcasts.size
                dispatcher.dispatchCount = 0

                scheduler.advanceTimeBy(10.seconds)
                scheduler.runCurrent()
                assertEquals(refreshesAfterLeave, store.listSummariesCalls)
                assertEquals(broadcastsAfterLeave, seam.broadcasts.size)
                assertEquals(0, dispatcher.dispatchCount)

                // Peer C joins -> immediate CollectionDigest resumes
                seam.peersFlow.value = setOf(selfId, peerC)
                scheduler.runCurrent()
                assertEquals(refreshesAfterLeave + 1, store.listSummariesCalls)
                assertEquals(broadcastsAfterLeave + 1, seam.broadcasts.size)
            } finally {
                quilter.close()
                scope.cancel()
            }
        }

        @OptIn(ExperimentalCoroutinesApi::class, InternalCoroutinesApi::class)
        test("skips periodic anti-entropy if the remote peer disconnects during the interval delay.") {
            val scheduler = TestCoroutineScheduler()
            val baseDispatcher = StandardTestDispatcher(scheduler)
            val scope = CoroutineScope(SupervisorJob() + baseDispatcher)
            val selfId = PeerId("peer-self")
            val peerB = PeerId("peer-b")
            val seam = RecordingSeam(selfId = selfId, initialPeers = setOf(selfId))
            val mux = MuxSeam(seam, scope)
            val store = TestEntityStore()
            val quilter =
                KeyedQuilter(
                    selfReplicaId = ReplicaId("self"),
                    muxSeam = mux,
                    keySerializer = String.serializer(),
                    provider = store,
                    scope = scope,
                    dispatcher = baseDispatcher,
                    config = KeyedQuilterConfig(antiEntropyInterval = 500.milliseconds),
                )
            try {
                scheduler.runCurrent()
                store.listSummariesCalls = 0
                seam.broadcasts.clear()

                seam.peersFlow.value = setOf(selfId, peerB)
                scheduler.runCurrent()
                assertEquals(1, seam.broadcasts.size)

                scheduler.advanceTimeBy(250.milliseconds)
                seam.peersFlow.value = setOf(selfId)
                scheduler.advanceTimeBy(10.seconds)
                scheduler.runCurrent()

                assertEquals(1, store.listSummariesCalls)
                assertEquals(1, seam.broadcasts.size)
            } finally {
                quilter.close()
                scope.cancel()
            }
        }

        @OptIn(ExperimentalCoroutinesApi::class, InternalCoroutinesApi::class)
        test("batches inbound ACKs on demand and stays idle afterward.") {
            val scheduler = TestCoroutineScheduler()
            val baseDispatcher = StandardTestDispatcher(scheduler)
            val dispatcher = CountingDispatcher(baseDispatcher, baseDispatcher as Delay)
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val selfId = PeerId("peer-self")
            val remotePeer = PeerId("peer-b")
            val remoteReplica = ReplicaId("b")
            val seam = RecordingSeam(selfId = selfId, initialPeers = setOf(selfId, remotePeer))
            val mux = MuxSeam(seam, scope)
            val store = TestEntityStore()
            val quilter =
                KeyedQuilter(
                    selfReplicaId = ReplicaId("self"),
                    muxSeam = mux,
                    keySerializer = String.serializer(),
                    provider = store,
                    scope = scope,
                    dispatcher = dispatcher,
                    config = KeyedQuilterConfig(
                        ackBatchInterval = 50.milliseconds,
                        antiEntropyInterval = 1.hours,
                        deliveredGossipInterval = 1.hours,
                    ),
                )
            try {
                scheduler.runCurrent()
                seam.sends.clear()

                val d1 =
                    DefaultKeyedQuiltCbor.encodeToByteArray(
                        TestSetState.serializer(),
                        TestSetState(setOf("one"), mapOf("b" to 1L)),
                    )
                val d2 =
                    DefaultKeyedQuiltCbor.encodeToByteArray(
                        TestSetState.serializer(),
                        TestSetState(setOf("two"), mapOf("b" to 2L)),
                    )
                seam.incomingChannel.trySend(
                    Swatch(
                        sender = remotePeer,
                        payload = encodeMuxMessage(KeyedQuiltMessage.Delta("doc:1", remoteReplica, 1L, d1)),
                    ),
                )
                scheduler.advanceTimeBy(10.milliseconds)
                scheduler.runCurrent()
                seam.incomingChannel.trySend(
                    Swatch(
                        sender = remotePeer,
                        payload = encodeMuxMessage(KeyedQuiltMessage.Delta("doc:1", remoteReplica, 2L, d2)),
                    ),
                )
                scheduler.runCurrent()

                // Not flushed yet during the batching window
                assertTrue(seam.sends.none { decodeMuxMessage(it.second) is KeyedQuiltMessage.AckBatch })

                scheduler.advanceTimeBy(45.milliseconds)
                scheduler.runCurrent()

                val ackBatches =
                    seam.sends.mapNotNull { (peer, bytes) ->
                        (decodeMuxMessage(bytes) as? KeyedQuiltMessage.AckBatch)?.let { peer to it }
                    }
                assertEquals(1, ackBatches.size)
                assertEquals(remotePeer, ackBatches[0].first)
                assertEquals(listOf(KeySeqAck("doc:1", remoteReplica, 2L)), ackBatches[0].second.acks)

                dispatcher.dispatchCount = 0
                scheduler.advanceTimeBy(60.seconds)
                scheduler.runCurrent()

                assertEquals(0, dispatcher.dispatchCount)
                assertEquals(
                    1,
                    seam.sends.count { decodeMuxMessage(it.second) is KeyedQuiltMessage.AckBatch },
                )
            } finally {
                quilter.close()
                scope.cancel()
            }
        }

        @OptIn(ExperimentalCoroutinesApi::class, InternalCoroutinesApi::class)
        test("batches delivered gossip on demand and stays idle afterward.") {
            val scheduler = TestCoroutineScheduler()
            val baseDispatcher = StandardTestDispatcher(scheduler)
            val dispatcher = CountingDispatcher(baseDispatcher, baseDispatcher as Delay)
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val selfId = PeerId("peer-self")
            val remotePeer = PeerId("peer-b")
            val seam = RecordingSeam(selfId = selfId, initialPeers = setOf(selfId, remotePeer))
            val mux = MuxSeam(seam, scope)
            val store = TestEntityStore()
            val quilter =
                KeyedQuilter(
                    selfReplicaId = ReplicaId("self"),
                    muxSeam = mux,
                    keySerializer = String.serializer(),
                    provider = store,
                    scope = scope,
                    dispatcher = dispatcher,
                    config = KeyedQuilterConfig(
                        deliveredGossipInterval = 250.milliseconds,
                        antiEntropyInterval = 1.hours,
                        ackBatchInterval = 1.hours,
                    ),
                )
            try {
                scheduler.runCurrent()
                seam.broadcasts.clear()

                quilter.apply("doc:1", store.putLocal("doc:1", "one", ReplicaId("self"), 1L))
                scheduler.advanceTimeBy(100.milliseconds)
                scheduler.runCurrent()
                quilter.apply("doc:2", store.putLocal("doc:2", "two", ReplicaId("self"), 1L))
                scheduler.runCurrent()

                // Not gossiped yet during the batching window
                assertTrue(seam.broadcasts.none { decodeMuxMessage(it) is KeyedQuiltMessage.Delivered })

                scheduler.advanceTimeBy(160.milliseconds)
                scheduler.runCurrent()

                val delivered =
                    seam.broadcasts.mapNotNull { decodeMuxMessage(it) as? KeyedQuiltMessage.Delivered }
                assertEquals(1, delivered.size)
                assertEquals(setOf("doc:1", "doc:2"), delivered[0].delivered.keys)

                dispatcher.dispatchCount = 0
                scheduler.advanceTimeBy(60.seconds)
                scheduler.runCurrent()

                assertEquals(0, dispatcher.dispatchCount)
                assertEquals(
                    1,
                    seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.Delivered },
                )
            } finally {
                quilter.close()
                scope.cancel()
            }
        }
    }
}

@OptIn(InternalCoroutinesApi::class)
private class CountingDispatcher(
    private val delegate: CoroutineDispatcher,
    private val delayDelegate: Delay,
) : CoroutineDispatcher(), Delay by delayDelegate {
    var dispatchCount = 0

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        dispatchCount++
        delegate.dispatch(context, block)
    }
}

private class RecordingSeam(
    override val selfId: PeerId,
    initialPeers: Set<PeerId> = emptySet(),
) : Seam {
    val peersFlow = MutableStateFlow(initialPeers)
    val incomingChannel = Channel<Swatch>(Channel.UNLIMITED)
    private val _state = MutableStateFlow<SeamState>(SeamState.Woven)
    val broadcasts = mutableListOf<ByteArray>()
    val sends = mutableListOf<Pair<PeerId, ByteArray>>()

    override val peers: StateFlow<Set<PeerId>> = peersFlow.asStateFlow()

    override val state: StateFlow<SeamState> = _state.asStateFlow()
    override val incoming: Flow<Swatch> = incomingChannel.receiveAsFlow()

    override suspend fun broadcast(payload: ByteArray) {
        broadcasts.add(payload)
    }

    override suspend fun sendTo(peer: PeerId, payload: ByteArray) {
        sends.add(peer to payload)
    }

    override suspend fun close(reason: CloseReason) {
        _state.value = SeamState.Torn(reason)
        incomingChannel.close()
    }
}

@OptIn(ExperimentalSerializationApi::class)
private fun encodeMuxMessage(msg: KeyedQuiltMessage<String>): ByteArray {
    val body = DefaultKeyedQuiltCbor.encodeToByteArray(KeyedQuiltMessage.serializer(String.serializer()), msg)
    return byteArrayOf(0x00.toByte()) + body
}

@OptIn(ExperimentalSerializationApi::class)
private fun decodeMuxMessage(payload: ByteArray): KeyedQuiltMessage<String> =
    DefaultKeyedQuiltCbor.decodeFromByteArray(
        KeyedQuiltMessage.serializer(String.serializer()),
        payload.copyOfRange(1, payload.size),
    )
