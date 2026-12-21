package io.github.ptitjes.lava.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.ui.components.SectionCard
import io.github.ptitjes.lava.ui.components.SettingBox
import io.github.ptitjes.lava.ui.components.StatusBadge
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextArea
import io.github.ptitjes.lava.ui.kit.LavaTextField
import io.github.ptitjes.lava.ui.kit.rememberSyncedTextFieldState
import io.github.ptitjes.lava.ui.theme.LavaTheme

@CircuitInject(HubSettingsScreen::class, AppScope::class)
@Composable
public fun HubSettingsUi(
    state: HubSettingsScreen.State,
    modifier: Modifier = Modifier,
) {
    val spacing = LavaTheme.spacing
    val colors = LavaTheme.colors

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        SectionCard(
            title = "WebSocket Hub Relay",
            subtitle =
                "Configure an optional WebSocket Hub for remote sync. " +
                    "Leave empty for zero-config local LAN operation.",
            headerTrailing = {
                if (state.isConfigured) {
                    StatusBadge(
                        text = "Configured",
                        textColor = colors.syncConnected,
                        backgroundColor = colors.syncConnected.copy(alpha = 0.15f),
                    )
                } else {
                    StatusBadge(
                        text = "Local LAN Only",
                        textColor = colors.textMuted,
                        backgroundColor = colors.surfaceContainer,
                    )
                }
            },
        ) {
            HubUrlSetting(
                hubUrl = state.hubUrl,
                onUpdate = { state.eventSink(HubSettingsScreen.Event.UpdateHubUrl(it)) },
            )
            if (state.supportsCustomCaPinning) {
                PinnedCaCertificateSetting(
                    pinnedCa = state.pinnedCaCertificate,
                    onUpdate = {
                        state.eventSink(HubSettingsScreen.Event.UpdatePinnedCaCertificate(it))
                    },
                )
            } else {
                UnsupportedCustomCaPinningNotice(
                    hasPinnedCa = !state.pinnedCaCertificate.isNullOrBlank(),
                )
            }
            if (state.isConfigured) {
                ClearHubSettingsAction(
                    onClear = { state.eventSink(HubSettingsScreen.Event.ClearHubSettings) },
                )
            }
        }
    }
}

@Composable
private fun HubUrlSetting(
    hubUrl: String?,
    onUpdate: (String?) -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    SettingBox(
        labelKey = "Hub Server URL",
        descriptionKey = "Secure WebSocket URL (e.g. wss://hub.example.com/ws)",
    ) {
        val fieldState =
            rememberSyncedTextFieldState(
                value = hubUrl.orEmpty(),
                onValueChange = onUpdate,
            )
        LavaTextField(
            state = fieldState,
            modifier = Modifier.fillMaxWidth(),
            placeholder = {
                LavaText(
                    text = "wss://hub.example.com/ws",
                    color = colors.textMuted,
                    style = typography.bodySmall,
                )
            },
        )
    }
}

@Composable
private fun PinnedCaCertificateSetting(
    pinnedCa: String?,
    onUpdate: (String?) -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    SettingBox(
        labelKey = "Pinned CA Certificate",
        descriptionKey =
            "Optional trusted CA certificate in PEM format. " +
                "Mismatched certificates are rejected.",
    ) {
        val fieldState =
            rememberSyncedTextFieldState(
                value = pinnedCa.orEmpty(),
                onValueChange = onUpdate,
            )
        LavaTextArea(
            state = fieldState,
            modifier = Modifier.fillMaxWidth().height(84.dp),
            placeholder = {
                LavaText(
                    text = "-----BEGIN CERTIFICATE-----\n...\n-----END CERTIFICATE-----",
                    color = colors.textMuted,
                    style = typography.bodySmall,
                )
            },
        )
    }
}

@Composable
private fun UnsupportedCustomCaPinningNotice(
    hasPinnedCa: Boolean,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    SettingBox(
        labelKey = "Pinned CA Certificate",
        descriptionKey =
            "Custom CA certificate pinning is not supported on this platform. " +
                "Only system-trusted CAs can be used for Hub connections.",
    ) {
        if (hasPinnedCa) {
            LavaText(
                text =
                    "A pinned CA certificate is currently configured; " +
                        "Hub connections will refuse to dial until it is cleared.",
                color = colors.textMuted,
                style = typography.bodySmall,
            )
        }
    }
}

@Composable
private fun ClearHubSettingsAction(
    onClear: () -> Unit,
) {
    val spacing = LavaTheme.spacing

    Row(
        modifier = Modifier.fillMaxWidth().padding(top = spacing.xs),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LavaOutlinedButton(onClick = onClear) {
            LavaText("Clear Hub Configuration")
        }
    }
}
