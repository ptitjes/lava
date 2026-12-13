package io.github.ptitjes.lava.net

import io.github.ptitjes.lava.core.net.LavaRendezvous
import us.tractat.kuilt.core.FabricAvailability
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.core.TransportCapability
import us.tractat.kuilt.core.TransportRole
import us.tractat.kuilt.nw.appleNwLoom

/**
 * iOS [Loom] adapter over Apple's Network.framework (`kuilt-nw`).
 */
public class NwPlatformLoom(
    public val selfPeerId: PeerId = PeerId("nw-ios"),
    public val serviceType: String = LavaRendezvous.SERVICE_TYPE,
) : Loom {
    override suspend fun weave(rendezvous: Rendezvous): Seam {
        val roomKey = when (rendezvous) {
            is Rendezvous.New -> rendezvous.pattern.roomKey ?: ""
            is Rendezvous.Existing -> rendezvous.tag.roomKey ?: ""
        }
        val nwLoom = appleNwLoom(
            serviceType = serviceType,
            roomKey = roomKey,
            selfId = selfPeerId,
        )
        return nwLoom.weave(rendezvous)
    }

    override fun capability(): TransportCapability {
        return TransportCapability(
            roles = setOf(TransportRole.Discovery, TransportRole.Data, TransportRole.WifiDirect),
            availability = FabricAvailability.Available,
        )
    }
}
