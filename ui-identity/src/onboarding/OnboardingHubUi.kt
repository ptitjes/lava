package io.github.ptitjes.lava.ui.identity.onboarding

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.ui.kit.LavaIcon
import io.github.ptitjes.lava.ui.kit.LavaSurface
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextButton
import io.github.ptitjes.lava.ui.screens.workbench.LavaIcons
import io.github.ptitjes.lava.ui.theme.LavaTheme

@CircuitInject(OnboardingHubScreen::class, AppScope::class)
@Composable
public fun OnboardingHubUi(
    state: OnboardingHubScreen.State,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(LavaTheme.colors.surface)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            LavaText(
                text = "Welcome to Lava",
                style =
                    TextStyle(
                        color = LavaTheme.colors.textPrimary,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
            )
            LavaText(
                text = "Choose how you want to set up your workspace",
                style =
                    TextStyle(
                        color = LavaTheme.colors.textSecondary,
                        fontSize = 14.sp,
                    ),
            )

            OnboardingOptionsList(state = state)
        }
    }
}

@Composable
private fun OnboardingOptionsList(
    state: OnboardingHubScreen.State,
) {
    OnboardingTile(
        icon = LavaIcons.keyring,
        title = "I already have Lava on a device",
        description = "Pair this device with an existing Lava device to sync your vault.",
        onClick = { state.eventSink(OnboardingHubScreen.Event.PairExistingDevice) },
    )

    OnboardingTile(
        icon = LavaIcons.explorer,
        title = "I don't have any existing Lava vault",
        description = "Create a new Local Vault and generate a fresh identity on this device.",
        onClick = { state.eventSink(OnboardingHubScreen.Event.CreateLocalVault) },
    )

    LavaTextButton(
        onClick = { state.eventSink(OnboardingHubScreen.Event.RestoreFromRecoveryPhrase) },
    ) {
        LavaText(
            text = "Restore from recovery phrase",
            style =
                TextStyle(
                    color = LavaTheme.colors.accentPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                ),
        )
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
    LavaSurface(
        modifier =
            modifier.fillMaxWidth().clip(shape).clickable(role = Role.Button, onClick = onClick),
        color = LavaTheme.colors.surfaceElevated,
        shape = shape,
        border = BorderStroke(1.dp, LavaTheme.colors.borderSubtle),
    ) {
        Row(
            modifier = Modifier.padding(18.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LavaIcon(
                imageVector = icon,
                contentDescription = null,
                tint = LavaTheme.colors.accentPrimary,
                modifier = Modifier.size(28.dp),
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                LavaText(
                    text = title,
                    style =
                        TextStyle(
                            color = LavaTheme.colors.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                )
                LavaText(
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
}
