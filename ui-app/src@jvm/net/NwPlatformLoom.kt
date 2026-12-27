@file:Suppress("TooGenericExceptionCaught")

package io.github.ptitjes.lava.net

import io.github.ptitjes.lava.core.net.LavaRendezvous
import java.util.*
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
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
@OptIn(ExperimentalAtomicApi::class)
internal class NwPlatformLoom(
    public val selfPeerId: PeerId = PeerId("nw-${UUID.randomUUID()}"),
    public val serviceType: String = LavaRendezvous.SERVICE_TYPE,
) : Loom, AutoCloseable {

    private val activeLoomsRef = AtomicReference<Map<String, NwLoom>?>(emptyMap())

    private val availability: FabricAvailability by lazy {
        var probeLoom: NwLoom? = null
        try {
            probeLoom =
                appleNwLoom(
                    serviceType = serviceType,
                    roomKey = "probe-availability",
                    selfId = selfPeerId,
                )
            probeLoom.capability().availability
        } catch (e: Throwable) {
            FabricAvailability.Unavailable(e.message ?: "Network.framework is unavailable")
        } finally {
            probeLoom?.let {
                val _ = runCatching { it.close() }
            }
        }
    }

    override suspend fun weave(rendezvous: Rendezvous): Seam {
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

        val map = activeLoomsRef.load() ?: error("NwPlatformLoom is closed")
        map[loomKey]?.let {
            return it.weave(rendezvous)
        }

        val candidate =
            appleNwLoom(
                serviceType = serviceType,
                roomKey = roomKey,
                selfId = effectiveSelfId,
            )

        while (true) {
            val current = activeLoomsRef.load()
            if (current == null) {
                candidate.close()
                error("NwPlatformLoom is closed")
            }
            val existing = current[loomKey]
            if (existing != null) {
                candidate.close()
                return existing.weave(rendezvous)
            }
            if (activeLoomsRef.compareAndSet(current, current + (loomKey to candidate))) {
                return candidate.weave(rendezvous)
            }
        }
    }

    override fun capability(): TransportCapability {
        if (activeLoomsRef.load() == null) {
            return TransportCapability(
                roles = setOf(TransportRole.Discovery, TransportRole.Data),
                availability = FabricAvailability.Unavailable("NwPlatformLoom is closed"),
            )
        }
        return TransportCapability(
            roles = setOf(TransportRole.Discovery, TransportRole.Data),
            availability = availability,
        )
    }

    override fun close() {
        val drained = activeLoomsRef.exchange(null) ?: return
        for (loom in drained.values) {
            val _ = runCatching { loom.close() }
        }
    }

    public companion object {
        public fun isAvailable(): Boolean {
            var probeLoom: NwLoom? = null
            return try {
                probeLoom =
                    appleNwLoom(
                        serviceType = LavaRendezvous.SERVICE_TYPE,
                        roomKey = "probe-availability",
                    )
                probeLoom.capability().availability is FabricAvailability.Available
            } catch (_: Throwable) {
                false
            } finally {
                probeLoom?.let {
                    val _ = runCatching { it.close() }
                }
            }
        }
    }
}
