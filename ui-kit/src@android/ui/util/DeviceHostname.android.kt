package io.github.ptitjes.lava.ui.util

import android.os.Build

public actual fun defaultDeviceName(): String =
    Build.MODEL.takeIf { it.isNotBlank() } ?: "Android Device"
