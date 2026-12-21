package io.github.ptitjes.lava.ui.util

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry

@OptIn(ExperimentalComposeUiApi::class)
public actual fun createClipEntry(text: String): ClipEntry =
    ClipEntry.withPlainText(text)

@OptIn(ExperimentalComposeUiApi::class)
public actual suspend fun readClipEntryText(clipEntry: ClipEntry): String? =
    clipEntry.getPlainText()
