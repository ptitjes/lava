package io.github.ptitjes.lava.core.sync

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.net.NetworkRoomManager
import io.github.ptitjes.lava.core.repository.toRootId
import io.github.ptitjes.lava.core.tree.LavaNodeKind
import io.github.ptitjes.lava.core.tree.LavaNodeMetadata
import io.github.ptitjes.lava.core.tree.TreeState
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import us.tractat.kuilt.core.MuxSeam
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.quilter.Quilter
import us.tractat.kuilt.quilter.QuilterConfig

/**
 * Replicates a Root's [TreeState] over tag 0x00 of the Root Channel (`lava:root:<rootId>`)
 * [MuxSeam].
 */
@SingleIn(AppScope::class)
@Inject
public class TreeReplicationService(
    public val rootId: String,
    private val networkRoomManager: NetworkRoomManager,
    private val treeStore: TreeStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutex = Mutex()
    private var isStarted = false

    private var treeQuilter: Quilter<TreeState<LavaNodeKind, LavaNodeMetadata>>? = null
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer =
        TreeState.serializer(LavaNodeKind.serializer(), LavaNodeMetadata.serializer())

    public companion object {
        public const val TAG_TREE: Byte = 0x00
    }

    public suspend fun start(): Unit =
        withContext(dispatcher) {
            mutex.withLock {
                if (isStarted) return@withLock
                isStarted = true

                val channelId = NetworkRoomManager.rootChannelId(rootId)
                val muxSeam = networkRoomManager.getOrCreateMuxSeam(channelId)
                val subSeam = muxSeam.channel(TAG_TREE)

                setupTreeQuilter(subSeam)
            }
        }

    private suspend fun setupTreeQuilter(seam: Seam) {
        val initialBytes = treeStore.encodeTreeState(rootId.toRootId())
        val initialTree =
            if (initialBytes != null) {
                runCatching {
                        json.decodeFromString(serializer, initialBytes.decodeToString())
                    }
                    .getOrDefault(TreeState())
            } else {
                TreeState()
            }

        val qConfig =
            QuilterConfig(
                antiEntropyInterval = 50.milliseconds,
                resendRetryInterval = 50.milliseconds,
            )
        val quilter =
            Quilter(
                seam = seam,
                initial = initialTree,
                valueSerializer = serializer,
                scope = scope,
                config = qConfig,
            )
        treeQuilter = quilter

        var isApplyingRemote = false
        scope.launch {
            quilter.state.collect { remoteState ->
                if (!isApplyingRemote) {
                    isApplyingRemote = true
                    try {
                        val bytes = json.encodeToString(serializer, remoteState).encodeToByteArray()
                        treeStore.mergeRemoteTreeState(rootId.toRootId(), bytes)
                    } finally {
                        isApplyingRemote = false
                    }
                }
            }
        }

        scope.launch {
            treeStore.treeEvents.collectLatest { event ->
                if (!isApplyingRemote && event.rootId.value == rootId) {
                    val bytes = treeStore.encodeTreeState(rootId.toRootId())
                    if (bytes != null) {
                        val current = runCatching {
                            json.decodeFromString(serializer, bytes.decodeToString())
                        }
                            .getOrNull()
                        if (current != null && current != quilter.state.value) {
                            runSuspendCatching {
                                quilter.apply(Patch(current))
                            }
                        }
                    }
                }
            }
        }
    }

    override fun close() {
        isStarted = false
        val quilter = treeQuilter
        treeQuilter = null
        scope.coroutineContext[Job]?.invokeOnCompletion {
            quilter?.close()
        }
        scope.cancel()
    }
}
