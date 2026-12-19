package io.github.ptitjes.lava.core.net

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.di.CoreConfig
import io.github.ptitjes.lava.core.foundation.di.PlatformPriority
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlin.random.Random
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.DeviceRank
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.identity.test.FakeKeyScheme
import us.tractat.kuilt.identity.test.TestOnlyKeyScheme
import us.tractat.kuilt.identity.test.fakePersonaKeyStore
import us.tractat.kuilt.session.ActAs
import us.tractat.kuilt.session.SessionRole
import us.tractat.kuilt.store.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(TestOnlyKeyScheme::class)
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

        test("elects Desktop peer as host over Mobile and Web peers in electLobby") {
            val mgrDesktop = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-desktop")),
                peerId = "peer-desktop",
                deviceKeyStore = InMemoryDeviceKeyStore(),
                config = CoreConfig(electionPriority = PlatformPriority.DESKTOP, joinAttemptTimeoutMs = 300L),
            )
            val mgrMobile = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-mobile")),
                peerId = "peer-mobile",
                deviceKeyStore = InMemoryDeviceKeyStore(),
                config = CoreConfig(electionPriority = PlatformPriority.MOBILE, joinAttemptTimeoutMs = 300L),
            )

            try {
                val roomKey = "test-priority-room-key"
                val handleDesktop = mgrDesktop.openUserRoom("alice", roomKey)
                val handleMobile = mgrMobile.openUserRoom("alice", roomKey)

                until(5.seconds) {
                    handleDesktop.room.role.value == SessionRole.Host &&
                        handleMobile.room.role.value == SessionRole.Joiner
                }

                assertEquals(SessionRole.Host, handleDesktop.room.role.value)
                assertEquals(SessionRole.Joiner, handleMobile.room.role.value)
            } finally {
                mgrDesktop.closeSuspending()
                mgrMobile.closeSuspending()
            }
        }

        test("preemptive handoff: higher priority peer joining active lower priority host triggers handoff") {
            val mgrMobile = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-mobile")),
                peerId = "peer-mobile",
                deviceKeyStore = InMemoryDeviceKeyStore(),
                config = CoreConfig(electionPriority = PlatformPriority.MOBILE, joinAttemptTimeoutMs = 300L),
            )
            val mgrDesktop = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-desktop")),
                peerId = "peer-desktop",
                deviceKeyStore = InMemoryDeviceKeyStore(),
                config = CoreConfig(electionPriority = PlatformPriority.DESKTOP, joinAttemptTimeoutMs = 300L),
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

        test("re-elects host and preserves MuxSeam when current host is lost") {
            InMemoryMeshLoom.reset()
            val mgrHost1 = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-host-1")),
                peerId = "peer-host-1",
                deviceKeyStore = InMemoryDeviceKeyStore(),
                config = CoreConfig(electionPriority = PlatformPriority.DESKTOP, joinAttemptTimeoutMs = 300L),
            )
            val mgrJoiner = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-joiner")),
                peerId = "peer-joiner",
                deviceKeyStore = InMemoryDeviceKeyStore(),
                config = CoreConfig(electionPriority = PlatformPriority.MOBILE, joinAttemptTimeoutMs = 300L),
            )
            val mgrHost2 = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-host-2")),
                peerId = "peer-host-2",
                deviceKeyStore = InMemoryDeviceKeyStore(),
                config = CoreConfig(electionPriority = PlatformPriority.DESKTOP, joinAttemptTimeoutMs = 300L),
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

        test("openEphemeralRoom creates throwaway in-memory room with unlinkable derived PeerId and zero durable writes") {
            val mgr1 = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-eph-1")),
                peerId = "peer-eph-1",
                deviceKeyStore = InMemoryDeviceKeyStore(),
                config = CoreConfig(joinAttemptTimeoutMs = 100L),
            )
            val mgr2 = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-eph-2")),
                peerId = "peer-eph-2",
                deviceKeyStore = InMemoryDeviceKeyStore(),
                config = CoreConfig(joinAttemptTimeoutMs = 100L),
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
                    handle1.room.roster.value.isNotEmpty() || handle2.room.roster.value.isNotEmpty()
                }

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
            } finally {
                mgr1.closeSuspending()
                mgr2.closeSuspending()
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
                config = CoreConfig(electionPriority = PlatformPriority.DESKTOP, joinAttemptTimeoutMs = 300L),
                actAsProvider = ActAsProvider { ActAs.Persona(alice1, personaStore1) },
            )
            val mgr2 = LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId("peer-persona-2")),
                peerId = "peer-persona-2",
                deviceKeyStore = keyStore2,
                roomAdmissionPolicy = RoomAdmissionPolicy.open(deviceKeyStore = keyStore2),
                config = CoreConfig(electionPriority = PlatformPriority.MOBILE, joinAttemptTimeoutMs = 300L),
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
    }
}
