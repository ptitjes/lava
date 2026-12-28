package io.github.ptitjes.lava

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import com.slack.circuit.runtime.screen.Screen
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.net.hasLocalNetworkPermission
import io.github.ptitjes.lava.ui.di.AndroidAppGraphs
import io.github.ptitjes.lava.ui.di.AppGraph
import io.github.ptitjes.lava.ui.resolveInitialScreen
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LavaApplication : Application() {
    data class LaunchState(
        val coreGraph: CoreGraph,
        val appGraph: AppGraph,
        val initialScreen: Screen,
    )

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val isTerminated = AtomicBoolean(false)
    private val startedActivityCount = AtomicInteger(0)
    private val screenInteractive = AtomicBoolean(true)
    private val _launchState = MutableStateFlow<LaunchState?>(null)
    private val _localNetworkAccess = MutableStateFlow(false)
    private val _discoveryEnabled = MutableStateFlow(false)
    private var bootstrapJob: Job? = null
    private var screenStateReceiver: BroadcastReceiver? = null

    val launchState: StateFlow<LaunchState?> = _launchState.asStateFlow()
    val localNetworkAccess: StateFlow<Boolean> = _localNetworkAccess.asStateFlow()
    val discoveryEnabled: StateFlow<Boolean> = _discoveryEnabled.asStateFlow()

    private val activityLifecycleCallbacks =
        object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

            override fun onActivityStarted(activity: Activity) {
                startedActivityCount.incrementAndGet()
                updateDiscoveryEnabled()
            }

            override fun onActivityResumed(activity: Activity) = Unit

            override fun onActivityPaused(activity: Activity) = Unit

            override fun onActivityStopped(activity: Activity) {
                val remaining = startedActivityCount.decrementAndGet()
                if (remaining < 0) {
                    startedActivityCount.set(0)
                }
                if (!activity.isChangingConfigurations) {
                    updateDiscoveryEnabled()
                }
            }

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

            override fun onActivityDestroyed(activity: Activity) = Unit
        }

    private fun updateDiscoveryEnabled() {
        _discoveryEnabled.value = startedActivityCount.get() > 0 && screenInteractive.get()
    }

    fun refreshLocalNetworkPermission() {
        _localNetworkAccess.value = hasLocalNetworkPermission(applicationContext)
    }

    override fun onCreate() {
        super.onCreate()
        screenInteractive.set(
            getSystemService(PowerManager::class.java)?.isInteractive ?: true,
        )
        registerActivityLifecycleCallbacks(activityLifecycleCallbacks)
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    when (intent.action) {
                        Intent.ACTION_SCREEN_ON -> {
                            screenInteractive.set(true)
                            updateDiscoveryEnabled()
                        }
                        Intent.ACTION_SCREEN_OFF -> {
                            screenInteractive.set(false)
                            updateDiscoveryEnabled()
                        }
                    }
                }
            }
        val filter =
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(receiver, filter)
        }
        screenStateReceiver = receiver
        refreshLocalNetworkPermission()
        bootstrapJob =
            applicationScope.launch {
                val (coreGraph, appGraph) =
                    AndroidAppGraphs.create(
                        context = applicationContext,
                        filesDir = filesDir.absolutePath,
                        localNetworkAccess = localNetworkAccess,
                        discoveryEnabled = discoveryEnabled,
                    )
                if (isTerminated.get()) {
                    appGraph.close()
                    withContext(NonCancellable) {
                        coreGraph.close()
                    }
                    return@launch
                }
                val initialScreen =
                    resolveInitialScreen(coreGraph = coreGraph, appGraph = appGraph)
                _launchState.value = LaunchState(coreGraph, appGraph, initialScreen)
                if (isTerminated.get()) {
                    val active = _launchState.getAndUpdate { null }
                    if (active != null) {
                        active.appGraph.close()
                        withContext(NonCancellable) {
                            active.coreGraph.close()
                        }
                    }
                }
            }
    }

    override fun onTerminate() {
        isTerminated.set(true)
        unregisterActivityLifecycleCallbacks(activityLifecycleCallbacks)
        screenStateReceiver?.let { receiver ->
            val _ = runCatching { unregisterReceiver(receiver) }
        }
        screenStateReceiver = null
        _discoveryEnabled.value = false
        bootstrapJob?.cancel()
        bootstrapJob = null
        val active = _launchState.getAndUpdate { null }
        if (active != null) {
            active.appGraph.close()
            applicationScope.launch {
                withContext(NonCancellable) {
                    active.coreGraph.close()
                }
                applicationScope.cancel()
            }
        } else {
            applicationScope.cancel()
        }
        super.onTerminate()
    }
}
