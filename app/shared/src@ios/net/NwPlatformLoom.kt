package io.github.ptitjes.lava.net

import io.github.ptitjes.lava.core.net.LavaRendezvous
import us.tractat.kuilt.core.FabricAvailability
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.core.TransportCapability
import us.tractat.kuilt.core.TransportRole
import us.tractat.kuilt.nw.nwHost
import us.tractat.kuilt.nw.nwJoin

/**
 * iOS [Loom] adapter over Apple's Network.framework (`kuilt-nw`).
 */
public class NwPlatformLoom(
    public val serviceType: String = LavaRendezvous.SERVICE_TYPE,
) : Loom {
    override suspend fun weave(rendezvous: Rendezvous): Seam {
        return when (rendezvous) {
            is Rendezvous.New -> nwHost(rendezvous.pattern, serviceType)
            is Rendezvous.Existing -> nwJoin(rendezvous.tag, serviceType)
        }
    }

    override fun capability(): TransportCapability {
        return TransportCapability(
            roles = setOf(TransportRole.Discovery, TransportRole.Data, TransportRole.WifiDirect),
            availability = FabricAvailability.Available,
        )
    }
}
