package io.github.ptitjes.lava.core.sync

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.document.Document
import io.github.ptitjes.lava.core.document.DocumentCrdt
import io.github.ptitjes.lava.core.document.DocumentLease
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.document.text.MdLdRichText
import io.github.ptitjes.lava.core.document.text.MdRichText
import io.github.ptitjes.lava.core.document.text.RichTextCrdt
import io.github.ptitjes.lava.core.document.text.Text
import io.github.ptitjes.lava.core.document.text.TextCrdt
import io.github.ptitjes.lava.core.document.text.md.MdBlock
import io.github.ptitjes.lava.core.document.text.md.MdSpan
import io.github.ptitjes.lava.core.document.text.mdld.MdLdBlock
import io.github.ptitjes.lava.core.document.text.mdld.MdLdSpan
import io.github.ptitjes.lava.core.net.NetworkRoomManager
import io.github.ptitjes.lava.core.presence.PresenceService
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.util.runSuspendCatching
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
import kotlinx.serialization.KSerializer
import kotlinx.serialization.cbor.Cbor
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.crdt.EphemeralMap
import us.tractat.kuilt.crdt.EphemeralMapTracker
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.quilter.Quilter
import us.tractat.kuilt.quilter.QuilterConfig
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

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
                setupDocQuilter(
                    doc = docLease.document as MdLdRichText,
                    emptyState = RichTextCrdt.empty(),
                    serializer =
                        RichTextCrdt.serializer(MdLdBlock.serializer(), MdLdSpan.serializer()),
                    seam = seam,
                    qConfig = qConfig,
                )
            }
            DocTypeIds.MARKDOWN -> {
                setupDocQuilter(
                    doc = docLease.document as MdRichText,
                    emptyState = RichTextCrdt.empty(),
                    serializer = RichTextCrdt.serializer(MdBlock.serializer(), MdSpan.serializer()),
                    seam = seam,
                    qConfig = qConfig,
                )
            }
            else -> {
                setupDocQuilter(
                    doc = docLease.document as Text,
                    emptyState = TextCrdt.empty(),
                    serializer = TextCrdt.serializer(),
                    seam = seam,
                    qConfig = qConfig,
                )
            }
        }
    }

    private fun <S : DocumentCrdt<S>> setupDocQuilter(
        doc: Document<S, *, *>,
        emptyState: S,
        serializer: KSerializer<S>,
        seam: Seam,
        qConfig: QuilterConfig,
    ) {
        val q =
            Quilter(
                seam = seam,
                initial = emptyState,
                valueSerializer = serializer,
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

        val current = doc.currentState
        if (current != emptyState) {
            scope.launch {
                runSuspendCatching {
                    q.apply(Patch(current))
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
