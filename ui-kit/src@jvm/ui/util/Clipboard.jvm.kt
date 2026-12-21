package io.github.ptitjes.lava.ui.util

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalComposeUiApi::class)
public actual fun createClipEntry(text: String): ClipEntry = ClipEntry(StringSelection(text))

@OptIn(ExperimentalComposeUiApi::class)
public actual suspend fun readClipEntryText(clipEntry: ClipEntry): String? {
    val transferable = clipEntry.nativeClipEntry as? Transferable ?: return null
    if (!transferable.isDataFlavorSupported(DataFlavor.stringFlavor)) return null
    return withContext(Dispatchers.IO) {
        try {
            transferable.getTransferData(DataFlavor.stringFlavor) as? String
        } catch (_: Exception) {
            null
        }
    }
}
