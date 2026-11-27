package io.github.ptitjes.lava.ui.screens.workbench

import kotlinx.serialization.Serializable

/** Sealed model representing modal overlays in the Workbench shell. */
@Serializable
public sealed interface WorkbenchOverlay {
    @Serializable public data object QuickSwitcher : WorkbenchOverlay

    @Serializable public data object DiagnosticsDrawer : WorkbenchOverlay

    @Serializable public data class ShareRoot(val rootId: String) : WorkbenchOverlay

    @Serializable public data object Settings : WorkbenchOverlay
}
