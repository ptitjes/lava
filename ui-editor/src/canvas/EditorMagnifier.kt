package io.github.ptitjes.lava.ui.editor.canvas

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density

/**
 * Applies a platform-native text magnifier lens anchored to [sourceCenter] when supported (Android
 * API 28+ via `Modifier.magnifier`). When [sourceCenter] returns [Offset.Unspecified], the lens is
 * hidden. On platforms without a public native magnifier API, this modifier is a no-op.
 */
internal expect fun Modifier.editorMagnifier(sourceCenter: Density.() -> Offset): Modifier
