package io.github.ptitjes.lava.ui.util

import android.content.ClipData
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry

@OptIn(ExperimentalComposeUiApi::class)
public actual fun createClipEntry(text: String): ClipEntry = ClipEntry(ClipData.newPlainText("text", text))
