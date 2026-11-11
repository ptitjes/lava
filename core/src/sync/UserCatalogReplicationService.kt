package io.github.ptitjes.lava.core.sync

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.identity.ContactCard
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.DeviceRegistryStore
import io.github.ptitjes.lava.core.identity.EnrolledDevice
import io.github.ptitjes.lava.core.net.NetworkRoomManager
import io.github.ptitjes.lava.core.tree.RootManifest
import io.github.ptitjes.lava.core.tree.TreeStore
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.serializer
import us.tractat.kuilt.core.MuxSeam
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.quilter.Quilter
import us.tractat.kuilt.quilter.QuilterConfig

/**
 * Replicates the Personal Root Catalog (tag 0x00), Device Registry (tag 0x01), and Peer Keyring
 * (tag 0x02) over the User Channel (`lava:user:<userId>`) [MuxSeam].
 *
 * Automatically binds [Quilter] instances without any polling broadcast loop.
 */
@SingleIn(AppScope::class)
@Inject
public class UserCatalogReplicationService(
    public val userId: String,
    private val networkRoomManager: NetworkRoomManager,
    private val treeStore: TreeStore,
    private val deviceRegistryStore: DeviceRegistryStore,
    private val contactStore: ContactStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutex = Mutex()
    private var isStarted = false

    private var catalogQuilter: Quilter<LWWMap<String, RootManifest>>? = null
    private var deviceQuilter: Quilter<LWWMap<String, EnrolledDevice>>? = null
    private var contactQuilter: Quilter<LWWMap<String, ContactCard>>? = null

    public companion object {
        public const val TAG_ROOT_CATALOG: Byte = 0x00
        public const val TAG_DEVICE_REGISTRY: Byte = 0x01
        public const val TAG_PEER_KEYRING: Byte = 0x02
    }

    public suspend fun start(): Unit =
        withContext(dispatcher) {
            mutex.withLock {
                if (isStarted) return@withLock
                isStarted = true

                val channelId = NetworkRoomManager.userChannelId(userId)
                val muxSeam = networkRoomManager.getOrCreateMuxSeam(channelId)

                val catalogSubSeam = muxSeam.channel(TAG_ROOT_CATALOG)
                val deviceSubSeam = muxSeam.channel(TAG_DEVICE_REGISTRY)
                val contactSubSeam = muxSeam.channel(TAG_PEER_KEYRING)

                setupCatalogQuilter(catalogSubSeam)
                setupDeviceQuilter(deviceSubSeam)
                setupContactQuilter(contactSubSeam)
            }
        }

    private suspend fun setupCatalogQuilter(seam: Seam) {
        val qConfig =
            QuilterConfig(
                antiEntropyInterval = 50.milliseconds,
                resendRetryInterval = 50.milliseconds,
            )
        val serializer = LWWMap.serializer(String.serializer(), RootManifest.serializer())
        val initialCatalog = treeStore.getRootCatalog()
        val quilter =
            Quilter(
                seam = seam,
                initial = initialCatalog,
                valueSerializer = serializer,
                scope = scope,
                config = qConfig,
            )
        catalogQuilter = quilter

        scope.launch {
            quilter.state.collect { remoteCatalog ->
                treeStore.mergeRootCatalog(remoteCatalog)
            }
        }

        scope.launch {
            treeStore.roots.collectLatest { _ ->
                val current = treeStore.getRootCatalog()
                if (current != quilter.state.value) {
                    val _ = runCatching { quilter.apply(Patch(current)) }
                }
            }
        }
    }

    private fun setupDeviceQuilter(seam: Seam) {
        val qConfig =
            QuilterConfig(
                antiEntropyInterval = 50.milliseconds,
                resendRetryInterval = 50.milliseconds,
            )
        val serializer = LWWMap.serializer(String.serializer(), EnrolledDevice.serializer())
        val initialDevices = deviceRegistryStore.devices.value
        val quilter =
            Quilter(
                seam = seam,
                initial = initialDevices,
                valueSerializer = serializer,
                scope = scope,
                config = qConfig,
            )
        deviceQuilter = quilter

        scope.launch {
            quilter.state.collect { remoteDevices ->
                deviceRegistryStore.merge(remoteDevices)
            }
        }

        scope.launch {
            deviceRegistryStore.devices.collectLatest { current ->
                if (current != quilter.state.value) {
                    val _ = runCatching { quilter.apply(Patch(current)) }
                }
            }
        }
    }

    private fun setupContactQuilter(seam: Seam) {
        val qConfig =
            QuilterConfig(
                antiEntropyInterval = 50.milliseconds,
                resendRetryInterval = 50.milliseconds,
            )
        val serializer = LWWMap.serializer(String.serializer(), ContactCard.serializer())
        val initialContacts = contactStore.contacts.value
        val quilter =
            Quilter(
                seam = seam,
                initial = initialContacts,
                valueSerializer = serializer,
                scope = scope,
                config = qConfig,
            )
        contactQuilter = quilter

        scope.launch {
            quilter.state.collect { remoteContacts ->
                contactStore.merge(remoteContacts)
            }
        }

        scope.launch {
            contactStore.contacts.collectLatest { current ->
                if (current != quilter.state.value) {
                    val _ = runCatching { quilter.apply(Patch(current)) }
                }
            }
        }
    }

    override fun close() {
        scope.cancel()
        catalogQuilter?.close()
        deviceQuilter?.close()
        contactQuilter?.close()
        catalogQuilter = null
        deviceQuilter = null
        contactQuilter = null
        isStarted = false
    }
}
