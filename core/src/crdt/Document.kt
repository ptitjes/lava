package io.github.ptitjes.lava.core.crdt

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
 * Base reactive document abstraction managing an underlying [Quilted] CRDT state [S],
 * an immutable [BlockRope] snapshot [R], and a transactional editing receiver [E].
 *
 * Provides reactive observable flows:
 * - [state]: continuously updates with the latest document CRDT state [S]
 * - [rope]: continuously updates with the latest immutable [BlockRope] snapshot [R]
 * - [patches]: emits minimal delta [Patch] for local mutations and undo/redo
 * - [mutations]: emits the new state [S] whenever modified by local edits or remote merges
 *
 * Exposes transactional editing via [edit] and single-peer undo/redo operations, while encapsulating
 * internal CRDT identifiers.
 */
public abstract class Document<S : Quilted<S>, out R : BlockRope<*>, E>(
    public val replicaId: ReplicaId,
    initialState: S,
    initialRope: R,
) : AutoCloseable {

    protected val _stateFlow: MutableStateFlow<S> = MutableStateFlow(initialState)
    public open val state: StateFlow<S> = _stateFlow.asStateFlow()
    public val stateFlow: StateFlow<S> get() = state

    public open val currentState: S
        get() = _stateFlow.value

    private val _ropeFlow: MutableStateFlow<@UnsafeVariance R> = MutableStateFlow(initialRope)
    public open val rope: StateFlow<R> = _ropeFlow.asStateFlow()
    public val ropeFlow: StateFlow<R> get() = rope

    public open val currentRope: R
        get() = _ropeFlow.value

    protected val _patches: MutableSharedFlow<Patch<S>> = MutableSharedFlow(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    public open val patches: SharedFlow<Patch<S>> = _patches.asSharedFlow()

    protected val _mutations: MutableSharedFlow<S> = MutableSharedFlow(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    public open val mutations: SharedFlow<S> = _mutations.asSharedFlow()

    public open fun text(): String = currentRope.text()
    public open val length: Int get() = currentRope.length

    public abstract fun <T> edit(coalesce: Boolean = true, block: E.() -> T): T

    public abstract fun canUndo(): Boolean
    public abstract fun canRedo(): Boolean
    public abstract fun undo(): Boolean
    public abstract fun redo(): Boolean
    public abstract fun flushActiveGroup()
    public abstract fun <T> transact(block: () -> T): T

    override fun close() {
        flushActiveGroup()
    }

    /**
     * Rebuild the rope snapshot from a newly merged or compacted CRDT state [newState].
     */
    protected abstract fun rebuildRope(newState: S): @UnsafeVariance R

    /**
     * Update the current rope snapshot directly.
     */
    protected fun setRopeSnapshot(newRope: @UnsafeVariance R) {
        _ropeFlow.value = newRope
    }

    /**
     * Merge a remote state into this document.
     * Rebuilds [rope], emits the merged state to [mutations], and updates [state] if changed.
     *
     * @return true if the local state changed as a result of the merge
     */
    public open fun piece(remoteState: S): Boolean {
        val prior = currentState
        val merged = prior.piece(remoteState)
        if (merged != prior) {
            val newRope = rebuildRope(merged)
            _stateFlow.value = merged
            _ropeFlow.value = newRope
            _mutations.tryEmit(merged)
            return true
        }
        return false
    }

    /**
     * Apply a remote delta patch to this document.
     * Rebuilds [rope], emits the merged state to [mutations], and updates [state] if changed.
     *
     * @return true if the local state changed as a result of applying the patch
     */
    public open fun applyPatch(patch: Patch<S>): Boolean {
        return piece(patch.delta)
    }

    /**
     * Helper to record a local mutation: updates state and rope, emits patch, and emits to mutations.
     */
    protected fun updateLocalState(newState: S, newRope: @UnsafeVariance R, patch: Patch<S>) {
        _stateFlow.value = newState
        _ropeFlow.value = newRope
        _patches.tryEmit(patch)
        _mutations.tryEmit(newState)
    }

    /**
     * Helper to record a local mutation while rebuilding the rope from [newState].
     */
    protected fun updateLocalState(newState: S, patch: Patch<S>) {
        updateLocalState(newState, rebuildRope(newState), patch)
    }
}
