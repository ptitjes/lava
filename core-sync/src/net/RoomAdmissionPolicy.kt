package io.github.ptitjes.lava.core.net

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.access.AccessPolicyStore
import io.github.ptitjes.lava.core.access.LavaDelegatedScopes
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import us.tractat.kuilt.identity.Delegation
import us.tractat.kuilt.identity.DelegationTrust
import us.tractat.kuilt.identity.DelegationVerdict
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.GrantPresenter
import us.tractat.kuilt.identity.GrantSubject
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.identity.PersonaStatement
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
            clockMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
        ): RoomAdmissionPolicy =
            DefaultRoomAdmissionPolicy(accessPolicyStore, revocations, personas, clockMillis)
    }
}

/** Default strict-host admission policy for network rooms. */
@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<RoomAdmissionPolicy>())
public class DefaultRoomAdmissionPolicy(
    public val accessPolicyStore: AccessPolicyStore,
    public val revocations: RevocationList,
    public val personas: PersonaCache,
    private val clockMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : RoomAdmissionPolicy {

    @Inject
    public constructor(
        accessPolicyStore: AccessPolicyStore,
        revocations: RevocationList,
        personas: PersonaCache,
    ) : this(
        accessPolicyStore = accessPolicyStore,
        revocations = revocations,
        personas = personas,
        clockMillis = { Clock.System.now().toEpochMilliseconds() },
    )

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
            val reqPersona =
                request.persona
                    ?: return@AdmissionPolicy AdmissionDecision.Reject(
                        RejectCode.Unknown("unauthorized", retryable = false),
                    )
            if (revocations.notBefore(request.key) != null) {
                return@AdmissionPolicy AdmissionDecision.Reject(
                    RejectCode.Unknown("revoked", retryable = false),
                )
            }
            val rootId = RootId(rootIdStr)
            val policy = accessPolicyStore.getAccessPolicy(rootId)
            if (policy != null && policy.isActiveMember(reqPersona.value)) {
                return@AdmissionPolicy AdmissionDecision.Admit(GrantTerms(1.hours))
            }
            val memberEntry = policy?.members?.entries?.get(reqPersona.value)
            if (
                memberEntry?.revokedAt != null ||
                    revocations.notBefore(GrantSubject.Persona(reqPersona)) != null
            ) {
                return@AdmissionPolicy AdmissionDecision.Reject(
                    RejectCode.Unknown("revoked", retryable = false),
                )
            }
            if (policy != null) {
                admitDelegatedAgent(rootId, policy, request.key, reqPersona)?.let {
                    return@AdmissionPolicy it
                }
            }
            AdmissionDecision.Reject(RejectCode.Unknown("unauthorized", retryable = false))
        }

    private suspend fun admitDelegatedAgent(
        rootId: RootId,
        policy: io.github.ptitjes.lava.core.access.RootAccessPolicy,
        requestKey: us.tractat.kuilt.identity.DidKey,
        reqPersona: PersonaId,
    ): AdmissionDecision? {
        val matchingRecords =
            policy.delegations.values.filter { it.agentPersonaId == reqPersona.value }
        if (matchingRecords.isEmpty()) return null
        val now = clockMillis()
        val trust = DelegationTrust(personas)
        var sawRevoked = false
        for (record in matchingRecords) {
            val outcome =
                verifySingleDelegation(rootId, policy, record, requestKey, reqPersona, trust, now)
            when (outcome) {
                DelegationAdmissionOutcome.Admit ->
                    return AdmissionDecision.Admit(GrantTerms(1.hours))
                DelegationAdmissionOutcome.Revoked -> sawRevoked = true
                DelegationAdmissionOutcome.NotValid -> Unit
            }
        }
        return if (sawRevoked) {
            AdmissionDecision.Reject(RejectCode.Unknown("revoked", retryable = false))
        } else {
            null
        }
    }

    private enum class DelegationAdmissionOutcome {
        Admit,
        Revoked,
        NotValid,
    }

    private suspend fun verifySingleDelegation(
        rootId: RootId,
        policy: io.github.ptitjes.lava.core.access.RootAccessPolicy,
        record: io.github.ptitjes.lava.core.access.AgentDelegationRecord,
        requestKey: us.tractat.kuilt.identity.DidKey,
        reqPersona: PersonaId,
        trust: DelegationTrust,
        now: Long,
    ): DelegationAdmissionOutcome {
        if (record.revokedAt != null) return DelegationAdmissionOutcome.Revoked
        val delegation =
            runCatching { Delegation.decode(record.delegationWireHex.hexToByteArray()) }.getOrNull()
                ?: return DelegationAdmissionOutcome.NotValid
        val issuerPersona = delegation.issuer.persona
        checkIssuerOutcome(policy, issuerPersona)?.let {
            return it
        }
        val issuerStatements = decodeStatements(record.issuerStatementsWireHex)
        val agentStatements = decodeStatements(record.agentStatementsWireHex)
        val pubBytes =
            policy.publishedRevocations[issuerPersona.value]?.let { hex ->
                runCatching { hex.hexToByteArray() }.getOrNull()
            }
        if (pubBytes != null && personas.graph(issuerPersona) != null) {
            personas.hear(
                revocations = pubBytes,
                carrier = null,
                personStatements = issuerStatements,
            )
        }
        val presenter = GrantPresenter.PersonaKey(requestKey, reqPersona)
        val scopes = setOf(LavaDelegatedScopes.readScope(rootId))
        var verdict =
            trust.verify(delegation, presenter, issuerStatements, agentStatements, scopes, now)
        if (verdict is DelegationVerdict.Valid && pubBytes != null) {
            verdict =
                reverifyWithPublishedRevocations(
                    trust,
                    delegation,
                    presenter,
                    issuerStatements,
                    agentStatements,
                    scopes,
                    pubBytes,
                    now,
                )
        }
        return mapVerdictToOutcome(verdict, delegation, now)
    }

    private suspend fun checkIssuerOutcome(
        policy: io.github.ptitjes.lava.core.access.RootAccessPolicy,
        issuerPersona: PersonaId,
    ): DelegationAdmissionOutcome? {
        val issuerMember = policy.members[issuerPersona.value]
        return when {
            issuerMember?.revokedAt != null -> DelegationAdmissionOutcome.Revoked
            issuerMember == null -> DelegationAdmissionOutcome.NotValid
            revocations.notBefore(GrantSubject.Persona(issuerPersona)) != null ->
                DelegationAdmissionOutcome.Revoked
            else -> null
        }
    }

    private suspend fun mapVerdictToOutcome(
        verdict: DelegationVerdict,
        delegation: Delegation,
        now: Long,
    ): DelegationAdmissionOutcome =
        when (verdict) {
            is DelegationVerdict.Valid -> {
                personas.recordDelegationFrom(verdict.person, delegation.notAfter, now)
                DelegationAdmissionOutcome.Admit
            }
            is DelegationVerdict.Revoked,
            is DelegationVerdict.Retired,
            is DelegationVerdict.SignerNotValid -> DelegationAdmissionOutcome.Revoked
            else -> DelegationAdmissionOutcome.NotValid
        }

    private suspend fun reverifyWithPublishedRevocations(
        trust: DelegationTrust,
        delegation: Delegation,
        presenter: GrantPresenter.PersonaKey,
        issuerStatements: List<PersonaStatement>,
        agentStatements: List<PersonaStatement>,
        scopes: Set<us.tractat.kuilt.identity.DelegatedScope>,
        pubBytes: ByteArray,
        now: Long,
    ): DelegationVerdict {
        val issuerPersona = delegation.issuer.persona
        if (personas.graph(issuerPersona) != null) {
            return trust.verify(
                delegation,
                presenter,
                issuerStatements,
                agentStatements,
                scopes,
                now,
            )
        }
        personas.recordDelegationFrom(issuerPersona, delegation.notAfter, now)
        if (issuerStatements.isNotEmpty()) {
            personas.merge(
                persona = issuerPersona,
                statements = issuerStatements,
                presenterAdmitted = false,
                now = now,
            )
        }
        personas.hear(revocations = pubBytes, carrier = null, personStatements = issuerStatements)
        return trust.verify(delegation, presenter, issuerStatements, agentStatements, scopes, now)
    }

    private fun decodeStatements(wiresHex: List<String>): List<PersonaStatement> =
        wiresHex.mapNotNull { hex ->
            runCatching { PersonaStatement.decode(hex.hexToByteArray()) }.getOrNull()
        }

    private fun String.hexToByteArray(): ByteArray {
        require(length % 2 == 0) { "Hex string must have even length" }
        return chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
