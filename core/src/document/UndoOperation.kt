package io.github.ptitjes.lava.core.document

/**
 * Descriptor interface for operations managed by [UndoManager].
 *
 * Provides boundaries and metadata used for burst coalescing, punctuation breaks, and caret jump
 * detection.
 */
internal interface UndoOperation<E> {
    val kind: E
    val timestamp: Long
    val index: Int
    val text: String?
}
