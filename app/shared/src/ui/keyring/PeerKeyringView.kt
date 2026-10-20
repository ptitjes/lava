package io.github.ptitjes.lava.ui.keyring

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
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.circuit.ContactCardItemState
import io.github.ptitjes.lava.core.circuit.PeerKeyringUiEvent
import io.github.ptitjes.lava.core.circuit.PeerKeyringUiState
import io.github.ptitjes.lava.theme.LavaTheme
import io.github.ptitjes.lava.ui.workbench.KeyringIcon
import io.github.ptitjes.lava.ui.workbench.SearchIcon
import io.github.ptitjes.lava.ui.workbench.ShieldCheckIcon
import io.github.ptitjes.lava.ui.workbench.TrashIcon

@Composable
public fun PeerKeyringView(
    state: PeerKeyringUiState,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.surface)
            .padding(spacing.xl)
            .testTag("peer_keyring_view"),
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
                    style = typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = colors.textPrimary),
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                Button(
                    onClick = { state.eventSink(PeerKeyringUiEvent.OpenShareDialog) },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.testTag("btn_share_contact_card"),
                ) {
                    Text(text = "My Card", style = typography.bodySmall.copy(color = colors.textOnAccent))
                }

                Button(
                    onClick = { state.eventSink(PeerKeyringUiEvent.OpenImportDialog) },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.surfaceElevated),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.testTag("btn_import_contact_card"),
                ) {
                    Text(text = "+ Import", style = typography.bodySmall.copy(color = colors.textPrimary))
                }
            }
        }

        Spacer(modifier = Modifier.height(spacing.md))

        // Local User Identity Card
        state.localUser?.let { localUser ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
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
                        Text(
                            text = "Local Identity (${localUser.userId})",
                            style = typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold, color = colors.textPrimary),
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ShieldCheckIcon(tint = Color(0xFF4CAF50), size = 16.dp)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Master Key",
                                style = typography.bodySmall.copy(color = Color(0xFF4CAF50), fontSize = 11.sp),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(spacing.xs))
                    Text(
                        text = "Fingerprint: ${state.localFingerprint}",
                        style = typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            color = colors.textSecondary,
                            fontSize = 12.sp,
                        ),
                        modifier = Modifier.testTag("local_fingerprint_text"),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(spacing.md))

        // Search Bar
        OutlinedTextField(
            value = state.searchQuery,
            onValueChange = { state.eventSink(PeerKeyringUiEvent.UpdateSearchQuery(it)) },
            placeholder = { Text("Filter contacts by name or fingerprint...", style = typography.bodyMedium) },
            leadingIcon = { SearchIcon(tint = colors.textSecondary, size = 16.dp) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("keyring_search_field"),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = colors.surfaceContainer,
                unfocusedContainerColor = colors.surfaceContainer,
                focusedBorderColor = colors.accentPrimary,
                unfocusedBorderColor = colors.borderDefault,
            ),
            shape = RoundedCornerShape(8.dp),
        )

        Spacer(modifier = Modifier.height(spacing.md))

        // Contact List Header
        Text(
            text = "Trusted Collaborators (${state.filteredContacts.size})",
            style = typography.bodySmall.copy(fontWeight = FontWeight.SemiBold, color = colors.textSecondary),
        )

        Spacer(modifier = Modifier.height(spacing.sm))

        // Contact Items
        if (state.filteredContacts.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = spacing.xl),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (state.searchQuery.isBlank()) "No contacts in keyring. Import a Contact Card to collaborate." else "No matching contacts found.",
                    style = typography.bodyMedium.copy(color = colors.textSecondary, textAlign = TextAlign.Center),
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                items(state.filteredContacts, key = { it.userId }) { contact ->
                    ContactRowItem(
                        contact = contact,
                        isSelected = state.selectedContact?.userId == contact.userId,
                        onSelect = { state.eventSink(PeerKeyringUiEvent.SelectContact(contact)) },
                        onRemove = { state.eventSink(PeerKeyringUiEvent.RemoveContact(contact.userId)) },
                    )
                }
            }
        }

        // Dialogs
        if (state.isShareDialogOpen) {
            ShareContactCardDialog(state = state)
        }

        if (state.isImportDialogOpen) {
            ImportContactCardDialog(state = state)
        }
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

    val bgColor = if (isSelected) colors.accentSelected else colors.surfaceContainer
    val borderColor = if (isSelected) colors.accentPrimary else colors.borderDefault

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(8.dp))
            .clickable { onSelect() }
            .padding(horizontal = spacing.md, vertical = spacing.sm)
            .testTag("contact_item_${contact.userId}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = contact.displayName,
                    style = typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold, color = colors.textPrimary),
                )
                if (contact.isVerifiedInPerson) {
                    Spacer(modifier = Modifier.width(spacing.xs))
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color(0xFF4CAF50).copy(alpha = 0.2f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = "Verified",
                            style = typography.bodySmall.copy(color = Color(0xFF4CAF50), fontSize = 10.sp),
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = contact.formattedFingerprint,
                style = typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                ),
            )
        }

        Box(
            modifier = Modifier
                .clip(CircleShape)
                .clickable { onRemove() }
                .padding(spacing.xs)
                .testTag("btn_remove_contact_${contact.userId}"),
            contentAlignment = Alignment.Center,
        ) {
            TrashIcon(tint = colors.error, size = 16.dp)
        }
    }
}

@Composable
private fun ShareContactCardDialog(
    state: PeerKeyringUiState,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.5f))
            .clickable { state.eventSink(PeerKeyringUiEvent.DismissShareDialog) }
            .testTag("contact_card_share_dialog"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(420.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surface)
                .border(1.dp, colors.borderDefault, RoundedCornerShape(12.dp))
                .clickable(enabled = false) {}
                .padding(spacing.xl),
        ) {
            Text(
                text = "Your Contact Card",
                style = typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = colors.textPrimary),
            )
            Spacer(modifier = Modifier.height(spacing.xs))
            Text(
                text = "Share this invite URI with peers so they can add you to their keyring and grant access to shared roots.",
                style = typography.bodySmall.copy(color = colors.textSecondary),
            )

            Spacer(modifier = Modifier.height(spacing.md))

            OutlinedTextField(
                value = state.localContactCardUri,
                onValueChange = {},
                readOnly = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("share_contact_uri_field"),
                textStyle = typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                colors = OutlinedTextFieldDefaults.colors(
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
                    onClick = { state.eventSink(PeerKeyringUiEvent.DismissShareDialog) },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.testTag("btn_close_share_dialog"),
                ) {
                    Text(text = "Done", style = typography.bodyMedium.copy(color = colors.textOnAccent))
                }
            }
        }
    }
}

@Composable
private fun ImportContactCardDialog(
    state: PeerKeyringUiState,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.5f))
            .clickable { state.eventSink(PeerKeyringUiEvent.DismissImportDialog) }
            .testTag("contact_card_import_dialog"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(420.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surface)
                .border(1.dp, colors.borderDefault, RoundedCornerShape(12.dp))
                .clickable(enabled = false) {}
                .padding(spacing.xl),
        ) {
            Text(
                text = "Import Contact Card",
                style = typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = colors.textPrimary),
            )
            Spacer(modifier = Modifier.height(spacing.xs))
            Text(
                text = "Paste a collaborator's Contact Card URI (lava:user?...) or JSON payload below.",
                style = typography.bodySmall.copy(color = colors.textSecondary),
            )

            Spacer(modifier = Modifier.height(spacing.md))

            OutlinedTextField(
                value = state.importInputText,
                onValueChange = { state.eventSink(PeerKeyringUiEvent.UpdateImportInput(it)) },
                placeholder = { Text("lava:user?id=...&name=...&key=...", style = typography.bodySmall) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("import_contact_input_field"),
                textStyle = typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = colors.surfaceContainer,
                    unfocusedContainerColor = colors.surfaceContainer,
                    focusedBorderColor = colors.accentPrimary,
                    unfocusedBorderColor = colors.borderDefault,
                ),
                shape = RoundedCornerShape(6.dp),
            )

            state.importErrorMessage?.let { err ->
                Spacer(modifier = Modifier.height(spacing.xs))
                Text(
                    text = err,
                    style = typography.bodySmall.copy(color = colors.error, fontSize = 12.sp),
                    modifier = Modifier.testTag("import_error_message"),
                )
            }

            Spacer(modifier = Modifier.height(spacing.lg))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = { state.eventSink(PeerKeyringUiEvent.DismissImportDialog) },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.surfaceElevated),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.padding(end = spacing.sm),
                ) {
                    Text(text = "Cancel", style = typography.bodyMedium.copy(color = colors.textPrimary))
                }

                Button(
                    onClick = { state.eventSink(PeerKeyringUiEvent.ImportContact(state.importInputText)) },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.testTag("btn_submit_import_contact"),
                ) {
                    Text(text = "Import", style = typography.bodyMedium.copy(color = colors.textOnAccent))
                }
            }
        }
    }
}
