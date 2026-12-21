package io.github.ptitjes.lava.ui.editor

import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.editor.controller.BaseEditorController
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.presence.PresenceService
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.CaretAnchor
import io.github.ptitjes.lava.core.tree.TreeNodeItemState
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.core.tree.navigation.DocumentUrlHelper
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen
import io.github.ptitjes.lava.ui.contracts.StageEditorController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Unified document session contract representing an active editing and presence session over a
 * stage-specific [StageEditorController] and domain stores.
 */
public interface DocumentSession {
    public val docId: DocId
    public val rootId: RootId
    public val docIdString: String
        get() = docId.value

    public val rootIdString: String
        get() = rootId.value

    public val stageController: StageEditorController
    public val baseController: BaseEditorController<*, *, *, *>
        get() = stageController.baseController

    public val documentStore: DocumentStore
    public val presenceService: PresenceService
    public val treeStore: TreeStore
    public val coroutineScope: CoroutineScope

    public fun insertText(offset: Int, text: String)

    public fun deleteText(offset: Int, length: Int)

    public fun undo()

    public fun redo()

    public fun save()

    public fun setEditorMode(mode: EditorMode)

    public fun setCollapsedCaret(offset: Int)

    public fun setSelection(start: Int, end: Int)

    public fun broadcastCaret(
        offset: Int,
        selectionStart: Int? = null,
        selectionEnd: Int? = null,
        anchor: CaretAnchor? = null,
        selectionStartAnchor: CaretAnchor? = null,
        selectionEndAnchor: CaretAnchor? = null,
    )

    public fun revealHeading(blockId: BlockId)

    public fun revealEntity(iriOrFragment: String): Boolean

    public fun navigateToFragment(fragment: String): Boolean

    public fun buildCanonicalUrl(fragment: String?): String

    public fun buildPathAlias(fragment: String?): String

    public fun renameDocument(newTitle: String, treeNodes: List<TreeNodeItemState>)

    public fun clearRevealRequest()
}

public class DefaultDocumentSession(
    override val docId: DocId,
    override val rootId: RootId,
    override val stageController: StageEditorController,
    override val documentStore: DocumentStore,
    override val presenceService: PresenceService,
    override val treeStore: TreeStore,
    override val coroutineScope: CoroutineScope,
) : DocumentSession {

    override fun insertText(offset: Int, text: String) {
        baseController.setCollapsedCaret(offset)
        baseController.typeText(text)
        baseController.document.flushActiveGroup()
    }

    override fun deleteText(offset: Int, length: Int) {
        baseController.setSelection(offset, offset + length, triggerInlineBarSettle = false)
        baseController.deleteBackward()
        baseController.document.flushActiveGroup()
    }

    override fun undo() {
        baseController.undo()
    }

    override fun redo() {
        baseController.redo()
    }

    override fun save() {
        coroutineScope.launch {
            documentStore.saveDocument(docId)
        }
    }

    override fun setEditorMode(mode: EditorMode) {
        baseController.setMode(mode)
    }

    override fun setCollapsedCaret(offset: Int) {
        baseController.setCollapsedCaret(offset)
    }

    override fun setSelection(start: Int, end: Int) {
        baseController.setSelection(start, end)
    }

    override fun broadcastCaret(
        offset: Int,
        selectionStart: Int?,
        selectionEnd: Int?,
        anchor: CaretAnchor?,
        selectionStartAnchor: CaretAnchor?,
        selectionEndAnchor: CaretAnchor?,
    ) {
        coroutineScope.launch {
            presenceService.updateLocalCaret(
                docId = docId,
                offset = offset,
                anchor = anchor,
                selectionStart = selectionStart,
                selectionEnd = selectionEnd,
                selectionStartAnchor = selectionStartAnchor,
                selectionEndAnchor = selectionEndAnchor,
            )
        }
    }

    override fun revealHeading(blockId: BlockId) {
        when (val sc = stageController) {
            is StageEditorController.MarkdownStage -> sc.controller.revealHeading(blockId)
            is StageEditorController.MdLdStage -> sc.controller.revealHeading(blockId)
            is StageEditorController.TextStage -> sc.controller.revealBlock(blockId)
        }
    }

    override fun revealEntity(iriOrFragment: String): Boolean {
        return when (val sc = stageController) {
            is StageEditorController.MdLdStage -> sc.controller.revealEntity(iriOrFragment)
            else -> false
        }
    }

    override fun navigateToFragment(fragment: String): Boolean {
        return when (val sc = stageController) {
            is StageEditorController.MdLdStage -> sc.controller.revealEntity(fragment)
            is StageEditorController.MarkdownStage -> {
                val entry =
                    sc.controller.toc.value.firstOrNull {
                        it.slug.equals(fragment.removePrefix("#"), ignoreCase = true)
                    }
                if (entry != null) {
                    sc.controller.revealHeading(entry.blockId)
                    true
                } else {
                    false
                }
            }
            is StageEditorController.TextStage -> false
        }
    }

    override fun buildCanonicalUrl(fragment: String?): String {
        return DocumentUrlHelper.buildCanonicalUrl(docId.value, fragment)
    }

    override fun buildPathAlias(fragment: String?): String {
        return DocumentUrlHelper.buildPathAlias(rootId.value, listOf(docId.value), fragment)
    }

    override fun renameDocument(newTitle: String, treeNodes: List<TreeNodeItemState>) {
        val trimmed = newTitle.trim()
        if (trimmed.isNotBlank()) {
            coroutineScope.launch {
                val targetNodeId =
                    treeNodes
                        .find {
                            (it is TreeNodeItemState.DocRef && it.docId == docId) ||
                                (it is TreeNodeItemState.DocAlias && it.docId == docId)
                        }
                        ?.nodeId ?: docId.value
                treeStore.renameNode(rootId, targetNodeId, trimmed)
            }
        }
    }

    override fun clearRevealRequest() {
        baseController.clearRevealRequest()
    }
}

/** Delegated handler for editing mutations over [DocumentSession]. */
public fun handleEditingMutation(
    session: DocumentSession,
    event: DocumentEditorScreen.Event,
    onDisengageFollow: () -> Unit,
) {
    when (event) {
        is DocumentEditorScreen.Event.InsertText -> {
            onDisengageFollow()
            session.insertText(event.offset, event.text)
        }
        is DocumentEditorScreen.Event.DeleteText -> {
            onDisengageFollow()
            session.deleteText(event.offset, event.length)
        }
        is DocumentEditorScreen.Event.Undo -> {
            onDisengageFollow()
            session.undo()
        }
        is DocumentEditorScreen.Event.Redo -> {
            onDisengageFollow()
            session.redo()
        }
        is DocumentEditorScreen.Event.SetEditorMode -> {
            session.setEditorMode(event.mode)
        }
        is DocumentEditorScreen.Event.Save -> {
            session.save()
        }
        else -> {}
    }
}

/** Delegated handler for local caret updates and broadcasts over [DocumentSession]. */
public fun handleCaretUpdate(
    session: DocumentSession,
    event: DocumentEditorScreen.Event.UpdateCaret,
    isIncognito: Boolean,
    onDisengageFollow: () -> Unit,
) {
    onDisengageFollow()
    val start = event.selectionStart
    val end = event.selectionEnd
    if (start != null && end != null) {
        session.setSelection(start, end)
    } else {
        session.setCollapsedCaret(event.offset)
    }
    if (!isIncognito) {
        val sel = session.baseController.selection.value
        val startAnchor =
            if (sel.isCollapsed) null
            else if (sel.anchor.index <= sel.focus.index) sel.anchor.anchor else sel.focus.anchor
        val endAnchor =
            if (sel.isCollapsed) null
            else if (sel.anchor.index <= sel.focus.index) sel.focus.anchor else sel.anchor.anchor
        session.broadcastCaret(
            offset = event.offset,
            selectionStart = event.selectionStart,
            selectionEnd = event.selectionEnd,
            anchor = sel.focus.anchor,
            selectionStartAnchor = startAnchor,
            selectionEndAnchor = endAnchor,
        )
    }
}

/** Delegated handler for fragment and navigation actions over [DocumentSession]. */
public fun handleNavigationAction(
    session: DocumentSession,
    event: DocumentEditorScreen.Event,
    currentActiveFragment: String?,
    onUpdateActiveFragment: (String) -> Unit,
    onUpdateCopiedUrl: (String) -> Unit,
) {
    when (event) {
        is DocumentEditorScreen.Event.RevealHeading -> {
            session.revealHeading(event.blockId)
        }
        is DocumentEditorScreen.Event.RevealEntity -> {
            session.revealEntity(event.iriOrFragment)
        }
        is DocumentEditorScreen.Event.NavigateToFragment -> {
            onUpdateActiveFragment(event.fragment)
            session.navigateToFragment(event.fragment)
        }
        is DocumentEditorScreen.Event.CopyCanonicalUrl -> {
            val url = session.buildCanonicalUrl(event.fragment ?: currentActiveFragment)
            onUpdateCopiedUrl(url)
        }
        is DocumentEditorScreen.Event.CopyPathAlias -> {
            val url = session.buildPathAlias(event.fragment ?: currentActiveFragment)
            onUpdateCopiedUrl(url)
        }
        else -> {}
    }
}
