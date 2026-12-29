package io.github.ptitjes.lava.core.sync

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.sync.CausalWatermark
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import kotlin.coroutines.CoroutineContext
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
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
import io.github.ptitjes.lava.core.foundation.LavaCbor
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
    private val onMerge: (suspend (String) -> Unit)? = null,
    private val onCompact: ((String, CutFrontier) -> ByteArray?)? = null,
    private val onSlice: ((String, CausalWatermark) -> TestSetState?)? = null,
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
        return LavaCbor.encodeToByteArray(TestSetState.serializer(), delta)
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
                    LavaCbor.decodeFromByteArray(TestSetState.serializer(), bytes)
                } else {
                    null
                }
            },
            sliceState = { state, watermark ->
                onSlice?.invoke(key, watermark)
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
            val cbor = LavaCbor
            val serializer = KeyedQuiltMessage.serializer(String.serializer())
            val replica = ReplicaId("r1")
            val vv = VersionVector(mapOf(replica to 3L))
            val digestSummary = KeyDigestSummary(priority = 1, stateRoot = 42L)

            val messages: List<KeyedQuiltMessage<String>> =
                listOf(
                    KeyedQuiltMessage.Delta("doc:1", replica, 1L, byteArrayOf(1, 2, 3)),
                    KeyedQuiltMessage.AckBatch(listOf(KeySeqAck("doc:1", replica, 1L))),
                    KeyedQuiltMessage.Resend("doc:1", replica, 1L),
                    KeyedQuiltMessage.CollectionDigest(12345L, mapOf("tree" to digestSummary)),
                    KeyedQuiltMessage.KeyDigestRequest(listOf("doc:1")),
                    KeyedQuiltMessage.KeyDigest(mapOf("doc:1" to digestSummary)),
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

        test("omits CausalWatermark fields from encoded KeyDigest and CollectionDigest payloads.") {
            val cbor = LavaCbor
            val serializer = KeyedQuiltMessage.serializer(String.serializer())
            val summary = KeyDigestSummary(priority = 2, stateRoot = 0x123456789ABCDEF0L)
            val forbiddenFields =
                listOf(
                    "watermark",
                    "delivered",
                    "deletionLamports",
                    "attributeLamports",
                    "compactDigest",
                    "deletionsDigest",
                    "blockAttrsDigest",
                    "spanAttrsDigest",
                )

            for (
                msg in listOf<KeyedQuiltMessage<String>>(
                    KeyedQuiltMessage.KeyDigest(mapOf("doc:1" to summary)),
                    KeyedQuiltMessage.CollectionDigest(12345L, mapOf("tree" to summary)),
                )
            ) {
                val encoded = cbor.encodeToByteArray(serializer, msg).decodeToString()
                assertTrue("priority" in encoded)
                assertTrue("stateRoot" in encoded)
                for (field in forbiddenFields) {
                    assertFalse(field in encoded, "Unexpected watermark field '$field' in digest payload")
                }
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
                                    LavaCbor.decodeFromByteArray(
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
                                    LavaCbor.decodeFromByteArray(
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
                                    LavaCbor.decodeFromByteArray(
                                        KeyedQuiltMessage.serializer(String.serializer()),
                                        payload.copyOfRange(1, payload.size),
                                    )
                                if (msg is KeyedQuiltMessage.CollectionDigest) {
                                    return
                                }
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
                    LavaCbor.encodeToByteArray(
                        TestSetState.serializer(),
                        TestSetState(setOf("one"), mapOf("b" to 1L)),
                    )
                val d2 =
                    LavaCbor.encodeToByteArray(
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

        test("deduplicates in-flight SyncRequests for the same (sender, key) across repeated CollectionDigest and KeyDigest mismatches.") {
            val scope = CoroutineScope(SupervisorJob())
            val selfId = PeerId("peer-self")
            val remotePeer = PeerId("peer-remote")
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
                    config = KeyedQuilterConfig(
                        syncRequestTimeout = 10.seconds,
                        antiEntropyInterval = 1.hours,
                    ),
                )
            try {
                // Remote peer has a doc with stateRoot = 999L (mismatched)
                val inlineMismatchDigest = KeyedQuiltMessage.CollectionDigest(
                    collectionRoot = 999L,
                    inlineSummaries = mapOf(
                        "doc:inline" to KeyDigestSummary(
                            priority = 1,
                            stateRoot = 999L,
                        ),
                    ),
                )

                // Send 3 duplicate CollectionDigest messages
                seam.incomingChannel.send(Swatch(encodeMuxMessage(inlineMismatchDigest), remotePeer))
                seam.incomingChannel.send(Swatch(encodeMuxMessage(inlineMismatchDigest), remotePeer))
                seam.incomingChannel.send(Swatch(encodeMuxMessage(inlineMismatchDigest), remotePeer))

                until(2.seconds) {
                    seam.sends.count { (_, bytes) ->
                        val msg = decodeMuxMessage(bytes)
                        msg is KeyedQuiltMessage.SyncRequest && msg.key == "doc:inline"
                    } == 1
                }

                // Also send repeated KeyDigest messages for non-inline doc:key
                val keyDigestMismatch = KeyedQuiltMessage.KeyDigest(
                    summaries = mapOf(
                        "doc:key" to KeyDigestSummary(
                            priority = 2,
                            stateRoot = 888L,
                        ),
                    ),
                )
                seam.incomingChannel.send(Swatch(encodeMuxMessage(keyDigestMismatch), remotePeer))
                seam.incomingChannel.send(Swatch(encodeMuxMessage(keyDigestMismatch), remotePeer))

                until(2.seconds) {
                    seam.sends.count { (_, bytes) ->
                        val msg = decodeMuxMessage(bytes)
                        msg is KeyedQuiltMessage.SyncRequest && msg.key == "doc:key"
                    } == 1
                }

                // Now receive SyncResponse for doc:inline
                val respPayload = LavaCbor.encodeToByteArray(
                    TestSetState.serializer(),
                    TestSetState(setOf("v1"), mapOf("remote" to 1L)),
                )
                val syncResp = KeyedQuiltMessage.SyncResponse(
                    key = "doc:inline",
                    payload = respPayload,
                    isFullState = true,
                    priority = 1,
                )
                seam.incomingChannel.send(Swatch(encodeMuxMessage(syncResp), remotePeer))

                until(2.seconds) { store.get("doc:inline").items == setOf("v1") }

                // After receiving SyncResponse, a new mismatch digest CAN enqueue a new SyncRequest
                val newMismatchDigest = KeyedQuiltMessage.CollectionDigest(
                    collectionRoot = 111L,
                    inlineSummaries = mapOf(
                        "doc:inline" to KeyDigestSummary(
                            priority = 1,
                            stateRoot = 111L,
                        ),
                    ),
                )
                seam.incomingChannel.send(Swatch(encodeMuxMessage(newMismatchDigest), remotePeer))

                until(2.seconds) {
                    seam.sends.count { (_, bytes) ->
                        val msg = decodeMuxMessage(bytes)
                        msg is KeyedQuiltMessage.SyncRequest && msg.key == "doc:inline"
                    } == 2
                }
            } finally {
                quilter.close()
                scope.cancel()
            }
        }

        test("KeyDigest wire payload size for 8 documents stays constant regardless of replica count in CausalWatermark.") {
            val fixedRoot = 0x123456789ABCDEF0L
            val fullSummariesSerializer = MapSerializer(String.serializer(), EntitySyncSummary.serializer())

            suspend fun measureKeyDigestBytes(replicaCount: Int): Pair<Int, Int> {
                val scope = CoroutineScope(SupervisorJob())
                val selfId = PeerId("peer-self")
                val remotePeer = PeerId("peer-remote")
                val seam = RecordingSeam(selfId = selfId, initialPeers = setOf(selfId, remotePeer))
                val mux = MuxSeam(seam, scope)
                val entries =
                    (1..8).associate { idx ->
                        val lamports = (1..replicaCount).associate { r -> ReplicaId("replica-$r") to r.toLong() }
                        val wm =
                            CausalWatermark(
                                delivered = VersionVector(lamports),
                                deletionLamports = lamports,
                                attributeLamports = lamports,
                            )
                        "doc:$idx" to EntitySyncSummary(priority = 2, watermark = wm, stateRoot = fixedRoot)
                    }
                val provider =
                    object : KeyedEntityProvider<String> {
                        override fun listSummaries(): Map<String, EntitySyncSummary> = entries

                        override suspend fun openBinding(key: String): EntityBinding? = null
                    }
                val quilter =
                    KeyedQuilter(
                        selfReplicaId = ReplicaId("self"),
                        muxSeam = mux,
                        keySerializer = String.serializer(),
                        provider = provider,
                        scope = scope,
                        config = KeyedQuilterConfig(antiEntropyInterval = 1.hours),
                    )
                try {
                    seam.incomingChannel.send(
                        Swatch(encodeMuxMessage(KeyedQuiltMessage.KeyDigestRequest(keys = null)), remotePeer),
                    )
                    until(2.seconds) {
                        seam.sends.any { (peer, bytes) ->
                            peer == remotePeer && decodeMuxMessage(bytes) is KeyedQuiltMessage.KeyDigest
                        }
                    }
                    val frame =
                        seam.sends.first { (peer, bytes) ->
                            peer == remotePeer && decodeMuxMessage(bytes) is KeyedQuiltMessage.KeyDigest
                        }.second
                    val bodySize = frame.size - 1
                    val decoded = decodeMuxMessage(frame) as KeyedQuiltMessage.KeyDigest<String>
                    assertEquals(8, decoded.summaries.size)
                    for ((key, summary) in decoded.summaries) {
                        assertEquals(KeyDigestSummary(priority = 2, stateRoot = fixedRoot), summary, "Mismatch for $key")
                    }
                    val legacyBodySize = LavaCbor.encodeToByteArray(fullSummariesSerializer, entries).size
                    return bodySize to legacyBodySize
                } finally {
                    quilter.close()
                    scope.cancel()
                }
            }

            val (compact1, legacy1) = measureKeyDigestBytes(1)
            val (compact5, legacy5) = measureKeyDigestBytes(5)
            val (compact20, legacy20) = measureKeyDigestBytes(20)

            assertEquals(compact1, compact5)
            assertEquals(compact5, compact20)
            assertTrue(legacy1 < legacy5 && legacy5 < legacy20)
            assertTrue(compact1 < legacy1)
            assertTrue(compact20 < legacy20)
        }

        test("KeyDigest mismatch still attaches requester local CausalWatermark to SyncRequest.") {
            val scope = CoroutineScope(SupervisorJob())
            val selfId = PeerId("peer-self")
            val remotePeer = PeerId("peer-remote")
            val seam = RecordingSeam(selfId = selfId, initialPeers = setOf(selfId, remotePeer))
            val mux = MuxSeam(seam, scope)
            val store = TestEntityStore(priorities = mapOf("doc:1" to 2))
            store.putLocal("doc:1", "local-item", ReplicaId("self"), 3L)
            val expectedLocalWatermark = store.get("doc:1").toWatermark()

            val quilter =
                KeyedQuilter(
                    selfReplicaId = ReplicaId("self"),
                    muxSeam = mux,
                    keySerializer = String.serializer(),
                    provider = store,
                    scope = scope,
                    config = KeyedQuilterConfig(antiEntropyInterval = 1.hours),
                )
            try {
                until(2.seconds) { quilter.currentCollectionRoot() != 0L }
                val remoteDigest =
                    KeyedQuiltMessage.KeyDigest(
                        summaries = mapOf("doc:1" to KeyDigestSummary(priority = 2, stateRoot = 99999L)),
                    )
                seam.incomingChannel.send(Swatch(encodeMuxMessage(remoteDigest), remotePeer))

                until(2.seconds) {
                    seam.sends.any { (peer, bytes) ->
                        val msg = decodeMuxMessage(bytes)
                        peer == remotePeer && msg is KeyedQuiltMessage.SyncRequest && msg.key == "doc:1"
                    }
                }
                val syncReq =
                    seam.sends
                        .map { decodeMuxMessage(it.second) }
                        .filterIsInstance<KeyedQuiltMessage.SyncRequest<String>>()
                        .first { it.key == "doc:1" }
                assertEquals(2, syncReq.priority)
                assertEquals(expectedLocalWatermark, syncReq.watermark)
            } finally {
                quilter.close()
                scope.cancel()
            }
        }

        test("SyncRequest with valid CausalWatermark replies with isFullState = false incremental slice and falls back to isFullState = true for stale watermark.") {
            val scope = CoroutineScope(SupervisorJob())
            val selfId = PeerId("peer-self")
            val remotePeer = PeerId("peer-remote")
            val seam = RecordingSeam(selfId = selfId, initialPeers = setOf(selfId, remotePeer))
            val mux = MuxSeam(seam, scope)

            val baselineWatermark = CausalWatermark(delivered = VersionVector(mapOf(ReplicaId("self") to 1L)))
            val staleWatermark = CausalWatermark()

            val store = TestEntityStore(
                onSlice = { _, wm ->
                    if (wm == baselineWatermark) {
                        TestSetState(setOf("incremental"), mapOf("self" to 2L))
                    } else {
                        null // Compaction boundary crossed or unknown baseline -> full state fallback
                    }
                },
            )
            store.states["doc:1"] = TestSetState(setOf("base", "incremental"), mapOf("self" to 2L))

            val quilter = KeyedQuilter(
                selfReplicaId = ReplicaId("self"),
                muxSeam = mux,
                keySerializer = String.serializer(),
                provider = store,
                scope = scope,
                config = KeyedQuilterConfig(antiEntropyInterval = 1.hours),
            )
            try {
                // 1. SyncRequest with valid baseline watermark
                val validReq = KeyedQuiltMessage.SyncRequest(
                    key = "doc:1",
                    priority = 2,
                    watermark = baselineWatermark,
                )
                seam.incomingChannel.send(Swatch(encodeMuxMessage(validReq), remotePeer))

                until(2.seconds) {
                    seam.sends.any { (peer, bytes) ->
                        val msg = decodeMuxMessage(bytes)
                        peer == remotePeer && msg is KeyedQuiltMessage.SyncResponse && msg.key == "doc:1" && !msg.isFullState
                    }
                }

                // 2. SyncRequest with stale watermark (behind compaction boundary)
                val staleReq = KeyedQuiltMessage.SyncRequest(
                    key = "doc:1",
                    priority = 2,
                    watermark = staleWatermark,
                )
                seam.incomingChannel.send(Swatch(encodeMuxMessage(staleReq), remotePeer))

                until(2.seconds) {
                    seam.sends.any { (peer, bytes) ->
                        val msg = decodeMuxMessage(bytes)
                        peer == remotePeer && msg is KeyedQuiltMessage.SyncResponse && msg.key == "doc:1" && msg.isFullState
                    }
                }
            } finally {
                quilter.close()
                scope.cancel()
            }
        }

        test("offloads handleSyncResponse decode and merge to inbound sync worker pool without blocking incoming frame loop.") {
            val scope = CoroutineScope(SupervisorJob())
            val selfId = PeerId("peer-self")
            val remotePeer = PeerId("peer-remote")
            val seam = RecordingSeam(selfId = selfId, initialPeers = setOf(selfId, remotePeer))
            val mux = MuxSeam(seam, scope)

            val mergeStarted = Channel<Unit>(1)
            val unblockMerge = Channel<Unit>(1)
            val store = TestEntityStore(
                onMerge = { key ->
                    if (key == "doc:slow") {
                        mergeStarted.trySend(Unit)
                        unblockMerge.receive()
                    }
                },
            )

            val quilter =
                KeyedQuilter(
                    selfReplicaId = ReplicaId("self"),
                    muxSeam = mux,
                    keySerializer = String.serializer(),
                    provider = store,
                    scope = scope,
                    config = KeyedQuilterConfig(
                        antiEntropyInterval = 1.hours,
                    ),
                )
            try {
                // Send a slow SyncResponse
                val respPayload = LavaCbor.encodeToByteArray(
                    TestSetState.serializer(),
                    TestSetState(setOf("slow-data"), mapOf("remote" to 1L)),
                )
                val slowSyncResp = KeyedQuiltMessage.SyncResponse(
                    key = "doc:slow",
                    payload = respPayload,
                    isFullState = true,
                    priority = 2,
                )
                seam.incomingChannel.send(Swatch(encodeMuxMessage(slowSyncResp), remotePeer))

                // Wait until merge starts inside worker pool
                until(2.seconds) { mergeStarted.tryReceive().isSuccess }

                // While merge is blocked, send an AckBatch and a Delta for another doc
                val ackMsg = KeyedQuiltMessage.AckBatch<String>(emptyList())
                seam.incomingChannel.send(Swatch(encodeMuxMessage(ackMsg), remotePeer))

                val fastDeltaPayload = LavaCbor.encodeToByteArray(
                    TestSetState.serializer(),
                    TestSetState(setOf("fast-data"), mapOf("remote" to 1L)),
                )
                val fastDeltaMsg = KeyedQuiltMessage.Delta(
                    key = "doc:fast",
                    origin = ReplicaId("remote"),
                    seq = 1L,
                    payload = fastDeltaPayload,
                )
                seam.incomingChannel.send(Swatch(encodeMuxMessage(fastDeltaMsg), remotePeer))

                // Fast delta merges immediately because incoming loop is NOT blocked!
                until(2.seconds) { store.get("doc:fast").items == setOf("fast-data") }

                // Unblock slow merge
                unblockMerge.send(Unit)
                until(2.seconds) { store.get("doc:slow").items == setOf("slow-data") }
            } finally {
                quilter.close()
                scope.cancel()
            }
        }

        @OptIn(ExperimentalCoroutinesApi::class)
        test("backs off CollectionDigest cadence exponentially in steady state up to 30s and resets immediately on peer join, local mutation, explicit trigger, and state-changing SyncResponse.") {
            val scheduler = TestCoroutineScheduler()
            val dispatcher = StandardTestDispatcher(scheduler)
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val selfId = PeerId("peer-self")
            val remotePeerA = PeerId("peer-a")
            val seam = RecordingSeam(selfId = selfId, initialPeers = setOf(selfId, remotePeerA))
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
                        antiEntropyInterval = 500.milliseconds,
                        maxAntiEntropyInterval = 30.seconds,
                        deliveredGossipInterval = 1.hours,
                        ackBatchInterval = 1.hours,
                    ),
                )
            try {
                // Initial broadcast at t=0
                scheduler.runCurrent()
                val countAtStart = seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest }
                assertEquals(1, countAtStart)

                // Steady state: 1st interval is 500ms
                scheduler.advanceTimeBy(499.milliseconds)
                scheduler.runCurrent()
                assertEquals(1, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })
                scheduler.advanceTimeBy(1.milliseconds) // t = 500ms
                scheduler.runCurrent()
                assertEquals(2, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })

                // 2nd interval is 1s (t = 1500ms)
                scheduler.advanceTimeBy(999.milliseconds)
                scheduler.runCurrent()
                assertEquals(2, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })
                scheduler.advanceTimeBy(1.milliseconds) // t = 1500ms
                scheduler.runCurrent()
                assertEquals(3, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })

                // 3rd interval is 2s (t = 3500ms)
                scheduler.advanceTimeBy(2.seconds)
                scheduler.runCurrent()
                assertEquals(4, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })

                // 4th interval is 4s (t = 7500ms)
                scheduler.advanceTimeBy(4.seconds)
                scheduler.runCurrent()
                assertEquals(5, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })

                // 5th interval is 8s (t = 15500ms)
                scheduler.advanceTimeBy(8.seconds)
                scheduler.runCurrent()
                assertEquals(6, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })

                // 6th interval is 16s (t = 31500ms)
                scheduler.advanceTimeBy(16.seconds)
                scheduler.runCurrent()
                assertEquals(7, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })

                // 7th interval is capped at 30s (t = 61500ms)
                scheduler.advanceTimeBy(30.seconds)
                scheduler.runCurrent()
                assertEquals(8, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })

                // 8th interval is still 30s
                scheduler.advanceTimeBy(30.seconds)
                scheduler.runCurrent()
                assertEquals(9, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })

                // Reset case 1: Local mutation immediately resets backoff to 500ms and triggers broadcast
                quilter.apply("doc:1", store.putLocal("doc:1", "item1", ReplicaId("self"), 1L))
                scheduler.runCurrent()
                assertEquals(10, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })

                // Next interval should be 500ms (not 30s)
                scheduler.advanceTimeBy(500.milliseconds)
                scheduler.runCurrent()
                assertEquals(11, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })

                // Let it back off through 1s, 2s, 4s, 8s, 16s, 30s
                scheduler.advanceTimeBy(1.seconds + 2.seconds + 4.seconds + 8.seconds + 16.seconds + 30.seconds)
                scheduler.runCurrent()
                assertEquals(17, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })

                // Reset case 2: Explicit triggerAntiEntropy() broadcasts once and resets next interval to 500ms
                quilter.triggerAntiEntropy()
                scheduler.runCurrent()
                assertEquals(18, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })

                scheduler.advanceTimeBy(499.milliseconds)
                scheduler.runCurrent()
                assertEquals(18, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })
                scheduler.advanceTimeBy(1.milliseconds)
                scheduler.runCurrent()
                assertEquals(19, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })

                // Back off to 1s
                scheduler.advanceTimeBy(1.seconds)
                scheduler.runCurrent()
                assertEquals(20, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })

                // Reset case 3: New peer joining resets backoff and triggers broadcast
                val remotePeerB = PeerId("peer-b")
                seam.peersFlow.value = setOf(selfId, remotePeerA, remotePeerB)
                scheduler.runCurrent()
                assertEquals(21, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })

                // Next interval should be 500ms
                scheduler.advanceTimeBy(500.milliseconds)
                scheduler.runCurrent()
                assertEquals(22, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })

                // Back off to 1s, 2s
                scheduler.advanceTimeBy(1.seconds + 2.seconds)
                scheduler.runCurrent()
                assertEquals(24, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })

                // Reset case 4: State-changing SyncResponse merge resets backoff and triggers immediate broadcast
                val changedPayload = LavaCbor.encodeToByteArray(
                    TestSetState.serializer(),
                    TestSetState(setOf("remote-item"), mapOf("remote" to 1L)),
                )
                val changedResp = KeyedQuiltMessage.SyncResponse(
                    key = "doc:1",
                    priority = 2,
                    payload = changedPayload,
                    isFullState = true,
                )
                seam.incomingChannel.send(Swatch(encodeMuxMessage(changedResp), remotePeerA))
                scheduler.runCurrent()
                assertEquals(25, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })

                // Next interval should be 500ms
                scheduler.advanceTimeBy(499.milliseconds)
                scheduler.runCurrent()
                assertEquals(25, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })
                scheduler.advanceTimeBy(1.milliseconds)
                scheduler.runCurrent()
                assertEquals(26, seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest })
            } finally {
                quilter.close()
                scope.cancel()
            }
        }

        @OptIn(ExperimentalCoroutinesApi::class)
        test("backs off exponentially to 30s when repeated CollectionDigest and KeyDigest mismatches only yield no-op SyncResponses.") {
            val scheduler = TestCoroutineScheduler()
            val dispatcher = StandardTestDispatcher(scheduler)
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val selfId = PeerId("peer-self")
            val remotePeerA = PeerId("peer-a")
            val seam = RecordingSeam(selfId = selfId, initialPeers = setOf(selfId, remotePeerA))
            val mux = MuxSeam(seam, scope)
            val store = TestEntityStore(priorities = mapOf("catalog" to 0, "doc:1" to 2))
            store.putLocal("catalog", "cat-1", ReplicaId("self"), 1L)
            store.putLocal("doc:1", "doc-1", ReplicaId("self"), 1L)

            val quilter =
                KeyedQuilter(
                    selfReplicaId = ReplicaId("self"),
                    muxSeam = mux,
                    keySerializer = String.serializer(),
                    provider = store,
                    scope = scope,
                    dispatcher = dispatcher,
                    config = KeyedQuilterConfig(
                        antiEntropyInterval = 500.milliseconds,
                        maxAntiEntropyInterval = 30.seconds,
                        deliveredGossipInterval = 1.hours,
                        ackBatchInterval = 1.hours,
                    ),
                )
            try {
                fun digestCount() =
                    seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest }

                fun sendCount(predicate: (KeyedQuiltMessage<String>) -> Boolean) =
                    seam.sends.count { (peer, bytes) -> peer == remotePeerA && predicate(decodeMuxMessage(bytes)) }

                val emptyNoopPayload = LavaCbor.encodeToByteArray(
                    TestSetState.serializer(),
                    TestSetState(),
                )
                val mismatchedCatalog = KeyDigestSummary(priority = 0, stateRoot = 8888L)
                val mismatchedDoc = KeyDigestSummary(priority = 2, stateRoot = 7777L)
                val mismatchCollectionDigest = KeyedQuiltMessage.CollectionDigest(
                    collectionRoot = 9999L,
                    inlineSummaries = mapOf("catalog" to mismatchedCatalog),
                )
                val mismatchKeyDigest = KeyedQuiltMessage.KeyDigest(
                    summaries = mapOf("doc:1" to mismatchedDoc),
                )

                // Initial broadcast at t = 0
                scheduler.runCurrent()
                assertEquals(1, digestCount())

                // Receive mismatched CollectionDigest + KeyDigest and reply with no-op SyncResponses
                seam.incomingChannel.send(Swatch(encodeMuxMessage(mismatchCollectionDigest), remotePeerA))
                scheduler.runCurrent()
                assertEquals(1, sendCount { it is KeyedQuiltMessage.KeyDigestRequest })
                assertEquals(1, sendCount { it is KeyedQuiltMessage.SyncRequest && it.key == "catalog" })
                assertEquals(1, digestCount())

                seam.incomingChannel.send(
                    Swatch(
                        encodeMuxMessage(
                            KeyedQuiltMessage.SyncResponse("catalog", 0, emptyNoopPayload, isFullState = false),
                        ),
                        remotePeerA,
                    ),
                )
                seam.incomingChannel.send(Swatch(encodeMuxMessage(mismatchKeyDigest), remotePeerA))
                scheduler.runCurrent()
                assertEquals(1, sendCount { it is KeyedQuiltMessage.SyncRequest && it.key == "doc:1" })
                assertEquals(1, digestCount())

                seam.incomingChannel.send(
                    Swatch(
                        encodeMuxMessage(
                            KeyedQuiltMessage.SyncResponse("doc:1", 2, emptyNoopPayload, isFullState = false),
                        ),
                        remotePeerA,
                    ),
                )
                scheduler.runCurrent()
                assertEquals(1, digestCount())

                // Despite unresolved mismatches and no-op responses, cadence must back off 500ms -> 1s -> 2s -> 4s -> 8s -> 16s -> 30s -> 30s
                val expectedIntervals = listOf(
                    500.milliseconds,
                    1.seconds,
                    2.seconds,
                    4.seconds,
                    8.seconds,
                    16.seconds,
                    30.seconds,
                    30.seconds,
                )
                var expectedBroadcasts = 1
                for ((idx, interval) in expectedIntervals.withIndex()) {
                    scheduler.advanceTimeBy(interval - 1.milliseconds)
                    scheduler.runCurrent()
                    assertEquals(expectedBroadcasts, digestCount(), "Should not broadcast before $interval (round $idx)")

                    scheduler.advanceTimeBy(1.milliseconds)
                    scheduler.runCurrent()
                    expectedBroadcasts++
                    assertEquals(expectedBroadcasts, digestCount(), "Should broadcast at $interval (round $idx)")

                    // Simulate another round of mismatched digests + no-op SyncResponses (and root-only mismatch)
                    seam.incomingChannel.send(Swatch(encodeMuxMessage(mismatchCollectionDigest), remotePeerA))
                    scheduler.runCurrent()
                    seam.incomingChannel.send(
                        Swatch(
                            encodeMuxMessage(
                                KeyedQuiltMessage.SyncResponse("catalog", 0, emptyNoopPayload, isFullState = false),
                            ),
                            remotePeerA,
                        ),
                    )
                    seam.incomingChannel.send(Swatch(encodeMuxMessage(mismatchKeyDigest), remotePeerA))
                    scheduler.runCurrent()
                    seam.incomingChannel.send(
                        Swatch(
                            encodeMuxMessage(
                                KeyedQuiltMessage.SyncResponse("doc:1", 2, emptyNoopPayload, isFullState = false),
                            ),
                            remotePeerA,
                        ),
                    )
                    scheduler.runCurrent()
                    assertEquals(
                        expectedBroadcasts,
                        digestCount(),
                        "No-op mismatch round $idx must not immediately trigger an extra CollectionDigest",
                    )
                }

                // KeyDigestRequest still ran across rounds, while per-key SyncRequests escalated once
                // from 2 incremental no-op slices to 1 full-state request (watermark = null) and stopped.
                assertEquals(expectedIntervals.size + 1, sendCount { it is KeyedQuiltMessage.KeyDigestRequest })
                val catalogReqs =
                    seam.sends
                        .filter { (peer, _) -> peer == remotePeerA }
                        .map { decodeMuxMessage(it.second) }
                        .filterIsInstance<KeyedQuiltMessage.SyncRequest<String>>()
                        .filter { it.key == "catalog" }
                val docReqs =
                    seam.sends
                        .filter { (peer, _) -> peer == remotePeerA }
                        .map { decodeMuxMessage(it.second) }
                        .filterIsInstance<KeyedQuiltMessage.SyncRequest<String>>()
                        .filter { it.key == "doc:1" }
                assertEquals(3, catalogReqs.size)
                assertTrue(catalogReqs[0].watermark != null && catalogReqs[1].watermark != null)
                assertEquals(null, catalogReqs[2].watermark)
                assertEquals(3, docReqs.size)
                assertTrue(docReqs[0].watermark != null && docReqs[1].watermark != null)
                assertEquals(null, docReqs[2].watermark)

                // A root-only mismatch (no inline mismatch, no in-flight SyncRequest) must also NOT reset backoff
                val rootOnlyMismatch = KeyedQuiltMessage.CollectionDigest<String>(
                    collectionRoot = 12345L,
                    inlineSummaries = emptyMap(),
                )
                seam.incomingChannel.send(Swatch(encodeMuxMessage(rootOnlyMismatch), remotePeerA))
                scheduler.runCurrent()
                assertEquals(expectedBroadcasts, digestCount())
                scheduler.advanceTimeBy(29.seconds)
                scheduler.runCurrent()
                assertEquals(expectedBroadcasts, digestCount())
                scheduler.advanceTimeBy(1.seconds)
                scheduler.runCurrent()
                expectedBroadcasts++
                assertEquals(expectedBroadcasts, digestCount())

                // A state-changing SyncResponse immediately breaks out of 30s backoff and resets interval to 500ms
                val changedPayload = LavaCbor.encodeToByteArray(
                    TestSetState.serializer(),
                    TestSetState(setOf("doc-2"), mapOf("remote" to 1L)),
                )
                seam.incomingChannel.send(
                    Swatch(
                        encodeMuxMessage(
                            KeyedQuiltMessage.SyncResponse("doc:1", 2, changedPayload, isFullState = false),
                        ),
                        remotePeerA,
                    ),
                )
                scheduler.runCurrent()
                expectedBroadcasts++
                assertEquals(expectedBroadcasts, digestCount())

                scheduler.advanceTimeBy(499.milliseconds)
                scheduler.runCurrent()
                assertEquals(expectedBroadcasts, digestCount())
                scheduler.advanceTimeBy(1.milliseconds)
                scheduler.runCurrent()
                expectedBroadcasts++
                assertEquals(expectedBroadcasts, digestCount())
            } finally {
                quilter.close()
                scope.cancel()
            }
        }

        test("bypasses pendingDeltas for oversized payloads without evicting smaller cached deltas and advances minRetainedSeq.") {
            val scope = CoroutineScope(SupervisorJob())
            val selfId = PeerId("peer-self")
            val remotePeer = PeerId("peer-remote")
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
                    config = KeyedQuilterConfig(
                        maxPendingDeltaEntries = 10,
                        maxPendingDeltaBytes = 1024L * 1024L,
                        maxPendingDeltaEntryBytes = 100, // 100 bytes max per entry
                        antiEntropyInterval = 1.hours,
                    ),
                )
            try {
                // 1. Emit small delta (seq 1, 20 bytes)
                val smallDelta1 = store.putLocal("doc:1", "small1", ReplicaId("self"), 1L)
                val seq1 = quilter.applyAndTrackSeq("doc:1", smallDelta1)
                assertEquals(1L, seq1)

                // 2. Emit oversized delta (seq 2, 200 bytes > 100 byte limit)
                val largeStr = "x".repeat(150)
                val largeDelta2 = store.putLocal("doc:1", largeStr, ReplicaId("self"), 2L)
                assertTrue(largeDelta2.size > 100)
                val seq2 = quilter.applyAndTrackSeq("doc:1", largeDelta2)
                assertEquals(2L, seq2)

                // 3. Emit small delta (seq 3, 20 bytes)
                val smallDelta3 = store.putLocal("doc:1", "small3", ReplicaId("self"), 3L)
                val seq3 = quilter.applyAndTrackSeq("doc:1", smallDelta3)
                assertEquals(3L, seq3)

                seam.sends.clear()

                // Request resend for seq 1: since seq 2 was oversized and bypassed pendingDeltas,
                // minRetainedSeq for doc:1 was advanced past seq 2 (to 3L).
                // So Resend for fromSeq=1 cannot be satisfied by deltas alone -> fallback to full-state SyncResponse
                val resendFrom1 = KeyedQuiltMessage.Resend("doc:1", ReplicaId("self"), 1L)
                seam.incomingChannel.send(Swatch(encodeMuxMessage(resendFrom1), remotePeer))

                until(2.seconds) {
                    seam.sends.any { (_, bytes) ->
                        val msg = decodeMuxMessage(bytes)
                        msg is KeyedQuiltMessage.SyncResponse && msg.key == "doc:1" && msg.isFullState
                    }
                }

                seam.sends.clear()

                // Request resend for seq 3 (which was retained in pendingDeltas) -> returns Delta
                val resendFrom3 = KeyedQuiltMessage.Resend("doc:1", ReplicaId("self"), 3L)
                seam.incomingChannel.send(Swatch(encodeMuxMessage(resendFrom3), remotePeer))

                until(2.seconds) {
                    seam.sends.any { (_, bytes) ->
                        val msg = decodeMuxMessage(bytes)
                        msg is KeyedQuiltMessage.Delta && msg.key == "doc:1" && msg.seq == 3L
                    }
                }
            } finally {
                quilter.close()
                scope.cancel()
            }
        }

        test("executes multiple inbound sync workers concurrently so a slow merge does not block another key.") {
            val scope = CoroutineScope(SupervisorJob())
            val selfId = PeerId("peer-self")
            val remotePeer = PeerId("peer-remote")
            val seam = RecordingSeam(selfId = selfId, initialPeers = setOf(selfId, remotePeer))
            val mux = MuxSeam(seam, scope)

            val slowStarted = Channel<Unit>(1)
            val unblockSlow = Channel<Unit>(1)
            val store = TestEntityStore(
                onMerge = { key ->
                    if (key == "doc:slow") {
                        slowStarted.trySend(Unit)
                        unblockSlow.receive()
                    }
                },
            )

            val quilter =
                KeyedQuilter(
                    selfReplicaId = ReplicaId("self"),
                    muxSeam = mux,
                    keySerializer = String.serializer(),
                    provider = store,
                    scope = scope,
                    config = KeyedQuilterConfig(
                        maxConcurrentInboundSyncs = 2,
                        antiEntropyInterval = 1.hours,
                    ),
                )
            try {
                val slowResp = KeyedQuiltMessage.SyncResponse(
                    key = "doc:slow",
                    payload = LavaCbor.encodeToByteArray(
                        TestSetState.serializer(),
                        TestSetState(setOf("slow"), mapOf("remote" to 1L)),
                    ),
                    isFullState = true,
                    priority = 2,
                )
                val fastResp = KeyedQuiltMessage.SyncResponse(
                    key = "doc:fast",
                    payload = LavaCbor.encodeToByteArray(
                        TestSetState.serializer(),
                        TestSetState(setOf("fast"), mapOf("remote" to 1L)),
                    ),
                    isFullState = true,
                    priority = 2,
                )
                seam.incomingChannel.send(Swatch(encodeMuxMessage(slowResp), remotePeer))
                until(2.seconds) { slowStarted.tryReceive().isSuccess }

                seam.incomingChannel.send(Swatch(encodeMuxMessage(fastResp), remotePeer))
                until(2.seconds) { store.get("doc:fast").items == setOf("fast") }

                unblockSlow.send(Unit)
                until(2.seconds) { store.get("doc:slow").items == setOf("slow") }
            } finally {
                quilter.close()
                scope.cancel()
            }
        }

        test("does not send SyncRequest to a disconnected peer.") {
            val scope = CoroutineScope(SupervisorJob())
            val selfId = PeerId("peer-self")
            val disconnectedPeer = PeerId("peer-gone")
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
                    config = KeyedQuilterConfig(antiEntropyInterval = 1.hours),
                )
            try {
                val remoteSummary = KeyDigestSummary(
                    priority = 0,
                    stateRoot = 42L,
                )
                val digest = KeyedQuiltMessage.CollectionDigest(
                    collectionRoot = 42L,
                    inlineSummaries = mapOf("catalog" to remoteSummary),
                )
                seam.incomingChannel.send(Swatch(encodeMuxMessage(digest), disconnectedPeer))
                delay(100.milliseconds)

                val syncReqs = seam.sends.filter { (peer, bytes) ->
                    peer == disconnectedPeer && decodeMuxMessage(bytes) is KeyedQuiltMessage.SyncRequest
                }
                assertEquals(0, syncReqs.size)
            } finally {
                quilter.close()
                scope.cancel()
            }
        }

        @OptIn(ExperimentalCoroutinesApi::class)
        test("triggerAntiEntropy broadcasts CollectionDigest exactly once and mismatch with in-flight SyncRequest does not ping-pong.") {
            val scheduler = TestCoroutineScheduler()
            val dispatcher = StandardTestDispatcher(scheduler)
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val selfId = PeerId("peer-self")
            val remotePeer = PeerId("peer-remote")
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
                        antiEntropyInterval = 500.milliseconds,
                        maxAntiEntropyInterval = 30.seconds,
                        deliveredGossipInterval = 1.hours,
                        ackBatchInterval = 1.hours,
                        syncRequestTimeout = 5.seconds,
                    ),
                )
            try {
                scheduler.runCurrent()
                val initialBroadcasts = seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest }
                assertEquals(1, initialBroadcasts)

                // Explicit triggerAntiEntropy() must broadcast exactly once (not twice via signal + direct call)
                quilter.triggerAntiEntropy()
                scheduler.runCurrent()
                assertEquals(
                    2,
                    seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest },
                )

                // CollectionDigest with inline mismatch enqueues SyncRequest on outbound queue
                // and must NOT immediately trigger another CollectionDigest broadcast (ping-pong)
                val remoteSummary = KeyDigestSummary(
                    priority = 0,
                    stateRoot = 777L,
                )
                val mismatchDigest = KeyedQuiltMessage.CollectionDigest(
                    collectionRoot = 777L,
                    inlineSummaries = mapOf("catalog" to remoteSummary),
                )
                seam.incomingChannel.send(Swatch(encodeMuxMessage(mismatchDigest), remotePeer))
                scheduler.runCurrent()

                assertEquals(
                    1,
                    seam.sends.count { (peer, bytes) ->
                        val msg = decodeMuxMessage(bytes)
                        peer == remotePeer && msg is KeyedQuiltMessage.SyncRequest && msg.key == "catalog"
                    },
                )
                assertEquals(
                    2,
                    seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest },
                )
            } finally {
                quilter.close()
                scope.cancel()
            }
        }

        test("coalesces repeated queued SyncResponse messages for the same sender and key.") {
            val scope = CoroutineScope(SupervisorJob())
            val selfId = PeerId("peer-self")
            val remotePeer = PeerId("peer-remote")
            val seam = RecordingSeam(selfId = selfId, initialPeers = setOf(selfId, remotePeer))
            val mux = MuxSeam(seam, scope)

            val firstStarted = Channel<Unit>(1)
            val unblockFirst = Channel<Unit>(1)
            val mergedKeys = mutableListOf<String>()
            val store = TestEntityStore(
                onMerge = { key ->
                    mergedKeys.add(key)
                    if (key == "doc:blocker") {
                        firstStarted.trySend(Unit)
                        unblockFirst.receive()
                    }
                },
            )

            val quilter =
                KeyedQuilter(
                    selfReplicaId = ReplicaId("self"),
                    muxSeam = mux,
                    keySerializer = String.serializer(),
                    provider = store,
                    scope = scope,
                    config = KeyedQuilterConfig(
                        maxConcurrentInboundSyncs = 1,
                        antiEntropyInterval = 1.hours,
                    ),
                )
            try {
                fun syncResp(key: String, item: String, seq: Long) =
                    KeyedQuiltMessage.SyncResponse(
                        key = key,
                        payload = LavaCbor.encodeToByteArray(
                            TestSetState.serializer(),
                            TestSetState(setOf(item), mapOf("remote" to seq)),
                        ),
                        isFullState = true,
                        priority = 2,
                    )

                // Occupy the single inbound worker
                seam.incomingChannel.send(Swatch(encodeMuxMessage(syncResp("doc:blocker", "b", 1L)), remotePeer))
                until(2.seconds) { firstStarted.tryReceive().isSuccess }

                // Queue 5 repeated SyncResponses for (remotePeer, doc:target) while worker is busy
                for (i in 1..5) {
                    seam.incomingChannel.send(Swatch(encodeMuxMessage(syncResp("doc:target", "v$i", i.toLong())), remotePeer))
                }
                delay(50.milliseconds)

                unblockFirst.send(Unit)
                until(2.seconds) { store.get("doc:target").items.contains("v5") }
                delay(50.milliseconds)

                assertEquals(1, mergedKeys.count { it == "doc:target" })
            } finally {
                quilter.close()
                scope.cancel()
            }
        }
    }

    testSuite("No-op slice full-state escalation") {
        @OptIn(ExperimentalCoroutinesApi::class)
        test("escalates to a single full-state SyncRequest on the second consecutive no-op slice and not the first.") {
            val scheduler = TestCoroutineScheduler()
            val dispatcher = StandardTestDispatcher(scheduler)
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val selfId = PeerId("peer-self")
            val remotePeer = PeerId("peer-remote")
            val seam = RecordingSeam(selfId = selfId, initialPeers = setOf(selfId, remotePeer))
            val mux = MuxSeam(seam, scope)
            val store = TestEntityStore(priorities = mapOf("doc:1" to 2))
            store.putLocal("doc:1", "local-1", ReplicaId("self"), 1L)

            val quilter =
                KeyedQuilter(
                    selfReplicaId = ReplicaId("self"),
                    muxSeam = mux,
                    keySerializer = String.serializer(),
                    provider = store,
                    scope = scope,
                    dispatcher = dispatcher,
                    config = KeyedQuilterConfig(
                        maxNoopSlicesBeforeFullSync = 2,
                        antiEntropyInterval = 1.hours,
                        deliveredGossipInterval = 1.hours,
                        ackBatchInterval = 1.hours,
                    ),
                )
            try {
                fun docSyncReqs() =
                    seam.sends
                        .filter { (peer, _) -> peer == remotePeer }
                        .map { decodeMuxMessage(it.second) }
                        .filterIsInstance<KeyedQuiltMessage.SyncRequest<String>>()
                        .filter { it.key == "doc:1" }

                val emptySlice = LavaCbor.encodeToByteArray(TestSetState.serializer(), TestSetState())
                val keyDigest = KeyedQuiltMessage.KeyDigest(
                    summaries = mapOf("doc:1" to KeyDigestSummary(priority = 2, stateRoot = 9001L)),
                )
                val noopSlice = KeyedQuiltMessage.SyncResponse(
                    key = "doc:1",
                    priority = 2,
                    payload = emptySlice,
                    isFullState = false,
                )

                scheduler.runCurrent()

                // First mismatched digest -> incremental SyncRequest #1
                seam.incomingChannel.send(Swatch(encodeMuxMessage(keyDigest), remotePeer))
                scheduler.runCurrent()
                assertEquals(1, docSyncReqs().size)
                assertTrue(docSyncReqs()[0].watermark != null)

                // First no-op slice must NOT escalate yet (maxNoopSlicesBeforeFullSync = 2)
                seam.incomingChannel.send(Swatch(encodeMuxMessage(noopSlice), remotePeer))
                scheduler.runCurrent()
                assertEquals(1, docSyncReqs().size)

                // Second mismatched digest -> incremental SyncRequest #2
                seam.incomingChannel.send(Swatch(encodeMuxMessage(keyDigest), remotePeer))
                scheduler.runCurrent()
                assertEquals(2, docSyncReqs().size)
                assertTrue(docSyncReqs()[1].watermark != null)

                // Second consecutive no-op slice escalates immediately to full-state SyncRequest(watermark = null)
                seam.incomingChannel.send(Swatch(encodeMuxMessage(noopSlice), remotePeer))
                scheduler.runCurrent()
                assertEquals(3, docSyncReqs().size)
                assertEquals(null, docSyncReqs()[2].watermark)
            } finally {
                quilter.close()
                scope.cancel()
            }
        }

        @OptIn(ExperimentalCoroutinesApi::class)
        test("converges on the escalated full-state SyncResponse and clears recovery state.") {
            val scheduler = TestCoroutineScheduler()
            val dispatcher = StandardTestDispatcher(scheduler)
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val selfId = PeerId("peer-self")
            val remotePeer = PeerId("peer-remote")
            val seam = RecordingSeam(selfId = selfId, initialPeers = setOf(selfId, remotePeer))
            val mux = MuxSeam(seam, scope)
            val store = TestEntityStore(priorities = mapOf("doc:1" to 2))
            store.putLocal("doc:1", "local-1", ReplicaId("self"), 1L)

            val quilter =
                KeyedQuilter(
                    selfReplicaId = ReplicaId("self"),
                    muxSeam = mux,
                    keySerializer = String.serializer(),
                    provider = store,
                    scope = scope,
                    dispatcher = dispatcher,
                    config = KeyedQuilterConfig(
                        maxNoopSlicesBeforeFullSync = 2,
                        antiEntropyInterval = 1.hours,
                        deliveredGossipInterval = 1.hours,
                        ackBatchInterval = 1.hours,
                    ),
                )
            try {
                fun docSyncReqs() =
                    seam.sends
                        .filter { (peer, _) -> peer == remotePeer }
                        .map { decodeMuxMessage(it.second) }
                        .filterIsInstance<KeyedQuiltMessage.SyncRequest<String>>()
                        .filter { it.key == "doc:1" }

                val emptySlice = LavaCbor.encodeToByteArray(TestSetState.serializer(), TestSetState())
                val keyDigest = KeyedQuiltMessage.KeyDigest(
                    summaries = mapOf("doc:1" to KeyDigestSummary(priority = 2, stateRoot = 9002L)),
                )
                val noopSlice = KeyedQuiltMessage.SyncResponse(
                    key = "doc:1",
                    priority = 2,
                    payload = emptySlice,
                    isFullState = false,
                )

                scheduler.runCurrent()

                // Two consecutive no-op slices trigger full-state fallback
                repeat(2) {
                    seam.incomingChannel.send(Swatch(encodeMuxMessage(keyDigest), remotePeer))
                    scheduler.runCurrent()
                    seam.incomingChannel.send(Swatch(encodeMuxMessage(noopSlice), remotePeer))
                    scheduler.runCurrent()
                }
                assertEquals(3, docSyncReqs().size)
                assertEquals(null, docSyncReqs()[2].watermark)

                // Reply to full-state request with missing state -> converges and clears recovery state
                val fullPayload = LavaCbor.encodeToByteArray(
                    TestSetState.serializer(),
                    TestSetState(setOf("local-1", "remote-missing"), mapOf("self" to 1L, "remote" to 1L)),
                )
                seam.incomingChannel.send(
                    Swatch(
                        encodeMuxMessage(
                            KeyedQuiltMessage.SyncResponse(
                                key = "doc:1",
                                priority = 2,
                                payload = fullPayload,
                                isFullState = true,
                            ),
                        ),
                        remotePeer,
                    ),
                )
                scheduler.runCurrent()
                assertEquals(setOf("local-1", "remote-missing"), store.get("doc:1").items)

                // Recovery state was cleared, so a new mismatch starts fresh with incremental slice (not suppressed)
                val nextDigest = KeyedQuiltMessage.KeyDigest(
                    summaries = mapOf("doc:1" to KeyDigestSummary(priority = 2, stateRoot = 9003L)),
                )
                seam.incomingChannel.send(Swatch(encodeMuxMessage(nextDigest), remotePeer))
                scheduler.runCurrent()
                assertEquals(4, docSyncReqs().size)
                assertTrue(docSyncReqs()[3].watermark != null)
            } finally {
                quilter.close()
                scope.cancel()
            }
        }

        @OptIn(ExperimentalCoroutinesApi::class)
        test("stops escalating after an unchanged full-state SyncResponse for the same mismatched roots.") {
            val scheduler = TestCoroutineScheduler()
            val dispatcher = StandardTestDispatcher(scheduler)
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val selfId = PeerId("peer-self")
            val remotePeer = PeerId("peer-remote")
            val seam = RecordingSeam(selfId = selfId, initialPeers = setOf(selfId, remotePeer))
            val mux = MuxSeam(seam, scope)
            val store = TestEntityStore(priorities = mapOf("doc:1" to 2))
            store.putLocal("doc:1", "local-1", ReplicaId("self"), 1L)

            val quilter =
                KeyedQuilter(
                    selfReplicaId = ReplicaId("self"),
                    muxSeam = mux,
                    keySerializer = String.serializer(),
                    provider = store,
                    scope = scope,
                    dispatcher = dispatcher,
                    config = KeyedQuilterConfig(
                        maxNoopSlicesBeforeFullSync = 2,
                        antiEntropyInterval = 1.hours,
                        deliveredGossipInterval = 1.hours,
                        ackBatchInterval = 1.hours,
                        syncRequestTimeout = 1.seconds,
                    ),
                )
            try {
                fun docSyncReqs() =
                    seam.sends
                        .filter { (peer, _) -> peer == remotePeer }
                        .map { decodeMuxMessage(it.second) }
                        .filterIsInstance<KeyedQuiltMessage.SyncRequest<String>>()
                        .filter { it.key == "doc:1" }

                val emptyPayload = LavaCbor.encodeToByteArray(TestSetState.serializer(), TestSetState())
                val keyDigest = KeyedQuiltMessage.KeyDigest(
                    summaries = mapOf("doc:1" to KeyDigestSummary(priority = 2, stateRoot = 9004L)),
                )
                val noopSlice = KeyedQuiltMessage.SyncResponse(
                    key = "doc:1",
                    priority = 2,
                    payload = emptyPayload,
                    isFullState = false,
                )
                val noopFull = KeyedQuiltMessage.SyncResponse(
                    key = "doc:1",
                    priority = 2,
                    payload = emptyPayload,
                    isFullState = true,
                )

                scheduler.runCurrent()

                // Two consecutive no-op slices trigger one full-state fallback
                repeat(2) {
                    seam.incomingChannel.send(Swatch(encodeMuxMessage(keyDigest), remotePeer))
                    scheduler.runCurrent()
                    seam.incomingChannel.send(Swatch(encodeMuxMessage(noopSlice), remotePeer))
                    scheduler.runCurrent()
                }
                assertEquals(3, docSyncReqs().size)
                assertEquals(null, docSyncReqs()[2].watermark)

                // Unchanged full-state response exhausts recovery for this exact (localRoot, remoteRoot)
                seam.incomingChannel.send(Swatch(encodeMuxMessage(noopFull), remotePeer))
                scheduler.runCurrent()

                // Even after syncRequestTimeout elapses, repeated digests for the same roots send nothing further
                repeat(3) {
                    scheduler.advanceTimeBy(2.seconds)
                    scheduler.runCurrent()
                    seam.incomingChannel.send(Swatch(encodeMuxMessage(keyDigest), remotePeer))
                    scheduler.runCurrent()
                }
                assertEquals(3, docSyncReqs().size)
            } finally {
                quilter.close()
                scope.cancel()
            }
        }

        @OptIn(ExperimentalCoroutinesApi::class)
        test("resets recovery exhaustion when remoteRoot changes, localRoot changes, or the peer reconnects.") {
            val scheduler = TestCoroutineScheduler()
            val dispatcher = StandardTestDispatcher(scheduler)
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val selfId = PeerId("peer-self")
            val remotePeer = PeerId("peer-remote")
            val seam = RecordingSeam(selfId = selfId, initialPeers = setOf(selfId, remotePeer))
            val mux = MuxSeam(seam, scope)
            val store = TestEntityStore(priorities = mapOf("doc:1" to 2))
            store.putLocal("doc:1", "local-1", ReplicaId("self"), 1L)

            val quilter =
                KeyedQuilter(
                    selfReplicaId = ReplicaId("self"),
                    muxSeam = mux,
                    keySerializer = String.serializer(),
                    provider = store,
                    scope = scope,
                    dispatcher = dispatcher,
                    config = KeyedQuilterConfig(
                        maxNoopSlicesBeforeFullSync = 2,
                        antiEntropyInterval = 1.hours,
                        deliveredGossipInterval = 1.hours,
                        ackBatchInterval = 1.hours,
                    ),
                )
            try {
                fun docSyncReqs() =
                    seam.sends
                        .filter { (peer, _) -> peer == remotePeer }
                        .map { decodeMuxMessage(it.second) }
                        .filterIsInstance<KeyedQuiltMessage.SyncRequest<String>>()
                        .filter { it.key == "doc:1" }

                val emptyPayload = LavaCbor.encodeToByteArray(TestSetState.serializer(), TestSetState())
                val noopSlice = KeyedQuiltMessage.SyncResponse("doc:1", 2, emptyPayload, isFullState = false)
                val noopFull = KeyedQuiltMessage.SyncResponse("doc:1", 2, emptyPayload, isFullState = true)

                suspend fun exhaustForRemoteRoot(remoteRoot: Long) {
                    val digest = KeyedQuiltMessage.KeyDigest(
                        summaries = mapOf("doc:1" to KeyDigestSummary(priority = 2, stateRoot = remoteRoot)),
                    )
                    repeat(2) {
                        seam.incomingChannel.send(Swatch(encodeMuxMessage(digest), remotePeer))
                        scheduler.runCurrent()
                        seam.incomingChannel.send(Swatch(encodeMuxMessage(noopSlice), remotePeer))
                        scheduler.runCurrent()
                    }
                    seam.incomingChannel.send(Swatch(encodeMuxMessage(noopFull), remotePeer))
                    scheduler.runCurrent()
                }

                scheduler.runCurrent()

                // Exhaust for (local-1, 100L)
                exhaustForRemoteRoot(100L)
                assertEquals(3, docSyncReqs().size)

                // 1. remoteRoot changes -> resets exhaustion and sends a new incremental SyncRequest
                exhaustForRemoteRoot(200L)
                assertEquals(6, docSyncReqs().size)
                assertTrue(docSyncReqs()[3].watermark != null)
                assertTrue(docSyncReqs()[4].watermark != null)
                assertEquals(null, docSyncReqs()[5].watermark)

                // 2. localRoot changes -> resets exhaustion even for the same remoteRoot 200L
                val localDelta = store.putLocal("doc:1", "local-2", ReplicaId("self"), 2L)
                quilter.apply("doc:1", localDelta)
                scheduler.runCurrent()
                exhaustForRemoteRoot(200L)
                assertEquals(9, docSyncReqs().size)
                assertTrue(docSyncReqs()[6].watermark != null)
                assertTrue(docSyncReqs()[7].watermark != null)
                assertEquals(null, docSyncReqs()[8].watermark)

                // 3. Peer disconnect & reconnect -> clears exhaustion even for identical (local-2, 200L)
                seam.peersFlow.value = setOf(selfId)
                scheduler.runCurrent()
                seam.peersFlow.value = setOf(selfId, remotePeer)
                scheduler.runCurrent()
                exhaustForRemoteRoot(200L)
                assertEquals(12, docSyncReqs().size)
                assertTrue(docSyncReqs()[9].watermark != null)
                assertTrue(docSyncReqs()[10].watermark != null)
                assertEquals(null, docSyncReqs()[11].watermark)
            } finally {
                quilter.close()
                scope.cancel()
            }
        }

        @OptIn(ExperimentalCoroutinesApi::class)
        test("does not reset anti-entropy backoff on no-op slices, escalation, or unchanged full-state responses.") {
            val scheduler = TestCoroutineScheduler()
            val dispatcher = StandardTestDispatcher(scheduler)
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val selfId = PeerId("peer-self")
            val remotePeer = PeerId("peer-remote")
            val seam = RecordingSeam(selfId = selfId, initialPeers = setOf(selfId, remotePeer))
            val mux = MuxSeam(seam, scope)
            val store = TestEntityStore(priorities = mapOf("doc:1" to 2))
            store.putLocal("doc:1", "local-1", ReplicaId("self"), 1L)

            val quilter =
                KeyedQuilter(
                    selfReplicaId = ReplicaId("self"),
                    muxSeam = mux,
                    keySerializer = String.serializer(),
                    provider = store,
                    scope = scope,
                    dispatcher = dispatcher,
                    config = KeyedQuilterConfig(
                        maxNoopSlicesBeforeFullSync = 2,
                        antiEntropyInterval = 500.milliseconds,
                        maxAntiEntropyInterval = 30.seconds,
                        deliveredGossipInterval = 1.hours,
                        ackBatchInterval = 1.hours,
                    ),
                )
            try {
                fun digestCount() =
                    seam.broadcasts.count { decodeMuxMessage(it) is KeyedQuiltMessage.CollectionDigest }

                val emptyPayload = LavaCbor.encodeToByteArray(TestSetState.serializer(), TestSetState())
                val keyDigest = KeyedQuiltMessage.KeyDigest(
                    summaries = mapOf("doc:1" to KeyDigestSummary(priority = 2, stateRoot = 9999L)),
                )
                val noopSlice = KeyedQuiltMessage.SyncResponse("doc:1", 2, emptyPayload, isFullState = false)
                val noopFull = KeyedQuiltMessage.SyncResponse("doc:1", 2, emptyPayload, isFullState = true)

                // Initial broadcast at t = 0
                scheduler.runCurrent()
                assertEquals(1, digestCount())

                // Let backoff grow: 500ms -> 1s -> 2s (now next interval is 4s)
                scheduler.advanceTimeBy(500.milliseconds + 1.seconds + 2.seconds)
                scheduler.runCurrent()
                assertEquals(4, digestCount())

                // Trigger 2 no-op slices (causing full-state escalation) + unchanged full-state response
                repeat(2) {
                    seam.incomingChannel.send(Swatch(encodeMuxMessage(keyDigest), remotePeer))
                    scheduler.runCurrent()
                    seam.incomingChannel.send(Swatch(encodeMuxMessage(noopSlice), remotePeer))
                    scheduler.runCurrent()
                }
                seam.incomingChannel.send(Swatch(encodeMuxMessage(noopFull), remotePeer))
                scheduler.runCurrent()

                // None of those events may trigger an immediate broadcast or reset the 4s backoff interval
                assertEquals(4, digestCount())
                scheduler.advanceTimeBy(3999.milliseconds)
                scheduler.runCurrent()
                assertEquals(4, digestCount())
                scheduler.advanceTimeBy(1.milliseconds)
                scheduler.runCurrent()
                assertEquals(5, digestCount())
            } finally {
                quilter.close()
                scope.cancel()
            }
        }

        @OptIn(ExperimentalCoroutinesApi::class)
        test("does not escalate on a stale no-op slice and clears recovery state for old roots.") {
            val scheduler = TestCoroutineScheduler()
            val dispatcher = StandardTestDispatcher(scheduler)
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val selfId = PeerId("peer-self")
            val remotePeer = PeerId("peer-remote")
            val seam = RecordingSeam(selfId = selfId, initialPeers = setOf(selfId, remotePeer))
            val mux = MuxSeam(seam, scope)
            val store = TestEntityStore(priorities = mapOf("doc:1" to 2))
            store.putLocal("doc:1", "local-1", ReplicaId("self"), 1L)
            val initialState = store.get("doc:1")

            val quilter =
                KeyedQuilter(
                    selfReplicaId = ReplicaId("self"),
                    muxSeam = mux,
                    keySerializer = String.serializer(),
                    provider = store,
                    scope = scope,
                    dispatcher = dispatcher,
                    config = KeyedQuilterConfig(
                        maxNoopSlicesBeforeFullSync = 2,
                        antiEntropyInterval = 1.hours,
                        deliveredGossipInterval = 1.hours,
                        ackBatchInterval = 1.hours,
                    ),
                )
            try {
                fun docSyncReqs() =
                    seam.sends
                        .filter { (peer, _) -> peer == remotePeer }
                        .map { decodeMuxMessage(it.second) }
                        .filterIsInstance<KeyedQuiltMessage.SyncRequest<String>>()
                        .filter { it.key == "doc:1" }

                val emptySlice = LavaCbor.encodeToByteArray(TestSetState.serializer(), TestSetState())
                val keyDigest = KeyedQuiltMessage.KeyDigest(
                    summaries = mapOf("doc:1" to KeyDigestSummary(priority = 2, stateRoot = 9001L)),
                )
                val noopSlice = KeyedQuiltMessage.SyncResponse(
                    key = "doc:1",
                    priority = 2,
                    payload = emptySlice,
                    isFullState = false,
                )

                scheduler.runCurrent()

                // First mismatched digest and no-op slice -> count = 1 for (local-1, 9001L)
                seam.incomingChannel.send(Swatch(encodeMuxMessage(keyDigest), remotePeer))
                scheduler.runCurrent()
                assertEquals(1, docSyncReqs().size)
                seam.incomingChannel.send(Swatch(encodeMuxMessage(noopSlice), remotePeer))
                scheduler.runCurrent()
                assertEquals(1, docSyncReqs().size)

                // Second mismatched digest -> SyncRequest #2 in flight with local-1 root
                seam.incomingChannel.send(Swatch(encodeMuxMessage(keyDigest), remotePeer))
                scheduler.runCurrent()
                assertEquals(2, docSyncReqs().size)

                // Local state changes while SyncRequest #2 is in flight
                val localDelta = store.putLocal("doc:1", "local-2", ReplicaId("self"), 2L)
                quilter.apply("doc:1", localDelta)
                scheduler.runCurrent()

                // Stale no-op slice must NOT escalate and must clear the old (local-1, 9001L) entry
                seam.incomingChannel.send(Swatch(encodeMuxMessage(noopSlice), remotePeer))
                scheduler.runCurrent()
                assertEquals(2, docSyncReqs().size)

                // Restore local-1 and refresh cached summaries without clearing noopRecoveryStates;
                // a fresh pair of no-op slices must now be required before escalating.
                store.states["doc:1"] = initialState
                seam.incomingChannel.send(
                    Swatch(encodeMuxMessage(KeyedQuiltMessage.KeyDigestRequest<String>(keys = null)), remotePeer),
                )
                scheduler.runCurrent()

                seam.incomingChannel.send(Swatch(encodeMuxMessage(keyDigest), remotePeer))
                scheduler.runCurrent()
                assertEquals(3, docSyncReqs().size)
                seam.incomingChannel.send(Swatch(encodeMuxMessage(noopSlice), remotePeer))
                scheduler.runCurrent()
                assertEquals(3, docSyncReqs().size)

                seam.incomingChannel.send(Swatch(encodeMuxMessage(keyDigest), remotePeer))
                scheduler.runCurrent()
                assertEquals(4, docSyncReqs().size)
                seam.incomingChannel.send(Swatch(encodeMuxMessage(noopSlice), remotePeer))
                scheduler.runCurrent()
                assertEquals(5, docSyncReqs().size)
                assertEquals(null, docSyncReqs()[4].watermark)
            } finally {
                quilter.close()
                scope.cancel()
            }
        }

        @OptIn(ExperimentalCoroutinesApi::class)
        test("does not suppress future SyncRequests after unchanged full-state response when maxNoopSlicesBeforeFullSync is 0.") {
            val scheduler = TestCoroutineScheduler()
            val dispatcher = StandardTestDispatcher(scheduler)
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val selfId = PeerId("peer-self")
            val remotePeer = PeerId("peer-remote")
            val seam = RecordingSeam(selfId = selfId, initialPeers = setOf(selfId, remotePeer))
            val mux = MuxSeam(seam, scope)
            val store = TestEntityStore(priorities = mapOf("doc:1" to 2))
            store.putLocal("doc:1", "local-1", ReplicaId("self"), 1L)

            val quilter =
                KeyedQuilter(
                    selfReplicaId = ReplicaId("self"),
                    muxSeam = mux,
                    keySerializer = String.serializer(),
                    provider = store,
                    scope = scope,
                    dispatcher = dispatcher,
                    config = KeyedQuilterConfig(
                        maxNoopSlicesBeforeFullSync = 0,
                        antiEntropyInterval = 1.hours,
                        deliveredGossipInterval = 1.hours,
                        ackBatchInterval = 1.hours,
                    ),
                )
            try {
                fun docSyncReqs() =
                    seam.sends
                        .filter { (peer, _) -> peer == remotePeer }
                        .map { decodeMuxMessage(it.second) }
                        .filterIsInstance<KeyedQuiltMessage.SyncRequest<String>>()
                        .filter { it.key == "doc:1" }

                val emptyPayload = LavaCbor.encodeToByteArray(TestSetState.serializer(), TestSetState())
                val keyDigest = KeyedQuiltMessage.KeyDigest(
                    summaries = mapOf("doc:1" to KeyDigestSummary(priority = 2, stateRoot = 9003L)),
                )
                val noopFull = KeyedQuiltMessage.SyncResponse(
                    key = "doc:1",
                    priority = 2,
                    payload = emptyPayload,
                    isFullState = true,
                )

                scheduler.runCurrent()

                // First mismatched digest -> incremental SyncRequest #1
                seam.incomingChannel.send(Swatch(encodeMuxMessage(keyDigest), remotePeer))
                scheduler.runCurrent()
                assertEquals(1, docSyncReqs().size)
                assertTrue(docSyncReqs()[0].watermark != null)

                // Ordinary unchanged full-state response must NOT record fullSyncAttempted = true
                seam.incomingChannel.send(Swatch(encodeMuxMessage(noopFull), remotePeer))
                scheduler.runCurrent()
                assertEquals(1, docSyncReqs().size)

                // Subsequent digest for the same roots still sends a new SyncRequest
                seam.incomingChannel.send(Swatch(encodeMuxMessage(keyDigest), remotePeer))
                scheduler.runCurrent()
                assertEquals(2, docSyncReqs().size)
                assertTrue(docSyncReqs()[1].watermark != null)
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
    val body = LavaCbor.encodeToByteArray(KeyedQuiltMessage.serializer(String.serializer()), msg)
    return byteArrayOf(0x00.toByte()) + body
}

@OptIn(ExperimentalSerializationApi::class)
private fun decodeMuxMessage(payload: ByteArray): KeyedQuiltMessage<String> =
    LavaCbor.decodeFromByteArray(
        KeyedQuiltMessage.serializer(String.serializer()),
        payload.copyOfRange(1, payload.size),
    )
