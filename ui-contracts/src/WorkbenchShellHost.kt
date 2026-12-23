package io.github.ptitjes.lava.ui.contracts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.kit.LavaBackHandler
import io.github.ptitjes.lava.ui.kit.LavaIcon
import io.github.ptitjes.lava.ui.kit.LavaIconButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextButton
import io.github.ptitjes.lava.ui.screens.workbench.LavaIcons
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlinx.serialization.Serializable

/** Sealed model representing modal overlays in the Workbench shell. */
@Serializable
public sealed interface WorkbenchOverlay {
    @Serializable public data object QuickSwitcher : WorkbenchOverlay

    @Serializable public data object DiagnosticsDrawer : WorkbenchOverlay

    @Serializable public data class ShareRoot(val rootId: String) : WorkbenchOverlay

    @Serializable public data object Settings : WorkbenchOverlay

    @Serializable public data object DeviceManagement : WorkbenchOverlay
}

public interface WorkbenchShellHost {
    public val embedsTopBarInWindowContent: Boolean
    public val supportsNativeDetachedWindows: Boolean

    @Composable
    public fun OverlayHost(
        overlay: WorkbenchOverlay?,
        onDismiss: () -> Unit,
        content: @Composable (WorkbenchOverlay) -> Unit,
    )
}

public object DefaultWorkbenchShellHost : WorkbenchShellHost {
    override val embedsTopBarInWindowContent: Boolean = true
    override val supportsNativeDetachedWindows: Boolean = false

    @Composable
    override fun OverlayHost(
        overlay: WorkbenchOverlay?,
        onDismiss: () -> Unit,
        content: @Composable (WorkbenchOverlay) -> Unit,
    ) {
        if (overlay == null) return

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isCompact = maxWidth < 600.dp || LavaTheme.capabilities.isCompact

            if (isCompact) {
                CompactOverlayHost(overlay = overlay, onDismiss = onDismiss, content = content)
            } else {
                ExpandedOverlayHost(overlay = overlay, onDismiss = onDismiss, content = content)
            }
        }
    }
}

@Composable
private fun CompactOverlayHost(
    overlay: WorkbenchOverlay,
    onDismiss: () -> Unit,
    content: @Composable (WorkbenchOverlay) -> Unit,
) {
    when (overlay) {
        is WorkbenchOverlay.QuickSwitcher -> {
            CompactOverlayModal(title = "Quick Switcher", onDismiss = onDismiss) {
                content(overlay)
            }
        }
        is WorkbenchOverlay.DiagnosticsDrawer -> {
            CompactOverlayModal(title = "Network Diagnostics", onDismiss = onDismiss) {
                content(overlay)
            }
        }
        is WorkbenchOverlay.ShareRoot -> {
            CompactOverlayModal(title = "Share Root", onDismiss = onDismiss) {
                content(overlay)
            }
        }
        is WorkbenchOverlay.Settings -> {
            CompactOverlayModal(title = "Settings", onDismiss = onDismiss, showTopHeader = false) {
                content(overlay)
            }
        }
        is WorkbenchOverlay.DeviceManagement -> {
            CompactOverlayModal(title = "Device Pairing", onDismiss = onDismiss) {
                content(overlay)
            }
        }
    }
}

@Composable
private fun ExpandedOverlayHost(
    overlay: WorkbenchOverlay,
    onDismiss: () -> Unit,
    content: @Composable (WorkbenchOverlay) -> Unit,
) {
    val colors = LavaTheme.colors
    when (overlay) {
        is WorkbenchOverlay.QuickSwitcher -> {
            Box(
                modifier =
                    Modifier.fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.5f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDismiss,
                        ),
                contentAlignment = Alignment.TopCenter,
            ) {
                Box(
                    modifier =
                        Modifier.padding(top = 80.dp)
                            .width(560.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .shadow(16.dp, RoundedCornerShape(8.dp))
                            .background(colors.surfaceElevated)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {},
                            ),
                ) {
                    content(overlay)
                }
            }
        }
        is WorkbenchOverlay.DiagnosticsDrawer,
        is WorkbenchOverlay.Settings,
        is WorkbenchOverlay.DeviceManagement -> {
            ExpandedCenteredModal(onDismiss = onDismiss) { content(overlay) }
        }
        is WorkbenchOverlay.ShareRoot -> {
            content(overlay)
        }
    }
}

@Composable
private fun ExpandedCenteredModal(
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = LavaTheme.colors
    Box(
        modifier =
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier.padding(24.dp)
                    .widthIn(max = 680.dp)
                    .fillMaxHeight(0.85f)
                    .clip(RoundedCornerShape(12.dp))
                    .shadow(16.dp, RoundedCornerShape(12.dp))
                    .background(colors.surfaceElevated)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
        ) {
            content()
        }
    }
}

@Composable
private fun CompactOverlayModal(
    title: String,
    onDismiss: () -> Unit,
    showTopHeader: Boolean = true,
    content: @Composable () -> Unit,
) {
    LavaBackHandler(enabled = true, onBack = onDismiss)

    val colors = LavaTheme.colors

    Box(
        modifier =
            Modifier.fillMaxSize()
                .background(colors.surface)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .imePadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (showTopHeader) {
                CompactOverlayHeader(
                    title = title,
                    onDismiss = onDismiss,
                )
                Box(
                    modifier = Modifier.fillMaxWidth().height(1.dp).background(colors.borderSubtle),
                )
            }
            Box(modifier = Modifier.fillMaxSize().weight(1f)) {
                content()
            }
        }
    }
}

@Composable
private fun CompactOverlayHeader(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .background(colors.surfaceElevated)
                .padding(horizontal = spacing.md, vertical = spacing.sm),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LavaTextButton(onClick = onDismiss) {
            LavaText("Back", color = colors.accentPrimary)
        }

        LavaText(
            text = title,
            style = typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary,
        )

        LavaIconButton(onClick = onDismiss) {
            LavaIcon(
                imageVector = LavaIcons.close,
                contentDescription = "Close",
                tint = colors.textMuted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
