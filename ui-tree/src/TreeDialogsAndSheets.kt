@file:Suppress("ForbiddenImport", "LongMethod")

package io.github.ptitjes.lava.ui.tree

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import io.github.ptitjes.lava.ui.contracts.TreeItemRow
import io.github.ptitjes.lava.ui.contracts.name
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaDialog
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextField
import io.github.ptitjes.lava.ui.kit.rememberSyncedTextFieldState
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
internal fun TreeRenameDialog(
    row: TreeItemRow,
    onDismissRequest: () -> Unit,
    onSubmit: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LavaTheme.spacing

    var currentText by remember(row) { mutableStateOf(row.name) }
    val textFieldState =
        rememberSyncedTextFieldState(
            value = currentText,
            onValueChange = { currentText = it },
        )
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    LavaDialog(
        onDismissRequest = onDismissRequest,
        title = "Rename",
        modifier = modifier.testTag("tree_rename_dialog"),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            LavaTextField(
                state = textFieldState,
                modifier =
                    Modifier.fillMaxWidth()
                        .focusRequester(focusRequester)
                        .testTag("tree_rename_input")
                        .onKeyEvent { keyEvent ->
                            if (
                                keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.Enter
                            ) {
                                if (currentText.isNotBlank()) {
                                    onSubmit(currentText)
                                }
                                true
                            } else false
                        },
                singleLine = true,
                onKeyboardAction = {
                    if (currentText.isNotBlank()) {
                        onSubmit(currentText)
                    }
                },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LavaOutlinedButton(
                    onClick = onDismissRequest,
                    modifier = Modifier.testTag("tree_rename_cancel"),
                ) {
                    LavaText("Cancel")
                }
                Spacer(modifier = Modifier.width(spacing.sm))
                LavaButton(
                    onClick = { onSubmit(currentText) },
                    enabled = currentText.isNotBlank(),
                    modifier = Modifier.testTag("tree_rename_save"),
                ) {
                    LavaText("Save")
                }
            }
        }
    }
}

@Composable
internal fun TreeDeleteConfirmDialog(
    row: TreeItemRow,
    onDismissRequest: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing

    LavaDialog(
        onDismissRequest = onDismissRequest,
        title = "Delete ${row.name}?",
        subtitle = "Are you sure you want to delete '${row.name}'? This action cannot be undone.",
        modifier = modifier.testTag("tree_delete_dialog"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = spacing.sm),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LavaOutlinedButton(
                onClick = onDismissRequest,
                modifier = Modifier.testTag("tree_delete_cancel_btn"),
            ) {
                LavaText("Cancel")
            }
            Spacer(modifier = Modifier.width(spacing.sm))
            LavaButton(
                onClick = onConfirm,
                modifier = Modifier.testTag("tree_delete_confirm_btn"),
            ) {
                LavaText("Delete", color = colors.error)
            }
        }
    }
}
