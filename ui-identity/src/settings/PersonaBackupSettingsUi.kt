package io.github.ptitjes.lava.ui.identity.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.ui.components.SectionCard
import io.github.ptitjes.lava.ui.identity.keyring.PersonaIdSection
import io.github.ptitjes.lava.ui.identity.qr.copyTextAsync
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.theme.LavaTheme

@CircuitInject(PersonaBackupSettingsScreen::class, AppScope::class)
@Composable
public fun PersonaBackupSettingsUi(
    state: PersonaBackupSettingsScreen.State,
    modifier: Modifier = Modifier,
) {
    PersonaBackupSettingsContent(
        state = state,
        modifier = modifier,
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun PersonaBackupSettingsContent(
    state: PersonaBackupSettingsScreen.State,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        SectionCard(
            title = "Public Inception Backup",
            subtitle =
                "Copy your non-secret public Inception bundle (JSON) to pair " +
                    "with your 24-word recovery phrase when restoring on a replacement device.",
        ) {
            when {
                state.isLoading ->
                    LavaText(
                        text = "Loading public Inception bundle...",
                        style = typography.bodySmall.copy(color = colors.textSecondary),
                    )
                !state.errorMessage.isNullOrBlank() ->
                    LavaText(
                        text = state.errorMessage,
                        style = typography.bodySmall.copy(color = colors.error),
                    )
                !state.hasBundle ->
                    LavaText(
                        text = "No active Persona Inception bundle available.",
                        style = typography.bodySmall.copy(color = colors.textSecondary),
                    )
                else ->
                    PersonaBackupBundleSection(
                        state = state,
                        onCopyBundle = {
                            copyTextAsync(clipboard, coroutineScope, state.bundleText)
                            state.eventSink(PersonaBackupSettingsScreen.Event.CopyBundle)
                        },
                    )
            }
        }
    }
}

@Composable
private fun PersonaBackupBundleSection(
    state: PersonaBackupSettingsScreen.State,
    onCopyBundle: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val personaId = state.personaId.orEmpty()
    if (personaId.isNotBlank()) {
        PersonaIdSection(personaId = personaId)
        Spacer(modifier = Modifier.height(spacing.md))
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LavaButton(onClick = onCopyBundle) {
            LavaText(
                text = if (state.isBundleCopied) "Copied!" else "Copy Bundle",
                style = typography.bodySmall.copy(color = colors.textOnAccent),
            )
        }
    }
}
