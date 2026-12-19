package io.github.ptitjes.lava.ui.identity.keyring

internal expect fun savePublicPersonaFile(
    suggestedFileName: String,
    content: String,
): String?
