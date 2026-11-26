package com.prince.clearit.core.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.prince.clearit.R
import com.prince.clearit.domain.model.Bookmark
import androidx.compose.foundation.clickable

class ToolAction(val label: String, val selected: Boolean = false, val onClick: () -> Unit)

/** Horizontally scrolling row of chips used as each viewer's toolbar. */
@Composable
fun ViewerToolbar(actions: List<ToolAction>, modifier: Modifier = Modifier) {
    LazyRow(modifier, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(actions) { a -> FilterChip(selected = a.selected, onClick = a.onClick, label = { Text(a.label) }) }
    }
}

/** Two-finger pinch only: single-finger drags are left alone so lists keep scrolling normally. */
fun Modifier.pinchZoom(onZoom: (Float) -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.size >= 2) {
                val z = event.calculateZoom()
                if (z != 1f) { onZoom(z); event.changes.forEach { it.consume() } }
            }
        } while (event.changes.any { it.pressed })
    }
}

@Composable
fun BookmarksDialog(
    bookmarks: List<Bookmark>,
    onJump: (Bookmark) -> Unit,
    onDelete: (Bookmark) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.bookmarks)) },
        text = {
            if (bookmarks.isEmpty()) Text(stringResource(R.string.bookmarks_empty))
            else LazyColumn {
                items(bookmarks, key = { it.id }) { b ->
                    Row(Modifier.fillMaxWidth().clickable { onJump(b); onDismiss() }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(b.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        TextButton(onClick = { onDelete(b) }) { Text(stringResource(R.string.remove)) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}
