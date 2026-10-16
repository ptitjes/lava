package io.github.ptitjes.lava.ui.kit

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import io.github.ptitjes.lava.ui.util.rememberSyncedTextFieldState as utilRememberSyncedTextFieldState

@Composable
public fun rememberSyncedTextFieldState(
    value: String,
    onValueChange: (String) -> Unit,
): TextFieldState = utilRememberSyncedTextFieldState(value = value, onValueChange = onValueChange)
