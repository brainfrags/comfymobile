package sh.hnet.comfychair.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import sh.hnet.comfychair.ComfyUIClient
import sh.hnet.comfychair.R
import sh.hnet.comfychair.gallery.GalleryItem
import sh.hnet.comfychair.gallery.MediaExport
import sh.hnet.comfychair.repository.AlbumRepository
import sh.hnet.comfychair.repository.GalleryRepository
import sh.hnet.comfychair.storage.AppSettings
import sh.hnet.comfychair.util.DebugLogger

/**
 * ViewModel for the Gallery screen.
 * Items come from [GalleryRepository], albums from [AlbumRepository]; this holds the view
 * settings and the selection, and turns user actions into repository calls.
 */
class GalleryViewModel : ViewModel() {

    companion object {
        private const val TAG = "Gallery"
    }

    private val repository = GalleryRepository.getInstance()
    private var appContext: Context? = null

    private val view = MutableStateFlow(GalleryViewState())

    val uiState: StateFlow<GalleryUiState> = combine(
        combine(repository.galleryItems, repository.trashedItems, repository.library) { items, trashed, library ->
            Triple(items, trashed, library)
        },
        combine(AlbumRepository.albums, AlbumRepository.currentAlbumId) { albums, id -> albums to id },
        combine(repository.isLoading, repository.isManualRefreshing, repository.canEditFiles) { loading, refreshing, canEdit ->
            Triple(loading, refreshing, canEdit)
        },
        view
    ) { (items, trashed, library), (albums, albumId), (loading, refreshing, canEdit), view ->
        buildGalleryUiState(GallerySource(items, trashed, library, albums, albumId, loading, refreshing, canEdit), view)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, GalleryUiState())

    private val _events = MutableSharedFlow<GalleryEvent>()
    val events: SharedFlow<GalleryEvent> = _events.asSharedFlow()

    private fun toast(messageResId: Int) {
        viewModelScope.launch { _events.emit(GalleryEvent.ShowToast(messageResId)) }
    }

    /**
     * Moving, deleting and folder changes need the PC (connected, ComfyMobile extension);
     * otherwise the gallery is read-only. Tells the user when it isn't possible.
     */
    private fun canEditFiles(): Boolean {
        if (repository.canEditFiles.value) return true
        toast(R.string.msg_gallery_needs_connection)
        return false
    }

    fun initialize(context: Context) {
        // Repository is already initialized by MainContainerActivity
        appContext = context.applicationContext
        AlbumRepository.ensureLoaded(context)
        view.update {
            it.copy(
                viewMode = AppSettings.getGalleryViewMode(context).toEnum(GalleryViewMode.GRID_2),
                sortOrder = AppSettings.getGallerySortOrder(context).toEnum(GallerySortOrder.NEWEST),
                albumSortOrder = AppSettings.getAlbumSortOrder(context).toEnum(AlbumSortOrder.NAME),
                // Open on the album selected for generation, if any
                section = if (AlbumRepository.currentAlbumId.value != null) GallerySection.ALBUMS else GallerySection.PHOTOS
            )
        }
    }

    private inline fun <reified T : Enum<T>> String?.toEnum(default: T): T =
        enumValues<T>().firstOrNull { it.name == this } ?: default

    // Loading

    /**
     * Load gallery - delegates to repository.
     * If repository already has data (from the background preload), nothing is reloaded.
     */
    fun loadGallery() {
        DebugLogger.d(TAG, "Loading gallery")
        if (!repository.hasData()) repository.refresh()
    }

    val localSyncProgress = repository.localSyncProgress

    /** Keep every image on the phone (inside the app) and download the missing ones. */
    fun keepAllOnPhone() {
        val connected = repository.isConnected
        if (connected) repository.keepAllOnPhone()
        toast(if (connected) R.string.msg_keep_all_started else R.string.msg_keep_all_needs_connection)
    }

    /** The gallery came to the front: pick up what changed on the PC. */
    fun onResume() = repository.refreshIfStale()

    /** Make the phone match the PC (images and folders deleted there are removed here too). */
    fun syncWithPc() {
        if (view.value.isMoving) return
        clearSelection()
        viewModelScope.launch {
            view.update { it.copy(isMoving = true) }
            val result = try {
                repository.syncWithPc()
            } finally {
                view.update { it.copy(isMoving = false) }
            }
            toast(when (result) {
                GalleryRepository.SyncResult.DONE -> R.string.msg_sync_pc_done
                GalleryRepository.SyncResult.FAILED -> R.string.msg_sync_pc_failed
                GalleryRepository.SyncResult.NEEDS_EXTENSION -> R.string.msg_sync_pc_needs_extension
            })
        }
    }

    /** (Re)load albums for the current server. Safe to call often. */
    fun reloadAlbums() {
        appContext?.let { AlbumRepository.ensureLoaded(it) }
    }

    /**
     * Manual refresh triggered by user (pull-to-refresh).
     * Shows the refresh indicator and displays a Toast on completion.
     */
    fun manualRefresh() {
        DebugLogger.i(TAG, "Manual refresh")
        repository.manualRefresh { success ->
            DebugLogger.d(TAG, if (success) "Refresh successful" else "Refresh failed")
            toast(if (success) R.string.msg_gallery_refresh_success else R.string.error_gallery_refresh)
        }
    }

    // View settings

    fun setSection(section: GallerySection) {
        clearSelection()
        // Leaving an album (to Photos or the trash) deselects it (generation target stays)
        if (section != GallerySection.ALBUMS) AlbumRepository.select(null)
        view.update { it.copy(section = section, isMoveMode = false) }
    }

    /** Open an album (null = back to the album list). Does not change the generation target. */
    fun selectAlbum(albumId: String?) {
        clearSelection()
        AlbumRepository.select(albumId)
        view.update { it.copy(isMoveMode = false) }
        if (albumId != null) view.update { it.copy(section = GallerySection.ALBUMS) }
    }

    fun setViewMode(mode: GalleryViewMode) {
        view.update { it.copy(viewMode = mode) }
        appContext?.let { AppSettings.setGalleryViewMode(it, mode.name) }
    }

    /** Sort the items shown: in an open album only that album, else the gallery. */
    fun setSortOrder(order: GallerySortOrder) {
        // Items can only be moved when sorted by date
        if (!order.byDate) view.update { it.copy(isMoveMode = false) }
        val album = uiState.value.selectedAlbum?.takeIf { uiState.value.isInAlbum }
        if (album != null) {
            AlbumRepository.setItemSort(album.id, order.name)
            return
        }
        view.update { it.copy(sortOrder = order) }
        appContext?.let { AppSettings.setGallerySortOrder(it, order.name) }
    }

    fun setAlbumSortOrder(order: AlbumSortOrder) {
        view.update { it.copy(albumSortOrder = order) }
        appContext?.let { AppSettings.setAlbumSortOrder(it, order.name) }
    }

    // Move mode

    /** Turn move mode on/off. In move mode images are held and dragged to a new place. */
    fun toggleMoveMode() {
        view.update {
            it.copy(isMoveMode = !it.isMoveMode, selection = emptySet(), isSelectionMode = false)
        }
    }

    /** How the date changes going down the list */
    private fun dateStep(order: GallerySortOrder) = if (order == GallerySortOrder.NEWEST) -1L else 1L

    /**
     * Put image [key] right after (or before) [anchorKey] in the shown list (sorted by date) by
     * giving it a new date between its new neighbours, on [anchorKey]'s day. The new date is kept
     * in the app and wins over the server's, so the item stays there in every view.
     * @return false if nothing changed
     */
    fun moveItem(key: String, anchorKey: String, after: Boolean): Boolean {
        val state = uiState.value
        if (!state.sortOrder.byDate) return false
        val list = state.items.toMutableList()
        val moved = list.removeAt(list.indexOfFirst { it.key == key }.also { if (it < 0) return false })
        val anchor = list.indexOfFirst { it.key == anchorKey }
        // Nothing to put it next to on an item without a date
        if (anchor < 0 || list[anchor].timestamp <= 0) return false
        val pos = if (after) anchor + 1 else anchor
        list.add(pos, moved)

        val changes = datesForMove(list.map { it.timestamp }, pos, if (after) pos - 1 else pos + 1, dateStep(state.sortOrder))
        if (changes.isEmpty()) return false
        repository.setDates(changes.entries.associate { (i, time) -> list[i].libraryId to time })
        return true
    }

    /** Dragging an album switches to the custom order, starting from the order shown. */
    fun beginAlbumReorder() {
        if (view.value.albumSortOrder == AlbumSortOrder.CUSTOM) return
        AlbumRepository.setOrder(uiState.value.albums.map { it.id })
        setAlbumSortOrder(AlbumSortOrder.CUSTOM)
    }

    /** Move album [fromId] to where [toId] is in the album list. */
    fun moveAlbum(fromId: String, toId: String) {
        if (fromId == toId) return
        val ids = uiState.value.albums.map { it.id }.toMutableList()
        val from = ids.indexOf(fromId)
        val to = ids.indexOf(toId)
        if (from < 0 || to < 0) return
        ids.removeAt(from)
        ids.add(to, fromId)
        AlbumRepository.setOrder(ids)
    }

    // Selection

    /** The selected items among those shown */
    private fun selectedItems(): List<GalleryItem> {
        val keys = view.value.selection
        return uiState.value.items.filter { it.key in keys }
    }

    fun toggleSelection(item: GalleryItem) {
        val keys = view.value.selection
        setSelection(if (item.key in keys) keys - item.key else keys + item.key)
    }

    /** Replace the whole selection (used by drag-to-select and select all). */
    fun setSelection(keys: Set<String>) {
        view.update { it.copy(selection = keys, isSelectionMode = keys.isNotEmpty()) }
    }

    /** Select every item currently shown (respects the selected album). */
    fun selectAll() {
        setSelection(uiState.value.items.mapTo(HashSet()) { it.key })
    }

    fun clearSelection() = setSelection(emptySet())

    fun enterSelectionMode() {
        view.update { it.copy(isSelectionMode = true) }
    }

    /** Take the selected items and leave selection mode. */
    private fun takeSelection(): List<GalleryItem> = selectedItems().also { clearSelection() }

    // Albums

    /**
     * Run a file move with the progress bar shown, then report it.
     * [move] returns the number of items that could not be moved, or null if nothing was moved.
     */
    private fun runMove(successMessage: Int, move: suspend () -> Int?) {
        viewModelScope.launch {
            view.update { it.copy(isMoving = true) }
            try {
                val failed = move() ?: return@launch
                _events.emit(GalleryEvent.ShowToast(if (failed == 0) successMessage else R.string.msg_some_items_failed_to_move))
            } finally {
                view.update { it.copy(isMoving = false) }
            }
        }
    }

    /** Like [runMove] for moving a whole album folder, which an older extension can't do. */
    private fun runFolderMove(successMessage: Int, move: suspend () -> Int?) = runMove(successMessage) {
        move()?.also {
            // Other files keep the old folder on the PC
            if (repository.isFileOpsOutdated) _events.emit(GalleryEvent.ShowToast(R.string.msg_extension_outdated))
        }
    }

    /**
     * Create an album: a subfolder of ComfyUI's output folder. If items are selected,
     * their files are moved into it.
     */
    fun createAlbum(name: String) {
        if (AlbumRepository.folderName(name).isEmpty() || !canEditFiles()) return
        val selected = takeSelection()
        if (selected.isEmpty()) viewModelScope.launch { AlbumRepository.create(name, selected) }
        else runMove(R.string.msg_moved_to_album) { AlbumRepository.create(name, selected) }
    }

    /** Add the selection to an album; for a folder album the files are moved into its folder. */
    fun addSelectedToAlbum(albumId: String) {
        if (!canEditFiles()) return
        val selected = takeSelection()
        if (selected.isEmpty()) return
        val message = if (AlbumRepository.isFolder(albumId)) R.string.msg_moved_to_album else R.string.msg_added_to_album
        runMove(message) { AlbumRepository.addItems(albumId, selected) }
    }

    /** Remove the selection from an album; for a folder album the files go back to the output folder itself. */
    fun removeSelectedFromAlbum(albumId: String) {
        if (!canEditFiles()) return
        val selected = takeSelection()
        if (selected.isEmpty()) return
        runMove(R.string.msg_removed_from_album) { AlbumRepository.removeItems(albumId, selected) }
    }

    /** Use the (one) selected item as the cover of [albumId]. */
    fun setSelectedAsCover(albumId: String) {
        val item = selectedItems().singleOrNull() ?: return
        AlbumRepository.setCover(albumId, item)
        clearSelection()
        toast(R.string.msg_album_cover_set)
    }

    /** Rename an album; for a folder album its files are moved into the renamed folder. */
    fun renameAlbum(albumId: String, name: String) {
        if (!canEditFiles()) return
        runFolderMove(R.string.msg_album_renamed) { AlbumRepository.rename(albumId, name) }
    }

    /**
     * Deletes only the album; the items stay in the gallery
     * (a folder album's files go back to the output folder itself).
     */
    fun deleteAlbum(albumId: String) {
        if (!canEditFiles()) return
        runFolderMove(R.string.msg_album_deleted) { AlbumRepository.delete(albumId) }
    }

    /**
     * Hide an album from the album list, or show it again. Hiding the open album goes back to
     * the album list (unless hidden albums are shown).
     */
    /** Don't keep this folder's items on the phone, or keep them again. */
    fun setAlbumNoCache(albumId: String, noCache: Boolean) {
        AlbumRepository.setNoCache(albumId, noCache)
        toast(if (noCache) R.string.msg_album_no_cache else R.string.msg_album_cache)
    }

    fun setAlbumHidden(albumId: String, hidden: Boolean) {
        AlbumRepository.setHidden(albumId, hidden)
        if (hidden && !view.value.showHiddenAlbums && AlbumRepository.currentAlbumId.value == albumId) selectAlbum(null)
        toast(if (hidden) R.string.msg_album_hidden else R.string.msg_album_unhidden)
    }

    /** Show hidden albums in the album list too (until the gallery is closed). */
    fun setShowHiddenAlbums(show: Boolean) {
        view.update { it.copy(showHiddenAlbums = show) }
    }

    // Duplicate cleanup

    /** Look for images in the output folder itself that are also in an album; asks to confirm. */
    fun findDuplicates() {
        if (!canEditFiles()) return
        viewModelScope.launch {
            view.update { it.copy(isMoving = true) }
            val (result, found) = try {
                repository.findRootDuplicates()
            } finally {
                view.update { it.copy(isMoving = false) }
            }
            when {
                result is ComfyUIClient.DuplicatesResult.NotInstalled -> toast(R.string.msg_duplicates_need_extension)
                result is ComfyUIClient.DuplicatesResult.Failed -> toast(R.string.msg_duplicates_failed)
                found.isEmpty() -> toast(R.string.msg_no_duplicates)
                else -> view.update { it.copy(rootDuplicates = found) }
            }
        }
    }

    fun dismissDuplicates() {
        view.update { it.copy(rootDuplicates = null) }
    }

    /** Delete the root copies found by [findDuplicates]; the album copies stay. */
    fun deleteDuplicates() {
        if (!canEditFiles()) return dismissDuplicates()
        val duplicates = view.value.rootDuplicates ?: return
        view.update { it.copy(rootDuplicates = null, isMoving = true) }
        viewModelScope.launch {
            try {
                val deleted = repository.deleteRootDuplicates(duplicates)
                toast(if (deleted == duplicates.size) R.string.msg_duplicates_deleted else R.string.msg_some_items_failed_to_delete)
            } finally {
                view.update { it.copy(isMoving = false) }
            }
        }
    }

    // Trash

    /** Move the selected items to the trash (their files into output/_trash, with the extension). */
    fun deleteSelected() {
        if (!canEditFiles()) return
        val selected = takeSelection()
        if (selected.isEmpty()) return
        runMove(R.string.msg_moved_to_trash) { repository.moveToTrash(selected) }
    }

    /** Restore the selected items (their files back to their folders). */
    fun restoreSelected() {
        if (!canEditFiles()) return
        val selected = takeSelection()
        if (selected.isEmpty()) return
        runMove(R.string.msg_restored_from_trash) { repository.restoreFromTrash(selected) }
    }

    fun deleteSelectedPermanently() {
        if (!canEditFiles()) return
        val selected = takeSelection()
        if (selected.isEmpty()) return
        viewModelScope.launch {
            repository.deletePermanently(selected)
            _events.emit(GalleryEvent.ShowToast(R.string.msg_items_deleted_success))
        }
    }

    fun emptyTrash() {
        if (!canEditFiles()) return
        val trashed = repository.trashedItems.value
        if (trashed.isEmpty()) return
        clearSelection()
        viewModelScope.launch {
            repository.deletePermanently(trashed)
            _events.emit(GalleryEvent.ShowToast(R.string.msg_trash_emptied))
        }
    }

    // Save and share

    fun saveSelectedToGallery(context: Context) {
        val selected = selectedItems()
        if (selected.isEmpty()) return
        viewModelScope.launch {
            val failed = selected.count { !MediaExport.saveItem(context, it) }
            _events.emit(GalleryEvent.ShowToast(
                if (failed == 0) R.string.msg_items_saved_to_gallery else R.string.msg_some_items_failed_to_save
            ))
            clearSelection()
        }
    }

    fun shareSelected(context: Context) {
        val selected = selectedItems()
        if (selected.isEmpty()) return
        viewModelScope.launch {
            try {
                val uris = selected.mapIndexedNotNull { index, item -> MediaExport.itemShareUri(context, item, index) }
                if (uris.isEmpty()) {
                    _events.emit(GalleryEvent.ShowToast(R.string.error_share_items))
                    return@launch
                }
                val mimeType = when {
                    selected.all { it.isVideo } -> "video/*"
                    selected.none { it.isVideo } -> "image/*"
                    else -> "*/*"
                }
                MediaExport.share(context, uris, mimeType, context.getString(R.string.button_share))
                clearSelection()
            } catch (e: Exception) {
                _events.emit(GalleryEvent.ShowToast(R.string.error_share_items))
            }
        }
    }
}
