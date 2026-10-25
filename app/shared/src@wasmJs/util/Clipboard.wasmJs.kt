package io.github.ptitjes.lava.ui.util

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.ClipboardItem
import kotlin.js.ExperimentalWasmJsInterop

@OptIn(ExperimentalComposeUiApi::class, ExperimentalWasmJsInterop::class)
private fun createClipboardItem(text: String): ClipboardItem =
    js("new ClipboardItem({ 'text/plain': new Blob([text], { type: 'text/plain' }) })")

@OptIn(ExperimentalComposeUiApi::class, ExperimentalWasmJsInterop::class)
public actual fun createClipEntry(text: String): ClipEntry {
    val array = JsArray<ClipboardItem>()
    array[0] = createClipboardItem(text)
    return ClipEntry(array)
}
