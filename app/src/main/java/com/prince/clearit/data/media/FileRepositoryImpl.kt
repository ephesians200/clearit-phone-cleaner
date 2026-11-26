package com.prince.clearit.data.media

import android.net.Uri
import com.prince.clearit.data.settings.SettingsRepository
import com.prince.clearit.domain.model.FileItem
import com.prince.clearit.domain.repository.FileRepository
import com.prince.clearit.domain.repository.TrashRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first

@Singleton
class FileRepositoryImpl @Inject constructor(
    private val mediaStore: MediaStoreScanner,
    private val saf: SafScanner,
    private val settings: SettingsRepository,
    private val trash: TrashRepository,
) : FileRepository {

    override suspend fun scanAll(): List<FileItem> = coroutineScope {
        val media = async { mediaStore.scan() }
        val folders = settings.scanFolders.first()
        val safItems = folders.map { async { saf.scan(Uri.parse(it)) } }.awaitAll().flatten()
        val mediaItems = media.await()
        // A SAF folder such as DCIM re-lists files MediaStore already has. Drop SAF entries that match a MediaStore
        // entry by name+size so the same file is never presented as its own duplicate. (This can hide a genuine
        // pair split across the two sources; hiding is the safe direction.)
        val known = mediaItems.mapTo(HashSet()) { it.name to it.size }
        // Files in Clearit's trash are still on the phone but must not show up anywhere (lists, duplicates, sizes).
        val inTrash = trash.trashedIds()
        (mediaItems + safItems.filterNot { (it.name to it.size) in known }.distinctBy { it.id })
            .filterNot { it.id in inTrash }
    }
}
