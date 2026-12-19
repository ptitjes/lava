package io.github.ptitjes.lava.core.access

import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.core.identity.DeviceSealAnnouncement
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.PersonaGraph
import us.tractat.kuilt.seal.SealPublicKey
import us.tractat.kuilt.seal.SealedBox

internal fun mergeKeyDistribution(
    local: Map<String, EncryptedKeyBox>,
    remote: Map<String, EncryptedKeyBox>,
    revokedDidKeys: Set<String> = emptySet(),
): Map<String, EncryptedKeyBox> {
    val merged = mutableMapOf<String, EncryptedKeyBox>()
    for (k in local.keys + remote.keys) {
        if (k in revokedDidKeys) continue
        val a = local[k]
        val b = remote[k]
        merged[k] =
            when {
                a == null -> b!!
                b == null -> a
                a.epoch > b.epoch -> a
                b.epoch > a.epoch -> b
                else -> if (compareByteArrays(a.sealedBytes, b.sealedBytes) >= 0) a else b
            }
    }
    return merged
}

private fun compareByteArrays(a: ByteArray, b: ByteArray): Int {
    val minLen = minOf(a.size, b.size)
    for (i in 0 until minLen) {
        val cmp = (a[i].toInt() and 0xFF).compareTo(b[i].toInt() and 0xFF)
        if (cmp != 0) return cmp
    }
    return a.size.compareTo(b.size)
}

internal suspend fun encryptRootKeyBox(
    rootId: RootId,
    rootContentKey: ByteArray,
    epoch: Long,
    recipientPublicKeyBytes: ByteArray,
): EncryptedKeyBox {
    val recipientPublicKey = SealPublicKey.decode(recipientPublicKeyBytes)
    val associatedData = "lava:root-key:${rootId.value}:$epoch".encodeToByteArray()
    val sealedBytes = SealedBox.seal(recipientPublicKey, rootContentKey, associatedData)
    return EncryptedKeyBox(epoch = epoch, sealedBytes = sealedBytes)
}

internal suspend fun sealVerifiedAnnouncementsForPersona(
    rootId: RootId,
    activeEpoch: Long,
    targetPersonaId: String,
    rootContentKey: ByteArray,
    announcements: List<DeviceSealAnnouncement>,
    currentAnnouncements: Map<String, DeviceSealAnnouncement>,
    currentDistribution: Map<String, EncryptedKeyBox>,
    personaGraph: PersonaGraph?,
    personaCache: PersonaCache?,
): Triple<
    Map<String, DeviceSealAnnouncement>,
    Map<String, EncryptedKeyBox>,
    List<EncryptedKeyBox>,
> {
    if (announcements.isEmpty() || rootContentKey.isEmpty()) {
        return Triple(currentAnnouncements, currentDistribution, emptyList())
    }
    val createdBoxes = mutableListOf<EncryptedKeyBox>()
    val newDist = currentDistribution.toMutableMap()
    val newAnnouncements = currentAnnouncements.toMutableMap()
    for (announcement in announcements) {
        if (announcement.payload.personaId != targetPersonaId) continue
        if (!announcement.verify(graph = personaGraph, cache = personaCache)) continue
        val sealKey = runCatching { announcement.sealPublicKey() }.getOrNull() ?: continue
        val existingCount =
            newAnnouncements.values.count { it.payload.personaId == targetPersonaId }
        val didKey = announcement.payload.deviceDidKey
        val atCap = existingCount >= RootAccessPolicy.MAX_ACTIVE_DEVICES_PER_USER
        if (atCap && !newAnnouncements.containsKey(didKey)) continue
        newAnnouncements[didKey] = announcement
        val keyBox = encryptRootKeyBox(rootId, rootContentKey, activeEpoch, sealKey.encoded())
        newDist[didKey] = keyBox
        createdBoxes.add(keyBox)
    }
    return Triple(newAnnouncements, newDist, createdBoxes)
}

internal suspend fun verifyAndSealAllActiveDevices(
    policy: RootAccessPolicy,
    rootContentKey: ByteArray,
    forceResealAll: Boolean,
    excludedPersonaIds: Set<String> = emptySet(),
    personaCache: PersonaCache? = null,
    personaGraphs: Map<String, PersonaGraph> = emptyMap(),
): Triple<
    Map<String, DeviceSealAnnouncement>,
    Map<String, EncryptedKeyBox>,
    List<EncryptedKeyBox>,
> {
    val created = mutableListOf<EncryptedKeyBox>()
    val newDist = if (forceResealAll) mutableMapOf() else policy.keyDistribution.toMutableMap()
    val validAnnouncements = mutableMapOf<String, DeviceSealAnnouncement>()
    for ((didKey, announcement) in policy.deviceSealAnnouncements) {
        val sealKey =
            verifyActiveDeviceAnnouncement(
                policy = policy,
                announcement = announcement,
                excludedPersonaIds = excludedPersonaIds,
                personaCache = personaCache,
                personaGraphs = personaGraphs,
            ) ?: continue
        validAnnouncements[didKey] = announcement
        val existing = newDist[didKey]
        if (forceResealAll || existing == null || existing.epoch < policy.activeEpoch) {
            val box =
                encryptRootKeyBox(
                    policy.rootId,
                    rootContentKey,
                    policy.activeEpoch,
                    sealKey.encoded(),
                )
            newDist[didKey] = box
            created.add(box)
        }
    }
    return Triple(validAnnouncements, newDist, created)
}

private suspend fun verifyActiveDeviceAnnouncement(
    policy: RootAccessPolicy,
    announcement: DeviceSealAnnouncement,
    excludedPersonaIds: Set<String>,
    personaCache: PersonaCache?,
    personaGraphs: Map<String, PersonaGraph>,
): SealPublicKey? {
    val personaId = announcement.payload.personaId
    if (personaId in excludedPersonaIds) return null
    if (!policy.isActiveMember(personaId) && !policy.isActiveDelegatedAgent(personaId)) return null
    val graph =
        personaGraphs[personaId]
            ?: runCatching { announcement.personaId }
                .getOrNull()
                ?.let { pId ->
                    personaCache?.graph(pId) ?: policy.findAgentGraphFromDelegations(pId)
                }
    if (!announcement.verify(graph = graph, cache = personaCache)) return null
    return runCatching { announcement.sealPublicKey() }.getOrNull()
}

private val policyJson = Json { ignoreUnknownKeys = true }

@Serializable
private data class PolicySnapshot(
    val rootId: String,
    val ownerId: String,
    val membersJson: String,
    val activeEpoch: Long,
    val keyDistributionJson: String,
    val lamportClock: Long,
    val epochKeyStoreJson: String = "[]",
    val deviceSealAnnouncementsJson: String = "{}",
    val delegationsJson: String = "{}",
    val publishedRevocationsJson: String = "{}",
)

internal fun serializeRootAccessPolicy(policy: RootAccessPolicy): ByteArray {
    val state =
        PolicySnapshot(
            rootId = policy.rootId.value,
            ownerId = policy.ownerId,
            membersJson =
                policyJson.encodeToString(
                    LWWMap.serializer(String.serializer(), MemberPolicy.serializer()),
                    policy.members,
                ),
            activeEpoch = policy.activeEpoch,
            keyDistributionJson =
                policyJson.encodeToString(
                    MapSerializer(String.serializer(), EncryptedKeyBox.serializer()),
                    policy.keyDistribution,
                ),
            lamportClock = policy.lamportClock,
            epochKeyStoreJson =
                policyJson.encodeToString(
                    ListSerializer(EpochKeyRecord.serializer()),
                    policy.epochKeyStore,
                ),
            deviceSealAnnouncementsJson =
                policyJson.encodeToString(
                    MapSerializer(String.serializer(), DeviceSealAnnouncement.serializer()),
                    policy.deviceSealAnnouncements,
                ),
            delegationsJson =
                policyJson.encodeToString(
                    MapSerializer(String.serializer(), AgentDelegationRecord.serializer()),
                    policy.delegations,
                ),
            publishedRevocationsJson =
                policyJson.encodeToString(
                    MapSerializer(String.serializer(), String.serializer()),
                    policy.publishedRevocations,
                ),
        )
    return policyJson.encodeToString(state).encodeToByteArray()
}

internal fun deserializeRootAccessPolicy(bytes: ByteArray): RootAccessPolicy {
    val state = policyJson.decodeFromString<PolicySnapshot>(bytes.decodeToString())
    val members =
        policyJson.decodeFromString(
            LWWMap.serializer(String.serializer(), MemberPolicy.serializer()),
            state.membersJson,
        )
    val keyDistribution =
        policyJson.decodeFromString(
            MapSerializer(String.serializer(), EncryptedKeyBox.serializer()),
            state.keyDistributionJson,
        )
    val epochKeyStore =
        policyJson.decodeFromString(
            ListSerializer(EpochKeyRecord.serializer()),
            state.epochKeyStoreJson,
        )
    val deviceSealAnnouncements =
        decodeOptionalMap(
            state.deviceSealAnnouncementsJson,
            DeviceSealAnnouncement.serializer(),
        )
    val delegations =
        decodeOptionalMap(
            state.delegationsJson,
            AgentDelegationRecord.serializer(),
        )
    val publishedRevocations =
        decodeOptionalMap(
            state.publishedRevocationsJson,
            String.serializer(),
        )
    return RootAccessPolicy(
        rootId = state.rootId.toRootId(),
        ownerId = state.ownerId,
        members = members,
        activeEpoch = state.activeEpoch,
        deviceSealAnnouncements = deviceSealAnnouncements,
        keyDistribution = keyDistribution,
        lamportClock = state.lamportClock,
        epochKeyStore = epochKeyStore,
        delegations = delegations,
        publishedRevocations = publishedRevocations,
    )
}

private fun <V> decodeOptionalMap(
    rawJson: String,
    valueSerializer: kotlinx.serialization.KSerializer<V>,
): Map<String, V> {
    if (rawJson.isBlank()) return emptyMap()
    return runCatching {
            policyJson.decodeFromString(
                MapSerializer(String.serializer(), valueSerializer),
                rawJson,
            )
        }
        .getOrDefault(emptyMap())
}

internal fun compactRootAccessPolicy(policy: RootAccessPolicy, stableLamport: Long): Boolean {
    var changed = false
    val toRemove =
        policy.members.entries
            .filter { entry -> entry.value.revokedAt?.let { it <= stableLamport } == true }
            .keys
    for (memberKeyHex in toRemove) {
        val userDidKeys =
            policy.deviceSealAnnouncements
                .filter { it.value.payload.personaId == memberKeyHex }
                .keys
        policy.deviceSealAnnouncements =
            policy.deviceSealAnnouncements.filterKeys { it !in userDidKeys }
        policy.keyDistribution = policy.keyDistribution - memberKeyHex - userDidKeys
        policy.lamportClock++
        val patch =
            policy.members.remove(
                us.tractat.kuilt.crdt.ReplicaId("local"),
                policy.lamportClock,
                memberKeyHex,
            )
        policy.members = policy.members.piece(patch.delta)
        changed = true
    }
    return changed
}
