package io.github.ptitjes.lava

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import io.github.ptitjes.lava.di.AndroidAppGraphs
import io.github.ptitjes.lava.ui.OldApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val graph = AndroidAppGraphs.create(filesDir = filesDir.absolutePath)
        setContent {
            OldApp(graph = graph)
        }
    }
}

@Preview
@Composable
fun OldAppAndroidPreview() {
    OldApp()
}
