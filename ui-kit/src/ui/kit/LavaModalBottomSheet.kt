package io.github.ptitjes.lava.ui.kit

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.ptitjes.lava.ui.theme.LavaTheme

/** Modal bottom sheet styled with Lava theme tokens. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun LavaModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        containerColor = LavaTheme.colors.surfaceElevated,
        contentColor = LavaTheme.colors.textPrimary,
        dragHandle = { BottomSheetDefaults.DragHandle() },
        content = content,
    )
}
