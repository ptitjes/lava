package io.github.ptitjes.lava.ui.editor.toolbar

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.text.md.MdCalloutKind
import io.github.ptitjes.lava.ui.kit.LavaIcon
import io.github.ptitjes.lava.ui.kit.lavaContentColor

public typealias EditorIcons = io.github.ptitjes.lava.ui.icons.EditorIcons

public val LocalEditorIconSize: ProvidableCompositionLocal<Dp> = compositionLocalOf { 14.dp }

@Composable
internal fun UndoIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.undo,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun RedoIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.redo,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun LinkIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.link,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun ClearFormattingIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.formatClear,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun BulletListIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.formatListBulleted,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun OrderedListIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.formatListNumbered,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun TaskListIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.checklist,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun QuoteIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.formatQuote,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun CalloutIcon(
    kind: MdCalloutKind = MdCalloutKind.Note,
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    val imageVector =
        when (kind) {
            MdCalloutKind.Note,
            MdCalloutKind.Info -> EditorIcons.calloutInfo
            MdCalloutKind.Tip -> EditorIcons.calloutTip
            MdCalloutKind.Warning -> EditorIcons.calloutWarning
            MdCalloutKind.Danger -> EditorIcons.calloutDanger
        }
    LavaIcon(
        imageVector = imageVector,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun CodeBlockIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.code,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun CutIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.contentCut,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun CopyIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.contentCopy,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun PasteIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.contentPaste,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun SelectAllIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.selectAll,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun EditModeIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.edit,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun ViewModeIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.visibility,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun PresenceDensityIcon(
    density: PresenceDensity,
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    val imageVector =
        when (density) {
            PresenceDensity.FullAwareness -> EditorIcons.groups
            PresenceDensity.SubtleGutter -> EditorIcons.viewSidebar
            PresenceDensity.DistractionFree -> EditorIcons.filterCenterFocus
        }
    LavaIcon(
        imageVector = imageVector,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun IncognitoIcon(
    isIncognito: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    val imageVector =
        if (isIncognito) {
            EditorIcons.visibilityOff
        } else {
            EditorIcons.visibility
        }
    LavaIcon(
        imageVector = imageVector,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun BoldIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.formatBold,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun ItalicIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.formatItalic,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun UnderlineIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.formatUnderlined,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun StrikethroughIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.formatStrikethrough,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun HighlightIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.formatHighlight,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun InlineCodeIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.code,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun HeadingIcon(
    level: Int,
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    val imageVector =
        when (level) {
            1 -> EditorIcons.formatH1
            2 -> EditorIcons.formatH2
            3 -> EditorIcons.formatH3
            4 -> EditorIcons.formatH4
            5 -> EditorIcons.formatH5
            6 -> EditorIcons.formatH6
            else -> EditorIcons.formatH1
        }
    LavaIcon(
        imageVector = imageVector,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun ParagraphIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.notes,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun IndentIncreaseIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.formatIndentIncrease,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun IndentDecreaseIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.formatIndentDecrease,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun HorizontalRuleIcon(
    modifier: Modifier = Modifier,
    tint: Color = lavaContentColor(),
    size: Dp = LocalEditorIconSize.current,
) {
    LavaIcon(
        imageVector = EditorIcons.horizontalRule,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}
