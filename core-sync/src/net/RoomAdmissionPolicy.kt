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
import io.github.ptitjes.lava.core.identity.DeviceRegistryStore
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.CoroutineDispatcher
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.session.admit.AdmissionDecision
import us.tractat.kuilt.session.admit.AdmissionPolicy
import us.tractat.kuilt.session.admit.GrantTerms
import us.tractat.kuilt.session.admit.HostAdmission
import us.tractat.kuilt.session.admit.RejectCode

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

        public fun create(
            deviceRegistryStore: DeviceRegistryStore,
            revocations: RevocationList,
        ): RoomAdmissionPolicy = DefaultRoomAdmissionPolicy(deviceRegistryStore, revocations)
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

/** Default strict-host admission policy for network rooms. */
@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<RoomAdmissionPolicy>())
@Inject
public class DefaultRoomAdmissionPolicy(
    public val deviceRegistryStore: DeviceRegistryStore,
    public val revocations: RevocationList,
) : RoomAdmissionPolicy {
    override fun createHostAdmission(channelId: String): HostAdmission {
        val policy =
            when {
                channelId.startsWith("lava:user:") ->
                    AdmissionPolicy { request ->
                        val devices = deviceRegistryStore.loadDevices()
                        val enrolled =
                            devices.entries.values.firstOrNull { dev ->
                                dev.deviceDidKey == request.key.value ||
                                    dev.deviceId == request.key.value ||
                                    dev.deviceSigningPublicKeyHex == request.key.value
                            }
                        if (enrolled != null && !enrolled.isRevoked) {
                            AdmissionDecision.Admit(GrantTerms(1.hours))
                        } else {
                            AdmissionDecision.Reject(
                                RejectCode.Unknown("unauthorized", retryable = false),
                            )
                        }
                    }
                channelId.startsWith("lava:root:") ->
                    AdmissionPolicy { request ->
                        if (revocations.notBefore(request.key) != null) {
                            AdmissionDecision.Reject(
                                RejectCode.Unknown("revoked", retryable = false),
                            )
                        } else {
                            AdmissionDecision.Admit(GrantTerms(1.hours))
                        }
                    }
                else -> AdmissionPolicy.open()
            }
        return HostAdmission(
            policy = policy,
            revocations = revocations,
        )
    }
}
