package io.github.ptitjes.lava.core.net

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.session.admit.AdmissionPolicy
import us.tractat.kuilt.session.admit.HostAdmission

/** Seam for constructing [HostAdmission] policies when hosting Kuilt network rooms. */
public fun interface RoomAdmissionPolicy {
    public fun createHostAdmission(channelId: String): HostAdmission

    public companion object {
        public val Open: RoomAdmissionPolicy = RoomAdmissionPolicy {
            HostAdmission(
                policy = AdmissionPolicy.open(),
                revocations = RevocationList.inMemory(),
            )
        }
    }
}

/** Default open-admission temporary bridge policy for network rooms. */
@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<RoomAdmissionPolicy>())
@Inject
public class DefaultRoomAdmissionPolicy : RoomAdmissionPolicy {
    override fun createHostAdmission(channelId: String): HostAdmission =
        HostAdmission(
            policy = AdmissionPolicy.open(),
            revocations = RevocationList.inMemory(),
        )
}
