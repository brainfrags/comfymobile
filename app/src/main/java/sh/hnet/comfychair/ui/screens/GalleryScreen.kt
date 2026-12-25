package sh.hnet.comfychair.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import sh.hnet.comfychair.MediaViewerActivity
import sh.hnet.comfychair.R
import sh.hnet.comfychair.cache.ActiveView
import sh.hnet.comfychair.cache.MediaCache
import sh.hnet.comfychair.connection.ConnectionManager
import sh.hnet.comfychair.storage.AppSettings
import sh.hnet.comfychair.storage.GalleryAlbum
import sh.hnet.comfychair.ui.components.gallery.AddToAlbumDialog
import sh.hnet.comfychair.ui.components.gallery.AlbumGrid
import sh.hnet.comfychair.ui.components.gallery.AlbumNameDialog
import sh.hnet.comfychair.ui.components.gallery.DeleteAlbumDialog
import sh.hnet.comfychair.ui.components.gallery.ConfirmDeleteDialog
import sh.hnet.comfychair.ui.components.gallery.GalleryGrid
import sh.hnet.comfychair.ui.components.gallery.GalleryTopBar
import sh.hnet.comfychair.ui.components.gallery.GalleryTopBarDialogs
import sh.hnet.comfychair.viewmodel.ConnectionStatus
import sh.hnet.comfychair.viewmodel.GalleryEvent
import sh.hnet.comfychair.viewmodel.GallerySection
import sh.hnet.comfychair.viewmodel.GalleryViewModel
import sh.hnet.comfychair.viewmodel.GenerationViewModel
import sh.hnet.comfychair.viewmodel.MediaViewerItem

@Composable
fun GalleryScreen(
    generationViewModel: GenerationViewModel,
    galleryViewModel: GalleryViewModel,
    onNavigateToSettings: () -> Unit,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val uiState by galleryViewModel.uiState.collectAsState()
    val connectionStatus by generationViewModel.connectionStatus.collectAsState()
    val isOfflineMode = remember { AppSettings.isOfflineMode(context) }

    LaunchedEffect(Unit) {
        galleryViewModel.initialize(context)
    }

    // Load gallery when connected
    LaunchedEffect(connectionStatus) {
        if (connectionStatus == ConnectionStatus.CONNECTED) galleryViewModel.loadGallery()
        galleryViewModel.reloadAlbums()
    }

    // Opened, or back from another app or screen: files may have changed on the PC
    LifecycleResumeEffect(Unit) {
        galleryViewModel.onResume()
        onPauseOrDispose { }
    }

    LaunchedEffect(Unit) {
        galleryViewModel.events.collect { event ->
            when (event) {
                is GalleryEvent.ShowToast -> Toast.makeText(context, event.messageResId, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val mediaViewerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        // Deleting in the viewer only moves items to the trash (local), so nothing to reload
        MediaCache.setActiveView(ActiveView.GALLERY)
    }

    /**
     * Open the media viewer at [key].
     * The item is looked up by key in the latest list, so a refresh between the tap and
     * here can't open a different image.
     */
    fun launchMediaViewer(key: String) {
        val state = galleryViewModel.uiState.value
        val items = state.items
        val index = items.indexOfFirst { it.key == key }
        if (index !in items.indices) return

        MediaCache.setActiveView(ActiveView.MEDIA_VIEWER)
        // Protect the items around the opened one in the cache
        MediaCache.updateNavigationPriorities(index, items.map { it.toCacheKey() })

        val intent = MediaViewerActivity.createGalleryIntent(
            context = context,
            hostname = ConnectionManager.hostname,
            port = ConnectionManager.port,
            items = items.map { MediaViewerItem(it.promptId, it.filename, it.subfolder, it.type, it.isVideo, it.index) },
            initialIndex = index,
            isTrash = state.section == GallerySection.TRASH
        )
        mediaViewerLauncher.launch(intent)
    }

    // Dialogs
    var showNewAlbumDialog by remember { mutableStateOf(false) }
    var showAddToAlbumDialog by remember { mutableStateOf(false) }
    var editingAlbum by remember { mutableStateOf<GalleryAlbum?>(null) }
    // From an album's hold menu on the album list
    var renamingAlbum by remember { mutableStateOf<GalleryAlbum?>(null) }
    var deletingAlbum by remember { mutableStateOf<GalleryAlbum?>(null) }
    var showEmptyTrashDialog by remember { mutableStateOf(false) }
    var showDeleteForeverDialog by remember { mutableStateOf(false) }
    var showSyncDialog by remember { mutableStateOf(false) }
    var showKeepAllDialog by remember { mutableStateOf(false) }
    val localSync by galleryViewModel.localSyncProgress.collectAsState()

    Column(modifier = modifier.fillMaxSize()) {
        GalleryTopBar(
            uiState = uiState,
            viewModel = galleryViewModel,
            dialogs = GalleryTopBarDialogs(
                onNewAlbum = { showNewAlbumDialog = true },
                onAddToAlbum = { showAddToAlbumDialog = true },
                onEditAlbum = { editingAlbum = uiState.selectedAlbum },
                onDeleteForever = { showDeleteForeverDialog = true },
                onEmptyTrash = { showEmptyTrashDialog = true },
                onSyncWithPc = { showSyncDialog = true },
                onKeepAll = { showKeepAllDialog = true }
            ),
            onNavigateToSettings = onNavigateToSettings,
            onLogout = onLogout
        )

        // Files are being moved between album folders
        if (uiState.isMoving) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        } else {
            HorizontalDivider()
        }

        // Many images being downloaded to the phone (not shown for the few new ones)
        localSync?.takeIf { it.total >= 10 }?.let { sync ->
            Text(
                text = stringResource(R.string.gallery_keep_progress, sync.done, sync.total),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
            LinearProgressIndicator(
                progress = { sync.done.toFloat() / sync.total },
                modifier = Modifier.fillMaxWidth()
            )
        }

        // Move mode: how it works
        if (uiState.isMoveMode) {
            Text(
                text = stringResource(R.string.gallery_move_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }

        // Back: leave move mode or selection mode, then the opened album
        BackHandler(enabled = uiState.isMoveMode || uiState.isSelectionMode || uiState.isInAlbum) {
            when {
                uiState.isMoveMode -> galleryViewModel.toggleMoveMode()
                uiState.isSelectionMode -> galleryViewModel.clearSelection()
                else -> galleryViewModel.selectAlbum(null)
            }
        }

        if (uiState.isAlbumList) {
            AlbumGrid(
                albums = uiState.albums,
                counts = uiState.albumCounts,
                covers = uiState.albumCovers,
                hiddenIds = uiState.hiddenAlbumIds,
                noCacheIds = uiState.noCacheAlbumIds,
                onOpen = galleryViewModel::selectAlbum,
                onNewAlbum = { showNewAlbumDialog = true },
                onReorderStart = galleryViewModel::beginAlbumReorder,
                onMove = galleryViewModel::moveAlbum,
                onRename = { renamingAlbum = it },
                onToggleHidden = { galleryViewModel.setAlbumHidden(it.id, hidden = it.id !in uiState.hiddenAlbumIds) },
                onToggleNoCache = { galleryViewModel.setAlbumNoCache(it.id, noCache = it.id !in uiState.noCacheAlbumIds) },
                onDelete = { deletingAlbum = it },
                canEdit = uiState.canEditFiles
            )
        } else {
            GalleryGrid(
                uiState = uiState,
                isOfflineMode = isOfflineMode,
                onOpen = { key -> launchMediaViewer(key) },
                onToggleSelection = galleryViewModel::toggleSelection,
                onSelectionChange = galleryViewModel::setSelection,
                onMoveItem = galleryViewModel::moveItem,
                onRefresh = galleryViewModel::manualRefresh
            )
        }
    }

    if (showNewAlbumDialog) {
        AlbumNameDialog(
            title = stringResource(R.string.gallery_new_album),
            initialName = "",
            confirmLabel = stringResource(R.string.gallery_button_create),
            onConfirm = { name ->
                galleryViewModel.createAlbum(name)
                showNewAlbumDialog = false
            },
            onDismiss = { showNewAlbumDialog = false }
        )
    }

    editingAlbum?.let { album ->
        AlbumNameDialog(
            title = stringResource(R.string.gallery_edit_album),
            initialName = album.name,
            confirmLabel = stringResource(R.string.button_save),
            onConfirm = { name ->
                galleryViewModel.renameAlbum(album.id, name)
                editingAlbum = null
            },
            onDismiss = { editingAlbum = null },
            onDelete = {
                galleryViewModel.deleteAlbum(album.id)
                editingAlbum = null
            },
            isHidden = album.id in uiState.hiddenAlbumIds,
            onToggleHidden = {
                galleryViewModel.setAlbumHidden(album.id, hidden = album.id !in uiState.hiddenAlbumIds)
                editingAlbum = null
            }
        )
    }

    renamingAlbum?.let { album ->
        AlbumNameDialog(
            title = stringResource(R.string.workflow_menu_rename),
            initialName = album.name,
            confirmLabel = stringResource(R.string.button_save),
            onConfirm = { name ->
                galleryViewModel.renameAlbum(album.id, name)
                renamingAlbum = null
            },
            onDismiss = { renamingAlbum = null }
        )
    }

    deletingAlbum?.let { album ->
        DeleteAlbumDialog(
            albumName = album.name,
            onConfirm = {
                galleryViewModel.deleteAlbum(album.id)
                deletingAlbum = null
            },
            onDismiss = { deletingAlbum = null }
        )
    }

    if (showAddToAlbumDialog) {
        AddToAlbumDialog(
            albums = uiState.albums.filter { it.id != uiState.selectedAlbumId },
            albumCounts = uiState.albumCounts,
            onSelectAlbum = { albumId ->
                galleryViewModel.addSelectedToAlbum(albumId)
                showAddToAlbumDialog = false
            },
            onCreateAlbum = { name ->
                galleryViewModel.createAlbum(name)
                showAddToAlbumDialog = false
            },
            onDismiss = { showAddToAlbumDialog = false }
        )
    }

    uiState.rootDuplicates?.let { duplicates ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.gallery_clean_duplicates),
            message = stringResource(R.string.gallery_clean_duplicates_confirm, duplicates.size),
            onConfirm = galleryViewModel::deleteDuplicates,
            onDismiss = galleryViewModel::dismissDuplicates
        )
    }

    if (showSyncDialog) {
        ConfirmDeleteDialog(
            title = stringResource(R.string.gallery_sync_pc),
            message = stringResource(R.string.gallery_sync_pc_confirm),
            confirmLabel = stringResource(R.string.gallery_sync_pc_button),
            onConfirm = {
                galleryViewModel.syncWithPc()
                showSyncDialog = false
            },
            onDismiss = { showSyncDialog = false }
        )
    }

    if (showKeepAllDialog) {
        ConfirmDeleteDialog(
            title = stringResource(R.string.gallery_keep_all),
            message = stringResource(R.string.gallery_keep_all_confirm),
            confirmLabel = stringResource(R.string.gallery_keep_all_button),
            destructive = false,
            onConfirm = {
                galleryViewModel.keepAllOnPhone()
                showKeepAllDialog = false
            },
            onDismiss = { showKeepAllDialog = false }
        )
    }

    if (showEmptyTrashDialog) {
        ConfirmDeleteDialog(
            title = stringResource(R.string.gallery_empty_trash),
            message = stringResource(R.string.gallery_delete_forever_confirm, uiState.trashCount),
            onConfirm = {
                galleryViewModel.emptyTrash()
                showEmptyTrashDialog = false
            },
            onDismiss = { showEmptyTrashDialog = false }
        )
    }

    if (showDeleteForeverDialog) {
        ConfirmDeleteDialog(
            title = stringResource(R.string.gallery_delete_forever),
            message = stringResource(R.string.gallery_delete_forever_confirm, uiState.selectedItems.size),
            onConfirm = {
                galleryViewModel.deleteSelectedPermanently()
                showDeleteForeverDialog = false
            },
            onDismiss = { showDeleteForeverDialog = false }
        )
    }
}
