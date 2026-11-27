package io.github.ptitjes.lava.ui.screens.onboarding

import platform.UIKit.UIDevice

public actual fun defaultDeviceName(): String =
    UIDevice.currentDevice.name.takeIf { it.isNotBlank() } ?: "iOS Device"
