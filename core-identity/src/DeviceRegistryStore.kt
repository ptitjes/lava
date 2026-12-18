@file:Suppress("TooManyFunctions", "LongMethod")

package io.github.ptitjes.lava.core.identity

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.storage.PrefixedDurableStore
import io.github.ptitjes.lava.core.foundation.storage.TypedStoreKey
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.storage.write
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.DidKey
import us.tractat.kuilt.identity.Inception
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.identity.revoke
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

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private var lamportClock = 0L

    private val _devices = MutableStateFlow<LWWMap<String, EnrolledDevice>>(LWWMap.empty())
    override val devices: StateFlow<LWWMap<String, EnrolledDevice>> = _devices.asStateFlow()

    private val _enrolledDevices = MutableStateFlow<List<EnrolledDeviceState>>(emptyList())
    override val enrolledDevices: StateFlow<List<EnrolledDeviceState>> =
        _enrolledDevices.asStateFlow()

    private var devicesLoaded = false
    private var cachedLocalDeviceId: String? = null
    private var localRevocationList: RevocationList? = revocationList

    private suspend fun getOrOpenRevocationList(): RevocationList? {
        if (localRevocationList == null) {
            localRevocationList =
                runSuspendCatching {
                    RevocationList.open(PrefixedDurableStore(store))
                }
                    .getOrNull()
        }
        return localRevocationList
    }

    private suspend fun recordRevocation(device: EnrolledDevice) {
        val revList = getOrOpenRevocationList() ?: return
        val keyStr = device.deviceDidKey.ifBlank { device.deviceId }
        val didKey = runCatching { DidKey.parse(keyStr) }.getOrNull()
        if (didKey != null) {
            val notBefore = maxOf(device.enrolledAt, Clock.System.now().toEpochMilliseconds()) + 1L
            revList.revoke(didKey, notBefore)
        }
    }

    init {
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
    }

    private suspend fun resolveLocalDeviceId(): String {
        val cert = identityStore.getDeviceCertificate()
        val id =
            cert?.deviceDidKey
                ?: identityStore.getOrCreateIdentity().deviceDidKey
                ?: identityStore.getDeviceIdentity().didKey.value
        return id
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
                        )
                    val ts = if (item.enrolledAt > 0) item.enrolledAt else 1L
                    lamportClock = maxOf(lamportClock, ts)
                    val patch = map.set(ReplicaId(item.deviceId), ts, item.deviceId, dev)
                    map = map.piece(patch.delta)
                }
            } catch (_: Exception) {
                map = LWWMap.empty()
            }
        }

        if (map.entries.isEmpty() || !map.entries.containsKey(localDeviceId)) {
            val cert = identityStore.getDeviceCertificate()
            val sealPubKeyHex =
                cert?.deviceSealPublicKeyBytes?.toHexString()
                    ?: identityStore.getOrCreateIdentity().deviceEncryptionPublicKeyHex
                    ?: ""
            val initialDevice =
                EnrolledDevice(
                    deviceId = localDeviceId,
                    deviceName = "Primary Workstation",
                    deviceDidKey = localDeviceId,
                    deviceSigningPublicKeyHex = localDeviceId,
                    deviceEncryptionPublicKeyHex = sealPubKeyHex,
                    enrolledAt = cert?.issuedAt ?: Clock.System.now().toEpochMilliseconds(),
                    isRevoked = false,
                    signatureHex = cert?.signature?.toHexString(),
                )
            lamportClock++
            val patch =
                map.set(ReplicaId(localDeviceId), lamportClock, localDeviceId, initialDevice)
            map = map.piece(patch.delta)
            saveDevicesInternal(map)
        }

        _devices.value = map
        devicesLoaded = true
        for (dev in map.entries.values) {
            if (dev.isRevoked) {
                recordRevocation(dev)
            }
        }
        updateEnrolledDevicesState(localDeviceId, map)
        return map
    }

    private suspend fun updateEnrolledDevicesState(
        localDeviceId: String,
        map: LWWMap<String, EnrolledDevice>,
    ) {
        val persona = identityStore.getActivePersona()
        val graph = persona?.let { identityStore.getPersonaStore().graph(it.id) }
        val validDidKeys = graph?.validKeys

        val graphKeys: Set<DidKey> =
            graph
                ?.statements
                ?.mapNotNull { stmt ->
                    when (stmt) {
                        is Inception -> stmt.firstKey
                        is us.tractat.kuilt.identity.Endorsement -> stmt.key
                        is us.tractat.kuilt.identity.Revocation -> stmt.key
                        else -> null
                    }
                }
                ?.toSet() ?: emptySet()

        val list =
            map.entries.values
                .map { dev ->
                    val isRevoked =
                        if (graph != null && graphKeys.isNotEmpty()) {
                            val parsedKey = runCatching {
                                DidKey.parse(dev.deviceDidKey.ifBlank { dev.deviceId })
                            }
                                .getOrNull()
                            if (parsedKey != null && parsedKey in graphKeys) {
                                !graph.isValid(parsedKey)
                            } else {
                                dev.isRevoked
                            }
                        } else {
                            dev.isRevoked
                        }
                    EnrolledDeviceState(
                        deviceId = dev.deviceId,
                        deviceName = dev.deviceName,
                        deviceDidKey = dev.deviceDidKey,
                        deviceSigningPublicKeyHex = dev.deviceSigningPublicKeyHex,
                        deviceEncryptionPublicKeyHex = dev.deviceEncryptionPublicKeyHex,
                        enrolledAt = dev.enrolledAt,
                        isRevoked = isRevoked,
                        isCurrentDevice = dev.deviceId == localDeviceId,
                        signatureHex = dev.signatureHex,
                    )
                }
                .sortedWith(
                    compareByDescending<EnrolledDeviceState> { it.isCurrentDevice }
                        .thenBy { it.enrolledAt },
                )
        _enrolledDevices.value = list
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
                if (deviceId == localDeviceId) return@withLock false

                val existing = _devices.value.get(deviceId) ?: return@withLock false
                val revoked = existing.copy(isRevoked = true)
                lamportClock++
                val patch =
                    _devices.value.set(
                        ReplicaId(localDeviceId),
                        lamportClock,
                        deviceId,
                        revoked,
                    )
                val updated = _devices.value.piece(patch.delta)
                _devices.value = updated
                updateEnrolledDevicesState(localDeviceId, updated)
                saveDevicesInternal(updated)
                recordRevocation(revoked)
                true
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
        }

    override suspend fun merge(remote: LWWMap<String, EnrolledDevice>): Unit =
        withContext(dispatcher) {
            mutex.withLock {
                ensureDevicesLoadedLocked()
                val localDeviceId = resolveLocalDeviceId()
                val merged = _devices.value.piece(remote)
                _devices.value = merged
                updateEnrolledDevicesState(localDeviceId, merged)
                saveDevicesInternal(merged)
                for (dev in merged.entries.values) {
                    if (dev.isRevoked) {
                        recordRevocation(dev)
                    }
                }
            }
        }

    override fun close() {
        scope.cancel()
    }
}
