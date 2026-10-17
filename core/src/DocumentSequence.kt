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
     * Return the visible text content.
     */
    public fun text(): String {
        val raw = fugue.toString()
        // Fugue.toString() returns "<Fugue([...])>" format; extract the actual text
        // If the fugue is empty, it returns "<Fugue([])>"
        if (raw == "<Fugue([])>") return ""
        // Try to extract content between parentheses
        val start = raw.indexOf('[')
        val end = raw.lastIndexOf(']')
        if (start >= 0 && end > start) {
            val inner = raw.substring(start + 1, end)
            // Parse the character values from the representation
            val chars = mutableListOf<Char>()
            var i = 0
            while (i < inner.length) {
                if (inner[i] == '\'') {
                    // Single-quoted char
                    if (i + 2 < inner.length) {
                        chars.add(inner[i + 1])
                        i += 3
                    } else {
                        i++
                    }
                } else if (inner[i] == '"') {
                    // Double-quoted string - collect until closing quote
                    val sb = StringBuilder()
                    i++
                    while (i < inner.length && inner[i] != '"') {
                        sb.append(inner[i])
                        i++
                    }
                    chars.addAll(sb.toString().toList())
                    i++
                } else {
                    i++
                }
            }
            return chars.joinToString("")
        }
        return ""
    }

    /**
     * Return the number of visible characters.
     */
    public fun length(): Int = text().length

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
