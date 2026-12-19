package io.github.ptitjes.lava.ui.identity.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextArea
import io.github.ptitjes.lava.ui.kit.LavaTextField
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.util.rememberSyncedTextFieldState

@Composable
internal fun HubRecoveryLookupSection(state: RestoreRecoveryPhraseScreen.State) {
    val cardShape = RoundedCornerShape(10.dp)
    Column(
        modifier =
            Modifier.fillMaxWidth()
                .background(LavaTheme.colors.surfaceElevated, cardShape)
                .border(1.dp, LavaTheme.colors.borderSubtle, cardShape)
                .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        HubRecoveryLookupHeader()

        HubUrlField(
            hubUrl = state.hubUrlInput,
            onValueChange = {
                state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdateHubUrlInput(it))
            },
        )

        if (state.supportsCustomCaPinning) {
            PinnedCaField(
                pinnedCa = state.pinnedCaCertificateInput,
                onValueChange = {
                    state.eventSink(
                        RestoreRecoveryPhraseScreen.Event.UpdatePinnedCaCertificateInput(it),
                    )
                },
            )
        } else {
            UnsupportedPinningNotice(
                hasPinnedCa = state.pinnedCaCertificateInput.isNotBlank(),
            )
        }

        HubRecoveryLookupActions(state)
    }
}

@Composable
private fun HubRecoveryLookupHeader() {
    BasicText(
        text = "Hub Recovery Lookup (optional)",
        style =
            TextStyle(
                color = LavaTheme.colors.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            ),
    )
    BasicText(
        text =
            "Lost your Inception bundle? Enter a Hub URL to fetch your public Inception " +
                "without sending your recovery phrase.",
        style = TextStyle(color = LavaTheme.colors.textSecondary, fontSize = 12.sp),
    )
}

@Composable
private fun HubRecoveryLookupActions(state: RestoreRecoveryPhraseScreen.State) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LavaOutlinedButton(
            onClick = { state.eventSink(RestoreRecoveryPhraseScreen.Event.LookupHubInception) },
            enabled = state.canLookupHub,
        ) {
            LavaText(if (state.isLookingUpHub) "Looking up Hub..." else "Look up on Hub")
        }
    }

    if (state.hubLookupStatus != null) {
        BasicText(
            text = state.hubLookupStatus,
            style =
                TextStyle(
                    color =
                        if (state.resolvedPersonaId != null) LavaTheme.colors.syncConnected
                        else LavaTheme.colors.textSecondary,
                    fontSize = 12.sp,
                ),
        )
    }

    if (state.hubLookupError != null) {
        BasicText(
            text = state.hubLookupError,
            style = TextStyle(color = LavaTheme.colors.error, fontSize = 12.sp),
        )
    }
}

@Composable
private fun HubUrlField(
    hubUrl: String,
    onValueChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BasicText(
            text = "Hub Server URL",
            style =
                TextStyle(
                    color = LavaTheme.colors.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                ),
        )
        val fieldState = rememberSyncedTextFieldState(hubUrl, onValueChange)
        LavaTextField(
            state = fieldState,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = {
                LavaText(
                    text = "wss://hub.example.com/ws",
                    style =
                        TextStyle(
                            color = LavaTheme.colors.textSecondary,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                        ),
                )
            },
        )
    }
}

@Composable
private fun PinnedCaField(
    pinnedCa: String,
    onValueChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BasicText(
            text = "Pinned CA Certificate (optional)",
            style =
                TextStyle(
                    color = LavaTheme.colors.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                ),
        )
        val fieldState = rememberSyncedTextFieldState(pinnedCa, onValueChange)
        LavaTextArea(
            state = fieldState,
            modifier = Modifier.fillMaxWidth().height(84.dp),
            placeholder = {
                LavaText(
                    text = "-----BEGIN CERTIFICATE-----\n...\n-----END CERTIFICATE-----",
                    style =
                        TextStyle(
                            color = LavaTheme.colors.textSecondary,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                        ),
                )
            },
        )
    }
}

@Composable
private fun UnsupportedPinningNotice(hasPinnedCa: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BasicText(
            text =
                "Custom CA certificate pinning is not supported on this platform. " +
                    "Only system-trusted CAs can be used for Hub lookup.",
            style = TextStyle(color = LavaTheme.colors.textSecondary, fontSize = 12.sp),
        )
        if (hasPinnedCa) {
            BasicText(
                text =
                    "A pinned CA certificate is configured; Hub lookup will refuse to dial until it is cleared.",
                style = TextStyle(color = LavaTheme.colors.error, fontSize = 12.sp),
            )
        }
    }
}
