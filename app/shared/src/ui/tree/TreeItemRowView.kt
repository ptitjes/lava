package io.github.ptitjes.lava.ui.tree

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.circuit.TreeDropPosition
import io.github.ptitjes.lava.core.circuit.TreeDropTarget
import io.github.ptitjes.lava.core.circuit.TreeItemRow
import io.github.ptitjes.lava.theme.LavaTheme
import io.github.ptitjes.lava.ui.workbench.ChevronDownIcon
import io.github.ptitjes.lava.ui.workbench.ChevronRightIcon

@Composable
public fun TreeItemRowView(
    row: TreeItemRow,
    isSelected: Boolean,
    isPreview: Boolean,
    onSelect: () -> Unit,
    onToggleExpand: () -> Unit,
    modifier: Modifier = Modifier,
    dropTarget: TreeDropTarget? = null,
    isDragged: Boolean = false,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val isTarget = dropTarget != null && dropTarget.targetNodeId == row.id
    val isCycleForbidden = isTarget && !dropTarget.isValid

    val backgroundColor = when {
        isCycleForbidden -> colors.error.copy(alpha = 0.1f)
        isTarget && dropTarget.position == TreeDropPosition.Into -> colors.accentMuted
        isSelected -> colors.accentSelected
        isPreview -> colors.accentMuted
        isDragged -> colors.surfaceContainer
        else -> Color.Transparent
    }

    val textColor = when {
        isCycleForbidden -> colors.error
        isSelected -> colors.accentPrimary
        else -> colors.textPrimary
    }

    val borderModifier = when {
        isCycleForbidden -> Modifier.border(1.5.dp, colors.error, RoundedCornerShape(4.dp))
        isTarget && dropTarget.position == TreeDropPosition.Into -> Modifier.border(1.dp, colors.accentPrimary, RoundedCornerShape(4.dp))
        else -> Modifier
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(28.dp),
    ) {
        // Insertion indicator above
        if (isTarget && dropTarget.isValid && dropTarget.position == TreeDropPosition.Above) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .align(Alignment.TopCenter)
                    .background(colors.accentPrimary)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .height(28.dp)
                .clip(RoundedCornerShape(4.dp))
                .then(borderModifier)
                .background(backgroundColor)
                .clickable { onSelect() }
                .padding(end = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Indentation guidelines canvas
            if (row.depth > 0) {
                TreeGuidelineCanvas(
                    depth = row.depth,
                    activeGuidelineDepths = row.activeGuidelineDepths,
                    isLastSibling = row.isLastSibling,
                )
            }

            // Chevron / Toggle expander or leaf spacer
            when (row) {
                is TreeItemRow.RootRow -> {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clickable { onToggleExpand() },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (row.isExpanded) {
                            ChevronDownIcon(tint = colors.textSecondary, size = 12.dp)
                        } else {
                            ChevronRightIcon(tint = colors.textSecondary, size = 12.dp)
                        }
                    }
                }
                is TreeItemRow.FolderRow -> {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clickable { onToggleExpand() },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (row.isExpanded) {
                            ChevronDownIcon(tint = colors.textSecondary, size = 12.dp)
                        } else {
                            ChevronRightIcon(tint = colors.textSecondary, size = 12.dp)
                        }
                    }
                }
                is TreeItemRow.DocRefRow, is TreeItemRow.DocAliasRow -> {
                    Spacer(modifier = Modifier.width(20.dp))
                }
            }

            // Node Icon
            when (row) {
                is TreeItemRow.RootRow -> {
                    TreeRootIcon(tint = colors.accentPrimary, size = 16.dp)
                }
                is TreeItemRow.FolderRow -> {
                    if (row.isExpanded) {
                        TreeFolderOpenIcon(tint = colors.warning, size = 16.dp)
                    } else {
                        TreeFolderClosedIcon(tint = colors.warning, size = 16.dp)
                    }
                }
                is TreeItemRow.DocRefRow -> {
                    TreeDocumentIcon(tint = colors.textSecondary, size = 16.dp)
                }
                is TreeItemRow.DocAliasRow -> {
                    val iconTint = if (row.isBroken) colors.error else colors.accentHover
                    TreeDocumentAliasIcon(tint = iconTint, size = 16.dp)
                }
            }

            Spacer(modifier = Modifier.width(spacing.xs))

            // Node Name
            val name = when (row) {
                is TreeItemRow.RootRow -> row.name
                is TreeItemRow.FolderRow -> row.name
                is TreeItemRow.DocRefRow -> row.name
                is TreeItemRow.DocAliasRow -> row.name
            }

            Text(
                text = name,
                style = typography.bodySmall.copy(
                    fontWeight = if (row is TreeItemRow.RootRow) FontWeight.SemiBold else FontWeight.Normal
                ),
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            // Trailing metadata badges
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (isCycleForbidden) {
                    Text(
                        text = dropTarget.errorMessage ?: "Cannot move folder into its own subfolder",
                        style = typography.labelSmall.copy(fontSize = 10.sp),
                        color = colors.error,
                        maxLines = 1,
                    )
                } else if (isTarget && dropTarget.isAliasCreation) {
                    Text(
                        text = "alias",
                        style = typography.labelSmall.copy(fontSize = 9.sp),
                        color = colors.accentHover,
                    )
                }

                if (row.isPinned) {
                    TreePinIcon(tint = colors.accentPrimary, size = 12.dp)
                }

                if (row is TreeItemRow.FolderRow && row.childCount > 0) {
                    Text(
                        text = "${row.childCount}",
                        style = typography.labelSmall.copy(fontSize = 10.sp),
                        color = colors.textMuted,
                    )
                }

                if (row is TreeItemRow.DocAliasRow && row.isBroken) {
                    Text(
                        text = "broken",
                        style = typography.labelSmall.copy(fontSize = 9.sp),
                        color = colors.error,
                    )
                }
            }
        }

        // Insertion indicator below
        if (isTarget && dropTarget.isValid && dropTarget.position == TreeDropPosition.Below) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .align(Alignment.BottomCenter)
                    .background(colors.accentPrimary)
            )
        }
    }
}
