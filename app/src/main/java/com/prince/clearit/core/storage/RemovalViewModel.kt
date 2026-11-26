package com.prince.clearit.core.storage

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prince.clearit.domain.model.FileItem
import com.prince.clearit.domain.repository.TrashRepository
import kotlinx.coroutines.flow.StateFlow

/** Base class giving a ViewModel the shared confirm -> move to Clearit's trash -> undo flow. */
abstract class RemovalViewModel(trash: TrashRepository) : ViewModel() {
    private val removal = RemovalFlow(trash, viewModelScope, { onRemoved(it) }, { onRestored(it) })

    val removalState: StateFlow<RemovalState> get() = removal.state

    protected abstract fun onRemoved(items: List<FileItem>)
    protected abstract fun onRestored(items: List<FileItem>)

    fun remove(items: List<FileItem>) = removal.start(items)
    fun undoRemoval() = removal.undo()
    fun dismissRemoval() = removal.dismiss()
}
