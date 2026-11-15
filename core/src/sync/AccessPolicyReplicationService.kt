package io.github.ptitjes.lava.core.sync

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.access.AccessPolicyStore
import io.github.ptitjes.lava.core.access.EncryptedKeyBox
import io.github.ptitjes.lava.core.access.KeyManagementService
import io.github.ptitjes.lava.core.access.RootAccessPolicy
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.net.NetworkRoomManager
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import us.tractat.kuilt.core.MuxSeam
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.quilter.CutFrontier
import us.tractat.kuilt.quilter.Quilter
import us.tractat.kuilt.quilter.QuilterConfig

/**
 * Replicates a Shared Root's [RootAccessPolicy] over tag 0x01 of the Root Channel
 * (`lava:root:<rootId>`) [MuxSeam], and automatically unseals new [EncryptedKeyBox] epochs via
 * [KeyManagementService] when remote policy updates arrive.
 */
@SingleIn(AppScope::class)
@Inject
public class AccessPolicyReplicationService(
    public val rootId: RootId,
    private val networkRoomManager: NetworkRoomManager,
    private val accessPolicyStore: AccessPolicyStore,
    private val keyManagementService: KeyManagementService,
    private val identityStore: IdentityStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutex = Mutex()
    private var isStarted = false

    private var policyQuilter: Quilter<RootAccessPolicy>? = null
    private var lastObservedEpoch = 0L

    public val universalAckFlow: Flow<CutFrontier>?
        get() = policyQuilter?.cutFrontier

    public suspend fun broadcastPolicy(policy: RootAccessPolicy) {
        val q = policyQuilter ?: return
        runSuspendCatching {
            q.apply(Patch(policy))
        }
    }

    public companion object {
        public const val TAG_ACCESS_POLICY: Byte = 0x01
    }

    public suspend fun start(): Unit =
        withContext(dispatcher) {
            mutex.withLock {
                if (isStarted) return@withLock
                isStarted = true

                val channelId = NetworkRoomManager.rootChannelId(rootId)
                val muxSeam = networkRoomManager.getOrCreateMuxSeam(channelId)
                val subSeam = muxSeam.channel(TAG_ACCESS_POLICY)

                setupPolicyQuilter(subSeam)
            }
        }

    private suspend fun setupPolicyQuilter(seam: Seam) {
        val initialPolicy =
            accessPolicyStore.getAccessPolicy(rootId)
                ?: RootAccessPolicy.create(
                    replicaId = ReplicaId("local"),
                    rootId = rootId,
                    ownerId = identityStore.getLocalDeviceKeyPair().signingPublicKeyBytes,
                )

        lastObservedEpoch = initialPolicy.activeEpoch

        val qConfig =
            QuilterConfig(
                antiEntropyInterval = 50.milliseconds,
                resendRetryInterval = 50.milliseconds,
            )
        val quilter =
            Quilter(
                seam = seam,
                initial = initialPolicy,
                valueSerializer = RootAccessPolicySerializer,
                scope = scope,
                config = qConfig,
            )
        policyQuilter = quilter

        scope.launch {
            quilter.state.collect { remotePolicy ->
                val bytes = RootAccessPolicy.serialize(remotePolicy)
                accessPolicyStore.mergeRemotePolicy(rootId, bytes)
                maybeUnsealNewEpoch(remotePolicy)
            }
        }

        scope.launch {
            accessPolicyStore.accessPolicyEvents.collectLatest { event ->
                if (event.rootId == rootId) {
                    val currentPolicy = accessPolicyStore.getAccessPolicy(rootId)
                    if (currentPolicy != null && currentPolicy != quilter.state.value) {
                        runSuspendCatching {
                            quilter.apply(Patch(currentPolicy))
                        }
                    }
                }
            }
        }
    }

    private suspend fun maybeUnsealNewEpoch(policy: RootAccessPolicy) {
        val myPubKeyHex =
            runCatching {
                identityStore.getLocalDeviceKeyPair().encryptionPublicKeyBytes.joinToString("") {
                    byte ->
                    val hexChars = "0123456789abcdef"
                    hexChars[(byte.toInt() ushr 4) and 0xF].toString() +
                        hexChars[byte.toInt() and 0xF].toString()
                }
            }
                .getOrNull() ?: return

        val myKeyBox = policy.keyDistribution[myPubKeyHex] ?: return
        if (
            myKeyBox.epoch > lastObservedEpoch ||
                keyManagementService.getRootContentKey(rootId, myKeyBox.epoch) == null
        ) {
            val unsealedKey = keyManagementService.unsealKeyBox(myKeyBox)
            if (unsealedKey != null) {
                keyManagementService.storeRootContentKey(rootId, myKeyBox.epoch, unsealedKey)
                lastObservedEpoch = myKeyBox.epoch
            }
        }
    }

    override fun close() {
        isStarted = false
        val quilter = policyQuilter
        policyQuilter = null
        scope.coroutineContext[Job]?.invokeOnCompletion {
            quilter?.close()
        }
        scope.cancel()
    }
}

private object RootAccessPolicySerializer : kotlinx.serialization.KSerializer<RootAccessPolicy> {
    override val descriptor =
        kotlinx.serialization.descriptors.PrimitiveSerialDescriptor(
            "RootAccessPolicy",
            kotlinx.serialization.descriptors.PrimitiveKind.STRING,
        )

    override fun serialize(
        encoder: kotlinx.serialization.encoding.Encoder,
        value: RootAccessPolicy,
    ) {
        val bytes = RootAccessPolicy.serialize(value)
        encoder.encodeString(bytes.decodeToString())
    }

    override fun deserialize(decoder: kotlinx.serialization.encoding.Decoder): RootAccessPolicy {
        val json = decoder.decodeString()
        return RootAccessPolicy.deserialize(json.encodeToByteArray())
    }
}
