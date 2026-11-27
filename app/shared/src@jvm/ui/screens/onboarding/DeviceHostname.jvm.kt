package io.github.ptitjes.lava.ui.screens.onboarding

import java.net.InetAddress

public actual fun defaultDeviceName(): String =
    runCatching { InetAddress.getLocalHost().hostName }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: "Desktop"
