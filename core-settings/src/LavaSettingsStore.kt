package io.github.ptitjes.lava.core.settings

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.foundation.LavaCbor
import io.github.ptitjes.lava.core.foundation.di.CoreLifecycle
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.storage.TypedStoreKey
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.storage.write
import io.github.ptitjes.lava.core.foundation.sync.CausalWatermark
import io.github.ptitjes.lava.core.foundation.util.fnv1a64
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.identity.DeviceRegistryStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.crdt.piece
import us.tractat.kuilt.store.DurableStore

@OptIn(ExperimentalAtomicApi::class)
@Suppress("TooManyFunctions")
@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<SettingsStore>())
@Inject
public class LavaSettingsStore(
    private val store: DurableStore,
    private val identityStore: IdentityStore,
    private val deviceRegistryStore: DeviceRegistryStore? = null,
    private val clock: Clock = Clock.System,
    lifecycle: CoreLifecycle = CoreLifecycle(),
) : SettingsStore {

    private val scopeJob = SupervisorJob()
    private val scope = CoroutineScope(scopeJob + Dispatchers.Default)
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
    private val refreshCallbacks = AtomicReference<List<() -> Unit>>(emptyList())
    private var loaded = false

    private val cachedLocalDeviceId = AtomicReference<String?>(null)
    private var cachedReplicaId: ReplicaId? = null

    private data class SliceCacheKey(val scope: SettingsScope, val name: String)

    private data class CachedSlice(val key: SettingsKey<*>, val slice: SettingsSlice<*>)

    private val sliceCache = AtomicReference<Map<SliceCacheKey, CachedSlice>>(emptyMap())

    private suspend fun resolveLocalDeviceId(): String {
        cachedLocalDeviceId.load()?.let {
            return it
        }
        val id =
            identityStore.getOrCreateIdentity().deviceDidKey
                ?: identityStore.getDeviceIdentity().didKey.value
        cachedLocalDeviceId.store(id)
        coalesceCurrentDeviceCache(id)
        return id
    }

    private suspend fun resolvePersistedLocalDeviceIdOrNull(): String? {
        cachedLocalDeviceId.load()?.let {
            return it
        }
        if (!identityStore.hasPersistedIdentity()) {
            return null
        }
        return resolveLocalDeviceId()
    }

    private fun coalesceCurrentDeviceCache(localDeviceId: String) {
        sliceCache.update { current ->
            val toCoalesce = current.entries.filter { it.key.scope is SettingsScope.CurrentDevice }
            if (toCoalesce.isEmpty()) {
                current
            } else {
                val mutable = current.toMutableMap()
                for ((oldKey, cached) in toCoalesce) {
                    val newKey = SliceCacheKey(SettingsScope.Device(localDeviceId), oldKey.name)
                    if (!mutable.containsKey(newKey)) {
                        mutable.remove(oldKey)
                        mutable[newKey] = cached
                    }
                }
                mutable.toMap()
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
        lifecycle.registerCloseable { closeSuspending() }
        scope.launch {
            runSuspendCatching {
                mutex.withLock {
                    ensureLoadedLocked()
                    resolvePersistedLocalDeviceIdOrNull()
                    notifyListeners()
                }
            }
        }
        scope.launch {
            runSuspendCatching {
                identityStore.identityState.collect { identity ->
                    val deviceDidKey = identity?.deviceDidKey
                    if (deviceDidKey != null) {
                        mutex.withLock {
                            ensureLoadedLocked()
                            if (cachedLocalDeviceId.load() != deviceDidKey) {
                                cachedLocalDeviceId.store(deviceDidKey)
                                cachedReplicaId = ReplicaId(deviceDidKey)
                                coalesceCurrentDeviceCache(deviceDidKey)
                                notifyListeners()
                            }
                        }
                    }
                }
            }
        }
        if (deviceRegistryStore != null) {
            scope.launch {
                runSuspendCatching {
                    deviceRegistryStore.devices.collect { devices ->
                        for ((deviceId, device) in devices.entries) {
                            if (device.isRevoked) {
                                pruneDevice(deviceId)
                            }
                        }
                    }
                }
            }
            scope.launch {
                runSuspendCatching {
                    deviceRegistryStore.enrolledDevices.collect { enrolled ->
                        for (device in enrolled) {
                            if (device.isRevoked) {
                                pruneDevice(device.deviceId)
                            }
                        }
                    }
                }
            }
        }
    }

    public suspend fun closeSuspending() {
        withContext(NonCancellable) {
            withTimeoutOrNull(1.seconds) {
                scopeJob.cancelAndJoin()
            }
        }
        scope.cancel()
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
        for (cb in refreshCallbacks.load()) {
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

    private suspend fun resolveScopePathOrNull(scope: SettingsScope): List<String>? =
        when (scope) {
            is SettingsScope.User -> listOf("user")
            is SettingsScope.Device -> listOf("device", scope.deviceId)
            is SettingsScope.CurrentDevice ->
                resolvePersistedLocalDeviceIdOrNull()?.let { listOf("device", it) }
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
            val localId = cachedLocalDeviceId.load()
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
        val existing = sliceCache.load()[cacheKey]
        if (existing != null) {
            require(existing.key == key) {
                "Colliding SettingsKey descriptor for ($resolvedScope, '${key.name}')"
            }
            return existing.slice as SettingsSlice<T>
        }

        val stateFlow = MutableStateFlow(key.defaultValue)

        suspend fun readSliceLocked(): T {
            val scopePath = resolveScopePathOrNull(resolvedScope) ?: return key.defaultValue
            val basePath = scopePath + key.name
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

                        var resolvedReplicaId: ReplicaId? = null
                        suspend fun requireReplicaId(): ReplicaId =
                            resolvedReplicaId ?: resolveReplicaId().also { resolvedReplicaId = it }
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
                                val patch = tree.setLeaf(requireReplicaId(), path, value, ts)
                                tree = tree.piece(patch.delta)
                                emittedPatches.add(patch)
                                treeChanged = true
                            }
                        }
                        for (path in oldEncoded.replicated.keys) {
                            if (path !in newEncoded.replicated) {
                                val patch = tree.removeKey(requireReplicaId(), path)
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
                                    val patch = tree.addToSet(requireReplicaId(), path, elem)
                                    tree = tree.piece(patch.delta)
                                    emittedPatches.add(patch)
                                    treeChanged = true
                                }
                            }
                            for (elem in oldSet) {
                                if (elem !in newSet) {
                                    val patch = tree.removeFromSet(requireReplicaId(), path, elem)
                                    tree = tree.piece(patch.delta)
                                    emittedPatches.add(patch)
                                    treeChanged = true
                                }
                            }
                        }
                        for (path in oldEncoded.replicatedSets.keys) {
                            if (path !in newEncoded.replicatedSets) {
                                val patch = tree.removeKey(requireReplicaId(), path)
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

        val candidate = CachedSlice(key, newSlice)
        while (true) {
            val current = sliceCache.load()
            val winner = current[cacheKey]
            if (winner != null) {
                require(winner.key == key) {
                    "Colliding SettingsKey descriptor for ($resolvedScope, '${key.name}')"
                }
                return winner.slice as SettingsSlice<T>
            }
            if (sliceCache.compareAndSet(current, current + (cacheKey to candidate))) {
                break
            }
        }
        refreshCallbacks.update { it + refresh }
        this@LavaSettingsStore.scope.launch {
            mutex.withLock {
                ensureLoadedLocked()
                stateFlow.value = readSliceLocked()
            }
        }
        return newSlice
    }

    private fun causalWatermarkLocked(
        target: SettingsTree,
        encoded: ByteArray? = null,
    ): CausalWatermark {
        val digest =
            if (target == SettingsTree()) 0L
            else fnv1a64(encoded ?: LavaCbor.encodeToByteArray(SettingsTree.serializer(), target))
        return CausalWatermark(
            delivered = VersionVector.contiguous(target.causalDots(), target.causalFloor()),
            compactDigest = digest,
        )
    }

    override suspend fun encodeState(): ByteArray = mutex.withLock {
        ensureLoadedLocked()
        LavaCbor.encodeToByteArray(SettingsTree.serializer(), tree)
    }

    override suspend fun encodeStateWithWatermark(): Pair<ByteArray, CausalWatermark> =
        mutex.withLock {
            ensureLoadedLocked()
            val bytes = LavaCbor.encodeToByteArray(SettingsTree.serializer(), tree)
            bytes to causalWatermarkLocked(tree, bytes)
        }

    override suspend fun causalWatermark(): CausalWatermark = mutex.withLock {
        ensureLoadedLocked()
        causalWatermarkLocked(tree)
    }

    override suspend fun causalFloor(): VersionVector = mutex.withLock {
        ensureLoadedLocked()
        tree.causalFloor()
    }

    override suspend fun applyRemoteState(bytes: ByteArray) {
        applyRemoteStateWithSummary(bytes)
    }

    override suspend fun applyRemoteStateWithSummary(
        bytes: ByteArray,
    ): Pair<Boolean, CausalWatermark> = mutex.withLock {
        ensureLoadedLocked()
        val remote = LavaCbor.decodeFromByteArray(SettingsTree.serializer(), bytes)
        val prevTree = tree
        val merged = prevTree.piece(remote)
        val changed = merged != prevTree
        if (changed) {
            tree = merged
            saveTree()
            notifyListeners()
        }
        changed to causalWatermarkLocked(tree)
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
