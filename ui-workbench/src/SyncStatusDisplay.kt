package io.github.ptitjes.lava.ui.workbench

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import io.github.ptitjes.lava.core.sync.HubConnectionStatus
import io.github.ptitjes.lava.core.sync.NetworkSyncState
import io.github.ptitjes.lava.ui.contracts.SyncStatus
import io.github.ptitjes.lava.ui.theme.LavaTheme

internal fun resolveSyncStatus(syncState: NetworkSyncState?): SyncStatus {
    if (syncState == null) return SyncStatus.OFFLINE
    return when {
        syncState.hubConnectionStatus is HubConnectionStatus.Connecting -> SyncStatus.CONNECTING
        syncState.pendingSyncOperations > 0 -> SyncStatus.CONNECTING
        syncState.connectedPeerCount > 0 -> SyncStatus.SYNCED
        syncState.hubConnectionStatus is HubConnectionStatus.Connected -> SyncStatus.CONNECTED
        else -> SyncStatus.OFFLINE
    }
}

@Composable
internal fun syncStatusLedColor(status: SyncStatus): Color {
    val colors = LavaTheme.colors
    return when (status) {
        SyncStatus.SYNCED -> colors.syncSynced
        SyncStatus.CONNECTED -> colors.syncConnected
        SyncStatus.CONNECTING -> colors.syncConnecting
        SyncStatus.OFFLINE -> colors.syncOffline
    }
}

internal fun syncStatusLabel(status: SyncStatus): String =
    when (status) {
        SyncStatus.SYNCED -> "Synced"
        SyncStatus.CONNECTED -> "Connected"
        SyncStatus.CONNECTING -> "Syncing…"
        SyncStatus.OFFLINE -> "Offline"
    }
