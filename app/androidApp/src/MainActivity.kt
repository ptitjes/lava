package io.github.ptitjes.lava

import android.os.Bundle
import androidx.activity.ComponentActivity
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
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val lavaApplication = application as LavaApplication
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
