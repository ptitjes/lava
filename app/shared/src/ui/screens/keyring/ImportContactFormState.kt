package io.github.ptitjes.lava.ui.screens.keyring

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.repository.ContactCardState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

public class ImportContactFormState(
    initialInput: String = "",
    private val contactStore: ContactStore? = null,
    private val coroutineScope: CoroutineScope? = null,
    private val onDismiss: (() -> Unit)? = null,
) {
    public var inputText: String by mutableStateOf(initialInput)
        private set

    public var errorMessage: String? by mutableStateOf(null)
        private set

    public fun updateInput(text: String) {
        inputText = text
        errorMessage = null
    }

    public fun reset() {
        inputText = ""
        errorMessage = null
    }

    public fun submit(
        rawUriOrText: String = inputText,
        onSuccess: ((ContactCardState) -> Unit)? = null,
    ): Boolean {
        val inputToParse = rawUriOrText.ifBlank { inputText }
        val parsed = parseContactCardUri(inputToParse)
        return if (parsed != null) {
            errorMessage = null
            if (contactStore != null && coroutineScope != null) {
                coroutineScope.launch {
                    contactStore.addContact(parsed)
                    reset()
                    onDismiss?.invoke()
                    onSuccess?.invoke(parsed)
                }
            } else {
                reset()
                onDismiss?.invoke()
                onSuccess?.invoke(parsed)
            }
            true
        } else {
            errorMessage = "Invalid Contact Card invite link or payload."
            false
        }
    }
}
