package com.prince.clearit.core.storage

import com.prince.clearit.domain.model.FileItem
import com.prince.clearit.domain.repository.TrashRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface RemovalState {
    data object Idle : RemovalState
    data object Working : RemovalState
    /** [trashed] items now sit in Clearit's trash: hidden from every list, still on the phone, space NOT yet freed. */
    data class Done(val trashed: List<FileItem>) : RemovalState {
        val canUndo get() = trashed.isNotEmpty()
        val trashedBytes get() = trashed.sumOf { it.size }
    }
    data class Restored(val count: Int) : RemovalState
    data object Failed : RemovalState
}

/**
 * "Remove" inside Clearit = move to Clearit's own trash. No system dialog and no file operation is involved, so it
 * works the same on every phone and Android version; the files are only really deleted when the user deletes them
 * from the Trash screen. Undo simply takes them back out of the trash.
 */
class RemovalFlow(
    private val trash: TrashRepository,
    private val scope: CoroutineScope,
    private val onRemoved: (List<FileItem>) -> Unit,
    private val onRestored: (List<FileItem>) -> Unit,
) {
    private val _state = MutableStateFlow<RemovalState>(RemovalState.Idle)
    val state: StateFlow<RemovalState> = _state.asStateFlow()

    private var lastTrashed = emptyList<FileItem>()

    /** A finished result (Done/Restored/Failed) never blocks the next removal; only a running one does. */
    fun start(items: List<FileItem>) {
        if (_state.value == RemovalState.Working || items.isEmpty()) return
        _state.value = RemovalState.Working
        scope.launch {
            try {
                val batch = items.distinctBy { it.id }
                trash.moveToTrash(batch)
                lastTrashed = batch
                _state.value = RemovalState.Done(batch)
                onRemoved(batch)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = RemovalState.Failed
            }
        }
    }

    /** Undo is offered for the most recent batch only. */
    fun undo() {
        if (_state.value !is RemovalState.Done || lastTrashed.isEmpty()) return
        val batch = lastTrashed
        _state.value = RemovalState.Working
        scope.launch {
            try {
                trash.restore(batch)
                lastTrashed = emptyList()
                _state.value = RemovalState.Restored(batch.size)
                onRestored(batch)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = RemovalState.Failed
            }
        }
    }

    fun dismiss() { if (_state.value != RemovalState.Working) _state.value = RemovalState.Idle }
}
