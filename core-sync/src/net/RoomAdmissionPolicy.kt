package io.github.ptitjes.lava.core.net

import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.storage.DurableStore
import io.github.ptitjes.lava.core.foundation.storage.asKuiltDurableStore
import io.github.ptitjes.lava.core.foundation.util.runBlockingPlatform
import kotlinx.coroutines.CoroutineDispatcher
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

        public fun open(revocations: RevocationList): RoomAdmissionPolicy = RoomAdmissionPolicy {
            HostAdmission(
                policy = AdmissionPolicy.open(),
                revocations = revocations,
            )
        }
    }
}

@ContributesTo(CoreScope::class)
@BindingContainer
public object RoomAdmissionModule {
    @SingleIn(CoreScope::class)
    @Provides
    public fun provideRevocationList(
        store: DurableStore,
        dispatcher: CoroutineDispatcher,
    ): RevocationList =
        runBlockingPlatform(dispatcher) {
            RevocationList.open(store.asKuiltDurableStore())
        }
}

/** Default open-admission temporary bridge policy for network rooms. */
@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<RoomAdmissionPolicy>())
@Inject
public class DefaultRoomAdmissionPolicy(
    public val revocations: RevocationList,
) : RoomAdmissionPolicy {
    override fun createHostAdmission(channelId: String): HostAdmission =
        HostAdmission(
            policy = AdmissionPolicy.open(),
            revocations = revocations,
        )
}
