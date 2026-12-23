package io.github.ptitjes.lava.ui.contracts

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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

private const val SETTINGS_OVERLAY_ENTER_MS = 240
private const val SETTINGS_OVERLAY_FADE_IN_MS = 200
private const val SETTINGS_OVERLAY_EXIT_MS = 200
private const val SETTINGS_OVERLAY_FADE_OUT_MS = 160

public object DefaultWorkbenchShellHost : WorkbenchShellHost {
    override val embedsTopBarInWindowContent: Boolean = true
    override val supportsNativeDetachedWindows: Boolean = false

    @Composable
    override fun OverlayHost(
        overlay: WorkbenchOverlay?,
        onDismiss: () -> Unit,
        content: @Composable (WorkbenchOverlay) -> Unit,
    ) {
        val settingsVisibleState = remember { MutableTransitionState(false) }
        settingsVisibleState.targetState = overlay is WorkbenchOverlay.Settings

        var lastSettingsOverlay by remember { mutableStateOf<WorkbenchOverlay.Settings?>(null) }
        if (overlay is WorkbenchOverlay.Settings) {
            lastSettingsOverlay = overlay
        }

        val showSettingsAnimation =
            lastSettingsOverlay != null &&
                (settingsVisibleState.currentState || settingsVisibleState.targetState)
        if (!showSettingsAnimation) {
            lastSettingsOverlay = null
        }

        if (overlay == null && !showSettingsAnimation) return

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isCompact = maxWidth < 600.dp || LavaTheme.capabilities.isCompact

            if (isCompact) {
                if (showSettingsAnimation) {
                    val settingsOverlay = lastSettingsOverlay
                    if (settingsOverlay != null) {
                        AnimatedVisibility(
                            visibleState = settingsVisibleState,
                            enter =
                                slideInVertically(
                                    animationSpec = tween(SETTINGS_OVERLAY_ENTER_MS),
                                    initialOffsetY = { it / 6 },
                                ) + fadeIn(animationSpec = tween(SETTINGS_OVERLAY_FADE_IN_MS)),
                            exit =
                                slideOutVertically(
                                    animationSpec = tween(SETTINGS_OVERLAY_EXIT_MS),
                                    targetOffsetY = { it / 6 },
                                ) + fadeOut(animationSpec = tween(SETTINGS_OVERLAY_FADE_OUT_MS)),
                            label = "settings_overlay",
                        ) {
                            CompactOverlayModal(
                                title = "Settings",
                                onDismiss = onDismiss,
                                showTopHeader = false,
                            ) {
                                content(settingsOverlay)
                            }
                        }
                    }
                }
                if (overlay != null && overlay !is WorkbenchOverlay.Settings) {
                    CompactOverlayHost(overlay = overlay, onDismiss = onDismiss, content = content)
                }
            } else if (overlay != null) {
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
