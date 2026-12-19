package io.github.ptitjes.lava.ui.contracts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.components.DrawerCard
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

            is WorkbenchOverlay.DiagnosticsDrawer -> {
                DrawerCard(onDismissRequest = onDismiss) {
                    content(overlay)
                }
            }

            is WorkbenchOverlay.ShareRoot -> {
                content(overlay)
            }

            is WorkbenchOverlay.Settings -> {
                DrawerCard(onDismissRequest = onDismiss) {
                    content(overlay)
                }
            }

            is WorkbenchOverlay.DeviceManagement -> {
                DrawerCard(onDismissRequest = onDismiss) {
                    content(overlay)
                }
            }
        }
    }
}
