package io.github.ptitjes.lava.ui.util

import platform.UIKit.UIDevice

public actual fun defaultDeviceName(): String =
    UIDevice.currentDevice.name.takeIf { it.isNotBlank() } ?: "iOS Device"
