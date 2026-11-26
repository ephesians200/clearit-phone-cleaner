package com.prince.clearit.data.media

import com.prince.clearit.domain.model.FileCategory
import com.prince.clearit.domain.model.FileItem
import com.prince.clearit.domain.repository.FileRepository
import com.prince.clearit.domain.usecase.CategoryFiles
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class CategoryStoreState(
    val loaded: Boolean = false,
    val error: Boolean = false,
    val lists: Map<FileCategory, List<FileItem>> = emptyMap(),
)

/**
 * One shared, sorted view of every category. The list screen and the swipeable viewer both read it, so they always
 * agree on order, and a deletion made in the viewer disappears from the list immediately.
 */
@Singleton
class CategoryFilesStore @Inject constructor(private val files: FileRepository) {
    private val _state = MutableStateFlow(CategoryStoreState())
    val state: StateFlow<CategoryStoreState> = _state.asStateFlow()

    /** Re-reads the device. The previous data stays visible while this runs. */
    suspend fun refresh() {
        try {
            val all = files.scanAll()
            _state.value = CategoryStoreState(
                loaded = true,
                lists = FileCategory.entries.associateWith { CategoryFiles.forCategory(all, it) },
            )
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { _state.update { it.copy(error = true, loaded = it.loaded) } }
    }

    fun remove(ids: Set<String>) = _state.update { s ->
        s.copy(lists = s.lists.mapValues { (_, items) -> items.filter { it.id !in ids } })
    }
}
