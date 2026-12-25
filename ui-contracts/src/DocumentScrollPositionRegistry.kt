package io.github.ptitjes.lava.ui.contracts

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.foundation.DocId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Persisted scroll viewport coordinates for an opened document editor. */
public data class EditorScrollPosition(
    public val firstVisibleItemIndex: Int = 0,
    public val firstVisibleItemScrollOffset: Int = 0,
) {
    public companion object {
        public val ZERO: EditorScrollPosition = EditorScrollPosition()
    }
}

/**
 * App-scoped registry preserving per-document [EditorScrollPosition] across tab and document
 * switches when [DocumentEditorScreen] leaves and re-enters composition.
 */
@SingleIn(AppScope::class)
@Inject
public class DocumentScrollPositionRegistry {
    private val positions = MutableStateFlow<Map<DocId, EditorScrollPosition>>(emptyMap())

    public fun get(docId: DocId): EditorScrollPosition =
        positions.value[docId] ?: EditorScrollPosition.ZERO

    public fun update(docId: DocId, position: EditorScrollPosition) {
        positions.update { current ->
            if (current[docId] == position) {
                current
            } else {
                current + (docId to position)
            }
        }
    }
}
