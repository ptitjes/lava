package io.github.ptitjes.lava.ui.screens.workbench.islands

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.document.text.md.MdBlockKind
import io.github.ptitjes.lava.core.document.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.document.text.md.MdCalloutKind
import io.github.ptitjes.lava.core.document.text.md.MdListKind
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.ProvideLavaContentColor
import io.github.ptitjes.lava.ui.screens.editor.toolbar.BulletListIcon
import io.github.ptitjes.lava.ui.screens.editor.toolbar.CalloutIcon
import io.github.ptitjes.lava.ui.screens.editor.toolbar.CodeBlockIcon
import io.github.ptitjes.lava.ui.screens.editor.toolbar.EditModeIcon
import io.github.ptitjes.lava.ui.screens.editor.toolbar.HeadingIcon
import io.github.ptitjes.lava.ui.screens.editor.toolbar.OrderedListIcon
import io.github.ptitjes.lava.ui.screens.editor.toolbar.QuoteIcon
import io.github.ptitjes.lava.ui.screens.editor.toolbar.RedoIcon
import io.github.ptitjes.lava.ui.screens.editor.toolbar.TaskListIcon
import io.github.ptitjes.lava.ui.screens.editor.toolbar.UndoIcon
import io.github.ptitjes.lava.ui.screens.editor.toolbar.ViewModeIcon
import io.github.ptitjes.lava.ui.theme.CollaboratorThemeColors
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
internal fun IslandsEditorFormattingBar(
    controller: MdEditorController,
    modifier: Modifier = Modifier,
) {
    val spacing = LavaTheme.spacing
    val mode by controller.mode.collectAsState()

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(34.dp)
                .background(IslandsTokens.EditorViewportSurface)
                .padding(horizontal = spacing.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        IslandsFormattingActionsRow(
            controller = controller,
            modifier = Modifier.weight(1f).padding(end = spacing.sm),
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            IslandsCollaboratorCluster()
            IslandsModeTogglePill(mode = mode, onModeChange = { controller.setMode(it) })
        }
    }

    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(IslandsTokens.HairlineDivider))
}

@Composable
private fun IslandsFormattingActionsRow(
    controller: MdEditorController,
    modifier: Modifier = Modifier,
) {
    val rope by controller.rope.collectAsState()
    val selection by controller.selection.collectAsState()
    val canUndo by controller.canUndo.collectAsState()
    val canRedo by controller.canRedo.collectAsState()
    val activeBlock =
        remember(rope, selection.focus.index) {
            rope.blockAt(selection.focus.index.coerceIn(0, rope.length))
        }
    val blockKind = activeBlock.attributes.kind
    val wrappers = activeBlock.attributes.wrappers

    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        IslandsToolbarChipButton(enabled = canUndo, onClick = { controller.undo() }) { UndoIcon() }
        IslandsToolbarChipButton(enabled = canRedo, onClick = { controller.redo() }) { RedoIcon() }
        ToolbarThinSeparator()
        for (lvl in 1..3) {
            IslandsToolbarChipButton(
                isActive = blockKind == MdBlockKind.Heading(lvl),
                onClick = { controller.toggleHeading(lvl) },
            ) {
                HeadingIcon(level = lvl)
            }
        }
        ToolbarThinSeparator()
        IslandsListAndBlockActions(
            controller = controller,
            blockKind = blockKind,
            wrappers = wrappers,
        )
    }
}

@Composable
private fun IslandsListAndBlockActions(
    controller: MdEditorController,
    blockKind: MdBlockKind,
    wrappers: List<MdBlockWrapper>,
) {
    IslandsToolbarChipButton(
        isActive = wrappers.any { it is MdBlockWrapper.ListItem && it.kind == MdListKind.Bullet },
        onClick = { controller.toggleListItem(MdListKind.Bullet) },
    ) {
        BulletListIcon()
    }
    IslandsToolbarChipButton(
        isActive = wrappers.any { it is MdBlockWrapper.ListItem && it.kind == MdListKind.Ordered },
        onClick = { controller.toggleListItem(MdListKind.Ordered) },
    ) {
        OrderedListIcon()
    }
    IslandsToolbarChipButton(
        isActive = wrappers.any { it is MdBlockWrapper.ListItem && it.kind == MdListKind.Task },
        onClick = { controller.toggleListItem(MdListKind.Task) },
    ) {
        TaskListIcon()
    }
    IslandsToolbarChipButton(
        isActive = wrappers.any { it is MdBlockWrapper.Blockquote },
        onClick = { controller.toggleQuoteWrapper() },
    ) {
        QuoteIcon()
    }
    IslandsToolbarChipButton(
        isActive = wrappers.any { it is MdBlockWrapper.Callout },
        onClick = { controller.wrapInCallout(MdCalloutKind.Note, toggleIfSame = true) },
    ) {
        CalloutIcon()
    }
    IslandsToolbarChipButton(
        isActive = blockKind is MdBlockKind.CodeBlock,
        onClick = {
            val target =
                if (blockKind is MdBlockKind.CodeBlock) MdBlockKind.Paragraph
                else MdBlockKind.CodeBlock("")
            controller.setBlockKind(target)
        },
    ) {
        CodeBlockIcon()
    }
}

@Composable
private fun IslandsToolbarChipButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isActive: Boolean = false,
    enabled: Boolean = true,
    icon: @Composable () -> Unit,
) {
    val bg = if (isActive) IslandsTokens.TreeSelectedPill else Color.Transparent
    val tint =
        when {
            !enabled -> IslandsTokens.TextMuted
            isActive -> IslandsTokens.TextSelected
            else -> IslandsTokens.TextSecondary
        }

    Box(
        modifier =
            modifier
                .size(24.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(bg)
                .alpha(if (enabled) 1f else 0.45f)
                .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        ProvideLavaContentColor(tint) {
            icon()
        }
    }
}

@Composable
private fun ToolbarThinSeparator() {
    Box(
        modifier =
            Modifier.padding(horizontal = 4.dp)
                .width(1.dp)
                .height(14.dp)
                .background(IslandsTokens.HairlineDivider),
    )
}

@Composable
private fun IslandsCollaboratorCluster(modifier: Modifier = Modifier) {
    val colors = LavaTheme.colors
    val remotePeers = IslandsSampleData.collaborators.filterNot { it.isLocal }
    val shape = RoundedCornerShape(12.dp)

    Row(
        modifier =
            modifier
                .clip(shape)
                .background(IslandsTokens.InnerCardSurface)
                .border(1.dp, IslandsTokens.InnerCardBorder, shape)
                .padding(horizontal = 5.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        remotePeers.forEach { peer ->
            val peerColor = CollaboratorThemeColors.colorForSlot(peer.colorSlot, isDark = true)
            Box(
                modifier =
                    Modifier.size(18.dp)
                        .clip(CircleShape)
                        .background(peerColor)
                        .border(1.dp, colors.syncConnected, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                LavaText(
                    text = peer.initials,
                    style =
                        LavaTheme.typography.labelSmall.copy(
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                    color = Color.White,
                )
            }
        }
    }
}

@Composable
private fun IslandsModeTogglePill(
    mode: EditorMode,
    onModeChange: (EditorMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(IslandsTokens.SmallCornerRadius)
    Row(
        modifier =
            modifier
                .clip(shape)
                .background(IslandsTokens.InnerCardSurface)
                .border(1.dp, IslandsTokens.InnerCardBorder, shape)
                .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IslandsToolbarChipButton(
            isActive = mode == EditorMode.Edit,
            onClick = { onModeChange(EditorMode.Edit) },
        ) {
            EditModeIcon()
        }

        IslandsToolbarChipButton(
            isActive = mode == EditorMode.View,
            onClick = { onModeChange(EditorMode.View) },
        ) {
            ViewModeIcon()
        }
    }
}
