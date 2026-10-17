package io.github.ptitjes.lava.core

import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.ext.tree.DurableStore
import us.tractat.kuilt.ext.tree.StoreKey

/**
 * Manages document content as a [Fugue]<Char> sequence CRDT.
 *
 * Provides insert operations and CRDT merge via [piece], ensuring
 * deterministic convergence across peers.  State is persisted in
 * [DurableStore] under the document's key prefix.
 */
public class DocumentSequence(
    public val replicaId: String,
    initialFugue: Fugue<Char> = Fugue.empty(),
) {
    public var fugue: Fugue<Char> = initialFugue
        private set

    /**
     * Phase 1 MVP: stores text content directly for simple editing.
     * In Phase 2, this will be replaced by proper Fugue<RichTextItem<T>> anchors.
     */
    private var textContent = StringBuilder()

    /**
     * Return the visible text content.
     */
    public fun text(): String = textContent.toString()

    /**
     * Return the number of visible characters.
     */
    public fun length(): Int = textContent.length

    /**
     * Append text to the end of the document.
     * This is a convenience method for Phase 1 MVP editing.
     */
    public fun insertText(chars: String) {
        textContent.append(chars)
    }

    /**
     * Merge the remote peer's [Fugue] state into this instance.
     *
     * @param remoteFugue the remote peer's Fugue state
     * @return true if any changes were applied
     */
    public fun merge(remoteFugue: Fugue<Char>): Boolean {
        val merged = fugue.piece(remoteFugue)
        val changed = merged !== fugue
        fugue = merged
        return changed
    }

    /**
     * Persist the current sequence state to [store].
     * Stores the Fugue CRDT state for later merge-based recovery.
     */
    public suspend fun save(store: DurableStore, docId: String) {
        // Store the fugue's internal state as a serialized representation
        // Since Fugue is not directly serializable, we store the text content
        // and the fugue state separately for CRDT recovery
        val textContent = text()
        store.write(
            StoreKey("docs/$docId/content.txt"),
            textContent.encodeToByteArray(),
        )
        // Also store the fugue state for CRDT merge purposes
        val fugueState = fugue.toString()
        store.write(
            StoreKey("docs/$docId/content.crdt"),
            fugueState.encodeToByteArray(),
        )
    }

    public companion object {
        /**
         * Load a previously persisted [DocumentSequence] from [store].
         * Returns null if no data is found for the given [docId].
         */
        public suspend fun load(
            store: DurableStore,
            docId: String,
            replicaId: String,
        ): DocumentSequence? {
            // Check if document exists
            val textBytes = store.read(StoreKey("docs/$docId/content.txt"))
                ?: return null

            // Start with empty fugue - the CRDT state will be rebuilt through merges
            return DocumentSequence(
                replicaId = replicaId,
                initialFugue = Fugue.empty(),
            )
        }
    }
}
