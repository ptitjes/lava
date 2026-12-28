@file:Suppress(
    "TooManyFunctions",
    "LongMethod",
    "CyclomaticComplexMethod",
    "LargeClass",
)

package io.github.ptitjes.lava.core.presence

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.coalescing.framePaced
import io.github.ptitjes.lava.core.foundation.di.CoreConfig
import io.github.ptitjes.lava.core.foundation.di.CoreLifecycle
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.sync.CursorPosition
import io.github.ptitjes.lava.core.sync.PeerPresence
import io.github.ptitjes.lava.core.sync.PresenceCaret
import io.github.ptitjes.lava.core.sync.PresenceChannel
import io.github.ptitjes.lava.core.sync.PresenceState
import io.github.ptitjes.lava.core.sync.SelectionRange
import io.github.ptitjes.lava.core.text.base.CaretAnchor
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import us.tractat.kuilt.crdt.ReplicaId

/** Local presence lifecycle events emitted by [PresenceService]. */
public sealed interface LocalPresenceEvent {
    public val docId: DocId

    public data class Updated(
        override val docId: DocId,
        public val presence: PeerPresence,
    ) : LocalPresenceEvent

    public data class Cleared(
        override val docId: DocId,
    ) : LocalPresenceEvent
}

/**
 * Zero-dependency ephemeral awareness service managing per-document collaborator presence.
 *
 * Ephemeral peer presence (cursor positions and selection ranges with drift-free [CaretAnchor]s)
 * streams exclusively in volatile memory and is never persisted to durable storage or SQLite.
 */
public interface PresenceService : AutoCloseable {
    public val localPeerId: ReplicaId

    public val localEvents: Flow<LocalPresenceEvent>
        get() = emptyFlow()

    /** Desired cognitive presence density shared across workbench and editor views. */
    public val presenceDensity: StateFlow<PresenceDensity>
        get() = MutableStateFlow(PresenceDensity.FullAwareness)

    /** Whether local presence broadcasting is suppressed (incognito mode). */
    public val isIncognito: StateFlow<Boolean>
        get() = MutableStateFlow(false)

    /** Update the shared remote presence [density]. */
    public fun setPresenceDensity(density: PresenceDensity) {}

    /** Enable or disable incognito mode (suppressing local presence broadcast when [enabled]). */
    public fun setIncognito(enabled: Boolean) {}

    override fun close() {}

    /** Returns the current local peer presence per document. */
    public fun currentLocalPresence(): Map<DocId, PeerPresence> = emptyMap()

    /** Observe the workspace-wide presence map across all documents. */
    public fun observeAllPresence(): StateFlow<Map<DocId, Map<ReplicaId, PeerPresence>>> =
        MutableStateFlow(emptyMap())

    /** Observe the reactive presence map of collaborating peers for [docId]. */
    public fun observePresence(docId: DocId): StateFlow<Map<ReplicaId, PeerPresence>>

    /** Observe frame-paced (16ms throttled) collaborator presence for [docId]. */
    public fun observePresenceFramePaced(
        docId: DocId,
        frameDurationMs: Long = 16L,
    ): Flow<Map<ReplicaId, PeerPresence>> = observePresence(docId).framePaced(frameDurationMs)

    /** Observe the high-level [PresenceState] for [docId]. */
    public fun observePresenceState(docId: DocId): StateFlow<PresenceState>

    /** Observe frame-paced (16ms throttled) [PresenceState] for [docId]. */
    public fun observePresenceStateFramePaced(
        docId: DocId,
        frameDurationMs: Long = 16L,
    ): Flow<PresenceState> = observePresenceState(docId).framePaced(frameDurationMs)

    /** Update the local peer's cursor position and optional selection range for [docId]. */
    public suspend fun updateLocalCaret(
        docId: DocId,
        offset: Int,
        anchor: CaretAnchor? = null,
        selectionStart: Int? = null,
        selectionEnd: Int? = null,
        selectionStartAnchor: CaretAnchor? = null,
        selectionEndAnchor: CaretAnchor? = null,
    )

    /** Update or merge remote peer presence for [docId]. */
    public suspend fun updateRemotePresence(docId: DocId, presence: PeerPresence)

    /** Remove presence for a peer from [docId] (e.g. on peer departure). */
    public suspend fun removePeerPresence(docId: DocId, peerId: ReplicaId)

    /** Clear all presence state for [docId]. */
    public suspend fun clearPresence(docId: DocId)

    /** Register an active [PresenceChannel] for [docId] to bridge network presence. */
    public fun bindPresenceChannel(docId: DocId, channel: PresenceChannel): AutoCloseable =
        AutoCloseable {}
}

@OptIn(ExperimentalAtomicApi::class)
@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<PresenceService>())
public class LavaPresenceService(
    override val localPeerId: ReplicaId = ReplicaId("peer-default"),
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    lifecycle: CoreLifecycle = CoreLifecycle(),
    private val identityStore: IdentityStore? = null,
) : PresenceService {

    @Inject
    public constructor(
        localPeerId: ReplicaId,
        dispatcher: CoroutineDispatcher,
        lifecycle: CoreLifecycle,
        identityStore: IdentityStore,
        @Suppress("UNUSED_PARAMETER") config: CoreConfig,
    ) : this(
        localPeerId = localPeerId,
        dispatcher = dispatcher,
        lifecycle = lifecycle,
        identityStore = identityStore,
    )

    init {
        lifecycle.registerCloseable { close() }
    }

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val _localEvents = MutableSharedFlow<LocalPresenceEvent>(extraBufferCapacity = 64)
    override val localEvents: Flow<LocalPresenceEvent> = _localEvents.asSharedFlow()

    private val _presenceDensity = MutableStateFlow(PresenceDensity.FullAwareness)
    override val presenceDensity: StateFlow<PresenceDensity> = _presenceDensity.asStateFlow()

    private val _isIncognito = MutableStateFlow(false)
    override val isIncognito: StateFlow<Boolean> = _isIncognito.asStateFlow()

    private val localPresenceByDoc = AtomicReference<Map<DocId, PeerPresence>>(emptyMap())
    private val _allPresence =
        MutableStateFlow<Map<DocId, Map<ReplicaId, PeerPresence>>>(emptyMap())

    private val presenceFlows =
        AtomicReference<Map<DocId, MutableStateFlow<Map<ReplicaId, PeerPresence>>>>(emptyMap())
    private val presenceStateFlows =
        AtomicReference<Map<DocId, MutableStateFlow<PresenceState>>>(emptyMap())
    private val activeChannels = AtomicReference<Map<DocId, List<PresenceChannel>>>(emptyMap())

    override fun currentLocalPresence(): Map<DocId, PeerPresence> = localPresenceByDoc.load()

    override fun observeAllPresence(): StateFlow<Map<DocId, Map<ReplicaId, PeerPresence>>> =
        _allPresence.asStateFlow()

    override fun observePresence(docId: DocId): StateFlow<Map<ReplicaId, PeerPresence>> {
        return getOrCreateFlow(docId).asStateFlow()
    }

    override fun observePresenceState(docId: DocId): StateFlow<PresenceState> {
        return getOrCreateStateFlow(docId).asStateFlow()
    }

    private fun getOrCreateFlow(docId: DocId): MutableStateFlow<Map<ReplicaId, PeerPresence>> {
        var flow = presenceFlows.load()[docId]
        if (flow != null) return flow
        val newFlow = MutableStateFlow<Map<ReplicaId, PeerPresence>>(emptyMap())
        presenceFlows.update { current ->
            if (current.containsKey(docId)) current else current + (docId to newFlow)
        }
        return presenceFlows.load().getValue(docId)
    }

    private fun getOrCreateStateFlow(docId: DocId): MutableStateFlow<PresenceState> {
        var flow = presenceStateFlows.load()[docId]
        if (flow != null) return flow
        val newFlow = MutableStateFlow(PresenceState(docId = docId, localPeerId = localPeerId))
        presenceStateFlows.update { current ->
            if (current.containsKey(docId)) current else current + (docId to newFlow)
        }
        return presenceStateFlows.load().getValue(docId)
    }

    private fun updateStateFlow(docId: DocId, currentMap: Map<ReplicaId, PeerPresence>) {
        val flow = getOrCreateStateFlow(docId)
        flow.update { current ->
            val previousByPeer = current.remoteCarets.associateBy { it.peerId }
            val remoteCarets =
                currentMap.values
                    .filter { it.peerId != localPeerId }
                    .map { p ->
                        val candidate =
                            PresenceCaret(
                                peerId = p.peerId,
                                displayName =
                                    p.displayName?.takeIf { it.isNotBlank() }
                                        ?: p.personaId
                                        ?: p.peerId.value,
                                offset = p.cursor.index,
                                selectionStart = p.selection?.start,
                                selectionEnd = p.selection?.end,
                                colorIndex = 0,
                                lastActiveTimestamp = p.updatedAt,
                                caretAnchor = p.cursor.anchor,
                                selectionStartAnchor = p.selection?.startAnchor,
                                selectionEndAnchor = p.selection?.endAnchor,
                                personaId = p.personaId,
                                actingForPersonaId = p.actingForPersonaId,
                                actingForDisplayName = p.actingForDisplayName,
                            )
                        val previous = previousByPeer[p.peerId]
                        if (
                            previous != null &&
                                candidate.copy(
                                    lastActiveTimestamp = previous.lastActiveTimestamp,
                                ) == previous
                        ) {
                            previous
                        } else {
                            candidate
                        }
                    }
            PresenceState(
                docId = docId,
                localPeerId = localPeerId,
                remoteCarets = remoteCarets,
            )
        }
    }

    override fun setPresenceDensity(density: PresenceDensity) {
        _presenceDensity.value = density
    }

    override fun setIncognito(enabled: Boolean) {
        val wasIncognito = _isIncognito.getAndUpdate { enabled }
        if (enabled && !wasIncognito) {
            val clearedDocs = localPresenceByDoc.exchange(emptyMap()).keys
            for (docId in clearedDocs) {
                getOrCreateFlow(docId).update { current ->
                    val next = current - localPeerId
                    updateStateFlow(docId, next)
                    _allPresence.update { all ->
                        if (next.isEmpty()) all - docId else all + (docId to next)
                    }
                    next
                }
                _localEvents.tryEmit(LocalPresenceEvent.Cleared(docId))
            }
        }
    }

    override suspend fun updateLocalCaret(
        docId: DocId,
        offset: Int,
        anchor: CaretAnchor?,
        selectionStart: Int?,
        selectionEnd: Int?,
        selectionStartAnchor: CaretAnchor?,
        selectionEndAnchor: CaretAnchor?,
    ) {
        if (_isIncognito.value) return
        val now = Clock.System.now().toEpochMilliseconds()
        val cursor = CursorPosition(index = offset, anchor = anchor)
        val selection =
            if (selectionStart != null && selectionEnd != null) {
                SelectionRange(
                    start = selectionStart,
                    end = selectionEnd,
                    startAnchor = selectionStartAnchor,
                    endAnchor = selectionEndAnchor,
                )
            } else null

        val localPresence =
            PeerPresence(
                peerId = localPeerId,
                cursor = cursor,
                selection = selection,
                updatedAt = now,
                personaId = identityStore?.identityState?.value?.userId,
            )

        val flow = getOrCreateFlow(docId)
        flow.update { current ->
            val next = current + (localPeerId to localPresence)
            updateStateFlow(docId, next)
            next
        }
        localPresenceByDoc.update { it + (docId to localPresence) }
        _allPresence.update { current ->
            val docMap = current[docId].orEmpty() + (localPeerId to localPresence)
            current + (docId to docMap)
        }
        _localEvents.tryEmit(LocalPresenceEvent.Updated(docId, localPresence))

        val channels = activeChannels.load()[docId].orEmpty()
        for (ch in channels) {
            ch.setCursor(offset, anchor)
            if (selectionStart != null && selectionEnd != null) {
                ch.setSelection(
                    selectionStart,
                    selectionEnd,
                    selectionStartAnchor,
                    selectionEndAnchor,
                )
            }
        }
    }

    override suspend fun updateRemotePresence(docId: DocId, presence: PeerPresence) {
        getOrCreateFlow(docId).update { current ->
            val next = current + (presence.peerId to presence)
            updateStateFlow(docId, next)
            _allPresence.update { all -> all + (docId to next) }
            next
        }
    }

    override suspend fun removePeerPresence(docId: DocId, peerId: ReplicaId) {
        getOrCreateFlow(docId).update { current ->
            val next = current - peerId
            updateStateFlow(docId, next)
            _allPresence.update { all ->
                if (next.isEmpty()) all - docId else all + (docId to next)
            }
            next
        }
        if (peerId == localPeerId) {
            var removedLocal = false
            localPresenceByDoc.update { current ->
                removedLocal = docId in current
                if (removedLocal) current - docId else current
            }
            if (removedLocal) {
                _localEvents.tryEmit(LocalPresenceEvent.Cleared(docId))
            }
        }
    }

    override suspend fun clearPresence(docId: DocId) {
        getOrCreateFlow(docId).update {
            updateStateFlow(docId, emptyMap())
            emptyMap()
        }
        localPresenceByDoc.update { it - docId }
        _allPresence.update { it - docId }
        _localEvents.tryEmit(LocalPresenceEvent.Cleared(docId))
    }

    override fun bindPresenceChannel(docId: DocId, channel: PresenceChannel): AutoCloseable {
        activeChannels.update { current ->
            val list = current[docId].orEmpty() + channel
            current + (docId to list)
        }
        val job = scope.launch {
            channel.presence.collect { presenceMap ->
                getOrCreateFlow(docId).update { current ->
                    val next = LinkedHashMap(current)
                    for ((peer, p) in presenceMap) {
                        if (peer != localPeerId) {
                            val prev = next[peer]
                            if (prev == null || p.updatedAt >= prev.updatedAt) {
                                next[peer] = p
                            }
                        }
                    }
                    updateStateFlow(docId, next)
                    next
                }
            }
        }
        return AutoCloseable {
            job.cancel()
            activeChannels.update { current ->
                val list = current[docId].orEmpty() - channel
                if (list.isEmpty()) current - docId else current + (docId to list)
            }
        }
    }

    override fun close() {
        scope.cancel()
        activeChannels.store(emptyMap())
    }
}
