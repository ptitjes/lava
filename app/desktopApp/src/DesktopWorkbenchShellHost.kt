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
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberDialogState
import dev.nucleusframework.application.NucleusApplicationScope
import dev.nucleusframework.window.jewel.JewelDecoratedDialog
import dev.nucleusframework.window.jewel.JewelDialogTitleBar
import dev.nucleusframework.window.jewel.rememberJewelTitleBarStyle
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.settings.LocalOnSettingsTitleChanged
import io.github.ptitjes.lava.ui.screens.workbench.WorkbenchOverlay
import io.github.ptitjes.lava.ui.screens.workbench.WorkbenchShellHost
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.workbench.WindowBounds
import org.jetbrains.jewel.ui.component.Text

public class DesktopWorkbenchShellHost(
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
                val size = DpSize(560.dp, 520.dp)
                val dialogState =
                    rememberDialogState(
                        position =
                            centeredDialogPosition(size.width, size.height, mainWindowBounds()),
                        size = size,
                    )
                with(applicationScope) {
                    JewelDecoratedDialog(
                        onCloseRequest = onDismiss,
                        state = dialogState,
                        title = "Share Root",
                    ) {
                        CenterDialogOnParent(mainWindowBounds(), dialogState)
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
                val size = DpSize(640.dp, 560.dp)
                val dialogState =
                    rememberDialogState(
                        position =
                            centeredDialogPosition(size.width, size.height, mainWindowBounds()),
                        size = size,
                    )
                with(applicationScope) {
                    JewelDecoratedDialog(
                        onCloseRequest = onDismiss,
                        state = dialogState,
                        title = "Network Diagnostics",
                    ) {
                        CenterDialogOnParent(mainWindowBounds(), dialogState)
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
                val size = DpSize(720.dp, 560.dp)
                val dialogState =
                    rememberDialogState(
                        position =
                            centeredDialogPosition(size.width, size.height, mainWindowBounds()),
                        size = size,
                    )
                var selectedTitle by remember { mutableStateOf("Settings") }
                val typography = LavaTheme.typography
                with(applicationScope) {
                    JewelDecoratedDialog(
                        onCloseRequest = onDismiss,
                        state = dialogState,
                        title = "Settings",
                    ) {
                        CenterDialogOnParent(mainWindowBounds(), dialogState)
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
internal fun dev.nucleusframework.application.NucleusDecoratedDialogScope.CenterDialogOnParent(
    parentBounds: WindowBounds?,
    dialogState: androidx.compose.ui.window.DialogState,
) {
    androidx.compose.runtime.LaunchedEffect(nucleusWindow, parentBounds, dialogState.size) {
        val pos =
            centeredDialogPosition(dialogState.size.width, dialogState.size.height, parentBounds)
        if (pos is WindowPosition.Absolute) {
            nucleusWindow.unsafe.taoWindow?.setOuterPosition(
                pos.x.value.toDouble(),
                pos.y.value.toDouble(),
            )
        }
    }
}
