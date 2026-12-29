package io.github.ptitjes.lava.core.sync

import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.LavaCbor
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.presence.LocalPresenceEvent
import io.github.ptitjes.lava.core.presence.PresenceService
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.crdt.EphemeralMap
import us.tractat.kuilt.crdt.EphemeralMapTracker
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.session.Member

/** Verified delegation attribution metadata resolved locally for an admitted remote peer. */
internal data class VerifiedDelegationDisplay(
    public val issuerPersonaId: String,
    public val issuerDisplayName: String,
)

/** Tag `0x01` wire frame for room-level ephemeral presence replication. */
@Serializable
internal data class RoomPresenceFrame(
    val docId: DocId,
    val update: EphemeralMap<PeerPresence>,
)

/**
 * Room-level ephemeral presence replicator operating on [us.tractat.kuilt.core.MuxSeam] Tag `0x01`.
 *
 * Replaces per-document [PresenceChannel]s by multiplexing all document presence updates over a
 * single admitted room sub-seam, maintaining per-[DocId] [EphemeralMapTracker]s, per-boot-epoch
 * monotonic clocks, adaptive heartbeats (`100ms` active -> `15s` idle), peer-join resync, and TTL
 * eviction sweeps.
 */
@OptIn(ExperimentalSerializationApi::class)
internal class RoomPresenceReplicator(
    public val localPeerId: ReplicaId,
    private val presenceSeam: Seam,
    private val presenceService: PresenceService,
    scope: CoroutineScope,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    bootEpoch: Long = clock(),
    private val docFilter: suspend (DocId) -> Boolean = { true },
    private val localPersonaId: PersonaId? = null,
    private val memberLookup: (PeerId) -> Member? = { null },
    private val displayNameResolver: suspend (PersonaId) -> String? = { null },
    private val delegationAttributionResolver:
        (suspend (PersonaId) -> VerifiedDelegationDisplay?)? =
        null,
    private val onCollaborationActivity: (() -> Unit)? = null,
) : AutoCloseable {

    private val replicatorJob = SupervisorJob(scope.coroutineContext[Job])
    private val replicatorScope = scope + replicatorJob
    private val mutex = Mutex()

    private val trackers = mutableMapOf<DocId, EphemeralMapTracker<PeerPresence>>()
    private val knownRemotePeers = mutableMapOf<DocId, Set<ReplicaId>>()
    private val memberByReplica = mutableMapOf<ReplicaId, Member>()

    // Per-boot-epoch monotonic clock: shifting bootEpoch ensures a restarted peer's
    // clock strictly dominates any prior leave tombstones from earlier sessions.
    private var localClock: Long = bootEpoch shl 20
    private var lastActivityMs: Long = clock()

    init {
        // Seed any existing local presence
        val initialLocal = presenceService.currentLocalPresence()
        if (initialLocal.isNotEmpty()) {
            replicatorScope.launch(start = CoroutineStart.UNDISPATCHED) {
                for ((docId, presence) in initialLocal) {
                    if (docFilter(docId)) {
                        publishLocalUpdate(docId, presence)
                    }
                }
            }
        }

        // Listen for incoming presence frames on Tag 0x01
        replicatorScope.launch(start = CoroutineStart.UNDISPATCHED) {
            presenceSeam.incoming.collect { swatch ->
                runSuspendCatching {
                    val frame =
                        LavaCbor.decodeFromByteArray(
                            RoomPresenceFrame.serializer(),
                            swatch.toByteArray(),
                        )
                    handleIncomingFrame(swatch.sender, frame)
                }
            }
        }

        // Listen for local presence events from PresenceService
        replicatorScope.launch(start = CoroutineStart.UNDISPATCHED) {
            presenceService.localEvents.collect { event ->
                when (event) {
                    is LocalPresenceEvent.Updated -> {
                        if (docFilter(event.docId)) {
                            lastActivityMs = clock()
                            publishLocalUpdate(event.docId, event.presence)
                            onCollaborationActivity?.invoke()
                        }
                    }
                    is LocalPresenceEvent.Cleared -> {
                        if (docFilter(event.docId)) {
                            publishLocalLeave(event.docId)
                        }
                    }
                }
            }
        }

        // Peer-join resync: when room peers change, re-broadcast current local presence
        replicatorScope.launch(start = CoroutineStart.UNDISPATCHED) {
            presenceSeam.peers.collect {
                val currentLocal = presenceService.currentLocalPresence()
                for ((docId, presence) in currentLocal) {
                    if (docFilter(docId)) {
                        publishLocalUpdate(docId, presence)
                    }
                }
            }
        }

        // Adaptive heartbeat & TTL eviction sweep loop
        replicatorScope.launch {
            while (isActive) {
                val elapsed = clock() - lastActivityMs
                val intervalMs =
                    if (elapsed < ACTIVE_WINDOW_MS) ACTIVE_HEARTBEAT_MS else IDLE_HEARTBEAT_MS
                delay(intervalMs)

                val currentLocal = presenceService.currentLocalPresence()
                for ((docId, presence) in currentLocal) {
                    if (docFilter(docId)) {
                        publishLocalUpdate(docId, presence)
                    }
                }
                sweepExpiredRemotePeers()
            }
        }
    }

    private suspend fun publishLocalUpdate(docId: DocId, presence: PeerPresence) {
        val frame = mutex.withLock {
            localClock++
            val tracker = getOrCreateTrackerLocked(docId)
            val updated =
                presence.copy(
                    updatedAt = localClock,
                    personaId = presence.personaId ?: localPersonaId?.value,
                )
            val update = EphemeralMap.empty<PeerPresence>().put(localPeerId, updated, localClock)
            tracker.received(update)
            RoomPresenceFrame(docId = docId, update = update)
        }
        broadcastFrame(frame)
    }

    private suspend fun publishLocalLeave(docId: DocId) {
        val frame = mutex.withLock {
            localClock++
            val tracker = getOrCreateTrackerLocked(docId)
            val leaveUpdate = EphemeralMap.empty<PeerPresence>().leave(localPeerId, localClock)
            tracker.received(leaveUpdate)
            RoomPresenceFrame(docId = docId, update = leaveUpdate)
        }
        broadcastFrame(frame)
    }

    private suspend fun handleIncomingFrame(sender: PeerId?, frame: RoomPresenceFrame) {
        val senderMember = sender?.let(memberLookup)
        val frameResult = mutex.withLock { applyIncomingFrameLocked(senderMember, frame) }

        if (frameResult.hasSemanticRemoteActivity) {
            onCollaborationActivity?.invoke()
        }

        val resolved =
            frameResult.snapshots.map { (peerId, presence, member) ->
                peerId to resolveRemotePresence(presence, member)
            }

        val (toUpdate, toRemove) =
            mutex.withLock {
                val latestRemote =
                    trackers[frame.docId]?.live()?.filterKeys { it != localPeerId }.orEmpty()
                val validUpdates = resolved.mapNotNull { (peerId, attributed) ->
                    val current = latestRemote[peerId]
                    if (current != null && current.updatedAt == attributed.updatedAt) {
                        attributed
                    } else {
                        null
                    }
                }
                val validRemovals = frameResult.removedPeers.filter { it !in latestRemote }
                validUpdates to validRemovals
            }

        for (presence in toUpdate) {
            presenceService.updateRemotePresence(frame.docId, presence)
        }
        for (peerId in toRemove) {
            presenceService.removePeerPresence(frame.docId, peerId)
        }

        if (frameResult.hasNewRemotePeer && docFilter(frame.docId)) {
            val localPresence = presenceService.currentLocalPresence()[frame.docId]
            if (localPresence != null) {
                publishLocalUpdate(frame.docId, localPresence)
            }
        }
    }

    private fun applyIncomingFrameLocked(
        senderMember: Member?,
        frame: RoomPresenceFrame,
    ): RemoteFrameResult {
        val tracker = getOrCreateTrackerLocked(frame.docId)
        val prevRemote = tracker.live().filterKeys { it != localPeerId }
        val prevPeers = knownRemotePeers[frame.docId].orEmpty()
        recordSenderMembersLocked(senderMember, frame)
        tracker.received(frame.update)
        val currentRemote = tracker.live().filterKeys { it != localPeerId }
        knownRemotePeers[frame.docId] = currentRemote.keys

        val captured = currentRemote.map { (peerId, presence) ->
            val member =
                memberByReplica[peerId] ?: senderMember?.takeIf { peerId in frame.update.entries }
            Triple(peerId, presence, member)
        }
        val removed =
            prevPeers.filter { it !in currentRemote }.onEach { memberByReplica.remove(it) }
        val hasNew = currentRemote.keys.any { it !in prevPeers }
        val hasSemanticActivity = currentRemote.any { (peerId, presence) ->
            val prev = prevRemote[peerId]
            prev != null && (prev.cursor != presence.cursor || prev.selection != presence.selection)
        }
        return RemoteFrameResult(captured, removed, hasNew, hasSemanticActivity)
    }

    private fun recordSenderMembersLocked(senderMember: Member?, frame: RoomPresenceFrame) {
        if (senderMember == null) return
        for ((replicaId, entry) in frame.update.entries) {
            if (entry.value != null) {
                memberByReplica[replicaId] = senderMember
            } else {
                memberByReplica.remove(replicaId)
            }
        }
    }

    private suspend fun resolveRemotePresence(
        presence: PeerPresence,
        member: Member?,
    ): PeerPresence {
        val attributedPersona = member?.persona
        val attributedDisplayName =
            attributedPersona?.let { displayNameResolver(it) }?.takeIf { it.isNotBlank() }
                ?: presence.displayName?.takeIf { it.isNotBlank() }
                ?: member?.identity?.displayName?.takeIf { it.isNotBlank() }
        val resolver = delegationAttributionResolver
        val verifiedDelegation =
            if (resolver != null && attributedPersona != null) {
                resolver.invoke(attributedPersona)
            } else {
                null
            }
        return presence.copy(
            personaId = attributedPersona?.value,
            displayName = attributedDisplayName,
            actingForPersonaId = verifiedDelegation?.issuerPersonaId,
            actingForDisplayName = verifiedDelegation?.issuerDisplayName,
        )
    }

    public suspend fun refreshRemoteAttributions() {
        val snapshots = mutex.withLock {
            buildList {
                for ((docId, tracker) in trackers) {
                    val currentRemote = tracker.live().filterKeys { it != localPeerId }
                    for ((peerId, presence) in currentRemote) {
                        add(Triple(docId, presence, memberByReplica[peerId]))
                    }
                }
            }
        }
        val resolved = snapshots.map { (docId, presence, member) ->
            docId to resolveRemotePresence(presence, member)
        }
        val updates = mutex.withLock {
            resolved.filter { (docId, attributed) ->
                val current = trackers[docId]?.live()?.get(attributed.peerId)
                current != null && current.updatedAt == attributed.updatedAt
            }
        }
        for ((docId, presence) in updates) {
            presenceService.updateRemotePresence(docId, presence)
        }
    }

    public suspend fun sweepExpiredRemotePeers() {
        val removals = mutableListOf<Pair<DocId, ReplicaId>>()
        mutex.withLock {
            for ((docId, tracker) in trackers) {
                val live = tracker.live()
                val currentRemoteKeys = live.keys.filter { it != localPeerId }.toSet()
                val prevRemoteKeys = knownRemotePeers[docId].orEmpty()
                for (oldPeer in prevRemoteKeys) {
                    if (oldPeer !in currentRemoteKeys) {
                        removals.add(docId to oldPeer)
                    }
                }
                knownRemotePeers[docId] = currentRemoteKeys
            }
        }
        for ((docId, peerId) in removals) {
            presenceService.removePeerPresence(docId, peerId)
        }
    }

    private fun getOrCreateTrackerLocked(docId: DocId): EphemeralMapTracker<PeerPresence> {
        return trackers.getOrPut(docId) {
            EphemeralMapTracker(ttlMs = ttlMs, clock = clock)
        }
    }

    private suspend fun broadcastFrame(frame: RoomPresenceFrame) {
        val bytes = LavaCbor.encodeToByteArray(RoomPresenceFrame.serializer(), frame)
        runSuspendCatching { presenceSeam.broadcast(bytes) }
    }

    private data class RemoteFrameResult(
        val snapshots: List<Triple<ReplicaId, PeerPresence, Member?>>,
        val removedPeers: List<ReplicaId>,
        val hasNewRemotePeer: Boolean,
        val hasSemanticRemoteActivity: Boolean,
    )

    override fun close() {
        replicatorJob.cancel()
    }

    public companion object {
        public const val TAG_PRESENCE: Byte = 0x01
        public const val ACTIVE_HEARTBEAT_MS: Long = 100L
        public const val IDLE_HEARTBEAT_MS: Long = 15_000L
        private const val ACTIVE_WINDOW_MS: Long = 2_000L
        public const val DEFAULT_TTL_MS: Long = 30_000L
    }
}
