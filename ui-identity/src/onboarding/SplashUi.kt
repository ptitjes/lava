package io.github.ptitjes.lava.ui.identity.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.ui.theme.LavaTheme

@CircuitInject(SplashScreen::class, AppScope::class)
@Composable
public fun SplashUi(
    state: SplashScreen.State,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxSize().background(LavaTheme.colors.surface).padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            BasicText(
                text = "Lava",
                style =
                    TextStyle(
                        color = LavaTheme.colors.textPrimary,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
            )
            if (state.isChecking) {
                BasicText(
                    text = "Loading...",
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
