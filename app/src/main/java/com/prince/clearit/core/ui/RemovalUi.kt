package com.prince.clearit.core.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.prince.clearit.R
import com.prince.clearit.core.storage.RemovalState

/** Review-and-confirm sheet shown before ANY removal. Removal only moves files to Clearit's trash, so it is always undoable. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmRemovalSheet(
    count: Int,
    bytes: Long,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val size = Formatter.formatFileSize(context, bytes)
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.confirm_title, count, size), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.confirm_trash_body),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.cancel)) }
                Button(
                    onClick = onConfirm, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.confirm_action_trash)) }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Reports removal outcomes with a snackbar. Moved files say plainly that space is freed when the trash is emptied. */
@Composable
fun RemovalHost(
    state: RemovalState,
    snackbar: SnackbarHostState,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val undoLabel = stringResource(R.string.undo)
    val failedMsg = stringResource(R.string.removal_failed)

    LaunchedEffect(state) {
        when (state) {
            is RemovalState.Done -> {
                val result = snackbar.showSnackbar(
                    message = context.getString(R.string.removal_trashed, state.trashed.size, Formatter.formatFileSize(context, state.trashedBytes)),
                    actionLabel = if (state.canUndo) undoLabel else null,
                    duration = SnackbarDuration.Long,
                    withDismissAction = !state.canUndo,
                )
                if (result == SnackbarResult.ActionPerformed) onUndo() else onDismiss()
            }
            is RemovalState.Restored -> { snackbar.showSnackbar(context.getString(R.string.removal_restored, state.count)); onDismiss() }
            RemovalState.Failed -> { snackbar.showSnackbar(failedMsg); onDismiss() }
            else -> Unit
        }
    }
    if (state == RemovalState.Working) {
        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) { CircularProgressIndicator() }
    }
}
