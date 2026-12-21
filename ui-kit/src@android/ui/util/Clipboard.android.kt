package io.github.ptitjes.lava.ui.util

import android.content.ClipData
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry

@OptIn(ExperimentalComposeUiApi::class)
public actual fun createClipEntry(text: String): ClipEntry = ClipEntry(ClipData.newPlainText("text", text))

@OptIn(ExperimentalComposeUiApi::class)
public actual suspend fun readClipEntryText(clipEntry: ClipEntry): String? {
    val clipData = clipEntry.clipData
    if (clipData.itemCount == 0) return null
    return clipData.getItemAt(0)?.text?.toString()
}
