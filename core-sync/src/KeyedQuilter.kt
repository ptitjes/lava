@file:Suppress(
    "TooManyFunctions",
    "LongMethod",
    "CyclomaticComplexMethod",
    "LargeClass",
)

package io.github.ptitjes.lava.core.sync

import io.github.ptitjes.lava.core.foundation.LavaCbor
import io.github.ptitjes.lava.core.foundation.sync.CausalWatermark
import io.github.ptitjes.lava.core.foundation.sync.EntitySyncSummary
import io.github.ptitjes.lava.core.foundation.sync.KeyedDelta
import io.github.ptitjes.lava.core.foundation.sync.KeyedEntityProvider
import io.github.ptitjes.lava.core.foundation.util.fnv1a64
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.foundation.util.splitMix64
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.cbor.Cbor
import us.tractat.kuilt.core.MuxSeam
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.quilter.CutFrontier

/**
 * Room-scoped keyed CRDT replication engine over [MuxSeam] tag `0x00`.
 *
 * Supports prioritized singletons (Priority `0`/`1`) and lazy documents (Priority `2`), per-
 * `(ReplicaId, K)` sequencing with bounded `pendingDeltas` / `pendingInbound` buffers, two-step
 * `CollectionDigest` anti-entropy with `O(1)` SplitMix64 `collectionRoot`, dirty-batch `Delivered`
 * gossip + targeted `DeliveredRequest` lookups, and `CutFrontier`-driven tombstone compaction.
 */
@OptIn(ExperimentalSerializationApi::class)
internal class KeyedQuilter<K>(
    public val selfReplicaId: ReplicaId,
    muxSeam: MuxSeam,
    private val keySerializer: KSerializer<K>,
    private val provider: KeyedEntityProvider<K>,
    localDeltas: Flow<KeyedDelta<K>> = emptyFlow(),
    scope: CoroutineScope,
    public val config: KeyedQuilterConfig = KeyedQuilterConfig(),
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val cbor: Cbor = LavaCbor,
    private val canMergeInbound: suspend (sender: PeerId, key: K) -> Boolean = { _, _ -> true },
    private val signOutbound: (suspend (key: K, payload: ByteArray) -> CommitSignature?)? = null,
    private val verifyInbound:
        (suspend (
            sender: PeerId,
            key: K,
            payload: ByteArray,
            signature: CommitSignature?,
        ) -> Boolean)? =
        null,
    private val onLocalCommit:
        (suspend (key: K, payload: ByteArray, signature: CommitSignature?) -> Unit)? =
        null,
    private val onInboundMerged:
        (suspend (
            sender: PeerId,
            key: K,
            origin: ReplicaId?,
            signature: CommitSignature?,
        ) -> Unit)? =
        null,
) : AutoCloseable {

    private val seam: Seam = muxSeam.channel(config.channelTag)
    private val messageSerializer: KSerializer<KeyedQuiltMessage<K>> =
        KeyedQuiltMessage.serializer(keySerializer)

    private val job = SupervisorJob(scope.coroutineContext[Job])
    private val engineScope = scope + job + dispatcher

    private val stateMutex = Mutex()

    // Cached local summaries & incremental O(1) SplitMix64 collectionRoot
    private val localSummaries = mutableMapOf<K, EntitySyncSummary>()
    private var collectionRoot: Long = 0L

    // In-flight outbound SyncRequest tracking by (PeerId, K) with unique token
    private data class InFlightSyncRequest(
        val token: Long,
        val mark: TimeMark,
        val localStateRoot: Long?,
        val remoteStateRoot: Long?,
        val isFullStateFallback: Boolean = false,
    )

    private data class MismatchedRoots(val localRoot: Long, val remoteRoot: Long)

    private data class NoopRecoveryState(
        val roots: MismatchedRoots,
        val noopSliceCount: Int = 0,
        val fullSyncAttempted: Boolean = false,
    )

    private var nextSyncRequestToken = 0L
    private val inFlightSyncRequests = mutableMapOf<Pair<PeerId, K>, InFlightSyncRequest>()
    private val noopRecoveryStates = mutableMapOf<Pair<PeerId, K>, NoopRecoveryState>()

    // Per-key lock to serialize decodeAndMerge/summary updates and prevent summary regression
    private class KeyLockEntry(val mutex: Mutex = Mutex(), var users: Int = 0)

    private val keyLocks = mutableMapOf<K, KeyLockEntry>()

    // Exponential anti-entropy backoff state
    private var currentAntiEntropyInterval: Duration = config.antiEntropyInterval
    private var skipNextAntiEntropyBroadcast = false
    private val antiEntropySignal = Channel<Unit>(Channel.CONFLATED)
    private var lastConnectedRemotePeers = emptySet<PeerId>()

    // Outbound sequencing & bounded pendingDeltas
    private val outboundSeqs = mutableMapOf<K, Long>()
    private val minRetainedSeq = mutableMapOf<K, Long>()
    private val pendingDeltas = ArrayDeque<PendingOutboundDelta<K>>()
    private var pendingDeltaBytes: Long = 0L

    // Inbound per-(ReplicaId, K) sequencing & bounded pendingInbound
    private data class OriginKey<K>(val origin: ReplicaId, val key: K)

    private data class PendingOutboundDelta<K>(
        val key: K,
        val seq: Long,
        val payload: ByteArray,
        val signature: CommitSignature? = null,
    )

    private data class PendingInboundDelta(
        val payload: ByteArray,
        val signature: CommitSignature?,
    )

    private val nextExpectedSeq = mutableMapOf<OriginKey<K>, Long>()
    private val pendingInbound = mutableMapOf<OriginKey<K>, MutableMap<Long, PendingInboundDelta>>()
    private val inboundFifo = ArrayDeque<Pair<OriginKey<K>, Long>>()

    // Ack batching
    private val pendingAcks = mutableMapOf<OriginKey<K>, Pair<PeerId, Long>>()
    private val ackBatchSignal = Channel<Unit>(Channel.CONFLATED)

    // Dirty-batch Delivered gossip & W1/W2 CutFrontier state
    private val dirtyDeliveredKeys = mutableSetOf<K>()
    private val deliveredGossipSignal = Channel<Unit>(Channel.CONFLATED)
    private val peerDelivered = mutableMapOf<PeerId, MutableMap<K, VersionVector>>()
    private val frontierMax = mutableMapOf<K, VersionVector>()
    private val lastCutFrontier = mutableMapOf<K, CutFrontier>()
    private val _cutFrontierUpdates =
        MutableSharedFlow<Pair<K, CutFrontier>>(
            extraBufferCapacity = 64,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    public val cutFrontierUpdates: SharedFlow<Pair<K, CutFrontier>> =
        _cutFrontierUpdates.asSharedFlow()

    private val _keySeqAcks =
        MutableSharedFlow<Triple<PeerId, K, Long>>(
            extraBufferCapacity = 256,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    public fun ackFlowForKey(key: K): Flow<CutFrontier> =
        cutFrontierUpdates.filter { it.first == key }.map { it.second }

    public fun peerAckFlowForKey(key: K): Flow<Pair<PeerId, Long>> =
        _keySeqAcks.filter { it.second == key }.map { it.first to it.third }

    // Priority-ordered (0 -> 1 -> 2) bounded sync queues
    private data class SyncResponseCoalesceKey<K>(val sender: PeerId, val key: K)

    private data class PrioritizedTask(
        val priority: Int,
        val order: Long,
        val coalesceKey: Any? = null,
        val action: suspend () -> Unit,
    ) : Comparable<PrioritizedTask> {
        override fun compareTo(other: PrioritizedTask): Int {
            val p = priority.compareTo(other.priority)
            return if (p != 0) p else order.compareTo(other.order)
        }
    }

    private var taskOrderSeq = 0L
    private val inboundSyncMutex = Mutex()
    private val inboundSyncQueue = mutableListOf<PrioritizedTask>()
    private val inboundSyncSignal = Channel<Unit>(Channel.UNLIMITED)

    private val outboundSyncMutex = Mutex()
    private val outboundSyncQueue = mutableListOf<PrioritizedTask>()
    private val outboundSyncSignal = Channel<Unit>(Channel.UNLIMITED)

    init {
        refreshAllSummariesLockedSync()

        engineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            seam.incoming.collect { swatch ->
                if (!job.isActive) return@collect
                runSuspendCatching {
                    val sender = swatch.sender ?: return@collect
                    val msg = swatch.decode(cbor, messageSerializer)
                    handleMessage(sender, msg)
                }
            }
        }

        engineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            localDeltas.collect { delta ->
                if (!job.isActive) return@collect
                runSuspendCatching { apply(delta) }
            }
        }

        repeat(config.maxConcurrentInboundSyncs.coerceAtLeast(1)) {
            engineScope.launch {
                runSyncWorker(
                    inboundSyncMutex,
                    inboundSyncQueue,
                    inboundSyncSignal,
                )
            }
        }

        repeat(config.maxConcurrentOutboundSyncs.coerceAtLeast(1)) {
            engineScope.launch {
                runSyncWorker(
                    outboundSyncMutex,
                    outboundSyncQueue,
                    outboundSyncSignal,
                )
            }
        }

        engineScope.launch {
            for (ignored in ackBatchSignal) {
                delay(config.ackBatchInterval)
                runSuspendCatching { flushAckBatch() }
            }
        }

        engineScope.launch {
            seam.peers.collect { peers ->
                val livePeers = peers.toSet()
                val remotePeers = livePeers.filter { it != seam.selfId }.toSet()
                stateMutex.withLock {
                    inFlightSyncRequests.keys.retainAll { (peer, _) -> peer in livePeers }
                    noopRecoveryStates.keys.retainAll { (peer, _) -> peer in livePeers }
                    val newPeers = remotePeers - lastConnectedRemotePeers
                    lastConnectedRemotePeers = remotePeers
                    if (newPeers.isNotEmpty()) {
                        resetAntiEntropyLocked()
                    }
                }
            }
        }

        engineScope.launch {
            seam.peers
                .map { hasRemotePeers(it) }
                .distinctUntilChanged()
                .collectLatest { hasPeers ->
                    if (!hasPeers) return@collectLatest
                    stateMutex.withLock {
                        skipNextAntiEntropyBroadcast = false
                        antiEntropySignal.trySend(Unit)
                    }
                    while (isActive && hasRemotePeers()) {
                        val interval = stateMutex.withLock { currentAntiEntropyInterval }
                        val triggered =
                            withTimeoutOrNull(interval) {
                                antiEntropySignal.receive()
                            } != null
                        if (!hasRemotePeers()) break
                        val shouldSkip =
                            triggered &&
                                stateMutex.withLock {
                                    if (skipNextAntiEntropyBroadcast) {
                                        skipNextAntiEntropyBroadcast = false
                                        currentAntiEntropyInterval = config.antiEntropyInterval
                                        true
                                    } else {
                                        false
                                    }
                                }
                        if (shouldSkip) continue
                        runSuspendCatching { broadcastCollectionDigest() }
                        stateMutex.withLock {
                            if (triggered) {
                                currentAntiEntropyInterval = config.antiEntropyInterval
                            } else {
                                val nextMs =
                                    (currentAntiEntropyInterval.inWholeMilliseconds * 2)
                                        .coerceAtMost(
                                            config.maxAntiEntropyInterval.inWholeMilliseconds,
                                        )
                                currentAntiEntropyInterval = nextMs.milliseconds
                            }
                        }
                    }
                }
        }

        engineScope.launch {
            for (ignored in deliveredGossipSignal) {
                delay(config.deliveredGossipInterval)
                runSuspendCatching { flushDeliveredGossip() }
            }
        }
    }

    public suspend fun apply(delta: KeyedDelta<K>) {
        apply(delta.key, delta.bytes)
    }

    public suspend fun apply(key: K, bytes: ByteArray) {
        applyAndTrackSeq(key, bytes)
    }

    internal suspend fun applyAndTrackSeq(key: K, bytes: ByteArray): Long {
        val signature = signOutbound?.invoke(key, bytes)
        val msg =
            withKeyLock(key) {
                val newSummary = readSummaryForKey(key)
                stateMutex.withLock {
                    val seq = (outboundSeqs[key] ?: 0L) + 1L
                    outboundSeqs[key] = seq
                    enqueuePendingDeltaLocked(key, seq, bytes, signature)
                    updateSummaryLocked(key, newSummary)
                    dirtyDeliveredKeys.add(key)
                    deliveredGossipSignal.trySend(Unit)
                    resetAntiEntropyLocked()
                    KeyedQuiltMessage.Delta(key, selfReplicaId, seq, bytes, signature)
                }
            }
        onLocalCommit?.invoke(key, bytes, signature)
        broadcastMessage(msg)
        return msg.seq
    }

    public suspend fun currentCollectionRoot(): Long = stateMutex.withLock { collectionRoot }

    public suspend fun requestDelivered(peer: PeerId, keys: List<K>) {
        if (keys.isEmpty()) return
        sendMessage(peer, KeyedQuiltMessage.DeliveredRequest(keys))
    }

    public suspend fun triggerAntiEntropy() {
        stateMutex.withLock {
            currentAntiEntropyInterval = config.antiEntropyInterval
            skipNextAntiEntropyBroadcast = true
            antiEntropySignal.trySend(Unit)
        }
        broadcastCollectionDigest()
    }

    private fun resetAntiEntropyLocked() {
        currentAntiEntropyInterval = config.antiEntropyInterval
        skipNextAntiEntropyBroadcast = false
        antiEntropySignal.trySend(Unit)
    }

    public suspend fun triggerDeliveredGossip() {
        flushDeliveredGossip()
    }

    private fun refreshAllSummariesLockedSync() {
        val summaries = provider.listSummaries()
        localSummaries.clear()
        var root = 0L
        for ((k, s) in summaries) {
            localSummaries[k] = s
            root = root xor entryHash(k, s)
        }
        collectionRoot = root
    }

    private suspend fun <T> withKeyLock(key: K, block: suspend () -> T): T {
        val entry = stateMutex.withLock {
            keyLocks.getOrPut(key) { KeyLockEntry() }.also { it.users++ }
        }
        return try {
            entry.mutex.withLock { block() }
        } finally {
            stateMutex.withLock {
                entry.users--
                if (entry.users == 0 && keyLocks[key] === entry) {
                    keyLocks.remove(key)
                }
            }
        }
    }

    private suspend fun readSummaryForKey(key: K): EntitySyncSummary? {
        val binding = provider.openBinding(key)
        return binding?.use { it.summary() }
    }

    private fun updateSummaryLocked(key: K, newSummary: EntitySyncSummary?) {
        val oldSummary = localSummaries[key]
        if (oldSummary == newSummary) return
        if (oldSummary != null) {
            collectionRoot = collectionRoot xor entryHash(key, oldSummary)
        }
        if (newSummary != null) {
            localSummaries[key] = newSummary
            collectionRoot = collectionRoot xor entryHash(key, newSummary)
        } else {
            localSummaries.remove(key)
        }
    }

    private fun enqueuePendingDeltaLocked(
        key: K,
        seq: Long,
        payload: ByteArray,
        signature: CommitSignature? = null,
    ) {
        if (config.maxPendingDeltaEntries <= 0 || config.maxPendingDeltaBytes <= 0L) {
            minRetainedSeq[key] = seq + 1L
            return
        }
        if (payload.size > config.maxPendingDeltaEntryBytes) {
            val prevMin = minRetainedSeq[key] ?: 1L
            if (seq + 1L > prevMin) {
                minRetainedSeq[key] = seq + 1L
            }
            return
        }
        pendingDeltas.addLast(PendingOutboundDelta(key, seq, payload, signature))
        pendingDeltaBytes += payload.size
        while (
            pendingDeltas.isNotEmpty() &&
                (pendingDeltas.size > config.maxPendingDeltaEntries ||
                    pendingDeltaBytes > config.maxPendingDeltaBytes)
        ) {
            val evicted = pendingDeltas.removeFirst()
            pendingDeltaBytes -= evicted.payload.size
            val prevMin = minRetainedSeq[evicted.key] ?: 1L
            if (evicted.seq + 1L > prevMin) {
                minRetainedSeq[evicted.key] = evicted.seq + 1L
            }
        }
    }

    private suspend fun handleMessage(sender: PeerId, msg: KeyedQuiltMessage<K>) {
        when (msg) {
            is KeyedQuiltMessage.Delta -> handleDelta(sender, msg)
            is KeyedQuiltMessage.AckBatch -> handleAckBatch(sender, msg)
            is KeyedQuiltMessage.Resend -> handleResend(sender, msg)
            is KeyedQuiltMessage.CollectionDigest -> handleCollectionDigest(sender, msg)
            is KeyedQuiltMessage.KeyDigestRequest -> handleKeyDigestRequest(sender, msg)
            is KeyedQuiltMessage.KeyDigest -> handleKeyDigest(sender, msg)
            is KeyedQuiltMessage.SyncRequest -> handleSyncRequest(sender, msg)
            is KeyedQuiltMessage.SyncResponse -> handleSyncResponse(sender, msg)
            is KeyedQuiltMessage.Delivered -> handleDelivered(sender, msg)
            is KeyedQuiltMessage.DeliveredRequest -> handleDeliveredRequest(sender, msg)
        }
    }

    private suspend fun handleDelta(sender: PeerId, msg: KeyedQuiltMessage.Delta<K>) {
        if (!canMergeInbound(sender, msg.key)) return
        if (verifyInbound != null && !verifyInbound(sender, msg.key, msg.payload, msg.signature)) {
            return
        }
        val ok = OriginKey(msg.origin, msg.key)
        var resendFrom: Long? = null
        val toDeliver = mutableListOf<PendingInboundDelta>()

        stateMutex.withLock {
            val expected = nextExpectedSeq[ok] ?: 1L
            when {
                msg.seq == expected -> {
                    toDeliver.add(PendingInboundDelta(msg.payload, msg.signature))
                    var next = expected + 1L
                    val buffered = pendingInbound[ok]
                    if (buffered != null) {
                        while (true) {
                            val nextEntry = buffered.remove(next) ?: break
                            toDeliver.add(nextEntry)
                            next++
                        }
                        if (buffered.isEmpty()) {
                            pendingInbound.remove(ok)
                        }
                    }
                    nextExpectedSeq[ok] = next
                    pendingAcks[ok] = sender to (next - 1L)
                    ackBatchSignal.trySend(Unit)
                }
                msg.seq < expected -> {
                    pendingAcks[ok] = sender to (expected - 1L)
                    ackBatchSignal.trySend(Unit)
                }
                else -> {
                    if (config.maxPendingInboundEntries > 0) {
                        while (inboundFifo.size >= config.maxPendingInboundEntries) {
                            val (evOk, evSeq) = inboundFifo.removeFirst()
                            val map = pendingInbound[evOk]
                            map?.remove(evSeq)
                            if (map != null && map.isEmpty()) {
                                pendingInbound.remove(evOk)
                            }
                        }
                        val map = pendingInbound.getOrPut(ok) { mutableMapOf() }
                        if (!map.containsKey(msg.seq)) {
                            map[msg.seq] = PendingInboundDelta(msg.payload, msg.signature)
                            inboundFifo.addLast(ok to msg.seq)
                        }
                    }
                    resendFrom = expected
                }
            }
        }

        if (toDeliver.isNotEmpty()) {
            val changedSignatures = mutableListOf<CommitSignature?>()
            withKeyLock(msg.key) {
                val binding = provider.openBinding(msg.key)
                if (binding != null) {
                    var latestSummary: EntitySyncSummary? = null
                    var anyChanged = false
                    binding.use {
                        for (entry in toDeliver) {
                            val outcome = it.decodeAndMerge(entry.payload)
                            latestSummary = outcome.summary
                            if (outcome.changed) {
                                anyChanged = true
                                changedSignatures.add(entry.signature)
                            }
                        }
                    }
                    stateMutex.withLock {
                        updateSummaryLocked(msg.key, latestSummary)
                        if (anyChanged) {
                            dirtyDeliveredKeys.add(msg.key)
                            deliveredGossipSignal.trySend(Unit)
                        }
                    }
                }
            }
            for (sig in changedSignatures) {
                onInboundMerged?.invoke(sender, msg.key, msg.origin, sig)
            }
        }

        if (resendFrom != null) {
            sendMessage(sender, KeyedQuiltMessage.Resend(msg.key, msg.origin, resendFrom))
        }
    }

    private suspend fun handleAckBatch(sender: PeerId, msg: KeyedQuiltMessage.AckBatch<K>) {
        for (ack in msg.acks) {
            if (ack.origin == selfReplicaId) {
                _keySeqAcks.tryEmit(Triple(sender, ack.key, ack.ackedSeq))
            }
        }
    }

    private suspend fun handleResend(sender: PeerId, msg: KeyedQuiltMessage.Resend<K>) {
        if (msg.origin != selfReplicaId) return
        val toResend = mutableListOf<KeyedQuiltMessage.Delta<K>>()
        var needsFullSync = false

        stateMutex.withLock {
            val minSeq = minRetainedSeq[msg.key] ?: 1L
            val currentSeq = outboundSeqs[msg.key] ?: 0L
            if (msg.fromSeq < minSeq && msg.fromSeq <= currentSeq) {
                needsFullSync = true
            } else {
                for (entry in pendingDeltas) {
                    if (entry.key == msg.key && entry.seq >= msg.fromSeq) {
                        toResend.add(
                            KeyedQuiltMessage.Delta(
                                entry.key,
                                selfReplicaId,
                                entry.seq,
                                entry.payload,
                                entry.signature,
                            ),
                        )
                    }
                }
                if (toResend.isEmpty() && msg.fromSeq <= currentSeq) {
                    needsFullSync = true
                }
            }
        }

        if (needsFullSync) {
            val binding = provider.openBinding(msg.key) ?: return
            val (priority, fullBytes) =
                binding.use { it.summary().priority to it.encodeFullState() }
            val signature = signOutbound?.invoke(msg.key, fullBytes)
            sendMessage(
                sender,
                KeyedQuiltMessage.SyncResponse(
                    key = msg.key,
                    priority = priority,
                    payload = fullBytes,
                    isFullState = true,
                    signature = signature,
                ),
            )
        } else {
            for (delta in toResend) {
                sendMessage(sender, delta)
            }
        }
    }

    private suspend fun flushAckBatch() {
        val batch = stateMutex.withLock {
            ackBatchSignal.tryReceive()
            if (pendingAcks.isEmpty()) return
            val byPeer = mutableMapOf<PeerId, MutableList<KeySeqAck<K>>>()
            for ((ok, pair) in pendingAcks) {
                byPeer
                    .getOrPut(pair.first) { mutableListOf() }
                    .add(KeySeqAck(ok.key, ok.origin, pair.second))
            }
            pendingAcks.clear()
            byPeer
        }
        for ((peer, acks) in batch) {
            sendMessage(peer, KeyedQuiltMessage.AckBatch(acks))
        }
    }

    private suspend fun broadcastCollectionDigest() {
        val digest = stateMutex.withLock {
            refreshAllSummariesLockedSync()
            val inline =
                localSummaries
                    .filterValues { it.priority <= 1 }
                    .mapValues { (_, summary) ->
                        KeyDigestSummary(priority = summary.priority, stateRoot = summary.stateRoot)
                    }
            KeyedQuiltMessage.CollectionDigest(collectionRoot, inline)
        }
        broadcastMessage(digest)
    }

    private suspend fun enqueueSyncRequestIfAbsent(
        sender: PeerId,
        key: K,
        priority: Int,
        watermark: CausalWatermark?,
        remoteStateRoot: Long? = null,
    ) {
        val shouldEnqueue = stateMutex.withLock {
            val requestKey = sender to key
            if (sender !in seam.peers.value) {
                inFlightSyncRequests.remove(requestKey)
                noopRecoveryStates.remove(requestKey)
                return@withLock false
            }
            val localRoot = localSummaries[key]?.stateRoot
            if (remoteStateRoot != null && localRoot != null) {
                val roots = MismatchedRoots(localRoot = localRoot, remoteRoot = remoteStateRoot)
                val recovery = noopRecoveryStates[requestKey]
                if (recovery != null) {
                    if (recovery.roots != roots) {
                        noopRecoveryStates.remove(requestKey)
                    } else if (recovery.fullSyncAttempted) {
                        return@withLock false
                    }
                }
            }
            val entry = inFlightSyncRequests[requestKey]
            val isExpired = entry == null || entry.mark.elapsedNow() >= config.syncRequestTimeout
            if (isExpired) {
                inFlightSyncRequests[requestKey] =
                    InFlightSyncRequest(
                        token = nextSyncRequestToken++,
                        mark = TimeSource.Monotonic.markNow(),
                        localStateRoot = localRoot,
                        remoteStateRoot = remoteStateRoot,
                    )
                true
            } else {
                false
            }
        }
        if (shouldEnqueue) {
            enqueueOutboundSync(priority) {
                sendMessage(
                    sender,
                    KeyedQuiltMessage.SyncRequest(
                        key = key,
                        priority = priority,
                        watermark = watermark,
                    ),
                )
            }
        }
    }

    private suspend fun handleCollectionDigest(
        sender: PeerId,
        msg: KeyedQuiltMessage.CollectionDigest<K>,
    ) {
        val (localRoot, localInline) =
            stateMutex.withLock {
                collectionRoot to localSummaries.toMap()
            }

        for ((key, remoteSummary) in msg.inlineSummaries) {
            val local = localInline[key]
            if (local == null || local.stateRoot != remoteSummary.stateRoot) {
                enqueueSyncRequestIfAbsent(
                    sender = sender,
                    key = key,
                    priority = remoteSummary.priority,
                    watermark = local?.watermark,
                    remoteStateRoot = remoteSummary.stateRoot,
                )
            }
        }

        val inlineKeysByPriority =
            localInline.keys
                .filter { (localInline[it]?.priority ?: 0) <= 1 }
                .sortedBy { localInline[it]?.priority ?: 0 }
        for (key in inlineKeysByPriority) {
            if (key !in msg.inlineSummaries) {
                val binding = provider.openBinding(key)
                if (binding != null) {
                    val (payload, summary) = binding.use { it.encodeFullState() to it.summary() }
                    val signature = signOutbound?.invoke(key, payload)
                    sendMessage(
                        sender,
                        KeyedQuiltMessage.SyncResponse(
                            key = key,
                            payload = payload,
                            isFullState = true,
                            priority = summary.priority,
                            signature = signature,
                        ),
                    )
                }
            }
        }

        if (msg.collectionRoot != localRoot) {
            sendMessage(sender, KeyedQuiltMessage.KeyDigestRequest(keys = null))
        }
    }

    private suspend fun handleKeyDigestRequest(
        sender: PeerId,
        msg: KeyedQuiltMessage.KeyDigestRequest<K>,
    ) {
        val summaries = stateMutex.withLock {
            refreshAllSummariesLockedSync()
            val filter = msg.keys?.toSet()
            localSummaries
                .filter { (k, v) -> v.priority >= 2 && (filter == null || k in filter) }
                .mapValues { (_, summary) ->
                    KeyDigestSummary(priority = summary.priority, stateRoot = summary.stateRoot)
                }
        }
        sendMessage(sender, KeyedQuiltMessage.KeyDigest(summaries))
    }

    private suspend fun handleKeyDigest(sender: PeerId, msg: KeyedQuiltMessage.KeyDigest<K>) {
        val local = stateMutex.withLock { localSummaries.toMap() }
        for ((key, remoteSummary) in msg.summaries) {
            val localSummary = local[key]
            if (localSummary == null || localSummary.stateRoot != remoteSummary.stateRoot) {
                enqueueSyncRequestIfAbsent(
                    sender = sender,
                    key = key,
                    priority = remoteSummary.priority,
                    watermark = localSummary?.watermark,
                    remoteStateRoot = remoteSummary.stateRoot,
                )
            }
        }
    }

    private suspend fun handleSyncRequest(sender: PeerId, msg: KeyedQuiltMessage.SyncRequest<K>) {
        enqueueOutboundSync(msg.priority) {
            val binding = provider.openBinding(msg.key) ?: return@enqueueOutboundSync
            val (payload, isFull) =
                binding.use {
                    val wm = msg.watermark
                    val slice = if (wm != null) it.encodeSliceSince(wm) else null
                    if (slice != null) {
                        slice to false
                    } else {
                        it.encodeFullState() to true
                    }
                }
            val signature = signOutbound?.invoke(msg.key, payload)
            sendMessage(
                sender,
                KeyedQuiltMessage.SyncResponse(
                    key = msg.key,
                    priority = msg.priority,
                    payload = payload,
                    isFullState = isFull,
                    signature = signature,
                ),
            )
        }
    }

    private suspend fun handleSyncResponse(
        sender: PeerId,
        msg: KeyedQuiltMessage.SyncResponse<K>,
    ) {
        val expectedEntry = stateMutex.withLock { inFlightSyncRequests[sender to msg.key] }
        val coalesceKey = SyncResponseCoalesceKey(sender, msg.key)
        enqueueInboundSync(msg.priority, coalesceKey = coalesceKey) {
            try {
                if (!canMergeInbound(sender, msg.key)) return@enqueueInboundSync
                if (
                    verifyInbound != null &&
                        !verifyInbound(sender, msg.key, msg.payload, msg.signature)
                ) {
                    return@enqueueInboundSync
                }
                var shouldEscalateToFullSync = false
                val outcome =
                    withKeyLock(msg.key) {
                        val binding = provider.openBinding(msg.key) ?: return@withKeyLock null
                        val res = binding.use { it.decodeAndMerge(msg.payload) }
                        stateMutex.withLock {
                            val requestKey = sender to msg.key
                            val matchesInFlight =
                                expectedEntry != null &&
                                    inFlightSyncRequests[requestKey]?.token == expectedEntry.token
                            if (matchesInFlight) {
                                inFlightSyncRequests.remove(requestKey)
                            }
                            updateSummaryLocked(msg.key, res.summary)
                            val currentLocalRoot = localSummaries[msg.key]?.stateRoot
                            if (res.changed) {
                                noopRecoveryStates.remove(requestKey)
                                dirtyDeliveredKeys.add(msg.key)
                                deliveredGossipSignal.trySend(Unit)
                                resetAntiEntropyLocked()
                            } else if (
                                matchesInFlight &&
                                    expectedEntry.localStateRoot != null &&
                                    expectedEntry.remoteStateRoot != null
                            ) {
                                val roots =
                                    MismatchedRoots(
                                        localRoot = expectedEntry.localStateRoot,
                                        remoteRoot = expectedEntry.remoteStateRoot,
                                    )
                                if (currentLocalRoot != expectedEntry.localStateRoot) {
                                    if (noopRecoveryStates[requestKey]?.roots == roots) {
                                        noopRecoveryStates.remove(requestKey)
                                    }
                                } else if (msg.isFullState || expectedEntry.isFullStateFallback) {
                                    if (
                                        sender in seam.peers.value &&
                                            (config.maxNoopSlicesBeforeFullSync > 0 ||
                                                expectedEntry.isFullStateFallback)
                                    ) {
                                        noopRecoveryStates[requestKey] =
                                            NoopRecoveryState(
                                                roots = roots,
                                                noopSliceCount = config.maxNoopSlicesBeforeFullSync,
                                                fullSyncAttempted = true,
                                            )
                                    }
                                } else if (
                                    config.maxNoopSlicesBeforeFullSync > 0 &&
                                        sender in seam.peers.value
                                ) {
                                    val prev = noopRecoveryStates[requestKey]
                                    if (!(prev?.roots == roots && prev.fullSyncAttempted)) {
                                        val count =
                                            (if (prev?.roots == roots) prev.noopSliceCount else 0) +
                                                1
                                        if (count >= config.maxNoopSlicesBeforeFullSync) {
                                            noopRecoveryStates[requestKey] =
                                                NoopRecoveryState(
                                                    roots = roots,
                                                    noopSliceCount = count,
                                                    fullSyncAttempted = true,
                                                )
                                            inFlightSyncRequests[requestKey] =
                                                InFlightSyncRequest(
                                                    token = nextSyncRequestToken++,
                                                    mark = TimeSource.Monotonic.markNow(),
                                                    localStateRoot = roots.localRoot,
                                                    remoteStateRoot = roots.remoteRoot,
                                                    isFullStateFallback = true,
                                                )
                                            shouldEscalateToFullSync = true
                                        } else {
                                            noopRecoveryStates[requestKey] =
                                                NoopRecoveryState(
                                                    roots = roots,
                                                    noopSliceCount = count,
                                                    fullSyncAttempted = false,
                                                )
                                        }
                                    }
                                }
                            }
                        }
                        res
                    } ?: return@enqueueInboundSync
                if (shouldEscalateToFullSync) {
                    enqueueOutboundSync(msg.priority) {
                        sendMessage(
                            sender,
                            KeyedQuiltMessage.SyncRequest(
                                key = msg.key,
                                priority = msg.priority,
                                watermark = null,
                            ),
                        )
                    }
                }
                if (outcome.changed) {
                    onInboundMerged?.invoke(sender, msg.key, null, msg.signature)
                }
            } finally {
                if (expectedEntry != null) {
                    stateMutex.withLock {
                        if (inFlightSyncRequests[sender to msg.key]?.token == expectedEntry.token) {
                            inFlightSyncRequests.remove(sender to msg.key)
                        }
                    }
                }
            }
        }
    }

    private suspend fun flushDeliveredGossip() {
        val payload = stateMutex.withLock {
            deliveredGossipSignal.tryReceive()
            if (dirtyDeliveredKeys.isEmpty()) return
            val map = mutableMapOf<K, VersionVector>()
            for (key in dirtyDeliveredKeys) {
                localSummaries[key]?.let { map[key] = it.watermark.delivered }
            }
            dirtyDeliveredKeys.clear()
            if (map.isEmpty()) return
            KeyedQuiltMessage.Delivered(map)
        }
        broadcastMessage(payload)
    }

    private suspend fun handleDeliveredRequest(
        sender: PeerId,
        msg: KeyedQuiltMessage.DeliveredRequest<K>,
    ) {
        val map = stateMutex.withLock {
            buildMap {
                for (key in msg.keys) {
                    localSummaries[key]?.let { put(key, it.watermark.delivered) }
                }
            }
        }
        if (map.isNotEmpty()) {
            sendMessage(sender, KeyedQuiltMessage.Delivered(map))
        }
    }

    private suspend fun handleDelivered(sender: PeerId, msg: KeyedQuiltMessage.Delivered<K>) {
        val cutsToCompact = mutableListOf<Pair<K, CutFrontier>>()

        stateMutex.withLock {
            val senderMap = peerDelivered.getOrPut(sender) { mutableMapOf() }
            val livePeers = seam.peers.value

            for ((key, vv) in msg.delivered) {
                senderMap[key] = vv
                val prevFrontier = frontierMax[key] ?: VersionVector.EMPTY
                val newFrontier = maxVersionVector(prevFrontier, vv)
                val localVv = localSummaries[key]?.watermark?.delivered ?: VersionVector.EMPTY
                val finalFrontier = maxVersionVector(newFrontier, localVv)
                frontierMax[key] = finalFrontier

                val liveVectors = mutableListOf<VersionVector>()
                liveVectors.add(localVv)
                for (peer in livePeers) {
                    if (peer != seam.selfId) {
                        val peerVv = peerDelivered[peer]?.get(key)
                        if (peerVv != null) {
                            liveVectors.add(peerVv)
                        }
                    }
                }
                val stableCut = minVersionVectors(liveVectors)
                val newCut = CutFrontier(stableCut = stableCut, frontierMax = finalFrontier)
                val prevCut = lastCutFrontier[key]
                if (prevCut == null || newCut != prevCut) {
                    lastCutFrontier[key] = newCut
                    cutsToCompact.add(key to newCut)
                    _cutFrontierUpdates.tryEmit(key to newCut)
                }
            }
        }

        for ((key, cut) in cutsToCompact) {
            val compactDelta =
                withKeyLock(key) {
                    val binding = provider.openBinding(key) ?: return@withKeyLock null
                    binding.use { it.compact(cut) }
                }
            if (compactDelta != null) {
                apply(key, compactDelta)
            }
        }
    }

    private suspend fun enqueueInboundSync(
        priority: Int,
        coalesceKey: Any? = null,
        action: suspend () -> Unit,
    ) {
        val replaced = inboundSyncMutex.withLock {
            var didReplace = false
            if (coalesceKey != null) {
                val existingIdx = inboundSyncQueue.indexOfFirst { it.coalesceKey == coalesceKey }
                if (existingIdx >= 0) {
                    inboundSyncQueue.removeAt(existingIdx)
                    didReplace = true
                }
            }
            val task = PrioritizedTask(priority, taskOrderSeq++, coalesceKey, action)
            val idx = inboundSyncQueue.binarySearch(task).let { if (it < 0) -it - 1 else it }
            inboundSyncQueue.add(idx, task)
            didReplace
        }
        if (!replaced) {
            inboundSyncSignal.trySend(Unit)
        }
    }

    private suspend fun enqueueOutboundSync(
        priority: Int,
        coalesceKey: Any? = null,
        action: suspend () -> Unit,
    ) {
        val replaced = outboundSyncMutex.withLock {
            var didReplace = false
            if (coalesceKey != null) {
                val existingIdx = outboundSyncQueue.indexOfFirst { it.coalesceKey == coalesceKey }
                if (existingIdx >= 0) {
                    outboundSyncQueue.removeAt(existingIdx)
                    didReplace = true
                }
            }
            val task = PrioritizedTask(priority, taskOrderSeq++, coalesceKey, action)
            val idx = outboundSyncQueue.binarySearch(task).let { if (it < 0) -it - 1 else it }
            outboundSyncQueue.add(idx, task)
            didReplace
        }
        if (!replaced) {
            outboundSyncSignal.trySend(Unit)
        }
    }

    private suspend fun runSyncWorker(
        mutex: Mutex,
        queue: MutableList<PrioritizedTask>,
        signal: Channel<Unit>,
    ) {
        for (ignored in signal) {
            while (job.isActive) {
                val task = mutex.withLock { queue.removeFirstOrNull() } ?: break
                runSuspendCatching { task.action() }
            }
        }
    }

    private suspend fun broadcastMessage(msg: KeyedQuiltMessage<K>) {
        if (!job.isActive) return
        val bytes = cbor.encodeToByteArray(messageSerializer, msg)
        runSuspendCatching { seam.broadcast(bytes) }
    }

    private suspend fun sendMessage(peer: PeerId, msg: KeyedQuiltMessage<K>) {
        if (!job.isActive) return
        val bytes = cbor.encodeToByteArray(messageSerializer, msg)
        runSuspendCatching { seam.sendTo(peer, bytes) }
    }

    private fun hasRemotePeers(peers: Set<PeerId> = seam.peers.value): Boolean = peers.any {
        it != seam.selfId
    }

    override fun close() {
        job.cancel()
        inboundSyncSignal.close()
        outboundSyncSignal.close()
        ackBatchSignal.close()
        deliveredGossipSignal.close()
        antiEntropySignal.close()
    }

    private fun entryHash(key: K, summary: EntitySyncSummary): Long {
        val h1 = splitMix64(fnv1a64(cbor.encodeToByteArray(keySerializer, key)))
        val h2 = splitMix64(summary.stateRoot)
        return splitMix64(h1 xor h2)
    }

    private fun maxVersionVector(a: VersionVector, b: VersionVector): VersionVector {
        if (a.entries.isEmpty()) return b
        if (b.entries.isEmpty()) return a
        val result = a.entries.toMutableMap()
        for ((replica, seq) in b.entries) {
            val prev = result[replica] ?: 0L
            if (seq > prev) result[replica] = seq
        }
        return VersionVector(result)
    }

    private fun minVersionVectors(vectors: List<VersionVector>): VersionVector {
        if (vectors.isEmpty()) return VersionVector.EMPTY
        if (vectors.size == 1) return vectors[0]
        val first = vectors[0]
        val result = mutableMapOf<ReplicaId, Long>()
        for ((replica, seq) in first.entries) {
            var minSeq = seq
            for (i in 1 until vectors.size) {
                val v = vectors[i].entries[replica] ?: 0L
                if (v < minSeq) minSeq = v
            }
            if (minSeq > 0L) {
                result[replica] = minSeq
            }
        }
        return VersionVector(result)
    }
}
