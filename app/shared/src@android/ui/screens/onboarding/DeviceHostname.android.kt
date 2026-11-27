package io.github.ptitjes.lava.ui.screens.onboarding

import android.os.Build

public actual fun defaultDeviceName(): String =
    Build.MODEL.takeIf { it.isNotBlank() } ?: "Android Device"
