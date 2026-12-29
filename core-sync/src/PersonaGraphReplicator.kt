package io.github.ptitjes.lava.core.sync

import io.github.ptitjes.lava.core.foundation.LavaCbor
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.identity.IdentityStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.identity.PersonaStatement

/** Tag `0x02` wire frame carrying [PersonaStatement.wire] blobs on the User Channel. */
@Serializable
private data class PersonaGraphMessage(
    public val statements: List<ByteArray>,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PersonaGraphMessage) return false
        if (statements.size != other.statements.size) return false
        return statements.indices.all { index ->
            statements[index].contentEquals(other.statements[index])
        }
    }

    override fun hashCode(): Int {
        var result = 1
        for (blob in statements) {
            result = 31 * result + blob.contentHashCode()
        }
        return result
    }
}

/**
 * Replicates [us.tractat.kuilt.identity.PersonaGraph] statements across personal devices on the
 * `Personal Sync Room` `User Channel` (`lava:user:<personaId>`) over
 * [us.tractat.kuilt.core.MuxSeam] tag `0x02`.
 */
@OptIn(ExperimentalSerializationApi::class)
internal class PersonaGraphReplicator(
    private val seam: Seam,
    private val identityStore: IdentityStore,
    scope: CoroutineScope,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {

    private val replicatorJob = SupervisorJob(scope.coroutineContext[Job])
    private val replicatorScope = scope + replicatorJob + dispatcher
    private val mutex = Mutex()

    private val peerKnownHashes = mutableMapOf<PeerId, Set<String>>()
    private var lastKnownPeers: Set<PeerId> = emptySet()

    init {
        replicatorScope.launch(start = CoroutineStart.UNDISPATCHED) {
            seam.incoming.collect { swatch ->
                runSuspendCatching {
                    val message =
                        LavaCbor.decodeFromByteArray(
                            PersonaGraphMessage.serializer(),
                            swatch.toByteArray(),
                        )
                    handleIncoming(swatch.sender, message)
                }
            }
        }

        replicatorScope.launch(start = CoroutineStart.UNDISPATCHED) {
            seam.peers.collect { peers ->
                val remotePeers = peers.filter { it != seam.selfId }.toSet()
                mutex.withLock {
                    val removed = lastKnownPeers - remotePeers
                    for (left in removed) {
                        peerKnownHashes.remove(left)
                    }
                    lastKnownPeers = remotePeers
                }
                if (remotePeers.isNotEmpty()) {
                    syncWithPeers()
                }
            }
        }

        replicatorScope.launch(start = CoroutineStart.UNDISPATCHED) {
            identityStore.personaGraph.collect { graph ->
                if (graph != null) {
                    syncWithPeers()
                }
            }
        }
    }

    private suspend fun handleIncoming(sender: PeerId?, message: PersonaGraphMessage) {
        if (message.statements.isEmpty()) return
        val incomingHashes =
            message.statements
                .mapNotNull { wire ->
                    runCatching { PersonaStatement.decode(wire)?.hash?.bytes?.toHexString() }
                        .getOrNull()
                }
                .toSet()

        if (sender != null && incomingHashes.isNotEmpty()) {
            mutex.withLock {
                peerKnownHashes[sender] = peerKnownHashes[sender].orEmpty() + incomingHashes
            }
        }

        runSuspendCatching { identityStore.mergePersonaStatements(message.statements) }
        syncWithPeers()
    }

    private suspend fun syncWithPeers() {
        val blobs = runSuspendCatching {
            identityStore.exportLocalPersonaStatements()
        }
            .getOrNull()
            .orEmpty()
        if (blobs.isEmpty()) return

        val localHashes =
            blobs
                .mapNotNull { wire ->
                    runCatching { PersonaStatement.decode(wire)?.hash?.bytes?.toHexString() }
                        .getOrNull()
                }
                .toSet()
        if (localHashes.isEmpty()) return

        val targetsWithPrevious = mutex.withLock {
            val remotePeers = seam.peers.value.filter { it != seam.selfId }
            val selected = mutableListOf<Pair<PeerId, Set<String>>>()
            for (peer in remotePeers) {
                val known = peerKnownHashes[peer].orEmpty()
                if (localHashes.any { it !in known }) {
                    selected.add(peer to known)
                    peerKnownHashes[peer] = known + localHashes
                }
            }
            selected
        }

        if (targetsWithPrevious.isEmpty()) return

        val bytes =
            LavaCbor.encodeToByteArray(
                PersonaGraphMessage.serializer(),
                PersonaGraphMessage(blobs),
            )
        for ((peer, previousKnown) in targetsWithPrevious) {
            val sendResult = runSuspendCatching { seam.sendTo(peer, bytes) }
            if (sendResult.isFailure) {
                mutex.withLock {
                    if (previousKnown.isEmpty()) {
                        peerKnownHashes.remove(peer)
                    } else {
                        peerKnownHashes[peer] = previousKnown
                    }
                }
            }
        }
    }

    override fun close() {
        replicatorJob.cancel()
    }

    public companion object {
        public const val TAG_PERSONA_GRAPH: Byte = 0x02
    }
}
