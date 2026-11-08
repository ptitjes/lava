package io.github.ptitjes.lava.core.sync

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.crdt.RichTextCrdt
import io.github.ptitjes.lava.core.crdt.Text
import io.github.ptitjes.lava.core.crdt.TextCrdt
import io.github.ptitjes.lava.core.crdt.markdown.MdBlock
import io.github.ptitjes.lava.core.crdt.markdown.MdRichText
import io.github.ptitjes.lava.core.crdt.markdown.MdSpan
import io.github.ptitjes.lava.core.crdt.mdld.MdldBlock
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichText
import io.github.ptitjes.lava.core.crdt.mdld.MdldSpan
import io.github.ptitjes.lava.core.document.DocumentLease
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.net.NetworkRoomManager
import io.github.ptitjes.lava.core.presence.PresenceService
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.cbor.Cbor
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.crdt.EphemeralMap
import us.tractat.kuilt.crdt.EphemeralMapTracker
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.quilter.Quilter
import us.tractat.kuilt.quilter.QuilterConfig

@OptIn(ExperimentalSerializationApi::class)
@SingleIn(AppScope::class)
@Inject
public class DocumentReplicationService(
    public val docId: String,
    private val networkRoomManager: NetworkRoomManager,
    private val documentStore: DocumentStore,
    private val presenceService: PresenceService,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutex = Mutex()
    private var isStarted = false

    private var lease: DocumentLease? = null
    private var quilter: Quilter<*>? = null
    private var presenceSubSeam: Seam? = null
    private var presenceJob: Job? = null

    public companion object {
        public const val TAG_CONTENT: Byte = 0x00
        public const val TAG_PRESENCE: Byte = 0x01
    }

    public suspend fun start(): Unit =
        withContext(dispatcher) {
            mutex.withLock {
                if (isStarted) return@withLock
                isStarted = true

                val acquiredLease = documentStore.acquireLease(docId)
                lease = acquiredLease

                val channelId = NetworkRoomManager.documentChannelId(docId)
                val muxSeam = networkRoomManager.getOrCreateMuxSeam(channelId)

                val contentSubSeam = muxSeam.channel(TAG_CONTENT)
                val pSubSeam = muxSeam.channel(TAG_PRESENCE)
                presenceSubSeam = pSubSeam

                setupContentReplication(acquiredLease, contentSubSeam)
                setupPresenceReplication(pSubSeam)
            }
        }

    @Suppress("UNCHECKED_CAST")
    private fun setupContentReplication(docLease: DocumentLease, seam: Seam) {
        val qConfig =
            QuilterConfig(
                antiEntropyInterval = 50.milliseconds,
                resendRetryInterval = 50.milliseconds,
            )
        when (docLease.docTypeId) {
            DocTypeIds.MARKDOWN_LD -> {
                val doc = docLease.document as MdldRichText
                val q =
                    Quilter(
                        seam = seam,
                        initial = doc.currentState,
                        valueSerializer =
                            RichTextCrdt.serializer(MdldBlock.serializer(), MdldSpan.serializer()),
                        scope = scope,
                        config = qConfig,
                    )
                quilter = q

                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    q.state.collect { remoteState ->
                        if (doc.currentState != remoteState) {
                            doc.piece(remoteState)
                        }
                    }
                }

                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    doc.patches.collect { patch ->
                        q.apply(patch)
                    }
                }
            }
            DocTypeIds.MARKDOWN -> {
                val doc = docLease.document as MdRichText
                val q =
                    Quilter(
                        seam = seam,
                        initial = doc.currentState,
                        valueSerializer =
                            RichTextCrdt.serializer(MdBlock.serializer(), MdSpan.serializer()),
                        scope = scope,
                        config = qConfig,
                    )
                quilter = q

                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    q.state.collect { remoteState ->
                        if (doc.currentState != remoteState) {
                            doc.piece(remoteState)
                        }
                    }
                }

                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    doc.patches.collect { patch ->
                        q.apply(patch)
                    }
                }
            }
            else -> {
                val doc = docLease.document as Text
                val q =
                    Quilter(
                        seam = seam,
                        initial = doc.currentState,
                        valueSerializer = TextCrdt.serializer(),
                        scope = scope,
                        config = qConfig,
                    )
                quilter = q

                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    q.state.collect { remoteState ->
                        if (doc.currentState != remoteState) {
                            doc.piece(remoteState)
                        }
                    }
                }

                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    doc.patches.collect { patch ->
                        q.apply(patch)
                    }
                }
            }
        }
    }

    private fun setupPresenceReplication(seam: Seam) {
        val serializer = EphemeralMap.serializer(PeerPresence.serializer())
        val localReplica = ReplicaId(presenceService.localPeerId)
        val tracker =
            EphemeralMapTracker<PeerPresence>(
                ttlMs = 30_000L,
                clock = { Clock.System.now().toEpochMilliseconds() },
            )
        var localClock = 0L

        // Receive incoming presence frames from seam
        presenceJob =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                seam.incoming.collect { swatch ->
                    val update = runCatching {
                        Cbor.decodeFromByteArray(serializer, swatch.toByteArray())
                    }
                        .getOrNull()
                    if (update != null) {
                        tracker.received(update)
                        for ((replicaId, peerPresence) in tracker.live()) {
                            if (replicaId.value != presenceService.localPeerId) {
                                presenceService.updateRemotePresence(docId, peerPresence)
                            }
                        }
                    }
                }
            }

        // Broadcast local presence changes over seam
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            presenceService.observePresence(docId).collect { presenceMap ->
                val local = presenceMap[presenceService.localPeerId]
                if (local != null) {
                    localClock++
                    val update =
                        EphemeralMap.empty<PeerPresence>().put(localReplica, local, localClock)
                    tracker.received(update)
                    val bytes = Cbor.encodeToByteArray(serializer, update)
                    runSuspendCatching {
                        seam.broadcast(bytes)
                    }
                }
            }
        }
    }

    override fun close() {
        scope.cancel()
        presenceJob?.cancel()
        presenceJob = null
        presenceSubSeam = null
        quilter?.close()
        quilter = null
        lease?.release()
        lease = null
        isStarted = false
    }
}
