package io.github.ptitjes.lava

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogState
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberDialogState
import dev.nucleusframework.application.NucleusApplicationScope
import dev.nucleusframework.window.jewel.JewelDecoratedDialog
import dev.nucleusframework.window.jewel.JewelDialogTitleBar
import dev.nucleusframework.window.jewel.rememberJewelTitleBarStyle
import io.github.ptitjes.lava.ui.contracts.WindowBounds
import io.github.ptitjes.lava.ui.contracts.WorkbenchOverlay
import io.github.ptitjes.lava.ui.contracts.WorkbenchShellHost
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.settings.LocalOnSettingsTitleChanged
import io.github.ptitjes.lava.ui.theme.LavaTheme
import org.jetbrains.jewel.ui.component.Text

internal class DesktopWorkbenchShellHost(
    private val applicationScope: NucleusApplicationScope,
    private val mainWindowBounds: () -> WindowBounds,
) : WorkbenchShellHost {
    override val embedsTopBarInWindowContent: Boolean = false
    override val supportsNativeDetachedWindows: Boolean = true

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

            is WorkbenchOverlay.ShareRoot -> {
                val dialogState =
                    rememberCenteredDialogState(
                        width = 560.dp,
                        height = 520.dp,
                        parentBounds = mainWindowBounds(),
                    )
                with(applicationScope) {
                    JewelDecoratedDialog(
                        onCloseRequest = onDismiss,
                        state = dialogState,
                        title = "Share Root",
                    ) {
                        JewelDialogTitleBar {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Share Root")
                            }
                        }
                        Box(modifier = Modifier.fillMaxSize().background(colors.surface)) {
                            content(overlay)
                        }
                    }
                }
            }

            is WorkbenchOverlay.DiagnosticsDrawer -> {
                val dialogState =
                    rememberCenteredDialogState(
                        width = 640.dp,
                        height = 560.dp,
                        parentBounds = mainWindowBounds(),
                    )
                with(applicationScope) {
                    JewelDecoratedDialog(
                        onCloseRequest = onDismiss,
                        state = dialogState,
                        title = "Network Diagnostics",
                    ) {
                        JewelDialogTitleBar {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Network Diagnostics")
                            }
                        }
                        Box(modifier = Modifier.fillMaxSize().background(colors.surface)) {
                            content(overlay)
                        }
                    }
                }
            }

            is WorkbenchOverlay.Settings -> {
                val dialogState =
                    rememberCenteredDialogState(
                        width = 720.dp,
                        height = 560.dp,
                        parentBounds = mainWindowBounds(),
                    )
                var selectedTitle by remember { mutableStateOf("Settings") }
                val typography = LavaTheme.typography
                with(applicationScope) {
                    JewelDecoratedDialog(
                        onCloseRequest = onDismiss,
                        state = dialogState,
                        title = "Settings",
                    ) {
                        val baseTitleBarStyle = rememberJewelTitleBarStyle()
                        val titleBarBg = colors.surfaceTitleBar
                        val titleBarStyle =
                            remember(baseTitleBarStyle, titleBarBg) {
                                baseTitleBarStyle.copy(
                                    colors =
                                        baseTitleBarStyle.colors.copy(
                                            background = titleBarBg,
                                            inactiveBackground = titleBarBg,
                                            border = titleBarBg,
                                        ),
                                )
                            }
                        JewelDialogTitleBar(style = titleBarStyle) {
                            Row(
                                modifier = Modifier.align(Alignment.Start),
                            ) {
                                Box(
                                    modifier = Modifier.width(260.dp).fillMaxHeight(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    LavaText(
                                        text = "Settings",
                                        style = typography.titleSmall,
                                        color = colors.textPrimary,
                                    )
                                }
                                Box(
                                    modifier =
                                        Modifier.width(1.dp)
                                            .fillMaxHeight()
                                            .background(colors.borderSubtle),
                                )
                                Box(
                                    modifier = Modifier.fillMaxHeight().padding(horizontal = 16.dp),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    LavaText(
                                        text = selectedTitle,
                                        style = typography.titleSmall,
                                        color = colors.textPrimary,
                                    )
                                }
                            }
                        }
                        Box(
                            modifier = Modifier.fillMaxSize().background(colors.surfaceTitleBar),
                        ) {
                            CompositionLocalProvider(
                                LocalOnSettingsTitleChanged provides { selectedTitle = it },
                            ) {
                                content(overlay)
                            }
                        }
                    }
                }
            }

            is WorkbenchOverlay.DeviceManagement -> {
                val dialogState =
                    rememberCenteredDialogState(
                        width = 800.dp,
                        height = 640.dp,
                        parentBounds = mainWindowBounds(),
                    )
                with(applicationScope) {
                    JewelDecoratedDialog(
                        onCloseRequest = onDismiss,
                        state = dialogState,
                        title = "Device Management",
                    ) {
                        JewelDialogTitleBar {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Device Management")
                            }
                        }
                        Box(modifier = Modifier.fillMaxSize().background(colors.surface)) {
                            content(overlay)
                        }
                    }
                }
            }
        }
    }
}

internal fun centeredDialogPosition(
    dialogWidth: Dp,
    dialogHeight: Dp,
    parentBounds: WindowBounds?,
): WindowPosition {
    if (parentBounds != null) {
        val px = parentBounds.x.dp
        val py = parentBounds.y.dp
        val pw = parentBounds.width.dp
        val ph = parentBounds.height.dp
        val x = if (dialogWidth != Dp.Unspecified) px + (pw - dialogWidth) / 2f else px + pw / 2f
        val y = if (dialogHeight != Dp.Unspecified) py + (ph - dialogHeight) / 2f else py + ph / 2f
        return WindowPosition.Absolute(x = x, y = y)
    }
    return WindowPosition.Aligned(Alignment.Center)
}

@Composable
internal fun rememberCenteredDialogState(
    width: Dp,
    height: Dp,
    parentBounds: WindowBounds?,
): DialogState {
    val dialogState =
        rememberDialogState(
            position = centeredDialogPosition(width, height, parentBounds),
            size = DpSize(width, height),
        )
    LaunchedEffect(dialogState.size, parentBounds) {
        val resolvedWidth =
            if (dialogState.size.width != Dp.Unspecified) dialogState.size.width else width
        val resolvedHeight =
            if (dialogState.size.height != Dp.Unspecified) dialogState.size.height else height
        dialogState.position = centeredDialogPosition(resolvedWidth, resolvedHeight, parentBounds)
    }
    return dialogState
}
