package io.github.ptitjes.lava.ui.contracts

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.foundation.DocId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * App-scoped registry bridging live [EditorMode] state and mode-change commands between active
 * [DocumentEditorScreen] presenters and the workbench shell (such as the compact document menu).
 */
@SingleIn(AppScope::class)
@Inject
public class DocumentModeRegistry {
    private data class Entry(
        val mode: EditorMode,
        val onSetMode: (EditorMode) -> Unit,
    )

    private val entries = MutableStateFlow<Map<DocId, Entry>>(emptyMap())

    public fun update(
        docId: DocId,
        mode: EditorMode,
        onSetMode: (EditorMode) -> Unit,
    ) {
        entries.update { current ->
            current + (docId to Entry(mode = mode, onSetMode = onSetMode))
        }
    }

    public fun clear(docId: DocId, onSetMode: (EditorMode) -> Unit) {
        entries.update { current ->
            val existing = current[docId]
            if (existing != null && existing.onSetMode === onSetMode) {
                current - docId
            } else {
                current
            }
        }
    }

    public fun observeMode(docId: DocId): Flow<EditorMode> =
        entries.map { it[docId]?.mode ?: EditorMode.Edit }.distinctUntilChanged()

    public fun setMode(docId: DocId, mode: EditorMode): Boolean {
        val handler = entries.value[docId]?.onSetMode ?: return false
        handler(mode)
        return true
    }
}
