package io.github.ptitjes.lava.ui.screens.tree

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.repository.toRootId
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

public class JoinRootDialogStateHolder(
    private val treeStore: TreeStore,
    private val coroutineScope: CoroutineScope,
    private val onRootJoined: (rootId: String) -> Unit,
) {
    public var isOpen: Boolean by mutableStateOf(false)
        private set

    public var uriInput: String by mutableStateOf("")
        private set

    public var errorMessage: String? by mutableStateOf(null)
        private set

    public var isJoining: Boolean by mutableStateOf(false)
        private set

    public fun open() {
        isOpen = true
        uriInput = ""
        errorMessage = null
    }

    public fun dismiss() {
        isOpen = false
        uriInput = ""
        errorMessage = null
    }

    public fun updateUriInput(uri: String) {
        uriInput = uri
    }

    public fun submit(uri: String = uriInput) {
        coroutineScope.launch {
            isJoining = true
            val result = runSuspendCatching {
                val rawUri = uri.ifBlank { uriInput }.trim()
                val parsed = LavaRendezvous.parseRootInviteUri(rawUri)
                val (targetRootId, targetRootName) =
                    if (parsed != null) {
                        parsed.rootId to parsed.name
                    } else if (rawUri.isNotBlank()) {
                        rawUri to rawUri
                    } else {
                        null to "Joined Root"
                    }
                val created =
                    treeStore.createRoot(name = targetRootName, rootId = targetRootId?.toRootId())
                treeStore.setRootShared(created.rootId, true)
                val resultRoot = created.copy(isShared = true)
                onRootJoined(resultRoot.rootId.value)
                isOpen = false
                uriInput = ""
            }
            result.onFailure { e ->
                errorMessage = e.message ?: "Failed to join root"
            }
            isJoining = false
        }
    }

    public val state: TreeNavigatorScreen.JoinRootDialogState?
        get() =
            if (isOpen) {
                TreeNavigatorScreen.JoinRootDialogState(
                    uriInput = uriInput,
                    errorMessage = errorMessage,
                    isJoining = isJoining,
                )
            } else {
                null
            }
}
