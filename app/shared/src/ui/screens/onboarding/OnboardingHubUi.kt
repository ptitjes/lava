package io.github.ptitjes.lava.ui.screens.onboarding

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.ui.screens.workbench.LavaIcons
import io.github.ptitjes.lava.ui.theme.LavaTheme

@CircuitInject(OnboardingHubScreen::class, AppScope::class)
@Composable
public fun OnboardingHubUi(
    state: OnboardingHubScreen.State,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxSize().background(LavaTheme.colors.surface).padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            BasicText(
                text = "Welcome to Lava",
                style =
                    TextStyle(
                        color = LavaTheme.colors.textPrimary,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
            )
            BasicText(
                text = "Choose how you want to set up your workspace",
                style =
                    TextStyle(
                        color = LavaTheme.colors.textSecondary,
                        fontSize = 14.sp,
                    ),
            )

            OnboardingTile(
                icon = LavaIcons.keyring,
                title = "I already have Lava on a device",
                description = "Pair this device with an existing Lava device to sync your vault.",
                onClick = { state.eventSink(OnboardingHubScreen.Event.PairExistingDevice) },
            )

            OnboardingTile(
                icon = LavaIcons.explorer,
                title = "I don't have any existing Lava vault",
                description =
                    "Create a new Local Vault and generate a fresh identity on this device.",
                onClick = { state.eventSink(OnboardingHubScreen.Event.CreateLocalVault) },
            )

            BasicText(
                text = "Restore from recovery phrase",
                modifier =
                    Modifier.clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) {
                            state.eventSink(OnboardingHubScreen.Event.RestoreFromRecoveryPhrase)
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                style =
                    TextStyle(
                        color = LavaTheme.colors.accentPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    ),
            )
        }
    }
}

@Composable
private fun OnboardingTile(
    icon: ImageVector,
    title: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(shape)
                .background(LavaTheme.colors.surfaceElevated, shape)
                .border(1.dp, LavaTheme.colors.borderSubtle, shape)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(18.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            imageVector = icon,
            contentDescription = null,
            colorFilter = ColorFilter.tint(LavaTheme.colors.accentPrimary),
            modifier = Modifier.size(28.dp),
        )
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            BasicText(
                text = title,
                style =
                    TextStyle(
                        color = LavaTheme.colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
            )
            BasicText(
                text = description,
                style =
                    TextStyle(
                        color = LavaTheme.colors.textSecondary,
                        fontSize = 13.sp,
                    ),
            )
        }
    }
}
