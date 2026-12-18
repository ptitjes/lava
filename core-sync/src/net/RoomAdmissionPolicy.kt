package io.github.ptitjes.lava.core.net

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.identity.DeviceRegistryStore
import kotlin.time.Duration.Companion.hours
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.PersonaCache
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
                personas = PersonaCache.inMemory(bound = 1024, keys = InMemoryDeviceKeyStore()),
            )
        }

        public fun open(
            revocations: RevocationList = RevocationList.inMemory(),
            deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
            personas: PersonaCache = PersonaCache.inMemory(bound = 1024, keys = deviceKeyStore),
        ): RoomAdmissionPolicy = RoomAdmissionPolicy {
            HostAdmission(
                policy = AdmissionPolicy.open(),
                revocations = revocations,
                personas = personas,
            )
        }

        public fun create(
            deviceRegistryStore: DeviceRegistryStore,
            revocations: RevocationList,
            deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
            personas: PersonaCache = PersonaCache.inMemory(bound = 1024, keys = deviceKeyStore),
        ): RoomAdmissionPolicy =
            DefaultRoomAdmissionPolicy(deviceRegistryStore, revocations, personas)
    }
}

/** Default strict-host admission policy for network rooms. */
@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<RoomAdmissionPolicy>())
@Inject
public class DefaultRoomAdmissionPolicy(
    public val deviceRegistryStore: DeviceRegistryStore,
    public val revocations: RevocationList,
    public val personas: PersonaCache,
) : RoomAdmissionPolicy {
    override fun createHostAdmission(channelId: String): HostAdmission {
        val policy =
            when {
                channelId.startsWith("lava:user:") ->
                    AdmissionPolicy { request ->
                        val personaIdStr = channelId.removePrefix("lava:user:")
                        val pId = us.tractat.kuilt.identity.PersonaId.parse(personaIdStr)
                        if (pId != null) {
                            val graph = personas.graph(pId)
                            if (graph != null && graph.isValid(request.key)) {
                                return@AdmissionPolicy AdmissionDecision.Admit(GrantTerms(1.hours))
                            }
                        }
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
            personas = personas,
        )
    }
}
