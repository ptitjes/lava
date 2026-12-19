package io.github.ptitjes.lava.ui.identity.keyring

import java.awt.FileDialog
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.io.File

internal actual fun savePublicPersonaFile(
    suggestedFileName: String,
    content: String,
): String? {
    if (GraphicsEnvironment.isHeadless()) return null
    val dialog =
        FileDialog(null as Frame?, "Export Contact's Public Persona", FileDialog.SAVE).apply {
            file = suggestedFileName
            isVisible = true
        }
    val dir = dialog.directory ?: return null
    val selectedFile = dialog.file ?: return null
    val target = File(dir, selectedFile)
    target.writeText(content, Charsets.UTF_8)
    return target.absolutePath
}
