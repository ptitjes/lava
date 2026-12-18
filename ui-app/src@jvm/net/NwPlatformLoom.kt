package io.github.ptitjes.lava.net

import io.github.ptitjes.lava.core.net.LavaRendezvous
import java.util.*
import java.util.concurrent.ConcurrentHashMap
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
 * JVM [Loom] adapter over Apple's Network.framework (`kuilt-nw`). Delegates directly to Kuilt
 * 0.7.9's native JVM [appleNwLoom].
 */
public class NwPlatformLoom(
    public val selfPeerId: PeerId = PeerId("nw-${UUID.randomUUID()}"),
    public val serviceType: String = LavaRendezvous.SERVICE_TYPE,
) : Loom, AutoCloseable {

    private val activeLooms = ConcurrentHashMap<String, NwLoom>()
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
            activeLooms.computeIfAbsent(loomKey) {
                appleNwLoom(
                    serviceType = serviceType,
                    roomKey = roomKey,
                    selfId = effectiveSelfId,
                )
            }
        return nwLoom.weave(rendezvous)
    }

    override fun capability(): TransportCapability {
        if (closed) {
            return TransportCapability(
                roles =
                    setOf(TransportRole.Discovery, TransportRole.Data, TransportRole.WifiDirect),
                availability = FabricAvailability.Unavailable("NwPlatformLoom is closed"),
            )
        }
        val probeLoom =
            appleNwLoom(
                serviceType = serviceType,
                roomKey = "probe-availability",
                selfId = selfPeerId,
            )
        val cap = probeLoom.capability()
        probeLoom.close()
        return cap
    }

    override fun close() {
        closed = true
        for (loom in activeLooms.values) {
            val _ = runCatching { loom.close() }
        }
        activeLooms.clear()
    }

    public companion object {
        public fun isAvailable(): Boolean {
            val probeLoom =
                appleNwLoom(
                    serviceType = LavaRendezvous.SERVICE_TYPE,
                    roomKey = "probe-availability",
                )
            val available = probeLoom.capability().availability is FabricAvailability.Available
            probeLoom.close()
            return available
        }
    }
}
