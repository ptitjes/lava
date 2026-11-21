package io.github.ptitjes.lava.ui.screens.workbench

import androidx.compose.ui.input.pointer.PointerIcon
import java.awt.Cursor

internal actual val HorizontalResizePointerIcon: PointerIcon =
    PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR))

internal actual val VerticalResizePointerIcon: PointerIcon =
    PointerIcon(Cursor(Cursor.S_RESIZE_CURSOR))
