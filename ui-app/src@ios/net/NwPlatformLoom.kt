package io.github.ptitjes.lava.net

import io.github.ptitjes.lava.core.net.LavaRendezvous
import us.tractat.kuilt.core.FabricAvailability
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.core.TransportCapability
import us.tractat.kuilt.core.TransportRole
import us.tractat.kuilt.nw.NwLoom
import us.tractat.kuilt.nw.appleNwLoom

/**
 * iOS [Loom] adapter over Apple's Network.framework (`kuilt-nw`).
 */
public class NwPlatformLoom(
    public val selfPeerId: PeerId = PeerId("nw-ios"),
    public val serviceType: String = LavaRendezvous.SERVICE_TYPE,
) : Loom, AutoCloseable {

    private val activeLooms = mutableMapOf<String, NwLoom>()
    private var closed = false

    override suspend fun weave(rendezvous: Rendezvous): Seam {
        check(!closed) { "NwPlatformLoom is closed" }
        val roomKey =
            when (rendezvous) {
                is Rendezvous.New ->
                    requireNotNull(rendezvous.pattern.roomKey) {
                        "Pattern.roomKey must not be null for Network.framework weave"
                    }
                is Rendezvous.Existing ->
                    requireNotNull(rendezvous.tag.roomKey) {
                        "Tag.roomKey must not be null for Network.framework weave"
                    }
            }
        val effectiveSelfId = rendezvous.selfId ?: selfPeerId
        val loomKey = "$roomKey:${effectiveSelfId.value}"
        val nwLoom =
            activeLooms.getOrPut(loomKey) {
                appleNwLoom(
                    serviceType = serviceType,
                    roomKey = roomKey,
                    selfId = effectiveSelfId,
                )
            }
        return nwLoom.weave(rendezvous)
    }

    override fun capability(): TransportCapability {
        return TransportCapability(
            roles = setOf(TransportRole.Discovery, TransportRole.Data, TransportRole.WifiDirect),
            availability =
                if (closed) {
                    FabricAvailability.Unavailable("NwPlatformLoom is closed")
                } else {
                    FabricAvailability.Available
                },
        )
    }

    override fun close() {
        closed = true
        for (loom in activeLooms.values) {
            val _ = runCatching { loom.close() }
        }
        activeLooms.clear()
    }
}
