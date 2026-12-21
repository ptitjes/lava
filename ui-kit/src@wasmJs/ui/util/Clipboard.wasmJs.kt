package io.github.ptitjes.lava.ui.util

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.ClipboardItem

@OptIn(ExperimentalComposeUiApi::class, ExperimentalWasmJsInterop::class)
private fun createClipboardItem(text: String): ClipboardItem =
    js("new ClipboardItem({ 'text/plain': new Blob([text], { type: 'text/plain' }) })")

@OptIn(ExperimentalComposeUiApi::class, ExperimentalWasmJsInterop::class)
public actual fun createClipEntry(text: String): ClipEntry {
    val array = JsArray<ClipboardItem>()
    array[0] = createClipboardItem(text)
    return ClipEntry(array)
}

@OptIn(ExperimentalComposeUiApi::class)
public actual suspend fun readClipEntryText(clipEntry: ClipEntry): String? =
    null
