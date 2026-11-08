package io.github.ptitjes.lava.ui.screens.keyring

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.ui.screens.workbench.KeyringIcon
import io.github.ptitjes.lava.ui.screens.workbench.SearchIcon
import io.github.ptitjes.lava.ui.screens.workbench.ShieldCheckIcon
import io.github.ptitjes.lava.ui.screens.workbench.TrashIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.util.createClipEntry
import kotlinx.coroutines.launch

@CircuitInject(PeerKeyringScreen::class, AppScope::class)
@Composable
public fun PeerKeyringUi(
    state: PeerKeyringScreen.State,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Column(
        modifier = modifier.fillMaxSize().background(colors.surface).padding(spacing.xl),
    ) {
        // Top Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                KeyringIcon(tint = colors.accentPrimary, size = 22.dp)
                Spacer(modifier = Modifier.width(spacing.sm))
                Text(
                    text = "Peer Keyring",
                    style =
                        typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary,
                        ),
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                Button(
                    onClick = { state.eventSink(PeerKeyringScreen.Event.OpenShareDialog) },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary),
                    shape = RoundedCornerShape(6.dp),
                ) {
                    Text(
                        text = "My Card",
                        style = typography.bodySmall.copy(color = colors.textOnAccent),
                    )
                }

                Button(
                    onClick = { state.eventSink(PeerKeyringScreen.Event.OpenImportDialog) },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.surfaceElevated),
                    shape = RoundedCornerShape(6.dp),
                ) {
                    Text(
                        text = "+ Import",
                        style = typography.bodySmall.copy(color = colors.textPrimary),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(spacing.md))

        // Local User Identity Card
        state.localUser?.let { localUser ->
            Box(
                modifier =
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.surfaceContainer)
                        .border(1.dp, colors.borderDefault, RoundedCornerShape(8.dp))
                        .padding(spacing.md),
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier =
                                    Modifier.width(32.dp)
                                        .height(32.dp)
                                        .clip(CircleShape)
                                        .background(colors.accentSelected),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = localUser.userId.take(2).uppercase(),
                                    style =
                                        typography.bodyMedium.copy(
                                            fontWeight = FontWeight.Bold,
                                            color = colors.accentPrimary,
                                        ),
                                )
                            }
                            Spacer(modifier = Modifier.width(spacing.sm))
                            Column {
                                Text(
                                    text = "This Device (${localUser.userId})",
                                    style =
                                        typography.bodyMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.textPrimary,
                                        ),
                                )
                                Text(
                                    text = state.localFingerprint,
                                    style =
                                        typography.bodySmall.copy(
                                            fontFamily = FontFamily.Monospace,
                                            color = colors.textSecondary,
                                            fontSize = 11.sp,
                                        ),
                                )
                            }
                        }

                        Box(
                            modifier =
                                Modifier.clip(RoundedCornerShape(4.dp))
                                    .background(colors.accentSelected)
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "Active Profile",
                                style =
                                    typography.bodySmall.copy(
                                        color = colors.accentPrimary,
                                        fontSize = 11.sp,
                                    ),
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(spacing.lg))

        // Search & Filter Bar
        OutlinedTextField(
            value = state.searchQuery,
            onValueChange = { state.eventSink(PeerKeyringScreen.Event.UpdateSearchQuery(it)) },
            placeholder = {
                Text("Filter contacts by name or fingerprint...", style = typography.bodyMedium)
            },
            leadingIcon = { SearchIcon(tint = colors.textSecondary, size = 16.dp) },
            modifier = Modifier.fillMaxWidth(),
            textStyle = typography.bodyMedium,
            colors =
                OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = colors.surfaceContainer,
                    unfocusedContainerColor = colors.surfaceContainer,
                ),
            shape = RoundedCornerShape(8.dp),
            singleLine = true,
        )

        Spacer(modifier = Modifier.height(spacing.md))

        // Contacts list header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Trusted Contacts (${state.filteredContacts.size})",
                style =
                    typography.bodySmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textSecondary,
                    ),
            )
        }

        Spacer(modifier = Modifier.height(spacing.xs))

        // Contacts list
        if (state.filteredContacts.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text =
                            if (state.searchQuery.isBlank()) "No contacts in keyring yet."
                            else "No contacts match '${state.searchQuery}'",
                        style = typography.bodyMedium.copy(color = colors.textSecondary),
                    )
                    Spacer(modifier = Modifier.height(spacing.xs))
                    Text(
                        text =
                            "Import a contact card or pair devices to establish trusted peer keys.",
                        style = typography.bodySmall.copy(color = colors.textMuted),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                items(state.filteredContacts, key = { it.userId }) { contact ->
                    ContactRowItem(
                        contact = contact,
                        isSelected = state.selectedContact?.userId == contact.userId,
                        onSelect = {
                            state.eventSink(PeerKeyringScreen.Event.SelectContact(contact))
                        },
                        onRemove = {
                            state.eventSink(PeerKeyringScreen.Event.RemoveContact(contact.userId))
                        },
                    )
                }
            }
        }
    }

    when (val dialog = state.dialog) {
        is PeerKeyringScreen.Dialog.ShareCard -> {
            ShareContactCardDialog(
                uri = dialog.uri.ifEmpty { state.localContactCardUri },
                fingerprint = dialog.fingerprint.ifEmpty { state.localFingerprint },
                onDismiss = { state.eventSink(PeerKeyringScreen.Event.DismissShareDialog) },
            )
        }
        is PeerKeyringScreen.Dialog.ImportCard -> {
            ImportContactCardDialog(
                inputText = dialog.inputText,
                errorMessage = dialog.errorMessage,
                onInputChange = { state.eventSink(PeerKeyringScreen.Event.UpdateImportInput(it)) },
                onImport = { state.eventSink(PeerKeyringScreen.Event.ImportContact(it)) },
                onDismiss = { state.eventSink(PeerKeyringScreen.Event.DismissImportDialog) },
            )
        }
        null -> {}
    }
}

@Composable
private fun ContactRowItem(
    contact: ContactCardItemState,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Box(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(if (isSelected) colors.surfaceElevated else colors.surfaceContainer)
                .border(
                    1.dp,
                    if (isSelected) colors.accentPrimary else colors.borderDefault,
                    RoundedCornerShape(8.dp),
                )
                .clickable { onSelect() }
                .padding(spacing.md),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Box(
                    modifier =
                        Modifier.width(36.dp)
                            .height(36.dp)
                            .clip(CircleShape)
                            .background(colors.surfaceElevated),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = contact.displayName.take(1).uppercase(),
                        style =
                            typography.bodyMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary,
                            ),
                    )
                }

                Spacer(modifier = Modifier.width(spacing.sm))

                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = contact.displayName,
                            style =
                                typography.bodyMedium.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary,
                                ),
                        )
                        if (contact.isVerifiedInPerson) {
                            Spacer(modifier = Modifier.width(4.dp))
                            ShieldCheckIcon(tint = Color(0xFF4CAF50), size = 14.dp)
                        }
                    }

                    Text(
                        text = contact.formattedFingerprint,
                        style =
                            typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                color = colors.textSecondary,
                                fontSize = 11.sp,
                            ),
                    )

                    if (!contact.rendezvousHint.isNullOrBlank()) {
                        Text(
                            text = "Rendezvous: ${contact.rendezvousHint}",
                            style =
                                typography.bodySmall.copy(
                                    color = colors.textMuted,
                                    fontSize = 10.sp,
                                ),
                        )
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier =
                        Modifier.clip(RoundedCornerShape(4.dp))
                            .clickable { onRemove() }
                            .semantics { contentDescription = "Remove ${contact.displayName}" }
                            .padding(6.dp),
                ) {
                    TrashIcon(tint = colors.textSecondary, size = 16.dp)
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ShareContactCardDialog(
    uri: String,
    fingerprint: String,
    onDismiss: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    var isCopied by remember { mutableStateOf(false) }

    Box(
        modifier =
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable {
                onDismiss()
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier =
                Modifier.width(440.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surface)
                    .border(1.dp, colors.borderDefault, RoundedCornerShape(12.dp))
                    .clickable(enabled = false) {}
                    .padding(spacing.xl),
        ) {
            Text(
                text = "Your Contact Card",
                style =
                    typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    ),
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Share this link with peers to establish end-to-end cryptographic trust.",
                style = typography.bodySmall.copy(color = colors.textSecondary),
            )

            Spacer(modifier = Modifier.height(spacing.md))

            Text(
                text = "Fingerprint",
                style =
                    typography.bodySmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textSecondary,
                    ),
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = fingerprint,
                style =
                    typography.bodyMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = colors.accentPrimary,
                    ),
            )

            Spacer(modifier = Modifier.height(spacing.md))

            Text(
                text = "Contact Card Link",
                style =
                    typography.bodySmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textSecondary,
                    ),
            )
            Spacer(modifier = Modifier.height(spacing.xs))
            OutlinedTextField(
                value = uri,
                onValueChange = {},
                readOnly = true,
                modifier = Modifier.fillMaxWidth(),
                textStyle =
                    typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                colors =
                    OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = colors.surfaceContainer,
                        unfocusedContainerColor = colors.surfaceContainer,
                    ),
                shape = RoundedCornerShape(6.dp),
            )

            Spacer(modifier = Modifier.height(spacing.lg))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.surfaceElevated),
                    shape = RoundedCornerShape(6.dp),
                ) {
                    Text(
                        text = "Close",
                        style = typography.bodyMedium.copy(color = colors.textPrimary),
                    )
                }

                Spacer(modifier = Modifier.width(spacing.sm))

                Button(
                    onClick = {
                        if (uri.isNotBlank()) {
                            coroutineScope.launch {
                                clipboard.setClipEntry(createClipEntry(uri))
                            }
                        }
                        isCopied = true
                    },
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor =
                                if (isCopied) Color(0xFF4CAF50) else colors.accentPrimary,
                        ),
                    shape = RoundedCornerShape(6.dp),
                ) {
                    Text(
                        text = if (isCopied) "Copied!" else "Copy Link",
                        style = typography.bodyMedium.copy(color = colors.textOnAccent),
                    )
                }
            }
        }
    }
}

@Composable
private fun ImportContactCardDialog(
    inputText: String,
    errorMessage: String?,
    onInputChange: (String) -> Unit,
    onImport: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Box(
        modifier =
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable {
                onDismiss()
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier =
                Modifier.width(440.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surface)
                    .border(1.dp, colors.borderDefault, RoundedCornerShape(12.dp))
                    .clickable(enabled = false) {}
                    .padding(spacing.xl),
        ) {
            Text(
                text = "Import Contact Card",
                style =
                    typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    ),
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text =
                    "Paste a 'lava:user?...' contact link or JSON payload to verify and add peer keys.",
                style = typography.bodySmall.copy(color = colors.textSecondary),
            )

            Spacer(modifier = Modifier.height(spacing.md))

            OutlinedTextField(
                value = inputText,
                onValueChange = onInputChange,
                placeholder = {
                    Text(
                        "lava:user?id=...&name=...&key=...",
                        style = typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
                textStyle =
                    typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                colors =
                    OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = colors.surfaceContainer,
                        unfocusedContainerColor = colors.surfaceContainer,
                    ),
                shape = RoundedCornerShape(6.dp),
                minLines = 3,
                maxLines = 5,
            )

            if (!errorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(spacing.xs))
                Text(
                    text = errorMessage,
                    style = typography.bodySmall.copy(color = Color(0xFFEF5350), fontSize = 11.sp),
                )
            }

            Spacer(modifier = Modifier.height(spacing.lg))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.surfaceElevated),
                    shape = RoundedCornerShape(6.dp),
                ) {
                    Text(
                        text = "Cancel",
                        style = typography.bodyMedium.copy(color = colors.textPrimary),
                    )
                }

                Spacer(modifier = Modifier.width(spacing.sm))

                Button(
                    onClick = { onImport(inputText) },
                    enabled = inputText.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary),
                    shape = RoundedCornerShape(6.dp),
                ) {
                    Text(
                        text = "Import & Verify",
                        style = typography.bodyMedium.copy(color = colors.textOnAccent),
                    )
                }
            }
        }
    }
}
