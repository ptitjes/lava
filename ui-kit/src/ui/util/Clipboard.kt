package io.github.ptitjes.lava.ui.util

import androidx.compose.ui.platform.ClipEntry

public expect fun createClipEntry(text: String): ClipEntry

public expect suspend fun readClipEntryText(clipEntry: ClipEntry): String?
