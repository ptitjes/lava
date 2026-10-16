package io.github.ptitjes.lava

import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import org.slf4j.LoggerFactory

private object DesktopInputDiagnostics

private val inputLogger = LoggerFactory.getLogger(DesktopInputDiagnostics::class.java)

internal fun Modifier.desktopInputDiagnostics(windowLabel: String): Modifier =
    this.onFocusChanged { focusState ->
            if (inputLogger.isDebugEnabled) {
                inputLogger.debug(
                    "[{}] focus changed: isFocused={}, hasFocus={}",
                    windowLabel,
                    focusState.isFocused,
                    focusState.hasFocus,
                )
            }
        }
        .onPreviewKeyEvent { event ->
            if (inputLogger.isTraceEnabled) {
                inputLogger.trace(
                    "[{}] preview key: {}",
                    windowLabel,
                    formatKeyEvent(event),
                )
            }
            false
        }
        .onKeyEvent { event ->
            if (inputLogger.isDebugEnabled) {
                inputLogger.debug(
                    "[{}] unhandled key: {}",
                    windowLabel,
                    formatKeyEvent(event),
                )
            }
            false
        }

private fun formatKeyEvent(event: KeyEvent): String {
    val cp = event.utf16CodePoint
    val ch = if (cp in 0x20..0x7E) "'${cp.toChar()}'" else "U+%04X".format(cp)
    return "type=${event.type} key=${event.key} cp=$cp ($ch) " +
        "ctrl=${event.isCtrlPressed} alt=${event.isAltPressed} " +
        "shift=${event.isShiftPressed} meta=${event.isMetaPressed}"
}
