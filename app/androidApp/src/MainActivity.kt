package io.github.ptitjes.lava

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.tooling.preview.Preview
import io.github.ptitjes.lava.net.ACCESS_LOCAL_NETWORK_PERMISSION
import io.github.ptitjes.lava.net.hasLocalNetworkPermission
import io.github.ptitjes.lava.net.requiresLocalNetworkPermission
import io.github.ptitjes.lava.ui.App
import io.github.ptitjes.lava.ui.AppPreview

class MainActivity : ComponentActivity() {
    private var localNetworkPermissionRequested = false

    private val localNetworkPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            (application as LavaApplication).refreshLocalNetworkPermission()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        super.onCreate(savedInstanceState)
        val lavaApplication = application as LavaApplication
        lavaApplication.refreshLocalNetworkPermission()
        localNetworkPermissionRequested =
            savedInstanceState?.getBoolean(KEY_LOCAL_NETWORK_PERMISSION_REQUESTED, false) ?: false
        if (
            requiresLocalNetworkPermission() &&
                !localNetworkPermissionRequested &&
                !hasLocalNetworkPermission(this)
        ) {
            localNetworkPermissionRequested = true
            localNetworkPermissionLauncher.launch(ACCESS_LOCAL_NETWORK_PERMISSION)
        }
        val contentView = findViewById<View>(android.R.id.content)
        contentView.viewTreeObserver.addOnPreDrawListener(
            object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (lavaApplication.launchState.value != null) {
                        contentView.viewTreeObserver.removeOnPreDrawListener(this)
                        return true
                    }
                    return false
                }
            },
        )
        setContent {
            val launchState by lavaApplication.launchState.collectAsState()
            val ready = launchState
            if (ready != null) {
                App(circuit = ready.appGraph.circuit, initialScreen = ready.initialScreen)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        (application as LavaApplication).refreshLocalNetworkPermission()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(
            KEY_LOCAL_NETWORK_PERMISSION_REQUESTED,
            localNetworkPermissionRequested,
        )
    }

    private companion object {
        const val KEY_LOCAL_NETWORK_PERMISSION_REQUESTED = "local_network_permission_requested"
    }
}

@Preview
@Composable
fun AppAndroidPreview() {
    AppPreview()
}
