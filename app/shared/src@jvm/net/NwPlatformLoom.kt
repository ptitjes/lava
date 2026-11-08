package io.github.ptitjes.lava.net

import io.github.ptitjes.lava.core.net.LavaRendezvous
import java.util.*
import us.tractat.kuilt.core.FabricAvailability
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.core.TransportCapability
import us.tractat.kuilt.core.TransportRole
import us.tractat.kuilt.nw.nwHost
import us.tractat.kuilt.nw.nwJoin

/**
 * JVM [Loom] adapter over Apple's Network.framework (`kuilt-nw`) using JNA and `libkuilt.dylib`.
 * Reports [FabricAvailability.Available] exclusively on macOS-arm64 hosts where the native library
 * is present.
 */
public class NwPlatformLoom(
    public val selfPeerId: PeerId = PeerId("nw-${UUID.randomUUID()}"),
    public val serviceType: String = LavaRendezvous.SERVICE_TYPE,
) : Loom {
    override suspend fun weave(rendezvous: Rendezvous): Seam {
        if (!isAvailable()) {
            error(
                "kuilt-nw's JVM bridge is macOS-only (Apple Network.framework over a native dylib); " +
                    "it loads only on a macOS-arm64 host.",
            )
        }
        return when (rendezvous) {
            is Rendezvous.New -> nwHost(rendezvous.pattern, serviceType)
            is Rendezvous.Existing -> nwJoin(rendezvous.tag, serviceType)
        }
    }

    override fun capability(): TransportCapability {
        val available = isAvailable()
        return TransportCapability(
            roles = setOf(TransportRole.Discovery, TransportRole.Data, TransportRole.WifiDirect),
            availability =
                if (available) {
                    FabricAvailability.Available
                } else {
                    FabricAvailability.Unavailable(
                        "kuilt-nw's JVM bridge is macOS-only (Apple Network.framework over a native dylib); " +
                            "it loads only on a macOS-arm64 host.",
                    )
                },
        )
    }

    public companion object {
        public fun isAvailable(): Boolean {
            val osName = System.getProperty("os.name").orEmpty().lowercase()
            if (!osName.contains("mac")) return false
            return try {
                val nativeClass = Class.forName("com.sun.jna.Native")
                val libraryClass = Class.forName("com.sun.jna.Library")
                val loadMethod =
                    nativeClass.getMethod("load", String::class.java, Class::class.java)
                val lib = loadMethod.invoke(null, "kuilt", libraryClass)
                lib != null
            } catch (_: Throwable) {
                false
            }
        }
    }
}
