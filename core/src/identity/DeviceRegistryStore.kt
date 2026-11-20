package io.github.ptitjes.lava.core.identity

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.di.CoreScope
import io.github.ptitjes.lava.core.repository.EnrolledDeviceState
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.StoreKey
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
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

/** Representation of an enrolled physical device in the [DeviceRegistryStore]. */
@Serializable
public data class EnrolledDevice(
    val deviceId: String,
    val deviceName: String,
    val deviceSigningPublicKeyHex: String,
    val deviceEncryptionPublicKeyHex: String,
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

@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<DeviceRegistryStore>())
@Inject
public class LavaDeviceRegistryStore(
    private val store: DurableStore,
    private val identityStore: IdentityStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : DeviceRegistryStore, AutoCloseable {

    public constructor(
        store: DurableStore,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = store,
        identityStore = LavaIdentityStore(store, dispatcher),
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

    init {
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            runSuspendCatching {
                ensureDevicesLoaded()
            }
        }
    }

    private suspend fun resolveLocalDeviceId(): String {
        cachedLocalDeviceId?.let {
            return it
        }
        val keyPair = identityStore.getLocalDeviceKeyPair()
        val id = keyPair.signingPublicKeyBytes.toHexString().take(16)
        cachedLocalDeviceId = id
        return id
    }

    private suspend fun ensureDevicesLoaded() {
        if (!devicesLoaded) {
            loadDevices()
        }
    }

    override suspend fun loadDevices(): LWWMap<String, EnrolledDevice> = mutex.withLock {
        withContext(dispatcher) {
            val localDeviceId = resolveLocalDeviceId()
            val bytes = store.read(StoreKey("identity/devices.json"))
            var map = LWWMap.empty<String, EnrolledDevice>()

            if (bytes != null) {
                val text = bytes.decodeToString()
                try {
                    map =
                        json.decodeFromString(
                            LWWMap.serializer(String.serializer(), EnrolledDevice.serializer()),
                            text,
                        )
                } catch (_: Exception) {
                    try {
                        val legacyList =
                            json.decodeFromString(
                                ListSerializer(EnrolledDeviceState.serializer()),
                                text,
                            )
                        for (item in legacyList) {
                            val dev =
                                EnrolledDevice(
                                    deviceId = item.deviceId,
                                    deviceName = item.deviceName,
                                    deviceSigningPublicKeyHex = item.deviceSigningPublicKeyHex,
                                    deviceEncryptionPublicKeyHex =
                                        item.deviceEncryptionPublicKeyHex,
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
            }

            if (map.entries.isEmpty() || !map.entries.containsKey(localDeviceId)) {
                val keyPair = identityStore.getLocalDeviceKeyPair()
                val initialDevice =
                    EnrolledDevice(
                        deviceId = localDeviceId,
                        deviceName = "Primary Workstation",
                        deviceSigningPublicKeyHex = keyPair.signingPublicKeyBytes.toHexString(),
                        deviceEncryptionPublicKeyHex =
                            keyPair.encryptionPublicKeyBytes.toHexString(),
                        enrolledAt = Clock.System.now().toEpochMilliseconds(),
                        isRevoked = false,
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
            map
        }
    }

    private fun updateEnrolledDevicesState(
        localDeviceId: String,
        map: LWWMap<String, EnrolledDevice>,
    ) {
        val list =
            map.entries.values
                .map { dev ->
                    EnrolledDeviceState(
                        deviceId = dev.deviceId,
                        deviceName = dev.deviceName,
                        deviceSigningPublicKeyHex = dev.deviceSigningPublicKeyHex,
                        deviceEncryptionPublicKeyHex = dev.deviceEncryptionPublicKeyHex,
                        enrolledAt = dev.enrolledAt,
                        isRevoked = dev.isRevoked,
                        isCurrentDevice = dev.deviceId == localDeviceId,
                        signatureHex = dev.signatureHex,
                    )
                }
                .sortedByDescending { it.isCurrentDevice }
        _enrolledDevices.value = list
    }

    private suspend fun saveDevicesInternal(map: LWWMap<String, EnrolledDevice>) {
        val bytes =
            json
                .encodeToString(
                    LWWMap.serializer(String.serializer(), EnrolledDevice.serializer()),
                    map,
                )
                .encodeToByteArray()
        store.writeAtomically(StoreKey("identity/devices.json"), bytes)
    }

    override suspend fun enrollDevice(
        deviceName: String,
        signingPubKeyHex: String,
        encryptionPubKeyHex: String,
        signatureHex: String?,
    ): EnrolledDevice {
        val deviceId = signingPubKeyHex.take(16)
        val device =
            EnrolledDevice(
                deviceId = deviceId,
                deviceName = deviceName.ifBlank { "Secondary Device" },
                deviceSigningPublicKeyHex = signingPubKeyHex,
                deviceEncryptionPublicKeyHex = encryptionPubKeyHex,
                enrolledAt = Clock.System.now().toEpochMilliseconds(),
                isRevoked = false,
                signatureHex = signatureHex,
            )
        return enrollDevice(device)
    }

    override suspend fun enrollDevice(device: EnrolledDevice): EnrolledDevice = mutex.withLock {
        withContext(dispatcher) {
            ensureDevicesLoaded()
            val localDeviceId = resolveLocalDeviceId()
            lamportClock++
            val patch =
                _devices.value.set(ReplicaId(localDeviceId), lamportClock, device.deviceId, device)
            val updated = _devices.value.piece(patch.delta)
            _devices.value = updated
            updateEnrolledDevicesState(localDeviceId, updated)
            saveDevicesInternal(updated)
            device
        }
    }

    override suspend fun revokeDevice(deviceId: String): Boolean = mutex.withLock {
        withContext(dispatcher) {
            ensureDevicesLoaded()
            val localDeviceId = resolveLocalDeviceId()
            if (deviceId == localDeviceId) return@withContext false

            val current = _devices.value.get(deviceId) ?: return@withContext false
            val revoked = current.copy(isRevoked = true)
            lamportClock++
            val patch =
                _devices.value.set(ReplicaId(localDeviceId), lamportClock, deviceId, revoked)
            val updated = _devices.value.piece(patch.delta)
            _devices.value = updated
            updateEnrolledDevicesState(localDeviceId, updated)
            saveDevicesInternal(updated)
            true
        }
    }

    override suspend fun updateDeviceName(deviceId: String, name: String) = mutex.withLock {
        withContext(dispatcher) {
            ensureDevicesLoaded()
            val localDeviceId = resolveLocalDeviceId()
            val current = _devices.value.get(deviceId) ?: return@withContext
            val cleanName = name.trim().ifBlank { "Lava Device" }
            val renamed = current.copy(deviceName = cleanName)
            lamportClock++
            val patch =
                _devices.value.set(ReplicaId(localDeviceId), lamportClock, deviceId, renamed)
            val updated = _devices.value.piece(patch.delta)
            _devices.value = updated
            updateEnrolledDevicesState(localDeviceId, updated)
            saveDevicesInternal(updated)
        }
    }

    override suspend fun getCurrentDeviceName(): String {
        ensureDevicesLoaded()
        return _enrolledDevices.value
            .firstOrNull { it.isCurrentDevice }
            ?.deviceName
            ?.ifBlank { "Lava Device" } ?: "Lava Device"
    }

    override suspend fun updateCurrentDeviceName(name: String) {
        val localDeviceId = resolveLocalDeviceId()
        updateDeviceName(localDeviceId, name)
    }

    override suspend fun merge(remote: LWWMap<String, EnrolledDevice>): Unit = mutex.withLock {
        withContext(dispatcher) {
            ensureDevicesLoaded()
            val localDeviceId = resolveLocalDeviceId()
            val merged = _devices.value.piece(remote)
            _devices.value = merged
            updateEnrolledDevicesState(localDeviceId, merged)
            saveDevicesInternal(merged)
        }
    }

    override fun close() {
        scope.cancel()
    }

    @OptIn(ExperimentalStdlibApi::class)
    private fun ByteArray.toHexString(): String {
        return joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }
}
