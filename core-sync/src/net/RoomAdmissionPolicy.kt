package io.github.ptitjes.lava.core.net

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.access.AccessPolicyStore
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import kotlin.time.Duration.Companion.hours
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.GrantSubject
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.PersonaId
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
            accessPolicyStore: AccessPolicyStore,
            revocations: RevocationList,
            deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
            personas: PersonaCache = PersonaCache.inMemory(bound = 1024, keys = deviceKeyStore),
        ): RoomAdmissionPolicy =
            DefaultRoomAdmissionPolicy(accessPolicyStore, revocations, personas)
    }
}

/** Default strict-host admission policy for network rooms. */
@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<RoomAdmissionPolicy>())
@Inject
public class DefaultRoomAdmissionPolicy(
    public val accessPolicyStore: AccessPolicyStore,
    public val revocations: RevocationList,
    public val personas: PersonaCache,
) : RoomAdmissionPolicy {
    override fun createHostAdmission(channelId: String): HostAdmission {
        val policy =
            when {
                channelId.startsWith("lava:user:") ->
                    createUserAdmissionPolicy(channelId.removePrefix("lava:user:"))
                channelId.startsWith("lava:root:") ->
                    createRootAdmissionPolicy(channelId.removePrefix("lava:root:"))
                else -> AdmissionPolicy.open()
            }
        return HostAdmission(
            policy = policy,
            revocations = revocations,
            personas = personas,
        )
    }

    private fun createUserAdmissionPolicy(personaIdStr: String): AdmissionPolicy =
        AdmissionPolicy { request ->
            val expectedPersonaId = PersonaId.parse(personaIdStr)
            val reqPersona = request.persona
            if (
                expectedPersonaId == null || reqPersona == null || reqPersona != expectedPersonaId
            ) {
                return@AdmissionPolicy AdmissionDecision.Reject(
                    RejectCode.Unknown("unauthorized", retryable = false),
                )
            }
            if (
                revocations.notBefore(GrantSubject.Persona(reqPersona)) != null ||
                    revocations.notBefore(request.key) != null
            ) {
                return@AdmissionPolicy AdmissionDecision.Reject(
                    RejectCode.Unknown("revoked", retryable = false),
                )
            }
            AdmissionDecision.Admit(GrantTerms(1.hours))
        }

    private fun createRootAdmissionPolicy(rootIdStr: String): AdmissionPolicy =
        AdmissionPolicy { request ->
            val reqPersona = request.persona
            if (reqPersona == null) {
                return@AdmissionPolicy AdmissionDecision.Reject(
                    RejectCode.Unknown("unauthorized", retryable = false),
                )
            }
            if (revocations.notBefore(request.key) != null) {
                return@AdmissionPolicy AdmissionDecision.Reject(
                    RejectCode.Unknown("revoked", retryable = false),
                )
            }
            val policy = accessPolicyStore.getAccessPolicy(RootId(rootIdStr))
            if (policy != null && policy.isActiveMember(reqPersona.value)) {
                return@AdmissionPolicy AdmissionDecision.Admit(GrantTerms(1.hours))
            }
            val memberEntry = policy?.members?.entries?.get(reqPersona.value)
            if (
                memberEntry?.revokedAt != null ||
                    revocations.notBefore(GrantSubject.Persona(reqPersona)) != null
            ) {
                AdmissionDecision.Reject(RejectCode.Unknown("revoked", retryable = false))
            } else {
                AdmissionDecision.Reject(RejectCode.Unknown("unauthorized", retryable = false))
            }
        }
}
