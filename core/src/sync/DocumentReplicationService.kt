package io.github.ptitjes.lava.core.sync

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.crdt.Document
import io.github.ptitjes.lava.core.crdt.RichTextCrdt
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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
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
import us.tractat.kuilt.core.MuxSeam
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.crdt.EphemeralMap
import us.tractat.kuilt.crdt.EphemeralMapTracker
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.quilter.Quilter
import us.tractat.kuilt.quilter.QuilterConfig
import kotlin.time.Duration.Companion.milliseconds

/**
 * Replicates a document and its live presence over the Document Channel (`lava:doc:<docId>`) [MuxSeam]:
 * - Acquires a reference-counted lease from [DocumentStore] and binds [Quilter] to Content Sub-Seam (tag 0x00).
 * - Binds [PresenceService] via an [EphemeralMapTracker] to Presence Sub-Seam (tag 0x01).
 */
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
    private var presenceTracker: EphemeralMapTracker<PeerPresence>? = null
    private var presenceJob: Job? = null

    public companion object {
        public const val TAG_CONTENT: Byte = 0x00
        public const val TAG_PRESENCE: Byte = 0x01
    }

    public suspend fun start(): Unit = withContext(dispatcher) {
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
        val qConfig = QuilterConfig(
            antiEntropyInterval = 50.milliseconds,
            resendRetryInterval = 50.milliseconds,
        )
        when (docLease.docTypeId) {
            DocTypeIds.MARKDOWN_LD -> {
                val doc = docLease.document as MdldRichText
                val q = Quilter(
                    seam = seam,
                    initial = doc.currentState,
                    valueSerializer = RichTextCrdt.serializer(MdldBlock.serializer(), MdldSpan.serializer()),
                    scope = scope,
                    config = qConfig,
                )
                quilter = q

                scope.launch {
                    q.state.collect { remoteState ->
                        doc.piece(remoteState)
                    }
                }
                scope.launch {
                    doc.patches.collect { patch ->
                        q.apply(patch)
                    }
                }
            }
            DocTypeIds.MARKDOWN -> {
                val doc = docLease.document as MdRichText
                val q = Quilter(
                    seam = seam,
                    initial = doc.currentState,
                    valueSerializer = RichTextCrdt.serializer(MdBlock.serializer(), MdSpan.serializer()),
                    scope = scope,
                    config = qConfig,
                )
                quilter = q

                scope.launch {
                    q.state.collect { remoteState ->
                        doc.piece(remoteState)
                    }
                }
                scope.launch {
                    doc.patches.collect { patch ->
                        q.apply(patch)
                    }
                }
            }
            else -> {
                val doc = docLease.document as io.github.ptitjes.lava.core.crdt.Text
                val q = Quilter(
                    seam = seam,
                    initial = doc.currentState,
                    valueSerializer = io.github.ptitjes.lava.core.crdt.TextCrdt.serializer(),
                    scope = scope,
                    config = qConfig,
                )
                quilter = q

                scope.launch {
                    q.state.collect { remoteState ->
                        doc.piece(remoteState)
                    }
                }
                scope.launch {
                    doc.patches.collect { patch ->
                        q.apply(patch)
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun setupPresenceReplication(seam: Seam) {
        val serializer = EphemeralMap.serializer(PeerPresence.serializer())
        val localReplica = ReplicaId(presenceService.localPeerId)
        val tracker = EphemeralMapTracker<PeerPresence>(ttlMs = PresenceChannel.DEFAULT_TTL_MS)
        presenceTracker = tracker
        var localClock = 0L

        presenceJob = scope.launch {
            launch {
                seam.incoming.collect { swatch ->
                    runSuspendCatching {
                        val update = Cbor.decodeFromByteArray(serializer, swatch.toByteArray())
                        tracker.received(update)
                        for ((replica, presence) in tracker.live()) {
                            if (replica != localReplica) {
                                presenceService.updateRemotePresence(docId, presence)
                            }
                        }
                    }
                }
            }

            launch {
                presenceService.observePresence(docId).collect { presenceMap ->
                    val myPresence = presenceMap[presenceService.localPeerId]
                    if (myPresence != null) {
                        localClock++
                        val update = EphemeralMap.empty<PeerPresence>().put(localReplica, myPresence, localClock)
                        tracker.received(update)
                        val payload = Cbor.encodeToByteArray(serializer, update)
                        runSuspendCatching {
                            seam.broadcast(payload)
                        }
                    }
                }
            }
        }
    }

    override fun close() {
        scope.cancel()
        quilter?.close()
        quilter = null
        lease?.release()
        lease = null
        presenceJob = null
        presenceTracker = null
        presenceSubSeam = null
        isStarted = false
    }
}
