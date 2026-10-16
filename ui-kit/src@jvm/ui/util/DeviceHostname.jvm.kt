package io.github.ptitjes.lava.ui.util

import java.net.InetAddress

public actual fun defaultDeviceName(): String =
    runCatching { InetAddress.getLocalHost().hostName }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: "Desktop"
