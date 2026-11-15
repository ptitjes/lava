package io.github.ptitjes.lava.ui.screens.editor

import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.document.text.base.BlockId
import io.github.ptitjes.lava.core.editor.controller.BaseEditorController
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.format.markdown.TocEntry
import io.github.ptitjes.lava.core.format.markdown.TocNode
import io.github.ptitjes.lava.core.navigation.DocumentUrlHelper
import io.github.ptitjes.lava.core.presence.PresenceService
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.TreeNodeItemState
import io.github.ptitjes.lava.core.tree.TreeStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Table of contents snapshot representing headings and active TOC hierarchy. */
public data class TocSnapshot(
    val toc: List<TocEntry> = emptyList(),
    val tocTree: List<TocNode> = emptyList(),
    val activeTocEntry: TocEntry? = null,
)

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

    public fun broadcastCaret(offset: Int, selectionStart: Int? = null, selectionEnd: Int? = null)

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

    override fun broadcastCaret(offset: Int, selectionStart: Int?, selectionEnd: Int?) {
        coroutineScope.launch {
            presenceService.updateLocalCaret(
                docId = docId,
                offset = offset,
                selectionStart = selectionStart,
                selectionEnd = selectionEnd,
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
    if (event.selectionStart != null && event.selectionEnd != null) {
        session.setSelection(event.selectionStart, event.selectionEnd)
    } else {
        session.setCollapsedCaret(event.offset)
    }
    if (!isIncognito) {
        session.broadcastCaret(event.offset, event.selectionStart, event.selectionEnd)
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
