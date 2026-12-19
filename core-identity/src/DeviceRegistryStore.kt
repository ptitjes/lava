@file:Suppress("TooManyFunctions", "LongMethod")

package io.github.ptitjes.lava.core.identity

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.foundation.di.CoreLifecycle
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.storage.TypedStoreKey
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.storage.write
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.store.DurableStore

/** Representation of an enrolled physical device in the [DeviceRegistryStore]. */
@Serializable
public data class EnrolledDevice(
    val deviceId: String,
    val deviceName: String,
    val deviceDidKey: String = deviceId,
    val deviceSigningPublicKeyHex: String = deviceDidKey,
    val deviceEncryptionPublicKeyHex: String = "",
    val enrolledAt: Long = 0L,
    val isRevoked: Boolean = false,
    val signatureHex: String? = null,
    val sealAnnouncement: DeviceSealAnnouncement? = null,
)

/**
 * Domain Store responsible for managing the enrolled Device Registry.
 *
 * Models the registry as an immutable [Quilted] [LWWMap] CRDT supporting device enrollment,
 * revocation, name updates, and causal merging, persisted atomically to [DurableStore].
 */
public interface DeviceRegistryStore : AutoCloseable {
    override fun close() {}

    /** Reactive stream of the underlying [LWWMap] CRDT state. */
    public val devices: StateFlow<LWWMap<String, EnrolledDevice>>

    /** Reactive stream of [EnrolledDeviceState] items with `isCurrentDevice` computed. */
    public val enrolledDevices: StateFlow<List<EnrolledDeviceState>>

    /** Load or refresh the device registry from [DurableStore]. */
    public suspend fun loadDevices(): LWWMap<String, EnrolledDevice>

    /** Enroll a new device by its keys and metadata. */
    public suspend fun enrollDevice(
        deviceName: String,
        signingPubKeyHex: String,
        encryptionPubKeyHex: String,
        signatureHex: String? = null,
    ): EnrolledDevice

    /** Enroll or upsert an [EnrolledDevice]. */
    public suspend fun enrollDevice(device: EnrolledDevice): EnrolledDevice

    /**
     * Revoke an enrolled device by its deviceId. Returns false if the device is not found or is the
     * current device.
     */
    public suspend fun revokeDevice(deviceId: String): Boolean

    /** Update the display name of a device. */
    public suspend fun updateDeviceName(deviceId: String, name: String)

    /** Retrieve the current device's display name. */
    public suspend fun getCurrentDeviceName(): String

    /** Update the current device's display name. */
    public suspend fun updateCurrentDeviceName(name: String)

    /** Causally merge a remote [LWWMap] CRDT state into this store and persist atomically. */
    public suspend fun merge(remote: LWWMap<String, EnrolledDevice>)
}

public fun DeviceRegistryStore(
    store: DurableStore,
    identityStore: IdentityStore,
    revocationList: RevocationList? = null,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
): DeviceRegistryStore = LavaDeviceRegistryStore(store, identityStore, revocationList, dispatcher)

public fun DeviceRegistryStore(
    store: DurableStore,
    revocationList: RevocationList? = null,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
): DeviceRegistryStore = LavaDeviceRegistryStore(store, revocationList, dispatcher)

public fun DeviceRegistryStore(
    store: DurableStore,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
): DeviceRegistryStore = LavaDeviceRegistryStore(store, dispatcher)

@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<DeviceRegistryStore>())
@Inject
public class LavaDeviceRegistryStore(
    private val store: DurableStore,
    private val identityStore: IdentityStore,
    private val revocationList: RevocationList? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    lifecycle: CoreLifecycle = CoreLifecycle(),
) : DeviceRegistryStore, AutoCloseable {

    public constructor(
        store: DurableStore,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = store,
        identityStore = LavaIdentityStore(store, dispatcher),
        revocationList = null,
        dispatcher = dispatcher,
    )

    public constructor(
        store: DurableStore,
        identityStore: IdentityStore,
        revocationList: RevocationList?,
    ) : this(
        store = store,
        identityStore = identityStore,
        revocationList = revocationList,
        dispatcher = Dispatchers.Default,
    )

    public constructor(
        store: DurableStore,
        identityStore: IdentityStore,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = store,
        identityStore = identityStore,
        revocationList = null,
        dispatcher = dispatcher,
    )

    public constructor(
        store: DurableStore,
        revocationList: RevocationList?,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = store,
        identityStore = LavaIdentityStore(store, dispatcher),
        revocationList = revocationList,
        dispatcher = dispatcher,
    )

    private val scopeJob = SupervisorJob()
    private val scope = CoroutineScope(scopeJob + dispatcher)
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private var lamportClock = 0L

    private val _devices = MutableStateFlow<LWWMap<String, EnrolledDevice>>(LWWMap.empty())
    override val devices: StateFlow<LWWMap<String, EnrolledDevice>> = _devices.asStateFlow()

    private val _enrolledDevices = MutableStateFlow<List<EnrolledDeviceState>>(emptyList())
    override val enrolledDevices: StateFlow<List<EnrolledDeviceState>> =
        _enrolledDevices.asStateFlow()

    private var devicesLoaded = false

    init {
        lifecycle.registerCloseable { closeSuspending() }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            runSuspendCatching {
                if (identityStore.hasPersistedIdentity()) {
                    mutex.withLock {
                        ensureDevicesLoadedLocked()
                    }
                }
            }
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            runSuspendCatching {
                identityStore.identityState.collect { identity ->
                    if (identity != null) {
                        mutex.withLock {
                            ensureDevicesLoadedLocked()
                        }
                    }
                }
            }
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            runSuspendCatching {
                identityStore.personaGraph.collect { graph ->
                    if (graph != null) {
                        mutex.withLock {
                            if (devicesLoaded) {
                                val localDeviceId = resolveLocalDeviceId()
                                updateEnrolledDevicesState(localDeviceId, _devices.value)
                            } else if (identityStore.hasPersistedIdentity()) {
                                ensureDevicesLoadedLocked()
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun resolveLocalDeviceId(): String {
        return identityStore.getOrCreateIdentity().deviceDidKey
            ?: identityStore.getDeviceIdentity().didKey.value
    }

    private suspend fun ensureDevicesLoadedLocked() {
        if (!devicesLoaded) {
            loadDevicesLocked()
        }
    }

    private object DevicesKey :
        TypedStoreKey<LWWMap<String, EnrolledDevice>>(
            "identity/devices.json",
            LWWMap.serializer(String.serializer(), EnrolledDevice.serializer()),
        )

    private object LegacyDevicesKey :
        TypedStoreKey<List<EnrolledDeviceState>>(
            "identity/devices.json",
            ListSerializer(EnrolledDeviceState.serializer()),
        )

    override suspend fun loadDevices(): LWWMap<String, EnrolledDevice> =
        withContext(dispatcher) {
            mutex.withLock {
                loadDevicesLocked()
            }
        }

    private suspend fun loadDevicesLocked(): LWWMap<String, EnrolledDevice> {
        val localDeviceId = resolveLocalDeviceId()
        var map = LWWMap.empty<String, EnrolledDevice>()

        try {
            map = store.read(DevicesKey) ?: LWWMap.empty()
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            try {
                val legacyList = store.read(LegacyDevicesKey).orEmpty()
                for (item in legacyList) {
                    val dev =
                        EnrolledDevice(
                            deviceId = item.deviceId,
                            deviceName = item.deviceName,
                            deviceDidKey = item.deviceDidKey,
                            deviceSigningPublicKeyHex = item.deviceSigningPublicKeyHex,
                            deviceEncryptionPublicKeyHex = item.deviceEncryptionPublicKeyHex,
                            enrolledAt = item.enrolledAt,
                            isRevoked = item.isRevoked,
                            signatureHex = item.signatureHex,
                            sealAnnouncement = item.sealAnnouncement,
                        )
                    val ts = if (item.enrolledAt > 0) item.enrolledAt else 1L
                    lamportClock = maxOf(lamportClock, ts)
                    val patch = map.set(ReplicaId(item.deviceId), ts, item.deviceId, dev)
                    map = map.piece(patch.delta)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                map = LWWMap.empty()
            }
        }

        if (map.entries.isEmpty() || !map.entries.containsKey(localDeviceId)) {
            val sealPubKeyHex =
                identityStore.getOrCreateIdentity().deviceEncryptionPublicKeyHex ?: ""
            val localAnnouncement = runSuspendCatching {
                identityStore.getDeviceSealAnnouncement()
            }
                .getOrNull()
            val initialDevice =
                EnrolledDevice(
                    deviceId = localDeviceId,
                    deviceName = localAnnouncement?.friendlyName ?: "Lava Device",
                    deviceDidKey = localDeviceId,
                    deviceSigningPublicKeyHex = localDeviceId,
                    deviceEncryptionPublicKeyHex = sealPubKeyHex,
                    enrolledAt = Clock.System.now().toEpochMilliseconds(),
                    isRevoked = false,
                    signatureHex = null,
                    sealAnnouncement = localAnnouncement,
                )
            lamportClock++
            val patch =
                map.set(ReplicaId(localDeviceId), lamportClock, localDeviceId, initialDevice)
            map = map.piece(patch.delta)
            saveDevicesInternal(map)
        }

        _devices.value = map
        devicesLoaded = true
        updateEnrolledDevicesState(localDeviceId, map)
        return map
    }

    private suspend fun updateEnrolledDevicesState(
        localDeviceId: String,
        map: LWWMap<String, EnrolledDevice>,
    ) {
        val persona =
            if (identityStore.hasPersistedIdentity()) identityStore.getActivePersonaOrNull()
            else null
        val graph =
            persona?.let { identityStore.getPersonaStore().graph(it.id) }
                ?: identityStore.personaGraph.value
        val validDidKeys = graph?.validKeys?.keys?.mapTo(mutableSetOf()) { it.value }
        val personaTrackedKeys = collectTrackedKeys(graph)
        val storedAnnouncements = runSuspendCatching {
            identityStore.getDeviceSealAnnouncements()
        }
            .getOrNull()
            .orEmpty()
        val personaKeyId = persona?.key?.id?.value

        val list =
            map.entries.values
                .map { dev ->
                    projectEnrolledDeviceState(
                        dev = dev,
                        localDeviceId = localDeviceId,
                        personaKeyId = personaKeyId,
                        validDidKeys = validDidKeys,
                        personaTrackedKeys = personaTrackedKeys,
                        storedAnnouncements = storedAnnouncements,
                    )
                }
                .sortedWith(
                    compareByDescending<EnrolledDeviceState> { it.isCurrentDevice }
                        .thenBy { it.enrolledAt },
                )
        _enrolledDevices.value = list
    }

    private fun collectTrackedKeys(graph: us.tractat.kuilt.identity.PersonaGraph?): Set<String> =
        graph
            ?.statements
            ?.mapNotNull { stmt ->
                when (stmt) {
                    is us.tractat.kuilt.identity.Inception -> stmt.firstKey.value
                    is us.tractat.kuilt.identity.Endorsement -> stmt.key.value
                    is us.tractat.kuilt.identity.Revocation -> stmt.key.value
                    else -> null
                }
            }
            ?.toSet()
            .orEmpty()

    private fun projectEnrolledDeviceState(
        dev: EnrolledDevice,
        localDeviceId: String,
        personaKeyId: String?,
        validDidKeys: Set<String>?,
        personaTrackedKeys: Set<String>,
        storedAnnouncements: Map<String, DeviceSealAnnouncement>,
    ): EnrolledDeviceState {
        val isCurrent =
            dev.deviceId == localDeviceId ||
                (personaKeyId != null && dev.deviceDidKey == personaKeyId)
        val isRevoked = resolveRevocationStatus(dev, isCurrent, validDidKeys, personaTrackedKeys)
        val announcement = dev.sealAnnouncement ?: storedAnnouncements[dev.deviceDidKey]
        return EnrolledDeviceState(
            deviceId = dev.deviceId,
            deviceName = dev.deviceName,
            deviceDidKey = dev.deviceDidKey,
            deviceSigningPublicKeyHex = dev.deviceSigningPublicKeyHex,
            deviceEncryptionPublicKeyHex = dev.deviceEncryptionPublicKeyHex,
            enrolledAt = dev.enrolledAt,
            isRevoked = isRevoked,
            isCurrentDevice = isCurrent,
            signatureHex = dev.signatureHex,
            sealAnnouncement = announcement,
        )
    }

    private fun resolveRevocationStatus(
        dev: EnrolledDevice,
        isCurrent: Boolean,
        validDidKeys: Set<String>?,
        personaTrackedKeys: Set<String>,
    ): Boolean {
        if (isCurrent) return false
        if (validDidKeys == null) return dev.isRevoked
        val keyValue = dev.deviceDidKey.ifBlank { dev.deviceId }
        return if (keyValue in personaTrackedKeys) {
            keyValue !in validDidKeys
        } else {
            dev.isRevoked
        }
    }

    private suspend fun saveDevicesInternal(map: LWWMap<String, EnrolledDevice>) {
        store.write(DevicesKey, map)
    }

    override suspend fun enrollDevice(
        deviceName: String,
        signingPubKeyHex: String,
        encryptionPubKeyHex: String,
        signatureHex: String?,
    ): EnrolledDevice =
        withContext(dispatcher) {
            val deviceId = signingPubKeyHex
            val device =
                EnrolledDevice(
                    deviceId = deviceId,
                    deviceName = deviceName,
                    deviceDidKey = signingPubKeyHex,
                    deviceSigningPublicKeyHex = signingPubKeyHex,
                    deviceEncryptionPublicKeyHex = encryptionPubKeyHex,
                    enrolledAt = Clock.System.now().toEpochMilliseconds(),
                    isRevoked = false,
                    signatureHex = signatureHex,
                )
            enrollDevice(device)
        }

    override suspend fun enrollDevice(device: EnrolledDevice): EnrolledDevice =
        withContext(dispatcher) {
            mutex.withLock {
                ensureDevicesLoadedLocked()
                val localDeviceId = resolveLocalDeviceId()
                lamportClock++
                val patch =
                    _devices.value.set(
                        ReplicaId(localDeviceId),
                        lamportClock,
                        device.deviceId,
                        device,
                    )
                val updated = _devices.value.piece(patch.delta)
                _devices.value = updated
                updateEnrolledDevicesState(localDeviceId, updated)
                saveDevicesInternal(updated)
                device
            }
        }

    override suspend fun revokeDevice(deviceId: String): Boolean =
        withContext(dispatcher) {
            mutex.withLock {
                ensureDevicesLoadedLocked()
                val localDeviceId = resolveLocalDeviceId()
                val localPersonaKey =
                    if (identityStore.hasPersistedIdentity()) {
                        runSuspendCatching {
                            identityStore.getActivePersonaOrNull()?.key?.id?.value
                        }
                            .getOrNull()
                    } else {
                        null
                    }
                if (
                    deviceId == localDeviceId ||
                        (localPersonaKey != null && deviceId == localPersonaKey)
                ) {
                    return@withLock false
                }
                val existing =
                    _devices.value.get(deviceId)
                        ?: _devices.value.entries.values.firstOrNull {
                            it.deviceDidKey == deviceId
                        }
                        ?: return@withLock false
                val targetKey = existing.deviceId
                if (
                    targetKey == localDeviceId ||
                        (localPersonaKey != null && existing.deviceDidKey == localPersonaKey)
                ) {
                    return@withLock false
                }

                val updatedDevice = existing.copy(isRevoked = true)
                lamportClock++
                val patch =
                    _devices.value.set(
                        ReplicaId(localDeviceId),
                        lamportClock,
                        targetKey,
                        updatedDevice,
                    )
                val updated = _devices.value.piece(patch.delta)
                _devices.value = updated
                saveDevicesInternal(updated)
                val revokedInPersona =
                    identityStore.revokeDevice(existing.deviceDidKey.ifBlank { targetKey })
                updateEnrolledDevicesState(localDeviceId, updated)
                revokedInPersona || updatedDevice.isRevoked
            }
        }

    override suspend fun updateDeviceName(deviceId: String, name: String): Unit =
        withContext(dispatcher) {
            mutex.withLock {
                ensureDevicesLoadedLocked()
                val localDeviceId = resolveLocalDeviceId()
                val existing = _devices.value.get(deviceId) ?: return@withLock
                val renamed = existing.copy(deviceName = name)
                lamportClock++
                val patch =
                    _devices.value.set(
                        ReplicaId(localDeviceId),
                        lamportClock,
                        deviceId,
                        renamed,
                    )
                val updated = _devices.value.piece(patch.delta)
                _devices.value = updated
                updateEnrolledDevicesState(localDeviceId, updated)
                saveDevicesInternal(updated)
            }
        }

    override suspend fun getCurrentDeviceName(): String =
        withContext(dispatcher) {
            mutex.withLock {
                ensureDevicesLoadedLocked()
                val localDeviceId = resolveLocalDeviceId()
                _devices.value.get(localDeviceId)?.deviceName ?: "Current Device"
            }
        }

    override suspend fun updateCurrentDeviceName(name: String): Unit =
        withContext(dispatcher) {
            val localDeviceId = resolveLocalDeviceId()
            updateDeviceName(localDeviceId, name)
            if (identityStore.hasPersistedIdentity()) {
                identityStore.updateDeviceSealAnnouncement(name)
            }
        }

    override suspend fun merge(remote: LWWMap<String, EnrolledDevice>): Unit =
        withContext(dispatcher) {
            mutex.withLock {
                ensureDevicesLoadedLocked()
                val localDeviceId = resolveLocalDeviceId()
                val merged = _devices.value.piece(remote)
                _devices.value = merged
                for (dev in _devices.value.entries.values) {
                    val ann = dev.sealAnnouncement ?: continue
                    val persona = identityStore.getActivePersonaOrNull()
                    val graph = persona?.let { identityStore.getPersonaStore().graph(it.id) }
                    if (graph != null && ann.verify(graph = graph)) {
                        identityStore.recordDeviceSealAnnouncement(ann)
                    }
                }
                updateEnrolledDevicesState(localDeviceId, merged)
                saveDevicesInternal(merged)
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
}
