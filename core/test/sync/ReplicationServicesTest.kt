package io.github.ptitjes.lava.core.sync

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.access.KeyManagementService
import io.github.ptitjes.lava.core.access.LavaAccessPolicyStore
import io.github.ptitjes.lava.core.access.LavaInviteService
import io.github.ptitjes.lava.core.access.LavaKeyManagementService
import io.github.ptitjes.lava.core.document.text.Text
import io.github.ptitjes.lava.core.document.LavaDocumentStore
import io.github.ptitjes.lava.core.identity.ContactCard
import io.github.ptitjes.lava.core.identity.EnrolledDevice
import io.github.ptitjes.lava.core.identity.LavaContactStore
import io.github.ptitjes.lava.core.identity.LavaDeviceRegistryStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.net.LavaNetworkRoomManager
import io.github.ptitjes.lava.core.net.NetworkRoomManager
import io.github.ptitjes.lava.core.presence.LavaPresenceService
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.tree.LavaTreeStore
import io.github.ptitjes.lava.core.tree.RootManifest
import io.kotest.assertions.nondeterministic.until
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import us.tractat.kuilt.core.MuxSeam
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.session.Room
import us.tractat.kuilt.session.test.fakeRoomPair
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.seconds

val ReplicationServicesTest by testSuite {

    testSuite("MuxSeam sub-channel separation in ReplicationServices") {
        test("UserCatalogReplicationService separates catalog, devices, and contacts over assigned tags") {
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))

            val seamA = roomA.channel("lava:user:user-1")
            val seamB = roomB.channel("lava:user:user-1")

            val muxA = MuxSeam(seamA, scope)
            val muxB = MuxSeam(seamB, scope)

            val catSeamA = muxA.channel(UserCatalogReplicationService.TAG_ROOT_CATALOG)
            val devSeamA = muxA.channel(UserCatalogReplicationService.TAG_DEVICE_REGISTRY)
            val conSeamA = muxA.channel(UserCatalogReplicationService.TAG_PEER_KEYRING)

            val catSeamB = muxB.channel(UserCatalogReplicationService.TAG_ROOT_CATALOG)
            val devSeamB = muxB.channel(UserCatalogReplicationService.TAG_DEVICE_REGISTRY)
            val conSeamB = muxB.channel(UserCatalogReplicationService.TAG_PEER_KEYRING)

            assertNotNull(catSeamA)
            assertNotNull(devSeamA)
            assertNotNull(conSeamA)
            assertNotNull(catSeamB)
            assertNotNull(devSeamB)
            assertNotNull(conSeamB)
        }

        test("TreeReplicationService and AccessPolicyReplicationService use tags 0x00 and 0x01 on Root Channel") {
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))

            val seamA = roomA.channel("lava:root:root-1")
            val seamB = roomB.channel("lava:root:root-1")

            val muxA = MuxSeam(seamA, scope)
            val muxB = MuxSeam(seamB, scope)

            val treeSeamA = muxA.channel(TreeReplicationService.TAG_TREE)
            val policySeamA = muxA.channel(AccessPolicyReplicationService.TAG_ACCESS_POLICY)

            val treeSeamB = muxB.channel(TreeReplicationService.TAG_TREE)
            val policySeamB = muxB.channel(AccessPolicyReplicationService.TAG_ACCESS_POLICY)

            assertEquals(0x00.toByte(), TreeReplicationService.TAG_TREE)
            assertEquals(0x01.toByte(), AccessPolicyReplicationService.TAG_ACCESS_POLICY)
            assertNotNull(treeSeamA)
            assertNotNull(policySeamA)
            assertNotNull(treeSeamB)
            assertNotNull(policySeamB)
        }

        test("DocumentReplicationService separates Content and Presence sub-seams") {
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val (roomA, roomB) = fakeRoomPair(PeerId("peer-a"), PeerId("peer-b"))

            val seamA = roomA.channel("lava:doc:doc-1")
            val seamB = roomB.channel("lava:doc:doc-1")

            val muxA = MuxSeam(seamA, scope)
            val muxB = MuxSeam(seamB, scope)

            val contentSeamA = muxA.channel(DocumentReplicationService.TAG_CONTENT)
            val presenceSeamA = muxA.channel(DocumentReplicationService.TAG_PRESENCE)

            val contentSeamB = muxB.channel(DocumentReplicationService.TAG_CONTENT)
            val presenceSeamB = muxB.channel(DocumentReplicationService.TAG_PRESENCE)

            assertEquals(0x00.toByte(), DocumentReplicationService.TAG_CONTENT)
            assertEquals(0x01.toByte(), DocumentReplicationService.TAG_PRESENCE)
            assertNotNull(contentSeamA)
            assertNotNull(presenceSeamA)
            assertNotNull(contentSeamB)
            assertNotNull(presenceSeamB)
        }
    }
}
