package io.github.ptitjes.lava.core.settings

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.di.CoreScope
import io.github.ptitjes.lava.core.identity.DeviceRegistryStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.StoreKey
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
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.piece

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

    private val json = Json {
        allowStructuredMapKeys = true
        ignoreUnknownKeys = true
    }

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
    private var localMap: MutableMap<String, SettingValue> = LinkedHashMap()
    private val refreshCallbacks = mutableListOf<() -> Unit>()
    private var loaded = false

    private var cachedReplicaId: ReplicaId? = null

    private suspend fun resolveReplicaId(): ReplicaId {
        cachedReplicaId?.let {
            return it
        }
        val keyPair = identityStore.getLocalDeviceKeyPair()
        val id = ReplicaId(keyPair.signingPublicKeyBytes.toHexString().take(16))
        cachedReplicaId = id
        return id
    }

    init {
        scope.launch {
            mutex.withLock {
                ensureLoadedLocked()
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
        val treeBytes = store.read(TREE_STORAGE_KEY)
        if (treeBytes != null) {
            tree = json.decodeFromString(SettingsTree.serializer(), treeBytes.decodeToString())
        }
        val localBytes = store.read(LOCAL_STORAGE_KEY)
        if (localBytes != null) {
            val decoded =
                json.decodeFromString(
                    MapSerializer(String.serializer(), SettingValue.serializer()),
                    localBytes.decodeToString(),
                )
            localMap = decoded.toMutableMap()
        }
    }

    private suspend fun persistTree() {
        val encoded = json.encodeToString(SettingsTree.serializer(), tree).encodeToByteArray()
        store.writeAtomically(TREE_STORAGE_KEY, encoded)
    }

    private suspend fun persistLocal() {
        val encoded =
            json
                .encodeToString(
                    MapSerializer(String.serializer(), SettingValue.serializer()),
                    localMap,
                )
                .encodeToByteArray()
        store.writeAtomically(LOCAL_STORAGE_KEY, encoded)
    }

    private fun scopePrefix(scope: SettingsScope): List<String> =
        when (scope) {
            is SettingsScope.User -> listOf("user")
            is SettingsScope.Device -> listOf("device", scope.deviceId)
            is SettingsScope.LocalOnly -> listOf("local")
        }

    private fun readerFor(scope: SettingsScope): RawSettingsReader =
        object : RawSettingsReader {
            override fun getLeaf(path: List<String>, isLocalOnly: Boolean): SettingValue? =
                if (isLocalOnly || scope is SettingsScope.LocalOnly) {
                    localMap[path.joinToString("/")]
                } else {
                    tree.getLeaf(path)
                }
        }

    private fun notifyListeners() {
        for (cb in refreshCallbacks.toList()) {
            cb()
        }
    }

    private fun emitPatch(patch: Patch<SettingsTree>) {
        _patches.tryEmit(patch)
    }

    override fun <T : Any> slice(
        name: String,
        serializer: KSerializer<T>,
        scope: SettingsScope,
        migrate: ((RawSettingsReader) -> T)?,
    ): SettingsSlice<T> {
        val basePath = scopePrefix(scope) + name
        val forceLocal = scope is SettingsScope.LocalOnly
        val reader = readerFor(scope)

        fun decodeCurrent(): T =
            migrate?.invoke(reader)
                ?: SettingsCodec.decode(serializer, reader, basePath, forceLocal)

        val stateFlow = MutableStateFlow(decodeCurrent())
        refreshCallbacks.add { stateFlow.value = decodeCurrent() }

        return object : SettingsSlice<T> {
            override val state: StateFlow<T> = stateFlow.asStateFlow()

            override suspend fun update(transform: (T) -> T) {
                mutex.withLock {
                    ensureLoadedLocked()
                    val old = decodeCurrent()
                    val new = transform(old)
                    if (old == new) return

                    val oldEncoded = SettingsCodec.encode(serializer, old, basePath, forceLocal)
                    val newEncoded = SettingsCodec.encode(serializer, new, basePath, forceLocal)

                    var treeChanged = false
                    var localChanged = false

                    val replicaId = resolveReplicaId()
                    val hlc = tree.nextHlc(clock.now().toEpochMilliseconds())
                    for ((path, newVal) in newEncoded.replicated) {
                        val oldVal = oldEncoded.replicated[path]
                        if (oldVal != newVal) {
                            val patch = tree.setLeaf(replicaId, path, newVal, hlc)
                            tree = tree.piece(patch)
                            emitPatch(patch)
                            treeChanged = true
                        }
                    }
                    for (path in oldEncoded.replicated.keys) {
                        if (path !in newEncoded.replicated) {
                            val patch = tree.removeKey(replicaId, path)
                            tree = tree.piece(patch)
                            emitPatch(patch)
                            treeChanged = true
                        }
                    }

                    for ((path, newVal) in newEncoded.localOnly) {
                        val key = path.joinToString("/")
                        if (localMap[key] != newVal) {
                            localMap[key] = newVal
                            localChanged = true
                        }
                    }
                    for (path in oldEncoded.localOnly.keys) {
                        if (path !in newEncoded.localOnly) {
                            if (localMap.remove(path.joinToString("/")) != null) {
                                localChanged = true
                            }
                        }
                    }

                    if (treeChanged) persistTree()
                    if (localChanged) persistLocal()
                    notifyListeners()
                }
            }
        }
    }

    override fun <T : Any> entityCollection(
        name: String,
        serializer: KSerializer<T>,
        scope: SettingsScope,
        migrate: ((id: String, RawSettingsReader) -> T)?,
    ): EntityCollectionSlice<T> {
        val basePath = scopePrefix(scope) + name
        val activeIdsPath = basePath + "activeIds"
        val itemsPath = basePath + "items"
        val forceLocal = scope is SettingsScope.LocalOnly
        val reader = readerFor(scope)

        fun decodeItem(id: String): T =
            migrate?.invoke(id, reader)
                ?: SettingsCodec.decode(serializer, reader, itemsPath + id, forceLocal)

        fun decodeItems(): Map<String, T> {
            val activeIds =
                tree
                    .getSet(activeIdsPath)
                    ?.mapNotNull { (it as? SettingValue.Str)?.value }
                    ?.sorted() ?: emptyList()
            val result = LinkedHashMap<String, T>()
            for (id in activeIds) {
                result[id] = decodeItem(id)
            }
            return result
        }

        val itemsFlow = MutableStateFlow(decodeItems())
        refreshCallbacks.add { itemsFlow.value = decodeItems() }

        return object : EntityCollectionSlice<T> {
            override val items: StateFlow<Map<String, T>> = itemsFlow.asStateFlow()

            override suspend fun put(id: String, value: T) {
                mutex.withLock {
                    ensureLoadedLocked()
                    val replicaId = resolveReplicaId()
                    val activeIds =
                        tree
                            .getSet(activeIdsPath)
                            ?.mapNotNull { (it as? SettingValue.Str)?.value }
                            ?.toSet() ?: emptySet()
                    val itemPath = itemsPath + id
                    val oldEncoded =
                        if (id in activeIds) {
                            val old = decodeItem(id)
                            SettingsCodec.encode(serializer, old, itemPath, forceLocal)
                        } else {
                            null
                        }

                    var treeChanged = false
                    if (id !in activeIds) {
                        val addPatch = tree.addToSet(replicaId, activeIdsPath, SettingValue.Str(id))
                        tree = tree.piece(addPatch)
                        emitPatch(addPatch)
                        treeChanged = true
                    }

                    val newEncoded = SettingsCodec.encode(serializer, value, itemPath, forceLocal)
                    val hlc = tree.nextHlc(clock.now().toEpochMilliseconds())
                    for ((path, newVal) in newEncoded.replicated) {
                        if (
                            oldEncoded?.replicated?.get(path) != newVal ||
                                tree.getLeaf(path) == null
                        ) {
                            val patch = tree.setLeaf(replicaId, path, newVal, hlc)
                            tree = tree.piece(patch)
                            emitPatch(patch)
                            treeChanged = true
                        }
                    }
                    var localChanged = false
                    for ((path, newVal) in newEncoded.localOnly) {
                        val key = path.joinToString("/")
                        if (localMap[key] != newVal) {
                            localMap[key] = newVal
                            localChanged = true
                        }
                    }

                    if (treeChanged) persistTree()
                    if (localChanged) persistLocal()
                    itemsFlow.value = decodeItems()
                }
            }

            override suspend fun update(id: String, transform: (T) -> T) {
                mutex.withLock {
                    ensureLoadedLocked()
                    val activeIds =
                        tree
                            .getSet(activeIdsPath)
                            ?.mapNotNull { (it as? SettingValue.Str)?.value }
                            ?.toSet() ?: emptySet()
                    if (id !in activeIds) return

                    val itemPath = itemsPath + id
                    val old = decodeItem(id)
                    val new = transform(old)
                    if (old == new) return

                    val oldEncoded = SettingsCodec.encode(serializer, old, itemPath, forceLocal)
                    val newEncoded = SettingsCodec.encode(serializer, new, itemPath, forceLocal)

                    var treeChanged = false
                    var localChanged = false
                    val replicaId = resolveReplicaId()
                    val hlc = tree.nextHlc(clock.now().toEpochMilliseconds())
                    for ((path, newVal) in newEncoded.replicated) {
                        if (oldEncoded.replicated[path] != newVal || tree.getLeaf(path) == null) {
                            val patch = tree.setLeaf(replicaId, path, newVal, hlc)
                            tree = tree.piece(patch)
                            emitPatch(patch)
                            treeChanged = true
                        }
                    }
                    for ((path, newVal) in newEncoded.localOnly) {
                        val key = path.joinToString("/")
                        if (localMap[key] != newVal) {
                            localMap[key] = newVal
                            localChanged = true
                        }
                    }

                    if (treeChanged) persistTree()
                    if (localChanged) persistLocal()
                    itemsFlow.value = decodeItems()
                }
            }

            override suspend fun remove(id: String) {
                mutex.withLock {
                    ensureLoadedLocked()
                    val replicaId = resolveReplicaId()
                    val removeSetPatch =
                        tree.removeFromSet(replicaId, activeIdsPath, SettingValue.Str(id))
                    tree = tree.piece(removeSetPatch)
                    emitPatch(removeSetPatch)

                    val removeItemPatch = tree.removeKey(replicaId, itemsPath + id)
                    tree = tree.piece(removeItemPatch)
                    emitPatch(removeItemPatch)

                    val localPrefix = (itemsPath + id).joinToString("/") + "/"
                    val localKeysToRemove = localMap.keys.filter { it.startsWith(localPrefix) }
                    if (localKeysToRemove.isNotEmpty()) {
                        for (key in localKeysToRemove) {
                            localMap.remove(key)
                        }
                        persistLocal()
                    }

                    persistTree()
                    itemsFlow.value = decodeItems()
                }
            }
        }
    }

    override fun <T> key(
        path: List<String>,
        defaultValue: T,
        toSettingValue: (T) -> SettingValue,
        fromSettingValue: (SettingValue) -> T?,
        scope: SettingsScope,
    ): SettingKey<T> {
        val fullPath = scopePrefix(scope) + path
        val isLocal = scope is SettingsScope.LocalOnly
        val reader = readerFor(scope)

        fun readCurrent(): T {
            val raw = reader.getLeaf(fullPath, isLocal) ?: return defaultValue
            return fromSettingValue(raw) ?: defaultValue
        }

        val stateFlow = MutableStateFlow(readCurrent())
        refreshCallbacks.add { stateFlow.value = readCurrent() }

        return object : SettingKey<T> {
            override val state: StateFlow<T> = stateFlow.asStateFlow()

            override suspend fun set(value: T) {
                mutex.withLock {
                    ensureLoadedLocked()
                    val encoded = toSettingValue(value)
                    if (isLocal) {
                        localMap[fullPath.joinToString("/")] = encoded
                        persistLocal()
                    } else {
                        val replicaId = resolveReplicaId()
                        val hlc = tree.nextHlc(clock.now().toEpochMilliseconds())
                        val patch = tree.setLeaf(replicaId, fullPath, encoded, hlc)
                        tree = tree.piece(patch)
                        emitPatch(patch)
                        persistTree()
                    }
                    stateFlow.value = value
                    notifyListeners()
                }
            }
        }
    }

    override suspend fun encodeState(): ByteArray = mutex.withLock {
        ensureLoadedLocked()
        json.encodeToString(SettingsTree.serializer(), tree).encodeToByteArray()
    }

    override suspend fun applyRemoteState(bytes: ByteArray) {
        mutex.withLock {
            ensureLoadedLocked()
            val remote = json.decodeFromString(SettingsTree.serializer(), bytes.decodeToString())
            val merged = tree.piece(remote)
            if (merged != tree) {
                tree = merged
                persistTree()
                notifyListeners()
            }
        }
    }

    override suspend fun applyPatch(patch: Patch<SettingsTree>) {
        mutex.withLock {
            ensureLoadedLocked()
            val merged = tree.piece(patch)
            if (merged != tree) {
                tree = merged
                persistTree()
                notifyListeners()
            }
        }
    }

    override suspend fun pruneDevice(deviceId: String) {
        mutex.withLock {
            ensureLoadedLocked()
            val path = listOf("device", deviceId)
            if (tree.getNode(path) != null) {
                val replicaId = resolveReplicaId()
                val patch = tree.removeKey(replicaId, path)
                tree = tree.piece(patch)
                emitPatch(patch)
                persistTree()
                notifyListeners()
            }
        }
    }

    private companion object {
        val TREE_STORAGE_KEY = StoreKey("settings/tree")
        val LOCAL_STORAGE_KEY = StoreKey("settings/local")
    }
}
