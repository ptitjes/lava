package io.github.ptitjes.lava.ui.editor

/**
 * Tracks soft keyboard visibility transitions so editor focus is only cleared after the keyboard
 * has actually been shown and subsequently dismissed by the user.
 */
internal class ImeVisibilityDismissTracker {
    private var wasImeVisible: Boolean = false

    fun onImeVisibilityChanged(isImeVisible: Boolean): Boolean {
        val dismissed = wasImeVisible && !isImeVisible
        wasImeVisible = isImeVisible
        return dismissed
    }
}
