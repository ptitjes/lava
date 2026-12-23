package io.github.ptitjes.lava.ui.contracts

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.text.base.BlockId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * App-scoped registry bridging live editor [TocSnapshot] updates and heading-reveal commands
 * between active [DocumentEditorScreen] presenters and the workbench Outline inspector.
 */
@SingleIn(AppScope::class)
@Inject
public class DocumentOutlineRegistry {
    private data class Entry(
        val snapshot: TocSnapshot,
        val onRevealHeading: (BlockId) -> Unit,
    )

    private val entries = MutableStateFlow<Map<DocId, Entry>>(emptyMap())

    public fun update(
        docId: DocId,
        snapshot: TocSnapshot,
        onRevealHeading: (BlockId) -> Unit,
    ) {
        entries.update { current ->
            current + (docId to Entry(snapshot = snapshot, onRevealHeading = onRevealHeading))
        }
    }

    public fun clear(docId: DocId, onRevealHeading: (BlockId) -> Unit) {
        entries.update { current ->
            val existing = current[docId]
            if (existing != null && existing.onRevealHeading === onRevealHeading) {
                current - docId
            } else {
                current
            }
        }
    }

    public fun observeTocSnapshot(docId: DocId): Flow<TocSnapshot> =
        entries.map { it[docId]?.snapshot ?: TocSnapshot() }.distinctUntilChanged()

    public fun revealHeading(docId: DocId, blockId: BlockId): Boolean {
        val handler = entries.value[docId]?.onRevealHeading ?: return false
        handler(blockId)
        return true
    }
}
