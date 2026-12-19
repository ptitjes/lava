package io.github.ptitjes.lava.core.access

import io.github.ptitjes.lava.core.identity.DeviceSealAnnouncement
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.identity.PublishedRevocations

internal fun mergeDelegations(
    local: Map<String, AgentDelegationRecord>,
    remote: Map<String, AgentDelegationRecord>,
): Map<String, AgentDelegationRecord> {
    val merged = mutableMapOf<String, AgentDelegationRecord>()
    for (id in local.keys + remote.keys) {
        val a = local[id]
        val b = remote[id]
        merged[id] =
            when {
                a == null -> b!!
                b == null -> a
                else -> pickWinningDelegationRecord(a, b)
            }
    }
    return merged
}

private fun pickWinningDelegationRecord(
    a: AgentDelegationRecord,
    b: AgentDelegationRecord,
): AgentDelegationRecord {
    val revA = a.revokedAt
    val revB = b.revokedAt
    if (revA != null && revB == null) return a
    if (revB != null && revA == null) return b
    if (revA != null && revB != null && revA != revB) {
        return if (revA > revB) a else b
    }
    if (a.issuedAtMillis != b.issuedAtMillis) {
        return if (a.issuedAtMillis > b.issuedAtMillis) a else b
    }
    return if (a.delegationWireHex >= b.delegationWireHex) a else b
}

internal fun mergePublishedRevocations(
    local: Map<String, String>,
    remote: Map<String, String>,
): Map<String, String> {
    val merged = mutableMapOf<String, String>()
    for (issuerId in local.keys + remote.keys) {
        val a = local[issuerId]
        val b = remote[issuerId]
        merged[issuerId] =
            when {
                a == null -> b!!
                b == null -> a
                a == b -> a
                else -> pickLatestPublishedRevocation(a, b)
            }
    }
    return merged
}

private fun dominatesRevocations(
    dominator: PublishedRevocations,
    candidate: PublishedRevocations,
): Boolean =
    candidate.cutoffs.all { (agent, cutoff) ->
        (dominator.cutoffs[agent] ?: Long.MIN_VALUE) >= cutoff
    }

private fun pickLatestPublishedRevocation(aHex: String, bHex: String): String {
    val pubA = runCatching { PublishedRevocations.decode(aHex.hexToByteArray()) }.getOrNull()
    val pubB = runCatching { PublishedRevocations.decode(bHex.hexToByteArray()) }.getOrNull()
    if (pubA == null && pubB == null) return if (aHex >= bHex) aHex else bHex
    if (pubA == null) return bHex
    if (pubB == null) return aHex
    val bDominatesA = dominatesRevocations(pubB, pubA)
    val aDominatesB = dominatesRevocations(pubA, pubB)
    if (bDominatesA != aDominatesB) {
        return if (bDominatesA) bHex else aHex
    }
    return pickWhenDominanceTied(pubA, pubB, aHex, bHex)
}

private fun pickWhenDominanceTied(
    pubA: PublishedRevocations,
    pubB: PublishedRevocations,
    aHex: String,
    bHex: String,
): String {
    val maxA = pubA.cutoffs.values.maxOrNull() ?: Long.MIN_VALUE
    val maxB = pubB.cutoffs.values.maxOrNull() ?: Long.MIN_VALUE
    return when {
        maxA != maxB -> if (maxA > maxB) aHex else bHex
        pubA.cutoffs.size != pubB.cutoffs.size ->
            if (pubA.cutoffs.size > pubB.cutoffs.size) aHex else bHex
        else -> if (aHex >= bHex) aHex else bHex
    }
}

internal fun isVoidedByPublishedRevocation(
    record: AgentDelegationRecord,
    revocationsMap: Map<String, String>,
): Boolean {
    val pubHex = revocationsMap[record.issuerPersonaId] ?: return false
    val pub =
        runCatching { PublishedRevocations.decode(pubHex.hexToByteArray()) }.getOrNull()
            ?: return false
    if (pub.issuer.persona.value != record.issuerPersonaId) return false
    val agentPId = PersonaId.parse(record.agentPersonaId) ?: return false
    val cutoff = pub.cutoffs[agentPId] ?: return false
    return record.issuedAtMillis < cutoff
}

internal fun isAuthorizedPersona(
    personaId: String,
    mergedMembers: LWWMap<String, MemberPolicy>,
    mergedDelegations: Map<String, AgentDelegationRecord>,
    mergedPublishedRevocations: Map<String, String>,
): Boolean {
    val memberPolicy = mergedMembers[personaId]
    if (memberPolicy != null) {
        return memberPolicy.revokedAt == null
    }
    return mergedDelegations.values.any { record ->
        record.agentPersonaId == personaId &&
            record.revokedAt == null &&
            mergedMembers[record.issuerPersonaId]?.let { it.revokedAt == null } == true &&
            !isVoidedByPublishedRevocation(record, mergedPublishedRevocations)
    }
}

internal fun revokedDeviceKeys(
    allAnnouncements: Map<String, DeviceSealAnnouncement>,
    mergedMembers: LWWMap<String, MemberPolicy>,
    mergedDelegations: Map<String, AgentDelegationRecord>,
    mergedPublishedRevocations: Map<String, String>,
): Set<String> =
    allAnnouncements.values
        .filter {
            !isAuthorizedPersona(
                it.payload.personaId,
                mergedMembers,
                mergedDelegations,
                mergedPublishedRevocations,
            )
        }
        .map { it.payload.deviceDidKey }
        .toSet()

internal fun mergeDeviceAnnouncements(
    local: Map<String, DeviceSealAnnouncement>,
    remote: Map<String, DeviceSealAnnouncement>,
    mergedMembers: LWWMap<String, MemberPolicy>,
    mergedDelegations: Map<String, AgentDelegationRecord>,
    mergedPublishedRevocations: Map<String, String>,
): Map<String, DeviceSealAnnouncement> {
    val byDevice = mutableMapOf<String, DeviceSealAnnouncement>()
    for (didKey in local.keys + remote.keys) {
        val a = local[didKey]
        val b = remote[didKey]
        val chosen =
            when {
                a == null -> b!!
                b == null -> a
                a.payload.issuedAtMillis > b.payload.issuedAtMillis -> a
                b.payload.issuedAtMillis > a.payload.issuedAtMillis -> b
                else -> if (a.signatureHex >= b.signatureHex) a else b
            }
        if (
            isAuthorizedPersona(
                chosen.payload.personaId,
                mergedMembers,
                mergedDelegations,
                mergedPublishedRevocations,
            )
        ) {
            byDevice[didKey] = chosen
        }
    }
    val announcementsByPersona = byDevice.values.groupBy { it.payload.personaId }
    val capped = mutableMapOf<String, DeviceSealAnnouncement>()
    for ((_, announcements) in announcementsByPersona) {
        announcements
            .sortedWith(
                compareByDescending<DeviceSealAnnouncement> { it.payload.issuedAtMillis }
                    .thenBy { it.payload.deviceDidKey },
            )
            .take(RootAccessPolicy.MAX_ACTIVE_DEVICES_PER_USER)
            .forEach { capped[it.payload.deviceDidKey] = it }
    }
    return capped
}

internal fun mergeIntoRootAccessPolicy(
    target: RootAccessPolicy,
    remoteMembers: LWWMap<String, MemberPolicy>,
    remoteEpoch: Long,
    remoteKeyDistribution: Map<String, EncryptedKeyBox>,
    remoteEpochKeyStore: List<EpochKeyRecord>,
    remoteDeviceSealAnnouncements: Map<String, DeviceSealAnnouncement>,
    remoteDelegations: Map<String, AgentDelegationRecord>,
    remotePublishedRevocations: Map<String, String>,
): Boolean {
    val mergedMembers = target.members.piece(remoteMembers)
    val membersChanged = mergedMembers != target.members
    val epochChanged = remoteEpoch > target.activeEpoch
    val mergedDelegations = mergeDelegations(target.delegations, remoteDelegations)
    val delegationsChanged = mergedDelegations != target.delegations
    val mergedPublishedRevocations =
        mergePublishedRevocations(target.publishedRevocations, remotePublishedRevocations)
    val publishedRevocationsChanged = mergedPublishedRevocations != target.publishedRevocations
    val cappedAnnouncements =
        mergeDeviceAnnouncements(
            local = target.deviceSealAnnouncements,
            remote = remoteDeviceSealAnnouncements,
            mergedMembers = mergedMembers,
            mergedDelegations = mergedDelegations,
            mergedPublishedRevocations = mergedPublishedRevocations,
        )
    val announcementsChanged = cappedAnnouncements != target.deviceSealAnnouncements
    val mergedDistribution =
        mergeKeyDistribution(
            local = target.keyDistribution,
            remote = remoteKeyDistribution,
            revokedDidKeys =
                revokedDeviceKeys(
                    target.deviceSealAnnouncements + remoteDeviceSealAnnouncements,
                    mergedMembers,
                    mergedDelegations,
                    mergedPublishedRevocations,
                ),
        )
    val distChanged = mergedDistribution != target.keyDistribution
    val mergedEpochKeys =
        (target.epochKeyStore + remoteEpochKeyStore).distinctBy { it.epoch }.sortedBy { it.epoch }
    val epochKeysChanged = mergedEpochKeys != target.epochKeyStore

    target.members = mergedMembers
    if (epochChanged) target.activeEpoch = remoteEpoch
    target.delegations = mergedDelegations
    target.publishedRevocations = mergedPublishedRevocations
    target.deviceSealAnnouncements = cappedAnnouncements
    target.keyDistribution = mergedDistribution
    target.epochKeyStore = mergedEpochKeys

    return membersChanged ||
        epochChanged ||
        distChanged ||
        epochKeysChanged ||
        announcementsChanged ||
        delegationsChanged ||
        publishedRevocationsChanged
}
