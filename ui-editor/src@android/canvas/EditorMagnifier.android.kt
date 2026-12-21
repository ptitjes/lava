package io.github.ptitjes.lava.ui.editor.canvas

import androidx.compose.foundation.magnifier
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density

internal actual fun Modifier.editorMagnifier(sourceCenter: Density.() -> Offset): Modifier =
    magnifier(sourceCenter = sourceCenter)
