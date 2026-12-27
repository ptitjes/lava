package io.github.ptitjes.lava.net

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** Runtime permission required on Android 17 (API 37+) for local network and mDNS access. */
public const val ACCESS_LOCAL_NETWORK_PERMISSION: String = "android.permission.ACCESS_LOCAL_NETWORK"

/** First Android API level requiring [ACCESS_LOCAL_NETWORK_PERMISSION] at runtime. */
internal const val ACCESS_LOCAL_NETWORK_MIN_SDK: Int = 37

/** Returns whether [ACCESS_LOCAL_NETWORK_PERMISSION] must be requested at runtime on [sdkInt]. */
public fun requiresLocalNetworkPermission(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
    sdkInt >= ACCESS_LOCAL_NETWORK_MIN_SDK

/** Returns whether local network access is currently allowed for [context]. */
public fun hasLocalNetworkPermission(
    context: Context,
    sdkInt: Int = Build.VERSION.SDK_INT,
): Boolean =
    !requiresLocalNetworkPermission(sdkInt) ||
        context.checkSelfPermission(ACCESS_LOCAL_NETWORK_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED
