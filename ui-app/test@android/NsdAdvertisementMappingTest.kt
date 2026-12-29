package io.github.ptitjes.lava.net

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.mdns.MDNSAdvertisement

val NsdAdvertisementMappingTest by testSuite {
    test("returns null when peerId or host is missing.") {
        val missingPeerId =
            NsdServiceRecord(
                serviceName = "lava-no-peer",
                port = 44699,
                host = "192.168.1.13",
                attributes = emptyMap(),
            )
        assertNull(missingPeerId.toAdvertisement())

        val missingHost =
            NsdServiceRecord(
                serviceName = "lava-no-host",
                port = 44699,
                host = null,
                attributes = mapOf(MDNSAdvertisement.TXT_KEY_PEER_ID to "kp-peer"),
            )
        assertNull(missingHost.toAdvertisement())
    }

    test("maps reserved TXT fields and preserves extension keys.") {
        val record =
            NsdServiceRecord(
                serviceName = "lava-host-1",
                port = 44699,
                host = "192.168.1.13",
                attributes =
                    mapOf(
                        MDNSAdvertisement.TXT_KEY_PEER_ID to "kp-host-1",
                        MDNSAdvertisement.TXT_KEY_WS_PATH to "/custom",
                        MDNSAdvertisement.TXT_KEY_PROTOCOL_VERSION to "2",
                        MDNSAdvertisement.TXT_KEY_HOST_OS to "linux",
                        MDNSAdvertisement.TXT_KEY_FABRICS to "ws",
                        MDNSAdvertisement.TXT_KEY_MC_PEER to "mc-1",
                        MDNSAdvertisement.TXT_KEY_ROOM to "room-key-1",
                        "node" to "node-base",
                        "startedAt" to "1700000000000",
                        "instance" to "inst-1",
                    ),
            )

        val ad = record.toAdvertisement()!!
        assertEquals("192.168.1.13", ad.host)
        assertEquals(44699, ad.port)
        assertEquals(PeerId("kp-host-1"), ad.serverPeerId)
        assertEquals("lava-host-1", ad.sessionName)
        assertEquals("/custom", ad.wsPath)
        assertEquals(MDNSAdvertisement.HostOs.fromTxt("linux"), ad.hostOs)
        assertEquals("ws", ad.fabrics)
        assertEquals("mc-1", ad.mcPeer)
        assertEquals("room-key-1", ad.roomKey)
        assertEquals(
            mapOf("node" to "node-base", "startedAt" to "1700000000000", "instance" to "inst-1"),
            ad.txtExtensions,
        )
        assertTrue(RESERVED_TXT_KEYS.all { it !in ad.txtExtensions })
    }

    test("defaults wsPath when TXT attribute is absent.") {
        val record =
            NsdServiceRecord(
                serviceName = "lava-default-ws",
                port = 44699,
                host = "192.168.1.13",
                attributes = mapOf(MDNSAdvertisement.TXT_KEY_PEER_ID to "kp-default"),
            )

        val ad = record.toAdvertisement()!!
        assertEquals(MDNSAdvertisement.DEFAULT_WS_PATH, ad.wsPath)
        assertNull(ad.roomKey)
        assertEquals(emptyMap(), ad.txtExtensions)
    }
}
