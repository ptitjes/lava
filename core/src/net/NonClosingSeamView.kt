package io.github.ptitjes.lava.core.net

import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.core.SeamState
import us.tractat.kuilt.core.Swatch
import us.tractat.kuilt.core.TransportCapability
import us.tractat.kuilt.session.admit.AdmitMessage

/**
 * A [Seam] view that delegates all state, incoming frames, and sends to an underlying transport
 * [Seam], but intercepts [close] so that tearing down or re-adopting a higher-level
 * [us.tractat.kuilt.session.SeamRoom] does not close the underlying transport fabric.
 */
@OptIn(ExperimentalAtomicApi::class)
public class NonClosingSeamView(
    public val delegate: Seam,
    private val scope: CoroutineScope? = null,
) : Seam {
    private class GenerationState(
        val channel: Channel<Swatch>,
        val active: AtomicBoolean = AtomicBoolean(true),
        val receivedAdmitFromRemote: AtomicBoolean = AtomicBoolean(false),
    )

    private val currentGeneration =
        AtomicReference<GenerationState?>(
            if (scope != null) GenerationState(Channel(Channel.UNLIMITED)) else null,
        )

    private val forwardJob: Job? = scope?.launch {
        delegate.incoming.collect { swatch ->
            val gen = currentGeneration.load()
            if (gen != null && gen.active.load()) {
                if (
                    swatch.sender != null &&
                        swatch.sender != delegate.selfId &&
                        AdmitMessage.isAdmitFrame(swatch.toByteArray())
                ) {
                    gen.receivedAdmitFromRemote.store(true)
                }
                gen.channel.trySend(swatch)
            }
        }
    }

    override val selfId: PeerId
        get() = delegate.selfId

    override val peers: StateFlow<Set<PeerId>>
        get() = delegate.peers

    override val state: StateFlow<SeamState>
        get() = delegate.state

    override val incoming: Flow<Swatch>
        get() {
            val gen = currentGeneration.load()
            return gen?.channel?.receiveAsFlow() ?: delegate.incoming
        }

    override val maxPayloadBytes: Int?
        get() = delegate.maxPayloadBytes

    override val capability: StateFlow<TransportCapability>
        get() = delegate.capability

    public fun deactivateCurrent() {
        val old = currentGeneration.exchange(null)
        if (old != null) {
            old.active.store(false)
            old.channel.close()
        }
    }

    public fun nextGeneration(): Seam {
        val newGen = GenerationState(Channel(Channel.UNLIMITED))
        val old = currentGeneration.exchange(newGen)
        if (old != null) {
            old.active.store(false)
            old.channel.close()
        }
        return object : Seam {
            override val selfId: PeerId
                get() = delegate.selfId

            override val peers: StateFlow<Set<PeerId>>
                get() = delegate.peers

            override val state: StateFlow<SeamState>
                get() = delegate.state

            override val incoming: Flow<Swatch> = newGen.channel.receiveAsFlow()
            override val maxPayloadBytes: Int?
                get() = delegate.maxPayloadBytes

            override val capability: StateFlow<TransportCapability>
                get() = delegate.capability

            override suspend fun broadcast(payload: ByteArray) {
                if (newGen.active.load()) {
                    delegate.broadcast(payload)
                    if (
                        !newGen.receivedAdmitFromRemote.load() && AdmitMessage.isAdmitFrame(payload)
                    ) {
                        scope?.launch {
                            var attempts = 0
                            while (
                                newGen.active.load() &&
                                    !newGen.receivedAdmitFromRemote.load() &&
                                    attempts < 30
                            ) {
                                delay(50.milliseconds)
                                attempts++
                                if (
                                    newGen.active.load() && !newGen.receivedAdmitFromRemote.load()
                                ) {
                                    val _ = runCatching { delegate.broadcast(payload) }
                                }
                            }
                        }
                    }
                }
            }

            override suspend fun sendTo(peer: PeerId, payload: ByteArray) {
                if (newGen.active.load()) delegate.sendTo(peer, payload)
            }

            override suspend fun close(reason: CloseReason) {
                newGen.active.store(false)
                newGen.channel.close()
            }
        }
    }

    public fun shutdown() {
        forwardJob?.cancel()
        deactivateCurrent()
    }

    override suspend fun broadcast(payload: ByteArray) {
        delegate.broadcast(payload)
    }

    override suspend fun sendTo(peer: PeerId, payload: ByteArray) {
        delegate.sendTo(peer, payload)
    }

    override suspend fun close(reason: CloseReason) {
        // Intentionally no-op on the underlying delegate to allow room re-adoption
    }

    public suspend fun closeUnderlying(reason: CloseReason = CloseReason.Normal) {
        shutdown()
        delegate.close(reason)
    }
}
