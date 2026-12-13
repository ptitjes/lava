package io.github.ptitjes.lava

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.ui.App
import io.github.ptitjes.lava.ui.AppPreview
import io.github.ptitjes.lava.ui.di.AndroidAppGraphs
import io.github.ptitjes.lava.ui.di.AppGraph
import kotlinx.coroutines.runBlocking

class MainActivity : ComponentActivity() {
    private var coreGraph: CoreGraph? = null
    private var appGraph: AppGraph? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val (core, app) =
            AndroidAppGraphs.create(context = this, filesDir = filesDir.absolutePath)
        coreGraph = core
        appGraph = app
        setContent {
            App(circuit = app.circuit)
        }
    }

    override fun onDestroy() {
        appGraph?.close()
        runBlocking { coreGraph?.close() }
        appGraph = null
        coreGraph = null
        super.onDestroy()
    }
}

@Preview
@Composable
fun AppAndroidPreview() {
    AppPreview()
}
