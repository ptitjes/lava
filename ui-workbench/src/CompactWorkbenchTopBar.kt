package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.kit.LavaIconButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.workbench.MenuIcon
import io.github.ptitjes.lava.ui.screens.workbench.SettingsIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
public fun CompactWorkbenchTopBar(
    state: WorkbenchScreen.State,
    onToggleDrawer: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenOpenedDocumentsOverview: (() -> Unit)? = null,
    height: Dp = LavaTheme.spacing.titleBarHeightTouch,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(height)
                .background(colors.surfaceTitleBar)
                .padding(horizontal = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DrawerToggleButton(onToggleDrawer = onToggleDrawer)
        Spacer(modifier = Modifier.width(spacing.xs))
        ActiveDocumentTitle(title = state.activeDocumentTitle)
        Spacer(modifier = Modifier.width(spacing.xs))
        OpenedDocumentsCountPill(
            count = state.openDocumentCount,
            onClick = onOpenOpenedDocumentsOverview,
        )
        Spacer(modifier = Modifier.width(spacing.xs))
        SettingsButton(onOpenSettings = { state.eventSink(WorkbenchScreen.Event.OpenSettings) })
    }
}

@Composable
private fun DrawerToggleButton(onToggleDrawer: () -> Unit) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    LavaIconButton(
        onClick = onToggleDrawer,
        modifier =
            Modifier.size(spacing.minTouchTarget).semantics {
                contentDescription = "Toggle Navigation Drawer"
            },
    ) {
        MenuIcon(tint = colors.textPrimary, size = 20.dp)
    }
}

@Composable
private fun RowScope.ActiveDocumentTitle(title: String) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val docTitle = title.ifBlank { "Untitled" }

    LavaText(
        text = docTitle,
        style = typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        color = colors.textPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier =
            Modifier.weight(1f).padding(horizontal = spacing.xs).semantics {
                contentDescription = "Active document: $docTitle"
            },
    )
}

@Composable
private fun OpenedDocumentsCountPill(count: Int, onClick: (() -> Unit)?) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Box(
        modifier =
            Modifier.clip(RoundedCornerShape(12.dp))
                .background(colors.surfaceElevated)
                .clickable(enabled = onClick != null) { onClick?.invoke() }
                .padding(horizontal = spacing.sm, vertical = spacing.xxs)
                .semantics { contentDescription = "Opened documents count" },
        contentAlignment = Alignment.Center,
    ) {
        LavaText(
            text = "$count",
            style = typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            color = colors.textSecondary,
        )
    }
}

@Composable
private fun SettingsButton(onOpenSettings: () -> Unit) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    LavaIconButton(
        onClick = onOpenSettings,
        modifier =
            Modifier.size(spacing.minTouchTarget).semantics {
                contentDescription = "Settings"
            },
    ) {
        SettingsIcon(tint = colors.textSecondary, size = 18.dp)
    }
}
