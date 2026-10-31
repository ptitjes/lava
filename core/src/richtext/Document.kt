package io.github.ptitjes.lava.core.richtext

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Base reactive document abstraction managing an underlying [Quilted] CRDT state [S].
 *
 * Provides reactive observable flows:
 * - [stateFlow]: continuously updates with the latest document state [S]
 * - [patches]: emits minimal delta [Patch] for local mutations and undo/redo
 * - [mutations]: emits the new state [S] whenever modified by local edits or remote merges
 *
 * Exposes single-peer undo/redo operations and transactional grouping, while encapsulating
 * internal CRDT identifiers.
 */
public abstract class Document<S : Quilted<S>>(
    public val replicaId: ReplicaId,
    initialState: S,
) {
    protected val _stateFlow: MutableStateFlow<S> = MutableStateFlow(initialState)
    public val stateFlow: StateFlow<S> = _stateFlow.asStateFlow()

    public val state: S
        get() = _stateFlow.value

    protected val _patches: MutableSharedFlow<Patch<S>> = MutableSharedFlow(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    public val patches: SharedFlow<Patch<S>> = _patches.asSharedFlow()

    protected val _mutations: MutableSharedFlow<S> = MutableSharedFlow(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    public val mutations: SharedFlow<S> = _mutations.asSharedFlow()

    public abstract fun text(): String
    public abstract val length: Int

    public abstract fun canUndo(): Boolean
    public abstract fun canRedo(): Boolean
    public abstract fun undo(): Boolean
    public abstract fun redo(): Boolean
    public abstract fun flushActiveGroup()
    public abstract fun <R> transact(block: () -> R): R

    /**
     * Merge a remote state into this document.
     * Emits the merged state to [mutations] and updates [stateFlow] if changed.
     *
     * @return true if the local state changed as a result of the merge
     */
    public fun piece(remoteState: S): Boolean {
        val prior = state
        val merged = prior.piece(remoteState)
        if (merged != prior) {
            _stateFlow.value = merged
            _mutations.tryEmit(merged)
            return true
        }
        return false
    }

    /**
     * Apply a remote delta patch to this document.
     * Emits the merged state to [mutations] and updates [stateFlow] if changed.
     *
     * @return true if the local state changed as a result of applying the patch
     */
    public fun applyPatch(patch: Patch<S>): Boolean {
        return piece(patch.delta)
    }

    /**
     * Helper to record a local mutation: updates state, emits patch, and emits to mutations.
     */
    protected fun updateLocalState(newState: S, patch: Patch<S>) {
        _stateFlow.value = newState
        _patches.tryEmit(patch)
        _mutations.tryEmit(newState)
    }
}
