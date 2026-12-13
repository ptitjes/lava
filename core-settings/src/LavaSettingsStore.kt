package io.github.ptitjes.lava.core.settings

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.storage.TypedStoreKey
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.storage.write
import io.github.ptitjes.lava.core.foundation.sync.DefaultKeyedQuiltCbor
import io.github.ptitjes.lava.core.identity.DeviceRegistryStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.piece
import us.tractat.kuilt.store.DurableStore

@Suppress("TooManyFunctions")
@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<SettingsStore>())
@Inject
public class LavaSettingsStore(
    private val store: DurableStore,
    private val identityStore: IdentityStore,
    private val deviceRegistryStore: DeviceRegistryStore? = null,
    private val clock: Clock = Clock.System,
) : SettingsStore {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()

    private val _patches =
        MutableSharedFlow<Patch<SettingsTree>>(
            replay = 0,
            extraBufferCapacity = 64,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    override val patches: SharedFlow<Patch<SettingsTree>> = _patches.asSharedFlow()

    private var tree: SettingsTree = SettingsTree()
    private var localTree: LocalSettingsTree = LocalSettingsTree()
    private val refreshCallbacks = mutableListOf<() -> Unit>()
    private var loaded = false

    private var cachedLocalDeviceId: String? = null
    private var cachedReplicaId: ReplicaId? = null

    private data class SliceCacheKey(val scope: SettingsScope, val name: String)

    private data class CachedSlice(val key: SettingsKey<*>, val slice: SettingsSlice<*>)

    private val sliceCache = LinkedHashMap<SliceCacheKey, CachedSlice>()

    private suspend fun resolveLocalDeviceId(): String {
        cachedLocalDeviceId?.let {
            return it
        }
        val cert = identityStore.getDeviceCertificate()
        val id =
            cert?.deviceDidKey
                ?: identityStore.getOrCreateIdentity().deviceDidKey
                ?: identityStore.getDeviceIdentity().didKey.value
        cachedLocalDeviceId = id
        coalesceCurrentDeviceCache(id)
        return id
    }

    private fun coalesceCurrentDeviceCache(localDeviceId: String) {
        val toCoalesce =
            sliceCache.entries
                .filter { it.key.scope is SettingsScope.CurrentDevice }
                .map { it.key to it.value }
        for ((oldKey, cached) in toCoalesce) {
            val newKey = SliceCacheKey(SettingsScope.Device(localDeviceId), oldKey.name)
            val existing = sliceCache[newKey]
            if (existing == null) {
                sliceCache.remove(oldKey)
                sliceCache[newKey] = cached
            }
        }
    }

    private suspend fun resolveReplicaId(): ReplicaId {
        cachedReplicaId?.let {
            return it
        }
        val id = ReplicaId(resolveLocalDeviceId())
        cachedReplicaId = id
        return id
    }

    init {
        scope.launch {
            mutex.withLock {
                ensureLoadedLocked()
                resolveLocalDeviceId()
                notifyListeners()
            }
        }
        if (deviceRegistryStore != null) {
            scope.launch {
                deviceRegistryStore.devices.collect { devices ->
                    for ((deviceId, device) in devices.entries) {
                        if (device.isRevoked) {
                            pruneDevice(deviceId)
                        }
                    }
                }
            }
        }
    }

    override fun close() {
        scope.cancel()
    }

    private suspend fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        loadFromStore()
    }

    private suspend fun loadFromStore() {
        val loadedTree = store.read(TreeStorageKey)
        if (loadedTree != null) {
            tree = loadedTree
        }
        val loadedLocal = store.read(LocalTreeStorageKey)
        if (loadedLocal != null) {
            localTree = loadedLocal
        }
    }

    private suspend fun saveTree() {
        store.write(TreeStorageKey, tree)
    }

    private suspend fun saveLocalTree() {
        store.write(LocalTreeStorageKey, localTree)
    }

    private fun notifyListeners() {
        for (cb in refreshCallbacks.toList()) {
            cb()
        }
    }

    private val rawReader =
        object : RawSettingsReader {
            override fun getLeaf(path: List<String>, isLocalOnly: Boolean): SettingValue? =
                if (isLocalOnly) {
                    localTree.getLeaf(path)
                } else {
                    tree.getLeaf(path)
                }

            override fun getSet(path: List<String>, isLocalOnly: Boolean): Set<SettingValue>? =
                if (isLocalOnly) {
                    localTree.getSet(path)
                } else {
                    tree.getSet(path)
                }

            override fun getObjectKeys(path: List<String>, isLocalOnly: Boolean): Set<String>? =
                if (isLocalOnly) {
                    localTree.getObjectKeys(path)
                } else {
                    tree.getObject(path)?.keys
                }

            override fun hasSubtree(path: List<String>, isLocalOnly: Boolean): Boolean =
                if (isLocalOnly) {
                    localTree.hasSubtree(path)
                } else {
                    tree.getNode(path) != null
                }
        }

    private suspend fun resolveScopePath(scope: SettingsScope): List<String> =
        when (scope) {
            is SettingsScope.User -> listOf("user")
            is SettingsScope.Device -> listOf("device", scope.deviceId)
            is SettingsScope.CurrentDevice -> listOf("device", resolveLocalDeviceId())
            is SettingsScope.LocalOnly -> listOf("local")
        }

    private fun resolveEffectiveScope(
        key: SettingsKey<*>,
        requestedScope: SettingsScope?,
    ): SettingsScope {
        val effective =
            requestedScope
                ?: when (key.scopePolicy) {
                    SettingsScopePolicy.User -> SettingsScope.User
                    SettingsScopePolicy.Device -> SettingsScope.CurrentDevice
                    SettingsScopePolicy.LocalOnly -> SettingsScope.LocalOnly
                }
        when (key.scopePolicy) {
            SettingsScopePolicy.User ->
                require(effective is SettingsScope.User) {
                    "SettingsKey '${key.name}' requires User scope, got $effective"
                }
            SettingsScopePolicy.Device ->
                require(
                    effective is SettingsScope.CurrentDevice || effective is SettingsScope.Device,
                ) {
                    "SettingsKey '${key.name}' requires Device or CurrentDevice scope, got $effective"
                }
            SettingsScopePolicy.LocalOnly ->
                require(effective is SettingsScope.LocalOnly) {
                    "SettingsKey '${key.name}' requires LocalOnly scope, got $effective"
                }
        }
        if (effective is SettingsScope.CurrentDevice) {
            val localId = cachedLocalDeviceId
            if (localId != null) {
                return SettingsScope.Device(localId)
            }
        }
        return effective
    }

    @Suppress("UNCHECKED_CAST")
    override fun <T : Any> slice(key: SettingsKey<T>, scope: SettingsScope?): SettingsSlice<T> {
        val resolvedScope = resolveEffectiveScope(key, scope)
        SettingsDescriptorValidator.validate(
            descriptor = key.serializer.descriptor,
            serializersModule = key.serializersModule,
            forceLocalOnly = resolvedScope is SettingsScope.LocalOnly,
        )
        val cacheKey = SliceCacheKey(resolvedScope, key.name)
        val existing = sliceCache[cacheKey]
        if (existing != null) {
            require(existing.key == key) {
                "Colliding SettingsKey descriptor for ($resolvedScope, '${key.name}')"
            }
            return existing.slice as SettingsSlice<T>
        }

        val stateFlow = MutableStateFlow(key.defaultValue)

        suspend fun readSliceLocked(): T {
            val basePath = resolveScopePath(resolvedScope) + key.name
            val forceLocalOnly = resolvedScope is SettingsScope.LocalOnly
            key.migrate?.invoke(rawReader)?.let {
                return it
            }
            val hasData =
                rawReader.hasSubtree(basePath, isLocalOnly = forceLocalOnly) ||
                    (!forceLocalOnly && rawReader.hasSubtree(basePath, isLocalOnly = true))
            if (!hasData) {
                return key.defaultValue
            }
            val defaultEncoded =
                SettingsCodec.encode(
                    strategy = key.serializer,
                    value = key.defaultValue,
                    basePath = basePath,
                    forceLocalOnly = forceLocalOnly,
                    serializersModule = key.serializersModule,
                )
            return SettingsCodec.decode(
                strategy = key.serializer,
                reader = rawReader,
                basePath = basePath,
                forceLocalOnly = forceLocalOnly,
                serializersModule = key.serializersModule,
                defaultEncoded = defaultEncoded,
            )
        }

        val refresh: () -> Unit = {
            this@LavaSettingsStore.scope.launch {
                mutex.withLock {
                    ensureLoadedLocked()
                    stateFlow.value = readSliceLocked()
                }
            }
        }
        refreshCallbacks.add(refresh)
        this@LavaSettingsStore.scope.launch {
            mutex.withLock {
                ensureLoadedLocked()
                stateFlow.value = readSliceLocked()
            }
        }

        val newSlice =
            object : SettingsSlice<T> {
                override val state: StateFlow<T> = stateFlow.asStateFlow()

                @Suppress("LongMethod")
                override suspend fun update(transform: (T) -> T) {
                    val emittedPatches = mutableListOf<Patch<SettingsTree>>()
                    mutex.withLock {
                        ensureLoadedLocked()
                        val basePath = resolveScopePath(resolvedScope) + key.name
                        val forceLocalOnly = resolvedScope is SettingsScope.LocalOnly
                        val current = readSliceLocked()
                        val updated = transform(current)
                        val oldEncoded =
                            SettingsCodec.encode(
                                strategy = key.serializer,
                                value = current,
                                basePath = basePath,
                                forceLocalOnly = forceLocalOnly,
                                serializersModule = key.serializersModule,
                                previousReader = rawReader,
                            )
                        val newEncoded =
                            SettingsCodec.encode(
                                strategy = key.serializer,
                                value = updated,
                                basePath = basePath,
                                forceLocalOnly = forceLocalOnly,
                                serializersModule = key.serializersModule,
                                previousEncoded = oldEncoded,
                            )

                        val replicaId = resolveReplicaId()
                        var treeChanged = false
                        for ((path, value) in newEncoded.replicated) {
                            if (
                                oldEncoded.replicated[path] != value ||
                                    (path.lastOrNull() == SettingsCodec.PRESENT_KEY &&
                                        tree.getLeaf(path) != value) ||
                                    (path.size >= 2 &&
                                        path[path.size - 2] == SettingsCodec.ORDER_KEY &&
                                        tree.getLeaf(path) == null)
                            ) {
                                val ts = tree.nextHlc(clock.now().toEpochMilliseconds())
                                val patch = tree.setLeaf(replicaId, path, value, ts)
                                tree = tree.piece(patch.delta)
                                emittedPatches.add(patch)
                                treeChanged = true
                            }
                        }
                        for (path in oldEncoded.replicated.keys) {
                            if (path !in newEncoded.replicated) {
                                val patch = tree.removeKey(replicaId, path)
                                tree = tree.piece(patch.delta)
                                emittedPatches.add(patch)
                                treeChanged = true
                            }
                        }
                        for ((path, newSet) in newEncoded.replicatedSets) {
                            val oldSet = oldEncoded.replicatedSets[path].orEmpty()
                            val currentTreeSet = tree.getSet(path).orEmpty()
                            for (elem in newSet) {
                                if (elem !in oldSet || elem !in currentTreeSet) {
                                    val patch = tree.addToSet(replicaId, path, elem)
                                    tree = tree.piece(patch.delta)
                                    emittedPatches.add(patch)
                                    treeChanged = true
                                }
                            }
                            for (elem in oldSet) {
                                if (elem !in newSet) {
                                    val patch = tree.removeFromSet(replicaId, path, elem)
                                    tree = tree.piece(patch.delta)
                                    emittedPatches.add(patch)
                                    treeChanged = true
                                }
                            }
                        }
                        for (path in oldEncoded.replicatedSets.keys) {
                            if (path !in newEncoded.replicatedSets) {
                                val patch = tree.removeKey(replicaId, path)
                                tree = tree.piece(patch.delta)
                                emittedPatches.add(patch)
                                treeChanged = true
                            }
                        }

                        var localChanged = false
                        for ((path, value) in newEncoded.localOnly) {
                            if (
                                oldEncoded.localOnly[path] != value ||
                                    (path.lastOrNull() == SettingsCodec.PRESENT_KEY &&
                                        localTree.getLeaf(path) != value) ||
                                    (path.size >= 2 &&
                                        path[path.size - 2] == SettingsCodec.ORDER_KEY &&
                                        localTree.getLeaf(path) == null)
                            ) {
                                localTree.setLeaf(path, value)
                                localChanged = true
                            }
                        }
                        for (path in oldEncoded.localOnly.keys) {
                            if (path !in newEncoded.localOnly) {
                                localTree.removeKey(path)
                                localChanged = true
                            }
                        }
                        for ((path, newSet) in newEncoded.localOnlySets) {
                            val oldSet = oldEncoded.localOnlySets[path].orEmpty()
                            val currentLocalSet = localTree.getSet(path).orEmpty()
                            for (elem in newSet) {
                                if (elem !in oldSet || elem !in currentLocalSet) {
                                    localTree.addToSet(path, elem)
                                    localChanged = true
                                }
                            }
                            for (elem in oldSet) {
                                if (elem !in newSet) {
                                    localTree.removeFromSet(path, elem)
                                    localChanged = true
                                }
                            }
                        }
                        for (path in oldEncoded.localOnlySets.keys) {
                            if (path !in newEncoded.localOnlySets) {
                                localTree.removeKey(path)
                                localChanged = true
                            }
                        }

                        if (treeChanged) saveTree()
                        if (localChanged) saveLocalTree()
                        stateFlow.value = updated
                        notifyListeners()
                    }
                    for (patch in emittedPatches) {
                        _patches.emit(patch)
                    }
                }
            }

        sliceCache[cacheKey] = CachedSlice(key, newSlice)
        return newSlice
    }

    override suspend fun encodeState(): ByteArray = mutex.withLock {
        ensureLoadedLocked()
        DefaultKeyedQuiltCbor.encodeToByteArray(SettingsTree.serializer(), tree)
    }

    override suspend fun applyRemoteState(bytes: ByteArray) {
        mutex.withLock {
            ensureLoadedLocked()
            val remote = DefaultKeyedQuiltCbor.decodeFromByteArray(SettingsTree.serializer(), bytes)
            tree = tree.piece(remote)
            saveTree()
            notifyListeners()
        }
    }

    override suspend fun applyPatch(patch: Patch<SettingsTree>) {
        mutex.withLock {
            ensureLoadedLocked()
            tree = tree.piece(patch.delta)
            saveTree()
            notifyListeners()
        }
    }

    override suspend fun pruneDevice(deviceId: String) {
        val patch: Patch<SettingsTree>?
        mutex.withLock {
            ensureLoadedLocked()
            val path = listOf("device", deviceId)
            if (tree.getNode(path) == null) return
            val replicaId = resolveReplicaId()
            val p = tree.removeKey(replicaId, path)
            tree = tree.piece(p.delta)
            saveTree()
            notifyListeners()
            patch = p
        }
        if (patch != null) {
            _patches.emit(patch)
        }
    }

    private companion object {
        val TreeStorageKey = TypedStoreKey("settings.tree", SettingsTree.serializer())
        val LocalTreeStorageKey =
            TypedStoreKey("settings.local_tree", LocalSettingsTree.serializer())
    }
}
