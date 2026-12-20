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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.tooling.preview.Preview
import io.github.ptitjes.lava.ui.App
import io.github.ptitjes.lava.ui.AppPreview

class MainActivity : ComponentActivity() {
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
        val contentView = findViewById<View>(android.R.id.content)
        contentView.viewTreeObserver.addOnPreDrawListener(
            object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (lavaApplication.graphs.value != null) {
                        contentView.viewTreeObserver.removeOnPreDrawListener(this)
                        return true
                    }
                    return false
                }
            },
        )
        setContent {
            val graphs by lavaApplication.graphs.collectAsState()
            val appGraph = graphs?.second
            if (appGraph != null) {
                App(circuit = appGraph.circuit)
            }
        }
    }
}

@Preview
@Composable
fun AppAndroidPreview() {
    AppPreview()
}
