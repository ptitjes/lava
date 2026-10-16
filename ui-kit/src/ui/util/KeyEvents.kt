package io.github.ptitjes.lava.ui.util

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.utf16CodePoint

/**
 * Resolves the effective shortcut [Key] from [KeyEvent.utf16CodePoint] when a layout-resolved ASCII
 * character is available (so `Ctrl`/`Cmd` shortcuts follow non-QWERTY layouts such as Dvorak,
 * AZERTY, or BÉPO on native backends that report physical scancodes in [KeyEvent.key]), falling
 * back to [KeyEvent.key] when the event carries no printable shortcut character.
 */
@Suppress("CyclomaticComplexMethod")
public fun KeyEvent.shortcutKey(): Key =
    when (utf16CodePoint.toChar().lowercaseChar()) {
        'a' -> Key.A
        'b' -> Key.B
        'c' -> Key.C
        'd' -> Key.D
        'e' -> Key.E
        'f' -> Key.F
        'g' -> Key.G
        'h' -> Key.H
        'i' -> Key.I
        'j' -> Key.J
        'k' -> Key.K
        'l' -> Key.L
        'm' -> Key.M
        'n' -> Key.N
        'o' -> Key.O
        'p' -> Key.P
        'q' -> Key.Q
        'r' -> Key.R
        's' -> Key.S
        't' -> Key.T
        'u' -> Key.U
        'v' -> Key.V
        'w' -> Key.W
        'x' -> Key.X
        'y' -> Key.Y
        'z' -> Key.Z
        '\\' -> Key.Backslash
        else -> key
    }
