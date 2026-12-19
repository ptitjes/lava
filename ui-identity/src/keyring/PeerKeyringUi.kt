package io.github.ptitjes.lava.ui.identity.keyring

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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.ui.contracts.ContactCardItemState
import io.github.ptitjes.lava.ui.contracts.PeerKeyringScreen
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaIconButton
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextField
import io.github.ptitjes.lava.ui.kit.rememberSyncedTextFieldState
import io.github.ptitjes.lava.ui.screens.workbench.KeyringIcon
import io.github.ptitjes.lava.ui.screens.workbench.ShieldCheckIcon
import io.github.ptitjes.lava.ui.screens.workbench.TrashIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme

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
        PeerKeyringHeader(
            onOpenShareDialog = { state.eventSink(PeerKeyringScreen.Event.OpenShareDialog) },
            onOpenImportDialog = { state.eventSink(PeerKeyringScreen.Event.OpenImportDialog) },
        )

        Spacer(modifier = Modifier.height(spacing.md))

        state.localUser?.let { localUser ->
            LocalUserIdentityCard(
                userId = localUser.userId,
                localFingerprint = state.localFingerprint,
            )
        }

        Spacer(modifier = Modifier.height(spacing.lg))

        SearchFilterBar(
            searchQuery = state.searchQuery,
            onSearchQueryChange = {
                state.eventSink(PeerKeyringScreen.Event.UpdateSearchQuery(it))
            },
        )

        Spacer(modifier = Modifier.height(spacing.md))

        LavaText(
            text = "Trusted Contacts (${state.filteredContacts.size})",
            style =
                typography.bodySmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textSecondary,
                ),
        )

        Spacer(modifier = Modifier.height(spacing.xs))

        if (state.filteredContacts.isEmpty()) {
            ContactsEmptyState(
                searchQuery = state.searchQuery,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        } else {
            ContactsList(
                contacts = state.filteredContacts,
                selectedContact = state.selectedContact,
                onSelect = { state.eventSink(PeerKeyringScreen.Event.SelectContact(it)) },
                onExportPublicPersona = {
                    state.eventSink(PeerKeyringScreen.Event.ExportContactPublicPersona(it))
                },
                onRemove = { state.eventSink(PeerKeyringScreen.Event.RemoveContact(it)) },
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
    }

    PeerKeyringDialogHost(state = state)
}

@Composable
private fun ContactsList(
    contacts: List<ContactCardItemState>,
    selectedContact: ContactCardItemState?,
    onSelect: (ContactCardItemState) -> Unit,
    onExportPublicPersona: (String) -> Unit,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LavaTheme.spacing

    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        items(contacts, key = { it.personaId }) { contact ->
            ContactRowItem(
                contact = contact,
                isSelected = selectedContact?.personaId == contact.personaId,
                onSelect = { onSelect(contact) },
                onExportPublicPersona = { onExportPublicPersona(contact.personaId) },
                onRemove = { onRemove(contact.personaId) },
            )
        }
    }
}

@Composable
private fun PeerKeyringDialogHost(state: PeerKeyringScreen.State) {
    when (val dialog = state.dialog) {
        is PeerKeyringScreen.Dialog.ShareCard -> {
            ShareContactCardDialog(
                uri = dialog.uri.ifEmpty { state.localContactCardUri },
                fingerprint = dialog.fingerprint.ifEmpty { state.localFingerprint },
                personaId = dialog.personaId.ifEmpty { state.localUser?.userId ?: "" },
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
        is PeerKeyringScreen.Dialog.ExportPublicPersona -> {
            ExportPublicPersonaDialog(
                dialog = dialog,
                onDismiss = {
                    state.eventSink(PeerKeyringScreen.Event.DismissExportPublicPersonaDialog)
                },
            )
        }
        null -> {}
    }
}

@Composable
private fun PeerKeyringHeader(
    onOpenShareDialog: () -> Unit,
    onOpenImportDialog: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KeyringIcon(tint = colors.accentPrimary, size = 22.dp)
            Spacer(modifier = Modifier.width(spacing.sm))
            LavaText(
                text = "Peer Keyring",
                style =
                    typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    ),
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
            LavaButton(onClick = onOpenShareDialog) {
                LavaText(
                    text = "My Card",
                    style = typography.bodySmall.copy(color = colors.textOnAccent),
                )
            }

            LavaOutlinedButton(onClick = onOpenImportDialog) {
                LavaText(
                    text = "+ Import",
                    style = typography.bodySmall.copy(color = colors.textPrimary),
                )
            }
        }
    }
}

@Composable
private fun LocalUserIdentityCard(
    userId: String,
    localFingerprint: String,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Box(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surfaceContainer)
                .border(1.dp, colors.borderDefault, RoundedCornerShape(8.dp))
                .padding(spacing.md),
    ) {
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
                    LavaText(
                        text = userId.take(2).uppercase(),
                        style =
                            typography.bodyMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = colors.accentPrimary,
                            ),
                    )
                }
                Spacer(modifier = Modifier.width(spacing.sm))
                Column {
                    LavaText(
                        text = "This Device ($userId)",
                        style =
                            typography.bodyMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                            ),
                    )
                    LavaText(
                        text = localFingerprint,
                        style =
                            typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                color = colors.textSecondary,
                                fontSize = 11.sp,
                            ),
                    )
                }
            }

            ActiveProfileBadge()
        }
    }
}

@Composable
private fun ActiveProfileBadge() {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    Box(
        modifier =
            Modifier.clip(RoundedCornerShape(4.dp))
                .background(colors.accentSelected)
                .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        LavaText(
            text = "Active Profile",
            style = typography.bodySmall.copy(color = colors.accentPrimary, fontSize = 11.sp),
        )
    }
}

@Composable
private fun SearchFilterBar(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
) {
    val typography = LavaTheme.typography
    val searchState =
        rememberSyncedTextFieldState(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
        )

    LavaTextField(
        state = searchState,
        placeholder = {
            LavaText("Filter contacts by name or fingerprint...", style = typography.bodyMedium)
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ContactsEmptyState(
    searchQuery: String,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            LavaText(
                text =
                    if (searchQuery.isBlank()) "No contacts in keyring yet."
                    else "No contacts match '$searchQuery'",
                style = typography.bodyMedium.copy(color = colors.textSecondary),
            )
            Spacer(modifier = Modifier.height(spacing.xs))
            LavaText(
                text = "Import a contact card or pair devices to establish trusted peer keys.",
                style =
                    typography.bodySmall.copy(
                        color = colors.textMuted,
                        textAlign = TextAlign.Center,
                    ),
            )
        }
    }
}

@Composable
private fun ContactRowItem(
    contact: ContactCardItemState,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onExportPublicPersona: () -> Unit,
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
                ContactAvatar(displayName = contact.displayName)
                Spacer(modifier = Modifier.width(spacing.sm))
                ContactDetails(contact = contact)
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                LavaOutlinedButton(
                    onClick = onExportPublicPersona,
                    modifier =
                        Modifier.semantics {
                            contentDescription = "Export ${contact.displayName}'s Public Persona"
                        },
                ) {
                    LavaText(
                        text = "Export Public Persona",
                        style =
                            typography.bodySmall.copy(color = colors.textPrimary, fontSize = 11.sp),
                    )
                }

                LavaIconButton(
                    onClick = onRemove,
                    modifier =
                        Modifier.semantics { contentDescription = "Remove ${contact.displayName}" },
                ) {
                    TrashIcon(tint = colors.textSecondary, size = 16.dp)
                }
            }
        }
    }
}

@Composable
private fun ContactAvatar(displayName: String) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    Box(
        modifier =
            Modifier.width(36.dp)
                .height(36.dp)
                .clip(CircleShape)
                .background(colors.surfaceElevated),
        contentAlignment = Alignment.Center,
    ) {
        LavaText(
            text = displayName.take(1).uppercase(),
            style =
                typography.bodyMedium.copy(
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                ),
        )
    }
}

@Composable
private fun ContactDetails(contact: ContactCardItemState) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LavaText(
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

        LavaText(
            text = contact.personaId,
            style =
                typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    color = colors.textMuted,
                    fontSize = 10.sp,
                ),
        )

        LavaText(
            text = contact.formattedFingerprint,
            style =
                typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                ),
        )

        if (contact.activeDeviceSealAnnouncements.isNotEmpty()) {
            val count = contact.activeDeviceSealAnnouncements.size
            LavaText(
                text = "$count verified device${if (count == 1) "" else "s"}",
                style = typography.bodySmall.copy(color = colors.accentPrimary, fontSize = 10.sp),
            )
        }

        if (!contact.rendezvousHint.isNullOrBlank()) {
            LavaText(
                text = "Rendezvous: ${contact.rendezvousHint}",
                style = typography.bodySmall.copy(color = colors.textMuted, fontSize = 10.sp),
            )
        }
    }
}
