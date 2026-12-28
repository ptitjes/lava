package io.github.ptitjes.lava.core.net

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.di.CoreConfig
import io.github.ptitjes.lava.core.foundation.di.PlatformPriority
import io.github.ptitjes.lava.core.foundation.sync.CausalWatermark
import io.github.ptitjes.lava.core.foundation.sync.DefaultKeyedQuiltCbor
import io.github.ptitjes.lava.core.foundation.sync.EntityBinding
import io.github.ptitjes.lava.core.foundation.sync.EntitySyncSummary
import io.github.ptitjes.lava.core.foundation.sync.KeyedEntityProvider
import io.github.ptitjes.lava.core.sync.KeyedQuilter
import io.github.ptitjes.lava.core.sync.KeyedQuilterConfig
import io.github.ptitjes.lava.core.foundation.sync.TypedEntityBinding
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.fetchAndIncrement
import kotlin.concurrent.atomics.update
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.FabricAvailability
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.core.SeamState
import us.tractat.kuilt.core.Swatch
import us.tractat.kuilt.core.TransportCapability
import us.tractat.kuilt.core.TransportRole
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.identity.DeviceRank
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.identity.test.FakeKeyScheme
import us.tractat.kuilt.identity.test.TestOnlyKeyScheme
import us.tractat.kuilt.identity.test.fakePersonaKeyStore
import us.tractat.kuilt.session.ActAs
import us.tractat.kuilt.session.SessionRole
import us.tractat.kuilt.session.admit.AdmissionDecision
import us.tractat.kuilt.session.admit.AdmissionPolicy
import us.tractat.kuilt.session.admit.HostAdmission
import us.tractat.kuilt.session.admit.RejectCode
import us.tractat.kuilt.store.DurableStore
import us.tractat.kuilt.store.InMemoryDurableStore
import us.tractat.kuilt.store.StoreKey

@OptIn(ExperimentalAtomicApi::class)
private class RecordingDurableStore(
    private val delegate: DurableStore = InMemoryDurableStore(),
) : DurableStore {
    private val _writeCount = AtomicInt(0)
    private val _deleteCount = AtomicInt(0)
    private val _writtenKeys = AtomicReference<List<StoreKey>>(emptyList())

    val writeCount: Int
        get() = _writeCount.load()

    val deleteCount: Int
        get() = _deleteCount.load()

    val writtenKeys: List<StoreKey>
        get() = _writtenKeys.load()

    override suspend fun read(key: StoreKey): ByteArray? = delegate.read(key)

    override suspend fun write(key: StoreKey, bytes: ByteArray) {
        val _ = _writeCount.fetchAndIncrement()
        _writtenKeys.update { it + key }
        delegate.write(key, bytes)
    }

    override suspend fun delete(key: StoreKey) {
        val _ = _deleteCount.fetchAndIncrement()
        delegate.delete(key)
    }
}

@Serializable
private data class HandoffSetState(
    val items: Set<String> = emptySet(),
    val delivered: Map<String, Long> = emptyMap(),
) : Quilted<HandoffSetState> {
    override fun piece(other: HandoffSetState): HandoffSetState {
        val mergedItems = items + other.items
        val mergedDelivered = delivered.toMutableMap()
        for ((k, v) in other.delivered) {
            val prev = mergedDelivered[k] ?: 0L
            if (v > prev) mergedDelivered[k] = v
        }
        return HandoffSetState(mergedItems, mergedDelivered)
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

@OptIn(ExperimentalAtomicApi::class, ExperimentalSerializationApi::class)
private class HandoffEntityStore : KeyedEntityProvider<String> {
    private val states = AtomicReference<Map<String, HandoffSetState>>(emptyMap())

    fun get(key: String): HandoffSetState = states.load()[key] ?: HandoffSetState()

    fun putLocal(key: String, item: String, replica: ReplicaId, seq: Long): ByteArray {
        val delta = HandoffSetState(setOf(item), mapOf(replica.value to seq))
        states.update { current ->
            val prev = current[key] ?: HandoffSetState()
            current + (key to prev.piece(delta))
        }
        return DefaultKeyedQuiltCbor.encodeToByteArray(HandoffSetState.serializer(), delta)
    }

    override fun listSummaries(): Map<String, EntitySyncSummary> =
        states.load().mapValues { (_, s) ->
            EntitySyncSummary(
                priority = 2,
                watermark = s.toWatermark(),
                stateRoot = s.stateRoot(),
            )
        }

    override suspend fun openBinding(key: String): EntityBinding =
        TypedEntityBinding(
            serializer = HandoffSetState.serializer(),
            getState = { get(key) },
            mergeState = { incoming ->
                var changed = false
                states.update { current ->
                    val prev = current[key] ?: HandoffSetState()
                    val merged = prev.piece(incoming)
                    changed = merged != prev
                    if (changed) current + (key to merged) else current
                }
                changed
            },
            computeSummary = { s ->
                EntitySyncSummary(
                    priority = 2,
                    watermark = s.toWatermark(),
                    stateRoot = s.stateRoot(),
                )
            },
        )
}

private suspend fun <T> kotlinx.coroutines.test.TestCoroutineScheduler.awaitWithPumping(
    deferred: kotlinx.coroutines.Deferred<T>,
    step: kotlin.time.Duration = 100.milliseconds,
): T {
    while (!deferred.isCompleted) {
        advanceTimeBy(step)
        runCurrent()
        if (!deferred.isCompleted) {
            withContext(Dispatchers.Default) { delay(5.milliseconds) }
        }
    }
    return deferred.await()
}

@OptIn(TestOnlyKeyScheme::class, ExperimentalSerializationApi::class, ExperimentalAtomicApi::class)
val NetworkRoomManagerTest by testSuite {

    testSuite("Channel URI formatting") {
        test("formats entity-scoped channel identifiers consistently") {
            assertEquals("lava:user:alice", NetworkRoomManager.userChannelId("alice"))
            assertEquals("lava:root:shared-123", NetworkRoomManager.rootChannelId("shared-123"))
            assertEquals("lava:ephemeral:session-xyz", NetworkRoomManager.ephemeralChannelId("session-xyz"))
        }

        test("derives deterministic personal room key.") {
            val secret = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
            val key1 = LavaRendezvous.derivePersonalRoomKey("alice", secret)
            val key2 = LavaRendezvous.derivePersonalRoomKey("alice", secret)
            val key3 = LavaRendezvous.derivePersonalRoomKey("bob", secret)
            assertTrue(key1.isNotBlank())
            assertEquals(key1, key2)
            assertNotEquals(key1, key3)
        }
    }

    testSuite("Priority election and preemptive handoff") {
        test("openSharedRootRoom returns RoomHandle with room and muxSeam.") {
            val mgr = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-x")),
                peerId = "peer-x",
                deviceKeyStore = InMemoryDeviceKeyStore(),
                config = CoreConfig(joinAttemptTimeoutMs = 100L),
            )
            try {
                val rootId = RootId("root-1")
                val handle = mgr.openSharedRootRoom(rootId, "root-key-123")
                assertEquals(NetworkRoomManager.rootChannelId(rootId), handle.channelId)
                assertNotNull(handle.room)
                assertNotNull(handle.muxSeam)
                mgr.closeRoom(handle.channelId)
            } finally {
                mgr.closeSuspending()
            }
        }

        test("elects Desktop peer as host over Mobile and Web peers in electLobby.") {
            InMemoryMeshLoom.reset()
            val mgrDesktop = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-desktop")),
                peerId = "peer-desktop",
                deviceKeyStore = InMemoryDeviceKeyStore(),
                config = CoreConfig(electionPriority = PlatformPriority.DESKTOP, joinAttemptTimeoutMs = 100L),
            )
            val mgrMobile = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-mobile")),
                peerId = "peer-mobile",
                deviceKeyStore = InMemoryDeviceKeyStore(),
                config = CoreConfig(electionPriority = PlatformPriority.MOBILE, joinAttemptTimeoutMs = 100L),
            )
            val mgrWeb = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-web")),
                peerId = "peer-web",
                deviceKeyStore = InMemoryDeviceKeyStore(),
                config = CoreConfig(electionPriority = PlatformPriority.WEB, joinAttemptTimeoutMs = 100L),
            )

            try {
                val roomKey = "test-priority-room-key"
                val handleDesktop = mgrDesktop.openUserRoom("alice", roomKey)
                val handleMobile = mgrMobile.openUserRoom("alice", roomKey)
                val handleWeb = mgrWeb.openUserRoom("alice", roomKey)

                until(5.seconds) {
                    handleDesktop.room.role.value == SessionRole.Host &&
                        handleMobile.room.role.value == SessionRole.Joiner &&
                        handleWeb.room.role.value == SessionRole.Joiner
                }

                assertEquals(SessionRole.Host, handleDesktop.room.role.value)
                assertEquals(SessionRole.Joiner, handleMobile.room.role.value)
                assertEquals(SessionRole.Joiner, handleWeb.room.role.value)
            } finally {
                mgrDesktop.closeSuspending()
                mgrMobile.closeSuspending()
                mgrWeb.closeSuspending()
                InMemoryMeshLoom.reset()
            }
        }

        test("elects Mobile peer as host over Web peer in electLobby.") {
            InMemoryMeshLoom.reset()
            assertTrue(PlatformPriority.MOBILE > PlatformPriority.WEB)
            val mgrMobile = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-mobile-tier")),
                peerId = "peer-mobile-tier",
                deviceKeyStore = InMemoryDeviceKeyStore(),
                config = CoreConfig(electionPriority = PlatformPriority.MOBILE, joinAttemptTimeoutMs = 100L),
            )
            val mgrWeb = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-web-tier")),
                peerId = "peer-web-tier",
                deviceKeyStore = InMemoryDeviceKeyStore(),
                config = CoreConfig(electionPriority = PlatformPriority.WEB, joinAttemptTimeoutMs = 100L),
            )

            try {
                val roomKey = "test-mobile-web-room-key"
                val handleMobile = mgrMobile.openUserRoom("alice-mobile-web", roomKey)
                val handleWeb = mgrWeb.openUserRoom("alice-mobile-web", roomKey)

                until(5.seconds) {
                    handleMobile.room.role.value == SessionRole.Host &&
                        handleWeb.room.role.value == SessionRole.Joiner
                }

                assertEquals(SessionRole.Host, handleMobile.room.role.value)
                assertEquals(SessionRole.Joiner, handleWeb.room.role.value)
            } finally {
                mgrMobile.closeSuspending()
                mgrWeb.closeSuspending()
                InMemoryMeshLoom.reset()
            }
        }

        test("preemptive handoff: higher priority peer joining active lower priority host triggers handoff") {
            val mgrMobile = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-mobile")),
                peerId = "peer-mobile",
                deviceKeyStore = InMemoryDeviceKeyStore(),
                config = CoreConfig(electionPriority = PlatformPriority.MOBILE, joinAttemptTimeoutMs = 100L),
            )
            val mgrDesktop = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-desktop")),
                peerId = "peer-desktop",
                deviceKeyStore = InMemoryDeviceKeyStore(),
                config = CoreConfig(electionPriority = PlatformPriority.DESKTOP, joinAttemptTimeoutMs = 100L),
            )

            try {
                val roomKey = "test-handoff-key"
                // Mobile opens first and becomes host
                val handleMobile = mgrMobile.openUserRoom("bob", roomKey)
                val initialMuxMobile = handleMobile.muxSeam

                until(5.seconds) {
                    handleMobile.room.role.value == SessionRole.Host
                }

                // Desktop (higher priority) opens later
                val handleDesktop = mgrDesktop.openUserRoom("bob", roomKey)

                // Mobile observes higher priority and hands off; Desktop becomes host
                until(15.seconds) {
                    val mobileRoom = mgrMobile.activeRooms.value[NetworkRoomManager.userChannelId("bob")]
                    val desktopRoom = mgrDesktop.activeRooms.value[NetworkRoomManager.userChannelId("bob")]
                    desktopRoom?.role?.value == SessionRole.Host &&
                        mobileRoom?.role?.value == SessionRole.Joiner
                }

                // Verify MuxSeam instances survive handoff without tearing
                assertSame(initialMuxMobile, mgrMobile.getOrCreateMuxSeam(NetworkRoomManager.userChannelId("bob")))

                // Verify data channels communicate seamlessly after handoff
                val chDesktop = handleDesktop.muxSeam.channel(0x00)
                val chMobile = handleMobile.muxSeam.channel(0x00)
                var receivedText: String? = null
                val collectJob = launch {
                    chMobile.incoming.collect {
                        receivedText = it.toByteArray().decodeToString()
                    }
                }
                until(5.seconds) {
                    chDesktop.broadcast("hello-after-handoff".encodeToByteArray())
                    receivedText == "hello-after-handoff"
                }
                collectJob.cancelAndJoin()
            } finally {
                mgrDesktop.closeSuspending()
                mgrMobile.closeSuspending()
            }
        }

        test("preserves KeyedQuilter state and pending frames with zero data loss across preemptive handoff.") {
            InMemoryMeshLoom.reset()
            val mgrMobile = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-quilt-mobile")),
                peerId = "peer-quilt-mobile",
                deviceKeyStore = InMemoryDeviceKeyStore(),
                config = CoreConfig(electionPriority = PlatformPriority.MOBILE, joinAttemptTimeoutMs = 100L),
            )
            val mgrDesktop = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-quilt-desktop")),
                peerId = "peer-quilt-desktop",
                deviceKeyStore = InMemoryDeviceKeyStore(),
                config = CoreConfig(electionPriority = PlatformPriority.DESKTOP, joinAttemptTimeoutMs = 100L),
            )
            val quiltScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val storeMobile = HandoffEntityStore()
            val storeDesktop = HandoffEntityStore()
            var qMobile: KeyedQuilter<String>? = null
            var qDesktop: KeyedQuilter<String>? = null

            try {
                val rootId = RootId("root-handoff-quilt")
                val roomKey = "handoff-quilt-key"
                val handleMobile = mgrMobile.openSharedRootRoom(rootId, roomKey)
                val initialMuxMobile = handleMobile.muxSeam

                until(5.seconds) {
                    handleMobile.room.role.value == SessionRole.Host
                }

                val mobileQuilter = KeyedQuilter(
                    selfReplicaId = ReplicaId("mobile"),
                    muxSeam = handleMobile.muxSeam,
                    keySerializer = String.serializer(),
                    provider = storeMobile,
                    scope = quiltScope,
                    config = KeyedQuilterConfig(antiEntropyInterval = 100.milliseconds),
                ).also { qMobile = it }

                mobileQuilter.apply(
                    "doc:1",
                    storeMobile.putLocal("doc:1", "before-handoff-1", ReplicaId("mobile"), 1L),
                )
                mobileQuilter.apply(
                    "doc:2",
                    storeMobile.putLocal("doc:2", "before-handoff-2", ReplicaId("mobile"), 1L),
                )

                // Desktop joins and triggers preemptive handoff while Mobile emits frames across the boundary
                val handleDesktop = mgrDesktop.openSharedRootRoom(rootId, roomKey)
                val initialMuxDesktop = handleDesktop.muxSeam
                val desktopQuilter = KeyedQuilter(
                    selfReplicaId = ReplicaId("desktop"),
                    muxSeam = handleDesktop.muxSeam,
                    keySerializer = String.serializer(),
                    provider = storeDesktop,
                    scope = quiltScope,
                    config = KeyedQuilterConfig(antiEntropyInterval = 100.milliseconds),
                ).also { qDesktop = it }

                val duringHandoffJob = launch {
                    mobileQuilter.apply(
                        "doc:1",
                        storeMobile.putLocal("doc:1", "during-handoff-1", ReplicaId("mobile"), 2L),
                    )
                    mobileQuilter.apply(
                        "doc:1",
                        storeMobile.putLocal("doc:1", "during-handoff-2", ReplicaId("mobile"), 3L),
                    )
                }

                withClue("Desktop takes over hosting while Mobile transitions to Joiner") {
                    until(15.seconds) {
                        val mobileRoom = mgrMobile.activeRooms.value[handleMobile.channelId]
                        val desktopRoom = mgrDesktop.activeRooms.value[handleDesktop.channelId]
                        desktopRoom?.role?.value == SessionRole.Host &&
                            mobileRoom?.role?.value == SessionRole.Joiner
                    }
                }
                duringHandoffJob.join()

                assertSame(initialMuxMobile, mgrMobile.getOrCreateMuxSeam(handleMobile.channelId))
                assertSame(initialMuxDesktop, mgrDesktop.getOrCreateMuxSeam(handleDesktop.channelId))

                // Continue replicating after Desktop takes over hosting
                desktopQuilter.apply(
                    "doc:1",
                    storeDesktop.putLocal("doc:1", "after-handoff-desktop", ReplicaId("desktop"), 1L),
                )
                mobileQuilter.apply(
                    "doc:1",
                    storeMobile.putLocal("doc:1", "after-handoff-mobile", ReplicaId("mobile"), 4L),
                )

                val expectedDoc1 = setOf(
                    "before-handoff-1",
                    "during-handoff-1",
                    "during-handoff-2",
                    "after-handoff-desktop",
                    "after-handoff-mobile",
                )
                val expectedDoc2 = setOf("before-handoff-2")

                withClue("KeyedQuilter converges both peers with zero data loss after handoff") {
                    until(15.seconds) {
                        storeMobile.get("doc:1").items == expectedDoc1 &&
                            storeDesktop.get("doc:1").items == expectedDoc1 &&
                            storeMobile.get("doc:2").items == expectedDoc2 &&
                            storeDesktop.get("doc:2").items == expectedDoc2
                    }
                }
                assertEquals(mobileQuilter.currentCollectionRoot(), desktopQuilter.currentCollectionRoot())
            } finally {
                qMobile?.close()
                qDesktop?.close()
                quiltScope.cancel()
                mgrDesktop.closeSuspending()
                mgrMobile.closeSuspending()
                InMemoryMeshLoom.reset()
            }
        }

        test("re-elects host and preserves MuxSeam when current host is lost") {
            InMemoryMeshLoom.reset()
            val mgrHost1 = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-host-1")),
                peerId = "peer-host-1",
                deviceKeyStore = InMemoryDeviceKeyStore(),
                config = CoreConfig(electionPriority = PlatformPriority.DESKTOP, joinAttemptTimeoutMs = 100L),
            )
            val mgrJoiner = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-joiner")),
                peerId = "peer-joiner",
                deviceKeyStore = InMemoryDeviceKeyStore(),
                config = CoreConfig(electionPriority = PlatformPriority.MOBILE, joinAttemptTimeoutMs = 100L),
            )
            val mgrHost2 = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-host-2")),
                peerId = "peer-host-2",
                deviceKeyStore = InMemoryDeviceKeyStore(),
                config = CoreConfig(electionPriority = PlatformPriority.DESKTOP, joinAttemptTimeoutMs = 100L),
            )

            try {
                val roomKey = "test-hostlost-key"
                val handleHost1 = mgrHost1.openUserRoom("charlie", roomKey)
                val handleJoiner = mgrJoiner.openUserRoom("charlie", roomKey)

                until(5.seconds) {
                    handleHost1.room.role.value == SessionRole.Host &&
                        handleJoiner.room.role.value == SessionRole.Joiner
                }

                val initialMuxJoiner = handleJoiner.muxSeam

                // Start second desktop host candidate, then close host1
                val handleHost2 = mgrHost2.openUserRoom("charlie", roomKey)
                mgrHost1.closeRoom(handleHost1.channelId)

                // Joiner recovers upon HostLost and attaches to Host2
                until(15.seconds) {
                    val joinerRoom = mgrJoiner.activeRooms.value[NetworkRoomManager.userChannelId("charlie")]
                    val host2Room = mgrHost2.activeRooms.value[NetworkRoomManager.userChannelId("charlie")]
                    host2Room?.role?.value == SessionRole.Host &&
                        joinerRoom?.role?.value == SessionRole.Joiner
                }

                assertSame(initialMuxJoiner, mgrJoiner.getOrCreateMuxSeam(NetworkRoomManager.userChannelId("charlie")))

                val chHost2 = handleHost2.muxSeam.channel(0x00)
                val chJoiner = handleJoiner.muxSeam.channel(0x00)
                var receivedText: String? = null
                val collectJob = launch {
                    chJoiner.incoming.collect {
                        receivedText = it.toByteArray().decodeToString()
                    }
                }
                until(5.seconds) {
                    chHost2.broadcast("hello-from-host-2".encodeToByteArray())
                    receivedText == "hello-from-host-2"
                }
                collectJob.cancelAndJoin()
            } finally {
                mgrHost2.closeSuspending()
                mgrHost1.closeSuspending()
                mgrJoiner.closeSuspending()
            }
        }

        test("openEphemeralRoom creates throwaway in-memory room with unlinkable derived PeerId and zero durable writes.") {
            InMemoryMeshLoom.reset()
            val durableStore1 = RecordingDurableStore(InMemoryDurableStore())
            val durableStore2 = RecordingDurableStore(InMemoryDurableStore())
            val keyStore1 = InMemoryDeviceKeyStore()
            val keyStore2 = InMemoryDeviceKeyStore()
            val revocations1 = RevocationList.open(durableStore1)
            val revocations2 = RevocationList.open(durableStore2)
            val personaCache1 = PersonaCache.open(durableStore1, bound = 1024, keys = keyStore1)
            val personaCache2 = PersonaCache.open(durableStore2, bound = 1024, keys = keyStore2)
            PersonaStore.open(durableStore1, keyStore1)
            PersonaStore.open(durableStore2, keyStore2)

            assertEquals(0, durableStore1.writeCount)
            assertEquals(0, durableStore2.writeCount)

            val mgr1 = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-eph-1")),
                peerId = "peer-eph-1",
                deviceKeyStore = keyStore1,
                roomAdmissionPolicy = RoomAdmissionPolicy.open(
                    revocations = revocations1,
                    deviceKeyStore = keyStore1,
                    personas = personaCache1,
                ),
                config = CoreConfig(joinAttemptTimeoutMs = 100L),
                actAsProvider = ActAsProvider { error("openEphemeralRoom must not resolve durable actAsProvider") },
            )
            val mgr2 = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-eph-2")),
                peerId = "peer-eph-2",
                deviceKeyStore = keyStore2,
                roomAdmissionPolicy = RoomAdmissionPolicy.open(
                    revocations = revocations2,
                    deviceKeyStore = keyStore2,
                    personas = personaCache2,
                ),
                config = CoreConfig(joinAttemptTimeoutMs = 100L),
                actAsProvider = ActAsProvider { error("openEphemeralRoom must not resolve durable actAsProvider") },
            )

            try {
                val ephemeralChannel = NetworkRoomManager.ephemeralChannelId("session-token-123")
                val handle1 = mgr1.openEphemeralRoom(ephemeralChannel, roomKey = "ephemeral-key")
                val handle2 = mgr2.openEphemeralRoom(ephemeralChannel, roomKey = "ephemeral-key")

                assertNotEquals("peer-eph-1", handle1.room.selfId.value)
                assertNotEquals("peer-eph-2", handle2.room.selfId.value)
                assertTrue(handle1.room.selfId.value.startsWith("kp-"))
                assertTrue(handle2.room.selfId.value.startsWith("kp-"))
                assertNotEquals(handle1.room.selfId, handle2.room.selfId)

                val otherChannel = NetworkRoomManager.ephemeralChannelId("session-token-456")
                val handle1Other = mgr1.openEphemeralRoom(otherChannel, roomKey = "ephemeral-key-2")
                assertNotEquals(handle1.room.selfId, handle1Other.room.selfId)
                mgr1.closeRoom(otherChannel)

                until(5.seconds) {
                    handle1.room.roster.value.isNotEmpty() && handle2.room.roster.value.isNotEmpty()
                }
                assertEquals(0, durableStore1.writeCount)
                assertEquals(0, durableStore2.writeCount)

                val ch1 = handle1.muxSeam.channel(0x00)
                val ch2 = handle2.muxSeam.channel(0x00)
                var receivedText: String? = null
                val collectJob = launch {
                    ch2.incoming.collect {
                        receivedText = it.toByteArray().decodeToString()
                    }
                }
                until(5.seconds) {
                    ch1.broadcast("ephemeral-payload".encodeToByteArray())
                    receivedText == "ephemeral-payload"
                }
                collectJob.cancelAndJoin()
                assertEquals(0, durableStore1.writeCount)
                assertEquals(0, durableStore2.writeCount)

                mgr1.closeRoom(ephemeralChannel)
                mgr2.closeRoom(ephemeralChannel)
                assertEquals(0, durableStore1.writeCount)
                assertEquals(0, durableStore2.writeCount)
            } finally {
                mgr1.closeSuspending()
                mgr2.closeSuspending()
                assertEquals(0, durableStore1.writeCount)
                assertEquals(0, durableStore2.writeCount)
                assertEquals(0, durableStore1.deleteCount)
                assertEquals(0, durableStore2.deleteCount)
                assertTrue(durableStore1.writtenKeys.isEmpty())
                assertTrue(durableStore2.writtenKeys.isEmpty())
                InMemoryMeshLoom.reset()
            }
        }

        test("ActAs.Persona authenticates user and root rooms with unlinkable derived PeerIds and Member.persona attribution") {
            val scheme = FakeKeyScheme(Random(77))
            val keyStore1 = fakePersonaKeyStore(scheme)
            val keyStore2 = fakePersonaKeyStore(scheme)
            val personaStore1 = PersonaStore.open(InMemoryDurableStore(), keyStore1)
            val personaStore2 = PersonaStore.open(InMemoryDurableStore(), keyStore2)

            val alice1 = personaStore1.mint(random = Random.Default)
            val dev2Key = keyStore2.newPersonaKey()
            personaStore1.endorse(
                alice1.id,
                by = alice1.key,
                key = dev2Key.id,
                sealingKey = dev2Key.sealingKey,
                rank = DeviceRank.Trusted,
            )
            val alice2 = checkNotNull(personaStore2.adopt(dev2Key, checkNotNull(personaStore1.graph(alice1.id))))

            val mgr1 = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-persona-1")),
                peerId = "peer-persona-1",
                deviceKeyStore = keyStore1,
                roomAdmissionPolicy = RoomAdmissionPolicy.open(deviceKeyStore = keyStore1),
                config = CoreConfig(electionPriority = PlatformPriority.DESKTOP, joinAttemptTimeoutMs = 100L),
                actAsProvider = ActAsProvider { ActAs.Persona(alice1, personaStore1) },
            )
            val mgr2 = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-persona-2")),
                peerId = "peer-persona-2",
                deviceKeyStore = keyStore2,
                roomAdmissionPolicy = RoomAdmissionPolicy.open(deviceKeyStore = keyStore2),
                config = CoreConfig(electionPriority = PlatformPriority.MOBILE, joinAttemptTimeoutMs = 100L),
                actAsProvider = ActAsProvider { ActAs.Persona(alice2, personaStore2) },
            )

            try {
                val roomKey = LavaRendezvous.derivePersonalRoomKey(alice1.id, byteArrayOf(1, 2, 3, 4))
                val userHandle1 = mgr1.openUserRoom(alice1.id.value, roomKey)
                val userHandle2 = mgr2.openUserRoom(alice1.id.value, roomKey)
                val rootHandle1 = mgr1.openSharedRootRoom(RootId("root-persona-test"), "root-secret")

                assertTrue(userHandle1.room.selfId.value.startsWith("kp-"))
                assertTrue(userHandle2.room.selfId.value.startsWith("kp-"))
                assertTrue(rootHandle1.room.selfId.value.startsWith("kp-"))
                assertNotEquals(userHandle1.room.selfId, rootHandle1.room.selfId)

                until(5.seconds) {
                    userHandle1.room.roster.value.any { it.persona == alice1.id } &&
                        userHandle2.room.roster.value.any { it.persona == alice1.id }
                }
                assertEquals(alice1.id, userHandle1.room.roster.value.first().persona)
                assertEquals(alice1.id, userHandle2.room.roster.value.first().persona)
            } finally {
                mgr1.closeSuspending()
                mgr2.closeSuspending()
            }
        }

        @OptIn(ExperimentalAtomicApi::class)
        test("join bounds hung loom.weave and uses a distinct PeerId when falling back to electLobby.") {
            val scheme = FakeKeyScheme(Random(99))
            val keyStore = fakePersonaKeyStore(scheme)
            val personaStore = PersonaStore.open(InMemoryDurableStore(), keyStore)
            val alice = personaStore.mint(random = Random.Default)
            val delegate = InMemoryMeshLoom(PeerId("peer-hung-join"))
            val joinSelfId = AtomicReference<String?>(null)
            val lobbySelfId = AtomicReference<String?>(null)
            val hangingJoinLoom =
                object : Loom {
                    override fun capability(): TransportCapability = delegate.capability()

                    override suspend fun weave(rendezvous: Rendezvous): Seam =
                        when (rendezvous) {
                            is Rendezvous.Existing -> {
                                joinSelfId.update { it ?: rendezvous.selfId?.value }
                                awaitCancellation()
                            }
                            is Rendezvous.New -> {
                                lobbySelfId.update { it ?: rendezvous.selfId?.value }
                                delegate.weave(rendezvous)
                            }
                        }
                }
            val mgr =
                LavaNetworkRoomManager(
                    loom = hangingJoinLoom,
                    peerId = "peer-hung-join",
                    deviceKeyStore = keyStore,
                    roomAdmissionPolicy = RoomAdmissionPolicy.open(deviceKeyStore = keyStore),
                    config = CoreConfig(joinAttemptTimeoutMs = 100L),
                    actAsProvider = ActAsProvider { ActAs.Persona(alice, personaStore) },
                )
            try {
                val room =
                    withContext(Dispatchers.Default) {
                        withTimeout(3.seconds) { mgr.getOrCreateRoom("lava:root:hung-join-test") }
                    }
                assertNotNull(room)
                assertNotNull(joinSelfId.load())
                assertNotNull(lobbySelfId.load())
                assertNotEquals(joinSelfId.load(), lobbySelfId.load())
            } finally {
                mgr.closeSuspending()
                delegate.close()
                InMemoryMeshLoom.reset()
            }
        }
    }

    testSuite("Failure bounding and retry backoff") {
        test("bounds hanging join weave by joinAttemptTimeoutMs and falls back with a distinct Persona selfId.") {
            val scheme = FakeKeyScheme(Random(99))
            val keyStore = fakePersonaKeyStore(scheme)
            val personaStore = PersonaStore.open(InMemoryDurableStore(), keyStore)
            val alice = personaStore.mint(random = Random.Default)
            val delegate = InMemoryMeshLoom(PeerId("peer-hang-join"))
            val existingSelfId = AtomicReference<PeerId?>(null)
            val newSelfId = AtomicReference<PeerId?>(null)
            val loom =
                object : Loom {
                    override fun capability(): TransportCapability = delegate.capability()

                    override suspend fun weave(rendezvous: Rendezvous): Seam =
                        when (rendezvous) {
                            is Rendezvous.Existing -> {
                                existingSelfId.store(rendezvous.selfId)
                                awaitCancellation()
                            }
                            is Rendezvous.New -> {
                                newSelfId.store(rendezvous.selfId)
                                delegate.weave(rendezvous)
                            }
                        }
                }
            val mgr =
                LavaNetworkRoomManager(
                    loom = loom,
                    peerId = "peer-hang-join",
                    deviceKeyStore = keyStore,
                    roomAdmissionPolicy = RoomAdmissionPolicy.open(deviceKeyStore = keyStore),
                    config = CoreConfig(joinAttemptTimeoutMs = 150L),
                    actAsProvider = ActAsProvider { ActAs.Persona(alice, personaStore) },
                )
            try {
                val roomKey = LavaRendezvous.derivePersonalRoomKey(alice.id, byteArrayOf(5, 6, 7, 8))
                val handle =
                    withContext(Dispatchers.Default) {
                        withTimeout(3.seconds) { mgr.openUserRoom(alice.id.value, roomKey) }
                    }
                val joinId = assertNotNull(existingSelfId.load(), "Expected join weave to be attempted")
                val electId = assertNotNull(newSelfId.load(), "Expected electLobby weave fallback")
                assertNotEquals(
                    joinId,
                    electId,
                    "electLobby must use a fresh SeamRoomFactory instance id distinct from the timed-out join seam",
                )
                assertEquals(electId, handle.room.selfId)
            } finally {
                mgr.closeSuspending()
                delegate.close()
                InMemoryMeshLoom.reset()
            }
        }

        test("rate-limits repeated immediate join and electLobby exceptions with bounded backoff and recovers.") {
            val delegate = InMemoryMeshLoom(PeerId("peer-backoff-ex"))
            val shouldFail = AtomicBoolean(true)
            val existingAttempts = AtomicInt(0)
            val newAttempts = AtomicInt(0)
            val loom =
                object : Loom {
                    override fun capability(): TransportCapability = delegate.capability()

                    override suspend fun weave(rendezvous: Rendezvous): Seam =
                        when (rendezvous) {
                            is Rendezvous.Existing -> {
                                val _ = existingAttempts.fetchAndIncrement()
                                if (shouldFail.load()) {
                                    throw IllegalStateException("simulated join weave failure")
                                }
                                delegate.weave(rendezvous)
                            }
                            is Rendezvous.New -> {
                                val _ = newAttempts.fetchAndIncrement()
                                if (shouldFail.load()) {
                                    throw IllegalStateException("simulated elect weave failure")
                                }
                                delegate.weave(rendezvous)
                            }
                        }
                }
            val mgr =
                LavaNetworkRoomManager(
                    loom = loom,
                    peerId = "peer-backoff-ex",
                    deviceKeyStore = InMemoryDeviceKeyStore(),
                    config = CoreConfig(joinAttemptTimeoutMs = 100L),
                )
            val roomJob = async { mgr.getOrCreateRoom("lava:root:backoff-exception-test") }
            try {
                val (attemptsIn250ms, attemptsIn750ms) =
                    withContext(Dispatchers.Default) {
                        delay(250.milliseconds)
                        val first = newAttempts.load()
                        delay(500.milliseconds)
                        first to newAttempts.load()
                    }
                assertTrue(
                    attemptsIn250ms in 1..5,
                    "Expected bounded retry attempts in 250ms, got $attemptsIn250ms " +
                        "(existing=${existingAttempts.load()})",
                )
                assertTrue(
                    attemptsIn750ms <= 6,
                    "Expected exponential backoff to keep attempts <= 6 in 750ms, got $attemptsIn750ms",
                )

                shouldFail.store(false)
                val room = withContext(Dispatchers.Default) { withTimeout(5.seconds) { roomJob.await() } }
                assertNotNull(room)
                assertEquals(SessionRole.Host, room.role.value)
            } finally {
                roomJob.cancel()
                mgr.closeSuspending()
                delegate.close()
                InMemoryMeshLoom.reset()
            }
        }

        test("rate-limits repeated torn-lobby attempts with bounded backoff and recovers.") {
            val delegate = InMemoryMeshLoom(PeerId("peer-backoff-torn"))
            val shouldFail = AtomicBoolean(true)
            val newAttempts = AtomicInt(0)
            val loom =
                object : Loom {
                    override fun capability(): TransportCapability = delegate.capability()

                    override suspend fun weave(rendezvous: Rendezvous): Seam =
                        when (rendezvous) {
                            is Rendezvous.Existing -> {
                                if (shouldFail.load()) {
                                    throw IllegalStateException("no host available")
                                }
                                delegate.weave(rendezvous)
                            }
                            is Rendezvous.New -> {
                                val _ = newAttempts.fetchAndIncrement()
                                if (shouldFail.load()) {
                                    val selfId = rendezvous.selfId ?: PeerId("peer-backoff-torn")
                                    object : Seam {
                                        override val selfId: PeerId = selfId
                                        override val peers: StateFlow<Set<PeerId>> =
                                            MutableStateFlow(setOf(selfId)).asStateFlow()
                                        override val state: StateFlow<SeamState> =
                                            MutableStateFlow<SeamState>(SeamState.Torn(CloseReason.Normal))
                                                .asStateFlow()
                                        override val incoming: Flow<Swatch> = emptyFlow()

                                        override suspend fun sendTo(peer: PeerId, payload: ByteArray) = Unit

                                        override suspend fun broadcast(payload: ByteArray) = Unit

                                        override suspend fun close(reason: CloseReason) = Unit
                                    }
                                } else {
                                    delegate.weave(rendezvous)
                                }
                            }
                        }
                }
            val mgr =
                LavaNetworkRoomManager(
                    loom = loom,
                    peerId = "peer-backoff-torn",
                    deviceKeyStore = InMemoryDeviceKeyStore(),
                    config = CoreConfig(joinAttemptTimeoutMs = 100L),
                )
            val roomJob = async { mgr.getOrCreateRoom("lava:root:backoff-torn-test") }
            try {
                val (attemptsIn250ms, attemptsIn750ms) =
                    withContext(Dispatchers.Default) {
                        delay(250.milliseconds)
                        val first = newAttempts.load()
                        delay(500.milliseconds)
                        first to newAttempts.load()
                    }
                assertTrue(
                    attemptsIn250ms in 1..5,
                    "Expected bounded retry attempts on torn lobby in 250ms, got $attemptsIn250ms",
                )
                assertTrue(
                    attemptsIn750ms <= 6,
                    "Expected exponential backoff on torn lobby to keep attempts <= 6 in 750ms, " +
                        "got $attemptsIn750ms",
                )

                shouldFail.store(false)
                val room = withContext(Dispatchers.Default) { withTimeout(5.seconds) { roomJob.await() } }
                assertNotNull(room)
                assertEquals(SessionRole.Host, room.role.value)
            } finally {
                roomJob.cancel()
                mgr.closeSuspending()
                delegate.close()
                InMemoryMeshLoom.reset()
            }
        }
    }

    testSuite("Steady-state idle and solo-host lifecycle") {
        test("keeps solo non-desktop WifiLan hosts quiet without re-weaving or committing empty lobbies.") {
            InMemoryMeshLoom.reset()
            val scheduler = TestCoroutineScheduler()
            val testDispatcher = StandardTestDispatcher(scheduler)
            val testScope = CoroutineScope(SupervisorJob() + testDispatcher)
            val existingWeaves = AtomicInt(0)
            val newWeaves = AtomicInt(0)
            val delegate = InMemoryMeshLoom(PeerId("peer-mobile-idle"))
            val wifiLanLoom =
                object : Loom {
                    override fun capability(): TransportCapability =
                        TransportCapability(
                            roles = setOf(TransportRole.Discovery, TransportRole.Data, TransportRole.WifiLan),
                            availability = FabricAvailability.Available,
                        )

                    override suspend fun weave(rendezvous: Rendezvous): Seam {
                        when (rendezvous) {
                            is Rendezvous.Existing -> {
                                val _ = existingWeaves.fetchAndIncrement()
                            }
                            is Rendezvous.New -> {
                                val _ = newWeaves.fetchAndIncrement()
                            }
                        }
                        return delegate.weave(rendezvous)
                    }
                }
            val mgr =
                LavaNetworkRoomManager(
                    loom = wifiLanLoom,
                    peerId = "peer-mobile-idle",
                    deviceKeyStore = InMemoryDeviceKeyStore(),
                    dispatcher = testDispatcher,
                    config = CoreConfig(electionPriority = PlatformPriority.MOBILE, joinAttemptTimeoutMs = 100L),
                )
            try {
                val rootHandleDeferred = testScope.async { mgr.openSharedRootRoom(RootId("root-idle"), "rk-root") }
                val userHandleDeferred = testScope.async { mgr.openUserRoom("alice-idle", "rk-user") }
                val rootHandle = scheduler.awaitWithPumping(rootHandleDeferred)
                val userHandle = scheduler.awaitWithPumping(userHandleDeferred)
                assertEquals(SessionRole.Host, rootHandle.room.role.value)
                assertEquals(SessionRole.Host, userHandle.room.role.value)
                assertTrue(rootHandle.room.roster.value.isEmpty())
                assertTrue(userHandle.room.roster.value.isEmpty())

                val rootSelfId = rootHandle.room.selfId
                val userSelfId = userHandle.room.selfId
                val baselineExisting = existingWeaves.load()
                val baselineNew = newWeaves.load()

                // Advance well past the legacy 10s SOLO_HOST_REJOIN_INTERVAL (6x).
                scheduler.advanceTimeBy(60.seconds)
                scheduler.runCurrent()

                assertEquals(
                    baselineExisting,
                    existingWeaves.load(),
                    "Solo WifiLan rooms must not re-weave join attempts while idle with no peers",
                )
                assertEquals(
                    baselineNew,
                    newWeaves.load(),
                    "Solo WifiLan rooms must not re-weave electLobby or commit empty lobbies while idle with no peers",
                )
                assertSame(rootHandle.room, mgr.activeRooms.value[rootHandle.channelId])
                assertSame(userHandle.room, mgr.activeRooms.value[userHandle.channelId])
                assertEquals(rootSelfId, rootHandle.room.selfId)
                assertEquals(userSelfId, userHandle.room.selfId)
            } finally {
                testScope.cancel()
                val closeJob =
                    kotlinx.coroutines.CoroutineScope(Dispatchers.Default).async {
                        mgr.closeSuspending()
                    }
                scheduler.awaitWithPumping(closeJob)
                delegate.close()
                InMemoryMeshLoom.reset()
            }
        }

        test("restarts a solo non-desktop WifiLan host once on explicit restartSoloHostRooms.") {
            InMemoryMeshLoom.reset()
            val scheduler = TestCoroutineScheduler()
            val testDispatcher = StandardTestDispatcher(scheduler)
            val testScope = CoroutineScope(SupervisorJob() + testDispatcher)
            val existingWeaves = AtomicInt(0)
            val newWeaves = AtomicInt(0)
            val delegate = InMemoryMeshLoom(PeerId("peer-mobile-restart"))
            val wifiLanLoom =
                object : Loom {
                    override fun capability(): TransportCapability =
                        TransportCapability(
                            roles = setOf(TransportRole.Discovery, TransportRole.Data, TransportRole.WifiLan),
                            availability = FabricAvailability.Available,
                        )

                    override suspend fun weave(rendezvous: Rendezvous): Seam {
                        when (rendezvous) {
                            is Rendezvous.Existing -> {
                                val _ = existingWeaves.fetchAndIncrement()
                            }
                            is Rendezvous.New -> {
                                val _ = newWeaves.fetchAndIncrement()
                            }
                        }
                        return delegate.weave(rendezvous)
                    }
                }
            val mgr =
                LavaNetworkRoomManager(
                    loom = wifiLanLoom,
                    peerId = "peer-mobile-restart",
                    deviceKeyStore = InMemoryDeviceKeyStore(),
                    dispatcher = testDispatcher,
                    config = CoreConfig(electionPriority = PlatformPriority.MOBILE, joinAttemptTimeoutMs = 100L),
                )
            try {
                val handleDeferred = testScope.async { mgr.openSharedRootRoom(RootId("root-restart"), "rk-restart") }
                val handle = scheduler.awaitWithPumping(handleDeferred)
                assertEquals(SessionRole.Host, handle.room.role.value)

                val baselineExisting = existingWeaves.load()
                val baselineNew = newWeaves.load()

                mgr.restartSoloHostRooms()
                scheduler.advanceTimeBy(1.seconds)
                scheduler.runCurrent()

                assertEquals(baselineExisting + 1, existingWeaves.load())
                assertEquals(baselineNew + 1, newWeaves.load())

                val restartedRoom = assertNotNull(mgr.activeRooms.value[handle.channelId])
                assertNotEquals(handle.room, restartedRoom)

                // After the single explicit restart, stay quiet again.
                scheduler.advanceTimeBy(60.seconds)
                scheduler.runCurrent()
                assertEquals(baselineExisting + 1, existingWeaves.load())
                assertEquals(baselineNew + 1, newWeaves.load())
                assertSame(restartedRoom, mgr.activeRooms.value[handle.channelId])
            } finally {
                testScope.cancel()
                val closeJob =
                    kotlinx.coroutines.CoroutineScope(Dispatchers.Default).async {
                        mgr.closeSuspending()
                    }
                scheduler.awaitWithPumping(closeJob)
                delegate.close()
                InMemoryMeshLoom.reset()
            }
        }

        test("rejoins with bounded exponential backoff only while an unadmitted peer sits on a solo WifiLan host seam.") {
            val scheduler = TestCoroutineScheduler()
            val testDispatcher = StandardTestDispatcher(scheduler)
            val testScope = CoroutineScope(SupervisorJob() + testDispatcher)
            val existingWeaves = AtomicInt(0)
            val newWeaves = AtomicInt(0)
            val remotePeerPresent = AtomicBoolean(false)
            val fakeRemotePeer = PeerId("peer-other-solo-host")
            val activePeerFlows = AtomicReference<List<Pair<PeerId, MutableStateFlow<Set<PeerId>>>>>(emptyList())

            fun setRemotePresent(present: Boolean) {
                remotePeerPresent.store(present)
                for ((selfId, flow) in activePeerFlows.load()) {
                    flow.value = if (present) setOf(selfId, fakeRemotePeer) else setOf(selfId)
                }
            }

            val wifiLanLoom =
                object : Loom {
                    override fun capability(): TransportCapability =
                        TransportCapability(
                            roles = setOf(TransportRole.Discovery, TransportRole.Data, TransportRole.WifiLan),
                            availability = FabricAvailability.Available,
                        )

                    override suspend fun weave(rendezvous: Rendezvous): Seam {
                        val selfId = rendezvous.selfId ?: PeerId("peer-mobile-unadmitted")
                        when (rendezvous) {
                            is Rendezvous.Existing -> {
                                val _ = existingWeaves.fetchAndIncrement()
                            }
                            is Rendezvous.New -> {
                                val _ = newWeaves.fetchAndIncrement()
                            }
                        }
                        val peersFlow = MutableStateFlow(setOf(selfId))
                        val stateFlow = MutableStateFlow<SeamState>(SeamState.Woven)
                        if (rendezvous is Rendezvous.New) {
                            activePeerFlows.update { it + (selfId to peersFlow) }
                            if (remotePeerPresent.load()) {
                                // Simulate a peer (e.g., another solo host) connecting right after
                                // this lobby commits as solo Host rather than mid-election.
                                testScope.launch {
                                    delay(750.milliseconds)
                                    if (remotePeerPresent.load() && stateFlow.value !is SeamState.Torn) {
                                        peersFlow.value = setOf(selfId, fakeRemotePeer)
                                    }
                                }
                            }
                        }
                        return object : Seam {
                            override val selfId: PeerId = selfId
                            override val peers: StateFlow<Set<PeerId>> = peersFlow.asStateFlow()
                            override val state: StateFlow<SeamState> = stateFlow.asStateFlow()
                            override val incoming: Flow<Swatch> = emptyFlow()

                            override suspend fun sendTo(peer: PeerId, payload: ByteArray) = Unit

                            override suspend fun broadcast(payload: ByteArray) = Unit

                            override suspend fun close(reason: CloseReason) {
                                stateFlow.value = SeamState.Torn(reason)
                            }
                        }
                    }
                }
            val mgr =
                LavaNetworkRoomManager(
                    loom = wifiLanLoom,
                    peerId = "peer-mobile-unadmitted",
                    deviceKeyStore = InMemoryDeviceKeyStore(),
                    dispatcher = testDispatcher,
                    config = CoreConfig(electionPriority = PlatformPriority.MOBILE, joinAttemptTimeoutMs = 100L),
                )
            try {
                val handleDeferred = testScope.async { mgr.openSharedRootRoom(RootId("root-unadmitted"), "rk-unadmitted") }
                val handle = scheduler.awaitWithPumping(handleDeferred)
                assertEquals(SessionRole.Host, handle.room.role.value)

                val soloExisting = existingWeaves.load()
                val soloNew = newWeaves.load()

                // No remote peer on seam: remain completely quiet.
                scheduler.advanceTimeBy(60.seconds)
                scheduler.runCurrent()
                assertEquals(soloExisting, existingWeaves.load())
                assertEquals(soloNew, newWeaves.load())

                // Inject an unadmitted remote peer (e.g., another solo host): triggers peer-gated rejoin.
                setRemotePresent(true)
                scheduler.advanceTimeBy(5.seconds)
                scheduler.runCurrent()
                val afterFirstBurst = newWeaves.load()
                assertTrue(
                    afterFirstBurst > soloNew,
                    "Expected solo host to retry join when an unadmitted peer remains on the seam",
                )

                // Over the next 60s with the peer still unadmitted, retries must be bounded by exponential backoff.
                scheduler.advanceTimeBy(60.seconds)
                scheduler.runCurrent()
                val deltaIn60s = newWeaves.load() - afterFirstBurst
                assertTrue(
                    deltaIn60s in 1..6,
                    "Expected exponential backoff to bound unadmitted-peer rejoins to 1..6 in 60s, got $deltaIn60s",
                )

                // Once the unadmitted peer leaves, solo host stays quiet again.
                setRemotePresent(false)
                scheduler.advanceTimeBy(5.seconds)
                scheduler.runCurrent()
                val quietExisting = existingWeaves.load()
                val quietNew = newWeaves.load()
                scheduler.advanceTimeBy(60.seconds)
                scheduler.runCurrent()
                assertEquals(quietExisting, existingWeaves.load())
                assertEquals(quietNew, newWeaves.load())
            } finally {
                testScope.cancel()
                val closeJob =
                    kotlinx.coroutines.CoroutineScope(Dispatchers.Default).async {
                        mgr.closeSuspending()
                    }
                scheduler.awaitWithPumping(closeJob)
            }
        }

        test("keeps a connected non-desktop WifiLan joiner quiet under a stable desktop host.") {
            InMemoryMeshLoom.reset()
            val mobileExistingWeaves = AtomicInt(0)
            val mobileNewWeaves = AtomicInt(0)
            val desktopDelegate = InMemoryMeshLoom(PeerId("peer-desktop-stable"))
            val mobileDelegate = InMemoryMeshLoom(PeerId("peer-mobile-stable"))
            val desktopLoom =
                object : Loom {
                    override fun capability(): TransportCapability =
                        TransportCapability(
                            roles = setOf(TransportRole.Discovery, TransportRole.Data, TransportRole.WifiLan),
                            availability = FabricAvailability.Available,
                        )

                    override suspend fun weave(rendezvous: Rendezvous): Seam = desktopDelegate.weave(rendezvous)
                }
            val mobileLoom =
                object : Loom {
                    override fun capability(): TransportCapability =
                        TransportCapability(
                            roles = setOf(TransportRole.Discovery, TransportRole.Data, TransportRole.WifiLan),
                            availability = FabricAvailability.Available,
                        )

                    override suspend fun weave(rendezvous: Rendezvous): Seam {
                        when (rendezvous) {
                            is Rendezvous.Existing -> {
                                val _ = mobileExistingWeaves.fetchAndIncrement()
                            }
                            is Rendezvous.New -> {
                                val _ = mobileNewWeaves.fetchAndIncrement()
                            }
                        }
                        return mobileDelegate.weave(rendezvous)
                    }
                }
            val mgrDesktop =
                LavaNetworkRoomManager(
                    loom = desktopLoom,
                    peerId = "peer-desktop-stable",
                    deviceKeyStore = InMemoryDeviceKeyStore(),
                    config = CoreConfig(electionPriority = PlatformPriority.DESKTOP, joinAttemptTimeoutMs = 100L),
                )
            val mgrMobile =
                LavaNetworkRoomManager(
                    loom = mobileLoom,
                    peerId = "peer-mobile-stable",
                    deviceKeyStore = InMemoryDeviceKeyStore(),
                    config = CoreConfig(electionPriority = PlatformPriority.MOBILE, joinAttemptTimeoutMs = 100L),
                )
            try {
                val roomKey = "stable-wifi-room-key"
                val desktopHandle = mgrDesktop.openUserRoom("alice-stable", roomKey)
                val mobileHandle = mgrMobile.openUserRoom("alice-stable", roomKey)
                until(5.seconds) {
                    desktopHandle.room.role.value == SessionRole.Host &&
                        mobileHandle.room.role.value == SessionRole.Joiner &&
                        mobileHandle.room.roster.value.isNotEmpty()
                }
                val baselineExisting = mobileExistingWeaves.load()
                val baselineNew = mobileNewWeaves.load()
                val baselineRoom = mgrMobile.activeRooms.value[mobileHandle.channelId]

                delay(1500.milliseconds)

                assertEquals(baselineExisting, mobileExistingWeaves.load())
                assertEquals(baselineNew, mobileNewWeaves.load())
                assertSame(baselineRoom, mgrMobile.activeRooms.value[mobileHandle.channelId])
                assertEquals(SessionRole.Joiner, baselineRoom?.role?.value)
            } finally {
                mgrMobile.closeSuspending()
                mgrDesktop.closeSuspending()
                desktopDelegate.close()
                mobileDelegate.close()
                InMemoryMeshLoom.reset()
            }
        }

        test("keeps full joinAttemptTimeoutMs on WifiLan after HostLost to avoid premature empty-lobby fallback.") {
            InMemoryMeshLoom.reset()
            val mobileExistingWeaves = AtomicInt(0)
            val mobileNewWeaves = AtomicInt(0)
            val host1Delegate = InMemoryMeshLoom(PeerId("peer-hl-host1"))
            val host2Delegate = InMemoryMeshLoom(PeerId("peer-hl-host2"))
            val mobileDelegate = InMemoryMeshLoom(PeerId("peer-hl-mobile"))
            val channelId = NetworkRoomManager.userChannelId("dave-hl")
            val delayJoinOnce = AtomicBoolean(false)
            val host2Ready = CompletableDeferred<Unit>()
            val existingTimes = AtomicReference<List<String>>(emptyList())
            lateinit var mgrMobile: LavaNetworkRoomManager
            val mobileLoom =
                object : Loom {
                    override fun capability(): TransportCapability =
                        TransportCapability(
                            roles = setOf(TransportRole.Discovery, TransportRole.Data, TransportRole.WifiLan),
                            availability = FabricAvailability.Available,
                        )

                    override suspend fun weave(rendezvous: Rendezvous): Seam =
                        when (rendezvous) {
                            is Rendezvous.Existing -> {
                                val n = mobileExistingWeaves.fetchAndIncrement()
                                existingTimes.update { it + "Existing#$n" }
                                if (
                                    mgrMobile.activeRooms.value[channelId] == null &&
                                        delayJoinOnce.compareAndSet(expectedValue = true, newValue = false)
                                ) {
                                    existingTimes.update { it + "delay-start" }
                                    // Longer than the legacy 300ms justLostHost cap, well under 1500ms timeout.
                                    delay(500.milliseconds)
                                    host2Ready.await()
                                    existingTimes.update { it + "host2-ready" }
                                }
                                mobileDelegate.weave(rendezvous)
                            }
                            is Rendezvous.New -> {
                                val n = mobileNewWeaves.fetchAndIncrement()
                                existingTimes.update { it + "New#$n" }
                                mobileDelegate.weave(rendezvous)
                            }
                        }
                }
            val mgrHost1 =
                LavaNetworkRoomManager(
                    loom = host1Delegate,
                    peerId = "peer-hl-host1",
                    deviceKeyStore = InMemoryDeviceKeyStore(),
                    config = CoreConfig(electionPriority = PlatformPriority.DESKTOP, joinAttemptTimeoutMs = 100L),
                )
            val mgrHost2 =
                LavaNetworkRoomManager(
                    loom = host2Delegate,
                    peerId = "peer-hl-host2",
                    deviceKeyStore = InMemoryDeviceKeyStore(),
                    config = CoreConfig(electionPriority = PlatformPriority.DESKTOP, joinAttemptTimeoutMs = 100L),
                )
            mgrMobile =
                LavaNetworkRoomManager(
                    loom = mobileLoom,
                    peerId = "peer-hl-mobile",
                    deviceKeyStore = InMemoryDeviceKeyStore(),
                    config = CoreConfig(electionPriority = PlatformPriority.MOBILE, joinAttemptTimeoutMs = 1500L),
                )
            try {
                val roomKey = "hostlost-wifi-key"
                val handleHost1 = mgrHost1.openUserRoom("dave-hl", roomKey)
                until(5.seconds) {
                    handleHost1.room.role.value == SessionRole.Host
                }
                val handleMobile = mgrMobile.openUserRoom("dave-hl", roomKey)
                until(5.seconds) {
                    handleHost1.room.role.value == SessionRole.Host &&
                        handleMobile.room.role.value == SessionRole.Joiner &&
                        handleMobile.room.roster.value.isNotEmpty()
                }
                val newWeavesBeforeHostLoss = mobileNewWeaves.load()
                val mobileExiting = CompletableDeferred<Unit>()
                delayJoinOnce.store(true)
                val host2Job = async {
                    mobileExiting.await()
                    val h2 = mgrHost2.openUserRoom("dave-hl", roomKey)
                    until(5.seconds) { h2.room.role.value == SessionRole.Host }
                    host2Ready.complete(Unit)
                    h2
                }
                mgrHost1.closeRoom(handleHost1.channelId)
                withClue("host2/mobile exit trace=${existingTimes.load()}") {
                    until(5.seconds) {
                        "delay-start" in existingTimes.load()
                    }
                }
                mobileExiting.complete(Unit)
                val _ = host2Job.await()

                until(10.seconds) {
                    val mobileRoom = mgrMobile.activeRooms.value[handleMobile.channelId]
                    mobileRoom != null &&
                        mobileRoom !== handleMobile.room &&
                        mobileRoom.role.value == SessionRole.Joiner &&
                        mobileRoom.roster.value.isNotEmpty()
                }
                assertTrue(
                    "delay-start" in existingTimes.load(),
                    "Expected post-HostLost join retry to exercise the 500ms delay; trace=${existingTimes.load()}",
                )
                assertEquals(
                    newWeavesBeforeHostLoss,
                    mobileNewWeaves.load(),
                    "WifiLan HostLost retry must not time out at 300ms and fall back to electLobby; trace=${existingTimes.load()}",
                )
            } finally {
                mgrMobile.closeSuspending()
                mgrHost2.closeSuspending()
                mgrHost1.closeSuspending()
                host1Delegate.close()
                host2Delegate.close()
                mobileDelegate.close()
                InMemoryMeshLoom.reset()
            }
        }

        test("backs off repeated AdmissionFailed exits instead of spinning in a tight loop.") {
            InMemoryMeshLoom.reset()
            val scheduler = TestCoroutineScheduler()
            val testDispatcher = StandardTestDispatcher(scheduler)
            val testScope = CoroutineScope(SupervisorJob() + testDispatcher)
            val hostKeyStore = InMemoryDeviceKeyStore()
            val denyAllPolicy =
                RoomAdmissionPolicy {
                    HostAdmission(
                        policy =
                            AdmissionPolicy {
                                AdmissionDecision.Reject(RejectCode.Unknown("denied", retryable = false))
                            },
                        revocations = RevocationList.inMemory(),
                        personas = PersonaCache.inMemory(bound = 64, keys = hostKeyStore),
                    )
                }
            val hostDelegate = InMemoryMeshLoom(PeerId("peer-reject-host"))
            val joinerDelegate = InMemoryMeshLoom(PeerId("peer-reject-joiner"))
            val joinerNewWeaves = AtomicInt(0)
            val joinerLoom =
                object : Loom {
                    override fun capability(): TransportCapability = joinerDelegate.capability()

                    override suspend fun weave(rendezvous: Rendezvous): Seam =
                        when (rendezvous) {
                            // Force the joiner through electLobby -> adoptJoiner so AdmissionFailed
                            // fires inside runActiveRoomSession.
                            is Rendezvous.Existing -> throw IllegalStateException("skip direct join")
                            is Rendezvous.New -> {
                                val _ = joinerNewWeaves.fetchAndIncrement()
                                joinerDelegate.weave(rendezvous)
                            }
                        }
                }
            val mgrHost =
                LavaNetworkRoomManager(
                    loom = hostDelegate,
                    peerId = "peer-reject-host",
                    deviceKeyStore = hostKeyStore,
                    roomAdmissionPolicy = denyAllPolicy,
                    dispatcher = testDispatcher,
                    config = CoreConfig(electionPriority = PlatformPriority.DESKTOP, joinAttemptTimeoutMs = 100L),
                )
            val mgrJoiner =
                LavaNetworkRoomManager(
                    loom = joinerLoom,
                    peerId = "peer-reject-joiner",
                    deviceKeyStore = InMemoryDeviceKeyStore(),
                    dispatcher = testDispatcher,
                    config = CoreConfig(electionPriority = PlatformPriority.MOBILE, joinAttemptTimeoutMs = 100L),
                )
            try {
                val hostDeferred = testScope.async { mgrHost.openSharedRootRoom(RootId("root-reject"), "rk-reject") }
                val hostHandle = scheduler.awaitWithPumping(hostDeferred)
                assertEquals(SessionRole.Host, hostHandle.room.role.value)

                val joinerDeferred = testScope.async { mgrJoiner.openSharedRootRoom(RootId("root-reject"), "rk-reject") }
                var waitTicks = 0
                while (joinerNewWeaves.load() == 0 && waitTicks < 200) {
                    scheduler.advanceTimeBy(50.milliseconds)
                    scheduler.runCurrent()
                    if (joinerNewWeaves.load() == 0) {
                        withContext(Dispatchers.Default) { delay(5.milliseconds) }
                    }
                    waitTicks++
                }
                scheduler.advanceTimeBy(5.seconds)
                scheduler.runCurrent()
                val after5s = joinerNewWeaves.load()
                assertTrue(
                    after5s in 1..15,
                    "Expected repeated AdmissionFailed exits to be rate-limited by backoff, got $after5s in 5s",
                )
                joinerDeferred.cancel()
            } finally {
                testScope.cancel()
                val closeJob =
                    kotlinx.coroutines.CoroutineScope(Dispatchers.Default).async {
                        mgrJoiner.closeSuspending()
                        mgrHost.closeSuspending()
                    }
                scheduler.awaitWithPumping(closeJob)
                hostDelegate.close()
                joinerDelegate.close()
                InMemoryMeshLoom.reset()
            }
        }
    }
}
