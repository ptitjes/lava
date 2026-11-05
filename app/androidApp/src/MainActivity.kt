package io.github.ptitjes.lava

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import io.github.ptitjes.lava.ui.App
import io.github.ptitjes.lava.ui.di.AndroidAppGraphs

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val graph = AndroidAppGraphs.createForFilesDir(filesDir = filesDir.absolutePath)
        setContent {
            App(graph = graph)
        }
    }
}

@Preview
@Composable
fun AppAndroidPreview() {
    App(graph = AndroidAppGraphs.createInMemoryDefault())
}
