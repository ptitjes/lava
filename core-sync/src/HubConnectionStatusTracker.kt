package io.github.ptitjes.lava.core.sync

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@SingleIn(CoreScope::class)
@Inject
public class HubConnectionStatusTracker {
    private val _status = MutableStateFlow<HubConnectionStatus>(HubConnectionStatus.Unconfigured)
    public val status: StateFlow<HubConnectionStatus> = _status.asStateFlow()

    public fun update(status: HubConnectionStatus) {
        _status.value = status
    }
}
