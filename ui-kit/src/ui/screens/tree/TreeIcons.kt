@file:Suppress("TooManyFunctions", "UnusedParameter")

package io.github.ptitjes.lava.ui.screens.tree

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.theme.LavaTheme

public typealias TreeIcons = io.github.ptitjes.lava.ui.icons.TreeIcons

@Composable
public fun TreeAddIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.add,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreePersonalRootIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.person,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeSharedRootIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.folderShared,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeRootIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.folderShared,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeFolderIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.folder,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeFolderOpenIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.folderOpen,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeFolderClosedIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.folder,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeDocumentIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.description,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeDocumentAliasIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.shortcut,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeBrokenAliasWarningIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.warning,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeTextDocumentIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.description,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeMarkdownDocumentIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.markdown,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeMarkdownLdDocumentIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.markdownLd,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreePinIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    isSolid: Boolean = false,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.pin,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeInheritedPinIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.pin,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeNewDocumentIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.newDocument,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeNewFolderIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.newFolder,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeShareIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.share,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun TreeMoreActionsIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 16.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.moreActions,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun ChevronRightIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 12.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.chevronRight,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
public fun ChevronDownIcon(
    modifier: Modifier = Modifier,
    tint: Color = LavaTheme.colors.textPrimary,
    size: Dp = 12.dp,
) {
    TreeVectorIcon(
        imageVector = TreeIcons.chevronDown,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
private fun TreeVectorIcon(
    imageVector: ImageVector,
    contentDescription: String?,
    modifier: Modifier,
    tint: Color,
) {
    Image(
        painter = rememberVectorPainter(imageVector),
        contentDescription = contentDescription,
        modifier = modifier,
        colorFilter = if (tint != Color.Unspecified) ColorFilter.tint(tint) else null,
    )
}
