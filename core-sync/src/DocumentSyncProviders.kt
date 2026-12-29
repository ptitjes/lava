@file:Suppress(
    "TooManyFunctions",
    "LongMethod",
    "CyclomaticComplexMethod",
    "LargeClass",
    "EmptyFunctionBlock",
)

package io.github.ptitjes.lava.core.sync

import io.github.ptitjes.lava.core.access.AccessPolicyStore
import io.github.ptitjes.lava.core.access.KeyManagementService
import io.github.ptitjes.lava.core.access.RootAccessPolicy
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.document.DocumentTypeHandler
import io.github.ptitjes.lava.core.document.DocumentTypeRegistry
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.LavaCbor
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.sync.CausalWatermark
import io.github.ptitjes.lava.core.foundation.sync.EntityBinding
import io.github.ptitjes.lava.core.foundation.sync.EntitySyncSummary
import io.github.ptitjes.lava.core.foundation.sync.KeyedEntityProvider
import io.github.ptitjes.lava.core.foundation.sync.MergeOutcome
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.identity.ContactCard
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.DeviceRegistryStore
import io.github.ptitjes.lava.core.identity.EnrolledDevice
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.settings.SettingsStore
import io.github.ptitjes.lava.core.text.Document
import io.github.ptitjes.lava.core.tree.LavaNodeKind
import io.github.ptitjes.lava.core.tree.LavaNodeMetadata
import io.github.ptitjes.lava.core.tree.RootManifest
import io.github.ptitjes.lava.core.tree.TreeState
import io.github.ptitjes.lava.core.tree.TreeStore
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.cbor.Cbor
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.quilter.CutFrontier

/**
 * Shared [EntityBinding] implementation backed by [DocumentStore.withDocument], serving both cold
 * on-disk documents and hot leased documents without upfront hydration.
 */
@OptIn(ExperimentalAtomicApi::class)
private class DocumentStoreEntityBinding<K>(
    private val key: K,
    private val docId: DocId,
    private val docTypeId: DocTypeId,
    private val documentStore: DocumentStore,
    private val typeRegistry: DocumentTypeRegistry,
    private val summaryCache: AtomicReference<Map<K, EntitySyncSummary>>,
    private val priority: Int = 2,
) : EntityBinding {

    @Suppress("UNCHECKED_CAST")
    private fun handler(): DocumentTypeHandler<Document<*, *, *>> =
        typeRegistry.handlerFor(docTypeId) as DocumentTypeHandler<Document<*, *, *>>

    override fun summary(): EntitySyncSummary =
        summaryCache.load()[key]
            ?: EntitySyncSummary(
                priority = priority,
                watermark = CausalWatermark(),
                stateRoot = 0L,
            )

    override suspend fun encodeFullState(): ByteArray =
        documentStore.withDocument(docId, docTypeId) { lease ->
            val binding = handler().createEntityBinding(lease.document, priority = priority)
            val s = binding.summary()
            updateCache(s)
            binding.encodeFullState()
        }

    override suspend fun encodeSliceSince(watermark: CausalWatermark): ByteArray? =
        documentStore.withDocument(docId, docTypeId) { lease ->
            handler()
                .createEntityBinding(lease.document, priority = priority)
                .encodeSliceSince(watermark)
        }

    override suspend fun decodeAndMerge(bytes: ByteArray): MergeOutcome =
        documentStore.withRemoteMerge(docId, docTypeId) { lease ->
            val outcome =
                handler()
                    .createEntityBinding(lease.document, priority = priority)
                    .decodeAndMerge(bytes)
            updateCache(outcome.summary)
            outcome
        }

    override suspend fun compact(cut: CutFrontier): ByteArray? =
        documentStore.withDocument(docId, docTypeId) { lease ->
            val binding = handler().createEntityBinding(lease.document, priority = priority)
            val result = binding.compact(cut)
            if (result != null) {
                updateCache(binding.summary())
            }
            result
        }

    override fun close() {}

    private fun updateCache(summary: EntitySyncSummary) {
        while (true) {
            val current = summaryCache.load()
            val updated = current + (key to summary)
            if (summaryCache.compareAndSet(current, updated)) break
        }
    }
}

@OptIn(ExperimentalAtomicApi::class, ExperimentalSerializationApi::class)
private class LwwMapEntityBinding<K, V>(
    private val key: K,
    private val valueSerializer: KSerializer<V>,
    private val getMap: suspend () -> LWWMap<String, V>,
    private val mergeMap: suspend (LWWMap<String, V>) -> Unit,
    private val summaryCache: AtomicReference<Map<K, EntitySyncSummary>>,
    private val priority: Int = 0,
    private val cbor: Cbor = LavaCbor,
) : EntityBinding {
    private val mapSerializer = LWWMap.serializer(String.serializer(), valueSerializer)

    override fun summary(): EntitySyncSummary =
        summaryCache.load()[key]
            ?: EntitySyncSummary(
                priority = priority,
                watermark = CausalWatermark(),
                stateRoot = 0L,
            )

    override suspend fun encodeFullState(): ByteArray {
        val current = getMap()
        val wm =
            CausalWatermark(
                delivered = VersionVector.contiguous(current.causalDots(), current.causalFloor()),
                compactDigest = if (current.entries.isEmpty()) 0L else current.hashCode().toLong(),
            )
        val s =
            EntitySyncSummary(
                priority = priority,
                watermark = wm,
                stateRoot = wm.stateRoot(),
            )
        updateCache(s)
        return cbor.encodeToByteArray(mapSerializer, current)
    }

    override suspend fun encodeSliceSince(watermark: CausalWatermark): ByteArray? {
        val current = getMap()
        val wm =
            CausalWatermark(
                delivered = VersionVector.contiguous(current.causalDots(), current.causalFloor()),
                compactDigest = if (current.entries.isEmpty()) 0L else current.hashCode().toLong(),
            )
        if (watermark.delivered.entries.isEmpty()) return null
        if (
            current.causalFloor().entries.any { (replica, seq) ->
                watermark.delivered[replica] < seq
            }
        ) {
            return null
        }
        val s =
            EntitySyncSummary(
                priority = priority,
                watermark = wm,
                stateRoot = wm.stateRoot(),
            )
        updateCache(s)
        return cbor.encodeToByteArray(mapSerializer, current)
    }

    override suspend fun decodeAndMerge(bytes: ByteArray): MergeOutcome {
        val prevMap = getMap()
        val incoming = cbor.decodeFromByteArray(mapSerializer, bytes)
        mergeMap(incoming)
        val newMap = getMap()
        val wm =
            CausalWatermark(
                delivered = VersionVector.contiguous(newMap.causalDots(), newMap.causalFloor()),
                compactDigest = if (newMap.entries.isEmpty()) 0L else newMap.hashCode().toLong(),
            )
        val s =
            EntitySyncSummary(
                priority = priority,
                watermark = wm,
                stateRoot = wm.stateRoot(),
            )
        updateCache(s)
        return MergeOutcome(changed = prevMap != newMap, summary = s)
    }

    override suspend fun compact(cut: CutFrontier): ByteArray? = null

    override fun close() {}

    private fun updateCache(summary: EntitySyncSummary) {
        while (true) {
            val current = summaryCache.load()
            val updated = current + (key to summary)
            if (summaryCache.compareAndSet(current, updated)) break
        }
    }
}

@OptIn(ExperimentalAtomicApi::class)
private class TreeEntityBinding<K>(
    private val key: K,
    private val rootId: RootId,
    private val treeStore: TreeStore,
    private val summaryCache: AtomicReference<Map<K, EntitySyncSummary>>,
    private val priority: Int = 1,
) : EntityBinding {
    private val json = Json { ignoreUnknownKeys = true }
    private val treeSerializer =
        TreeState.serializer(LavaNodeKind.serializer(), LavaNodeMetadata.serializer())

    override fun summary(): EntitySyncSummary =
        summaryCache.load()[key]
            ?: EntitySyncSummary(
                priority = priority,
                watermark = CausalWatermark(),
                stateRoot = 0L,
            )

    override suspend fun encodeFullState(): ByteArray {
        val bytes =
            treeStore.encodeTreeState(rootId)
                ?: json.encodeToString(treeSerializer, TreeState()).encodeToByteArray()
        val wm = treeStore.causalWatermark(rootId) ?: CausalWatermark()
        val s =
            EntitySyncSummary(
                priority = priority,
                watermark = wm,
                stateRoot = wm.stateRoot(),
            )
        updateCache(s)
        return bytes
    }

    override suspend fun encodeSliceSince(watermark: CausalWatermark): ByteArray? {
        val wm = treeStore.causalWatermark(rootId) ?: return null
        if (watermark.delivered.entries.isEmpty()) return null
        val floor = treeStore.causalFloor(rootId) ?: VersionVector.EMPTY
        if (floor.entries.any { (replica, seq) -> watermark.delivered[replica] < seq }) {
            return null
        }
        val bytes = treeStore.encodeTreeState(rootId) ?: return null
        val s =
            EntitySyncSummary(
                priority = priority,
                watermark = wm,
                stateRoot = wm.stateRoot(),
            )
        updateCache(s)
        return bytes
    }

    override suspend fun decodeAndMerge(bytes: ByteArray): MergeOutcome {
        val changed = treeStore.mergeRemoteTreeState(rootId, bytes)
        val wm = treeStore.causalWatermark(rootId) ?: CausalWatermark()
        val s =
            EntitySyncSummary(
                priority = priority,
                watermark = wm,
                stateRoot = wm.stateRoot(),
            )
        updateCache(s)
        return MergeOutcome(changed = changed, summary = s)
    }

    override suspend fun compact(cut: CutFrontier): ByteArray? = null

    override fun close() {}

    private fun updateCache(summary: EntitySyncSummary) {
        while (true) {
            val current = summaryCache.load()
            val updated = current + (key to summary)
            if (summaryCache.compareAndSet(current, updated)) break
        }
    }
}

@OptIn(ExperimentalAtomicApi::class)
private class PolicyEntityBinding(
    private val rootId: RootId,
    private val accessPolicyStore: AccessPolicyStore,
    private val keyManagementService: KeyManagementService,
    private val identityStore: IdentityStore,
    private val summaryCache: AtomicReference<Map<RootSyncKey, EntitySyncSummary>>,
    private val priority: Int = 0,
) : EntityBinding {
    override fun summary(): EntitySyncSummary =
        summaryCache.load()[RootSyncKey.Policy]
            ?: EntitySyncSummary(
                priority = priority,
                watermark = CausalWatermark(),
                stateRoot = 0L,
            )

    override suspend fun encodeFullState(): ByteArray {
        val policy = accessPolicyStore.getAccessPolicy(rootId) ?: return ByteArray(0)
        val bytes = RootAccessPolicy.serialize(policy)
        val wm =
            CausalWatermark(
                delivered = VersionVector.contiguous(policy.causalDots(), policy.causalFloor()),
                compactDigest = policy.hashCode().toLong(),
            )
        val s =
            EntitySyncSummary(
                priority = priority,
                watermark = wm,
                stateRoot = wm.stateRoot(),
            )
        updateCache(s)
        return bytes
    }

    override suspend fun encodeSliceSince(watermark: CausalWatermark): ByteArray? {
        val policy = accessPolicyStore.getAccessPolicy(rootId) ?: return null
        if (watermark.delivered.entries.isEmpty()) return null
        if (
            policy.causalFloor().entries.any { (replica, seq) ->
                watermark.delivered[replica] < seq
            }
        ) {
            return null
        }
        val bytes = RootAccessPolicy.serialize(policy)
        val wm =
            CausalWatermark(
                delivered = VersionVector.contiguous(policy.causalDots(), policy.causalFloor()),
                compactDigest = policy.hashCode().toLong(),
            )
        val s =
            EntitySyncSummary(
                priority = priority,
                watermark = wm,
                stateRoot = wm.stateRoot(),
            )
        updateCache(s)
        return bytes
    }

    override suspend fun decodeAndMerge(bytes: ByteArray): MergeOutcome {
        if (bytes.isEmpty()) {
            return MergeOutcome(changed = false, summary = summary())
        }
        val prevPolicy = accessPolicyStore.getAccessPolicy(rootId)
        val changed = accessPolicyStore.mergeRemotePolicy(rootId, bytes)
        val incoming = RootAccessPolicy.deserialize(bytes)
        val effectivePolicy = accessPolicyStore.getAccessPolicy(rootId) ?: incoming
        maybeUnsealNewEpoch(effectivePolicy)
        maybeSelfPublishDeviceSealAnnouncement(effectivePolicy)
        val wm =
            CausalWatermark(
                delivered =
                    VersionVector.contiguous(
                        effectivePolicy.causalDots(),
                        effectivePolicy.causalFloor(),
                    ),
                compactDigest = effectivePolicy.hashCode().toLong(),
            )
        val s =
            EntitySyncSummary(
                priority = priority,
                watermark = wm,
                stateRoot = wm.stateRoot(),
            )
        updateCache(s)
        return MergeOutcome(changed = changed || prevPolicy != effectivePolicy, summary = s)
    }

    private suspend fun maybeUnsealNewEpoch(policy: RootAccessPolicy) {
        val announcement = runSuspendCatching {
            identityStore.getDeviceSealAnnouncement()
        }
            .getOrNull()
        val deviceKeyPair = runSuspendCatching { identityStore.getLocalDeviceKeyPair() }.getOrNull()
        val myAnnouncementDidKey = announcement?.payload?.deviceDidKey
        val myDidKey = deviceKeyPair?.didKey?.value
        val myPubKeyHex =
            deviceKeyPair?.encryptionPublicKeyBytes?.joinToString("") { byte ->
                val hexChars = "0123456789abcdef"
                hexChars[(byte.toInt() ushr 4) and 0xF].toString() +
                    hexChars[byte.toInt() and 0xF].toString()
            }

        val myKeyBox =
            (if (myAnnouncementDidKey != null) policy.keyDistribution[myAnnouncementDidKey]
            else null)
                ?: (if (myDidKey != null) policy.keyDistribution[myDidKey] else null)
                ?: (if (myPubKeyHex != null) policy.keyDistribution[myPubKeyHex] else null)
                ?: return

        val existingKey = keyManagementService.getRootContentKey(rootId, myKeyBox.epoch)
        val unsealedKey = keyManagementService.unsealKeyBox(rootId, myKeyBox) ?: return
        if (existingKey == null || !existingKey.contentEquals(unsealedKey)) {
            keyManagementService.storeRootContentKey(rootId, myKeyBox.epoch, unsealedKey)
        }
    }

    private suspend fun maybeSelfPublishDeviceSealAnnouncement(policy: RootAccessPolicy) {
        val localPersonaId =
            identityStore.getActivePersona()?.id?.value
                ?: identityStore.identityState.value?.userId
                ?: return
        val announcement =
            runSuspendCatching { identityStore.getDeviceSealAnnouncement() }.getOrNull() ?: return
        val myDidKey = announcement.payload.deviceDidKey
        if (policy.deviceSealAnnouncements.containsKey(myDidKey)) return

        if (
            policy.isActiveMember(localPersonaId) || policy.isActiveDelegatedAgent(localPersonaId)
        ) {
            accessPolicyStore.selfPublishDeviceSealAnnouncement(rootId, announcement)
        }
    }

    override suspend fun compact(cut: CutFrontier): ByteArray? = null

    override fun close() {}

    private fun updateCache(summary: EntitySyncSummary) {
        while (true) {
            val current = summaryCache.load()
            val updated = current + (RootSyncKey.Policy to summary)
            if (summaryCache.compareAndSet(current, updated)) break
        }
    }
}

/**
 * [KeyedEntityProvider] for [UserSyncKey] serving Priority 0 (`Catalog`, `Devices`, `Contacts`),
 * Priority 1 (`Root.Tree`), and Priority 2 (`Root.Doc`) keys for personal (non-shared) roots.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class UserSyncEntityProvider(
    private val documentStore: DocumentStore,
    private val treeStore: TreeStore,
    private val deviceRegistryStore: DeviceRegistryStore? = null,
    private val contactStore: ContactStore? = null,
    private val settingsStore: SettingsStore? = null,
    private val typeRegistry: DocumentTypeRegistry = DocumentTypeRegistry.INSTANCE,
) : KeyedEntityProvider<UserSyncKey> {

    private val summaryCache = AtomicReference<Map<UserSyncKey, EntitySyncSummary>>(emptyMap())
    private val refreshMutex = Mutex()

    public suspend fun refreshSummaries() {
        refreshMutex.withLock {
            val map = LinkedHashMap<UserSyncKey, EntitySyncSummary>()

            val catalog = treeStore.getRootCatalog()
            val catalogWm =
                CausalWatermark(
                    delivered =
                        VersionVector.contiguous(catalog.causalDots(), catalog.causalFloor()),
                    compactDigest =
                        if (catalog.entries.isEmpty()) 0L else catalog.hashCode().toLong(),
                )
            map[UserSyncKey.Catalog] =
                EntitySyncSummary(
                    priority = 0,
                    watermark = catalogWm,
                    stateRoot = catalogWm.stateRoot(),
                )

            if (deviceRegistryStore != null) {
                val devices = deviceRegistryStore.devices.value
                val devicesWm =
                    CausalWatermark(
                        delivered =
                            VersionVector.contiguous(devices.causalDots(), devices.causalFloor()),
                        compactDigest =
                            if (devices.entries.isEmpty()) 0L else devices.hashCode().toLong(),
                    )
                map[UserSyncKey.Devices] =
                    EntitySyncSummary(
                        priority = 0,
                        watermark = devicesWm,
                        stateRoot = devicesWm.stateRoot(),
                    )
            }

            if (contactStore != null) {
                val contacts = contactStore.contacts.value
                val contactsWm =
                    CausalWatermark(
                        delivered =
                            VersionVector.contiguous(contacts.causalDots(), contacts.causalFloor()),
                        compactDigest =
                            if (contacts.entries.isEmpty()) 0L else contacts.hashCode().toLong(),
                    )
                map[UserSyncKey.Contacts] =
                    EntitySyncSummary(
                        priority = 0,
                        watermark = contactsWm,
                        stateRoot = contactsWm.stateRoot(),
                    )
            }

            if (settingsStore != null) {
                val settingsWm = settingsStore.causalWatermark()
                map[UserSyncKey.Settings] =
                    EntitySyncSummary(
                        priority = 0,
                        watermark = settingsWm,
                        stateRoot = settingsWm.stateRoot(),
                    )
            }

            refreshRootSummaries(map)
            summaryCache.store(map)
        }
    }

    private suspend fun refreshRootSummaries(map: MutableMap<UserSyncKey, EntitySyncSummary>) {
        val catalog = treeStore.getRootCatalog()
        val allRoots =
            (treeStore.roots.value.map { it.rootId to it.isShared } +
                    catalog.entries.values.map { it.rootId to it.isShared })
                .toMap()
        for ((rootId, isShared) in allRoots) {
            if (isShared) continue

            val treeWm = treeStore.causalWatermark(rootId) ?: CausalWatermark()
            map[UserSyncKey.Root.Tree(rootId)] =
                EntitySyncSummary(
                    priority = 1,
                    watermark = treeWm,
                    stateRoot = treeWm.stateRoot(),
                )

            val docIds = treeStore.docIdsIncludingTrash(rootId)
            val docSummaries = documentStore.listSyncSummaries(docIds)
            for (docId in docIds) {
                val docSummary = docSummaries[docId] ?: continue
                val key =
                    UserSyncKey.Root.Doc(
                        rootId = rootId,
                        docId = docId,
                        docTypeId = docSummary.docTypeId,
                    )
                map[key] =
                    EntitySyncSummary(
                        priority = 2,
                        watermark = docSummary.watermark,
                        stateRoot = docSummary.stateRoot,
                    )
            }
        }
    }

    override fun listSummaries(): Map<UserSyncKey, EntitySyncSummary> = summaryCache.load()

    override suspend fun openBinding(key: UserSyncKey): EntityBinding? =
        when (key) {
            is UserSyncKey.Catalog ->
                LwwMapEntityBinding(
                    key = key,
                    valueSerializer = RootManifest.serializer(),
                    getMap = { treeStore.getRootCatalog() },
                    mergeMap = { treeStore.mergeRootCatalog(it) },
                    summaryCache = summaryCache,
                    priority = 0,
                )
            is UserSyncKey.Devices ->
                deviceRegistryStore?.let { store ->
                    LwwMapEntityBinding(
                        key = key,
                        valueSerializer = EnrolledDevice.serializer(),
                        getMap = { store.devices.value },
                        mergeMap = { store.merge(it) },
                        summaryCache = summaryCache,
                        priority = 0,
                    )
                }
            is UserSyncKey.Contacts ->
                contactStore?.let { store ->
                    LwwMapEntityBinding(
                        key = key,
                        valueSerializer = ContactCard.serializer(),
                        getMap = { store.contacts.value },
                        mergeMap = { store.merge(it) },
                        summaryCache = summaryCache,
                        priority = 0,
                    )
                }
            is UserSyncKey.Settings ->
                settingsStore?.let { store ->
                    SettingsEntityBinding(
                        key = key,
                        settingsStore = store,
                        summaryCache = summaryCache,
                        priority = 0,
                    )
                }
            is UserSyncKey.Root.Tree -> {
                val isShared =
                    treeStore.roots.value.find { it.rootId == key.rootId }?.isShared == true ||
                        treeStore.getRootCatalog().get(key.rootId.value)?.isShared == true
                if (isShared) null
                else
                    TreeEntityBinding(
                        key = key,
                        rootId = key.rootId,
                        treeStore = treeStore,
                        summaryCache = summaryCache,
                        priority = 1,
                    )
            }
            is UserSyncKey.Root.Doc -> {
                val isShared =
                    treeStore.roots.value.find { it.rootId == key.rootId }?.isShared == true ||
                        treeStore.getRootCatalog().get(key.rootId.value)?.isShared == true
                if (isShared) null
                else
                    DocumentStoreEntityBinding(
                        key = key,
                        docId = key.docId,
                        docTypeId = key.docTypeId,
                        documentStore = documentStore,
                        typeRegistry = typeRegistry,
                        summaryCache = summaryCache,
                        priority = 2,
                    )
            }
        }
}

/**
 * [KeyedEntityProvider] for [RootSyncKey] serving Priority 0 (`Policy`), Priority 1 (`Tree`), and
 * Priority 2 (`Doc`) keys for a single shared [rootId].
 */
@OptIn(ExperimentalAtomicApi::class)
internal class RootSyncEntityProvider(
    private val rootId: RootId,
    private val documentStore: DocumentStore,
    private val treeStore: TreeStore,
    private val accessPolicyStore: AccessPolicyStore? = null,
    private val keyManagementService: KeyManagementService? = null,
    private val identityStore: IdentityStore? = null,
    private val typeRegistry: DocumentTypeRegistry = DocumentTypeRegistry.INSTANCE,
) : KeyedEntityProvider<RootSyncKey> {

    private val summaryCache = AtomicReference<Map<RootSyncKey, EntitySyncSummary>>(emptyMap())
    private val refreshMutex = Mutex()

    public suspend fun refreshSummaries() {
        refreshMutex.withLock {
            val map = LinkedHashMap<RootSyncKey, EntitySyncSummary>()

            if (accessPolicyStore != null) {
                val policy = accessPolicyStore.getAccessPolicy(rootId)
                val policyWm =
                    policy?.let {
                        CausalWatermark(
                            delivered = VersionVector.contiguous(it.causalDots(), it.causalFloor()),
                            compactDigest = it.hashCode().toLong(),
                        )
                    } ?: CausalWatermark()
                map[RootSyncKey.Policy] =
                    EntitySyncSummary(
                        priority = 0,
                        watermark = policyWm,
                        stateRoot = policyWm.stateRoot(),
                    )
            }

            val treeWm = treeStore.causalWatermark(rootId) ?: CausalWatermark()
            map[RootSyncKey.Tree] =
                EntitySyncSummary(
                    priority = 1,
                    watermark = treeWm,
                    stateRoot = treeWm.stateRoot(),
                )

            val docIds = treeStore.docIdsIncludingTrash(rootId)
            val docSummaries = documentStore.listSyncSummaries(docIds)
            for (docId in docIds) {
                val docSummary = docSummaries[docId] ?: continue
                val key = RootSyncKey.Doc(docId = docId, docTypeId = docSummary.docTypeId)
                map[key] =
                    EntitySyncSummary(
                        priority = 2,
                        watermark = docSummary.watermark,
                        stateRoot = docSummary.stateRoot,
                    )
            }
            summaryCache.store(map)
        }
    }

    override fun listSummaries(): Map<RootSyncKey, EntitySyncSummary> = summaryCache.load()

    override suspend fun openBinding(key: RootSyncKey): EntityBinding? =
        when (key) {
            is RootSyncKey.Policy ->
                if (
                    accessPolicyStore != null &&
                        keyManagementService != null &&
                        identityStore != null
                ) {
                    PolicyEntityBinding(
                        rootId = rootId,
                        accessPolicyStore = accessPolicyStore,
                        keyManagementService = keyManagementService,
                        identityStore = identityStore,
                        summaryCache = summaryCache,
                        priority = 0,
                    )
                } else null
            is RootSyncKey.Tree ->
                TreeEntityBinding(
                    key = key,
                    rootId = rootId,
                    treeStore = treeStore,
                    summaryCache = summaryCache,
                    priority = 1,
                )
            is RootSyncKey.Doc ->
                DocumentStoreEntityBinding(
                    key = key,
                    docId = key.docId,
                    docTypeId = key.docTypeId,
                    documentStore = documentStore,
                    typeRegistry = typeRegistry,
                    summaryCache = summaryCache,
                    priority = 2,
                )
        }
}

@OptIn(ExperimentalAtomicApi::class)
private class SettingsEntityBinding(
    private val key: UserSyncKey,
    private val settingsStore: SettingsStore,
    private val summaryCache: AtomicReference<Map<UserSyncKey, EntitySyncSummary>>,
    private val priority: Int = 0,
) : EntityBinding {
    override fun summary(): EntitySyncSummary =
        summaryCache.load()[key]
            ?: EntitySyncSummary(
                priority = priority,
                watermark = CausalWatermark(),
                stateRoot = 0L,
            )

    override suspend fun encodeFullState(): ByteArray {
        val bytes = settingsStore.encodeState()
        val wm = settingsStore.causalWatermark()
        val s =
            EntitySyncSummary(
                priority = priority,
                watermark = wm,
                stateRoot = wm.stateRoot(),
            )
        updateCache(s)
        return bytes
    }

    override suspend fun encodeSliceSince(watermark: CausalWatermark): ByteArray? {
        val wm = settingsStore.causalWatermark()
        if (watermark.delivered.entries.isEmpty()) return null
        val floor = settingsStore.causalFloor()
        if (floor.entries.any { (replica, seq) -> watermark.delivered[replica] < seq }) {
            return null
        }
        val bytes = settingsStore.encodeState()
        val s =
            EntitySyncSummary(
                priority = priority,
                watermark = wm,
                stateRoot = wm.stateRoot(),
            )
        updateCache(s)
        return bytes
    }

    override suspend fun decodeAndMerge(bytes: ByteArray): MergeOutcome {
        val prevBytes = settingsStore.encodeState()
        settingsStore.applyRemoteState(bytes)
        val newBytes = settingsStore.encodeState()
        val wm = settingsStore.causalWatermark()
        val s =
            EntitySyncSummary(
                priority = priority,
                watermark = wm,
                stateRoot = wm.stateRoot(),
            )
        updateCache(s)
        return MergeOutcome(changed = !prevBytes.contentEquals(newBytes), summary = s)
    }

    override suspend fun compact(cut: CutFrontier): ByteArray? = null

    override fun close() = Unit

    private fun updateCache(summary: EntitySyncSummary) {
        while (true) {
            val current = summaryCache.load()
            val updated = current + (key to summary)
            if (summaryCache.compareAndSet(current, updated)) break
        }
    }
}
