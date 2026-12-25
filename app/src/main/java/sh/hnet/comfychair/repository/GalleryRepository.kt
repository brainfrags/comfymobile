package sh.hnet.comfychair.repository

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import sh.hnet.comfychair.ComfyUIClient
import sh.hnet.comfychair.cache.MediaCache
import sh.hnet.comfychair.connection.ConnectionManager
import sh.hnet.comfychair.connection.ConnectionState
import sh.hnet.comfychair.gallery.GalleryItem
import sh.hnet.comfychair.gallery.HistoryParser
import sh.hnet.comfychair.gallery.LegacyLibraryIds
import sh.hnet.comfychair.storage.AppSettings
import sh.hnet.comfychair.storage.FileTimeStore
import sh.hnet.comfychair.storage.GalleryLibrary
import sh.hnet.comfychair.storage.GalleryLibraryStore
import sh.hnet.comfychair.storage.GalleryMetadataCache
import sh.hnet.comfychair.storage.LocalGalleryStore
import sh.hnet.comfychair.ui.components.GalleryThumbnailCache
import sh.hnet.comfychair.util.DebugLogger
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/**
 * The gallery's items and their library state (trash, order, moved files), with background
 * loading and caching. This is a singleton that persists across activities.
 *
 * The PC's output folder is the source of truth: with the ComfyMobile extension every listed
 * file is one item, and an item whose file is gone is not shown (nor kept on the device).
 * Files can be moved, deleted or put in folders only while connected with the extension
 * ([canEditFiles]); otherwise the gallery is read-only.
 *
 * Albums are built on top of this by [AlbumRepository].
 */
class GalleryRepository private constructor() {

    companion object {
        private const val TAG = "GalleryRepo"
        private const val PERIODIC_REFRESH_INTERVAL_MS = 5 * 60 * 1000L // 5 minutes
        private const val STALE_AFTER_MS = 10 * 1000L
        private const val REPLACED_AFTER_MS = 10 * 60 * 1000L
        /** Files whose date is asked from the server at the same time */
        private const val FILE_TIME_BATCH = 8

        @Volatile
        private var instance: GalleryRepository? = null

        fun getInstance(): GalleryRepository {
            return instance ?: synchronized(this) {
                instance ?: GalleryRepository().also { instance = it }
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // Application context for accessing settings and cache
    private var applicationContext: Context? = null

    // Accessor for shared client from ConnectionManager
    private val comfyUIClient: ComfyUIClient?
        get() = ConnectionManager.clientOrNull

    /**
     * Initialize with application context.
     * Called when needed to access settings/cache.
     */
    fun initialize(context: Context) {
        if (applicationContext == null) {
            applicationContext = context.applicationContext
        }
    }

    // State

    private val stateLock = Any()

    // Every known item (history, kept on device, output folder) as loaded, before moves,
    // purges and the trash are applied
    private var rawItems: List<GalleryItem> = emptyList()

    // Every item at its current location, minus purged ones (derived from rawItems)
    private var allItems: List<GalleryItem> = emptyList()

    // Files found only in the output folder that were just moved; the next listing shows them
    // at their new place, so this is not kept (their old path may be reused by a new image)
    private val recentFileMoves = HashMap<String, String>()

    // Trash / purged / dates set by dragging / moves / album folders for the current server
    private val _library = MutableStateFlow(GalleryLibrary())
    val library: StateFlow<GalleryLibrary> = _library.asStateFlow()
    private var libraryServerId: String? = null

    // Items not in the trash
    private val _galleryItems = MutableStateFlow<List<GalleryItem>>(emptyList())
    val galleryItems: StateFlow<List<GalleryItem>> = _galleryItems.asStateFlow()

    // Items in the trash, most recently deleted first
    private val _trashedItems = MutableStateFlow<List<GalleryItem>>(emptyList())
    val trashedItems: StateFlow<List<GalleryItem>> = _trashedItems.asStateFlow()

    // Subfolders of the output folder reported by the server (ComfyMobile extension only)
    private val _serverFolders = MutableStateFlow<List<String>>(emptyList())
    val serverFolders: StateFlow<List<String>> = _serverFolders.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    // Manual refresh triggered by user (pull-to-refresh) - shows indicator
    private val _isManualRefreshing = MutableStateFlow(false)
    val isManualRefreshing: StateFlow<Boolean> = _isManualRefreshing.asStateFlow()

    // Any refresh in progress (manual or background)
    private val _isRefreshing = MutableStateFlow(false)

    private val isBusy: Boolean
        get() = _isLoading.value || _isRefreshing.value

    /** A refresh was asked for while a load was running: load again when it ends */
    @Volatile
    private var refreshAgain = false

    // Track if initial load has been done
    private var hasLoadedOnce = false
    private var lastLoadedAt = 0L

    /** Whether the server is connected (files can be moved or deleted). */
    val isConnected: Boolean
        get() = comfyUIClient != null

    // The last listing came from the ComfyMobile extension (files can be moved and deleted)
    private val _fileOps = MutableStateFlow(false)

    /** Connected with the ComfyMobile extension: files can be moved, deleted and put in folders. */
    val canEditFiles: StateFlow<Boolean> = combine(ConnectionManager.connectionState, _fileOps) { state, ops ->
        state is ConnectionState.Connected && ops
    }.stateIn(scope, SharingStarted.Eagerly, false)

    /** [canEditFiles] right now (checked again before every file operation). */
    private fun fileOpsClient(): ComfyUIClient? {
        val client = comfyUIClient ?: return null
        val connected = ConnectionManager.connectionState.value is ConnectionState.Connected
        return client.takeIf { connected && it.hasFileOps }
    }

    /** True when the PC's ComfyMobile extension is older than this app needs. */
    val isFileOpsOutdated: Boolean
        get() = comfyUIClient?.let { it.hasFileOps && it.fileOpsVersion < 2 } == true

    /**
     * Check if gallery data is available (has been loaded at least once)
     */
    fun hasData(): Boolean = hasLoadedOnce && _galleryItems.value.isNotEmpty()

    // Loading

    private var periodicRefreshJob: Job? = null
    private var localSyncJob: Job? = null
    private var localSyncAgain = false
    private var fileTimeJob: Job? = null

    // File dates read from the server (see FileTimeStore), for [fileTimeServerId]; with stateLock
    private var savedFileTimes: MutableMap<String, Long> = HashMap()
    private var fileTimeServerId: String? = null
    private var serverSyncJob: Job? = null

    /**
     * Start background preloading of gallery data.
     * Called after WebSocket connection is established, or when entering offline mode.
     */
    fun startBackgroundPreload() {
        val context = applicationContext
        val isOffline = context != null && AppSettings.isOfflineMode(context)

        // In online mode, require a client
        if (!isOffline && comfyUIClient == null) return
        if (isBusy) return

        scope.launch {
            // Small delay to let UI settle after connection
            delay(500)
            load(isRefresh = false)
        }

        // Start periodic refresh only in online mode
        if (!isOffline) startPeriodicRefresh()
    }

    private fun startPeriodicRefresh() {
        periodicRefreshJob?.cancel()
        periodicRefreshJob = scope.launch {
            while (true) {
                delay(PERIODIC_REFRESH_INTERVAL_MS)
                if (comfyUIClient != null && !isBusy) load(isRefresh = true)
            }
        }
    }

    /**
     * Manual refresh triggered by user (pull-to-refresh).
     * Clears the thumbnail cache and fetches fresh data from server.
     *
     * @param onComplete Callback with success status (true if refresh succeeded)
     */
    fun manualRefresh(onComplete: (Boolean) -> Unit = {}) {
        if (isBusy) {
            onComplete(false)
            return
        }
        scope.launch {
            _isManualRefreshing.value = true
            // Clear thumbnail cache to force re-fetch
            MediaCache.clearForRefresh()
            GalleryThumbnailCache.clear()
            val success = load(isRefresh = true)
            _isManualRefreshing.value = false
            onComplete(success)
        }
    }

    /**
     * Background refresh (silent, no indicator).
     * Called after generation completes, periodically, or when returning from other screens.
     */
    fun refresh() {
        if (isBusy) {
            // The running load may have fetched the history before this request's change
            // (e.g. a job that just finished): load again once it is done
            DebugLogger.d(TAG, "Refresh queued - already in progress (loading=${_isLoading.value}, refreshing=${_isRefreshing.value})")
            refreshAgain = true
            return
        }
        if (comfyUIClient == null) {
            DebugLogger.w(TAG, "Refresh skipped - no client available")
            return
        }
        DebugLogger.d(TAG, "Starting background refresh")
        scope.launch { load(isRefresh = true) }
    }

    /** [refresh] when the gallery comes to the front, so changes made on the PC show up right away. */
    fun refreshIfStale() {
        if (hasLoadedOnce && System.currentTimeMillis() - lastLoadedAt > STALE_AFTER_MS) refresh()
    }

    enum class SyncResult { DONE, FAILED, NEEDS_EXTENSION }

    /**
     * Make the phone match the PC exactly: images and folders that are not on the PC are removed
     * from the app too, new ones are downloaded. Copies in the phone's Photos are left alone.
     */
    suspend fun syncWithPc(): SyncResult {
        while (isBusy) delay(100)
        MediaCache.clearForRefresh()
        val loaded = load(isRefresh = true, exact = true)
        val client = comfyUIClient
        val context = applicationContext
        val serverId = ConnectionManager.currentServerId
        if (loaded && client != null && context != null && serverId != null) {
            // Copies with another image's picture are downloaded again
            if (LocalGalleryStore.removeWrongCopies(context, serverId, client, ::locate) > 0) {
                MediaCache.clearForRefresh()
                requestLocalSync()
            }
        }
        GalleryThumbnailCache.clear()
        return when {
            client == null -> SyncResult.NEEDS_EXTENSION
            !loaded -> SyncResult.FAILED
            !client.hasFileOps -> SyncResult.NEEDS_EXTENSION
            else -> SyncResult.DONE
        }
    }

    /**
     * Forget album folders deleted on the PC; [AlbumRepository.syncToServer] would create them
     * there again. Folders the PC never listed are still to be created, unless [exact].
     */
    private fun followPcFolders(listed: Set<String>, exact: Boolean) {
        val lib = _library.value
        val gone = lib.folders.filterTo(HashSet()) { it !in listed && (exact || it in lib.pcFolders) }
        val onPc = lib.folders.filterTo(HashSet()) { it in listed }
        if (gone.isEmpty() && onPc == lib.pcFolders) return
        if (gone.isNotEmpty()) DebugLogger.i(TAG, "Forgetting ${gone.size} folders deleted on the PC")
        updateLibrary { it.copy(folders = it.folders - gone, pcFolders = onPc) }
    }

    /**
     * Load gallery data: the history, items kept on the device, and every other file in the
     * output folder. In offline mode, from the device only.
     * @param exact Match the PC exactly ([syncWithPc])
     * @return true if load succeeded, false otherwise
     */
    private suspend fun load(isRefresh: Boolean, exact: Boolean = false): Boolean {
        val context = applicationContext
        val serverId = ConnectionManager.currentServerId

        if (context != null && AppSettings.isOfflineMode(context)) return loadFromOfflineCache()
        val client = comfyUIClient ?: return false

        val busy = if (isRefresh) _isRefreshing else _isLoading
        busy.value = true
        try {
            val (historyJson, listing) = fetchFromPc(client) ?: return false

            if (context != null && serverId != null) ensureLibrary(context, serverId)
            val historyItems = HistoryParser.parse(historyJson)
            // Extension known but the listing failed this time: keep what is shown instead of
            // dropping every file that is only in the output folder (album folders) until next time
            if (listing == null && client.hasFileOps) return false
            _fileOps.value = client.hasFileOps
            LegacyLibraryIds.migrate(_library.value, historyItems, listing?.files, listing?.fileOps == true)
                ?.let { migrated -> updateLibrary { migrated } }
            // An output folder without anything in it is more likely a drive that is not there
            // than everything deleted: only an exact sync (confirmed by the user) follows it
            val canMirror = listing?.fileOps == true &&
                (exact || listing.files.isNotEmpty() || listing.folders.isNotEmpty())
            if (canMirror) followPcFolders(listing!!.folders.toSet(), exact)
            val library = _library.value
            // File dates (extension, else read from the server before), for items the
            // history reports no time for
            val savedTimes = if (context != null && serverId != null) synchronized(stateLock) {
                val saved = savedFileTimes(context, serverId)
                // A file that is gone may come back under the same name with another date
                listing?.files?.toHashSet()?.let { listed -> saved.keys.retainAll(listed) }
                saved.filterValues { it > 0 }
            } else emptyMap()
            val fileTimes = savedTimes + listing?.times.orEmpty()
            fun GalleryItem.withFileTime(): GalleryItem =
                if (timestamp > 0 || type != "output") this else fileTimes[path]?.let { copy(timestamp = it) } ?: this

            val listedIds = listing?.files?.mapTo(HashSet()) { GalleryItem.outputFileId(it) }
            // The output folder is the truth (extension listing): an output item is shown only
            // while its file is really there, so a moved or deleted file never shows up twice
            val mirror = canMirror && listedIds != null
            // The file at an image's path is much newer than the image: the image is gone and
            // ComfyUI gave its name to another one
            fun GalleryItem.isReplaced(): Boolean =
                !isOutputFile && timestamp > 0 && libraryId !in library.moves &&
                    (listing?.times?.get(path) ?: 0L) > timestamp + REPLACED_AFTER_MS
            fun GalleryItem.isOnPc(): Boolean =
                type != "output" || listedIds == null ||
                    (applyMove(this, library.moves).fileId in listedIds && !isReplaced())

            // Point history items at files moved by the app; items deleted for good are not
            // registered again (and not downloaded again)
            var items = historyItems
                .map { applyMove(it, library.moves).withFileTime() }
                .filter { it.libraryId !in library.purged }
                .filter { !mirror || it.isOnPc() }

            val historyKeys = items.mapTo(HashSet()) { it.key }

            // Merge with items kept on the device. Items the history forgot (ComfyUI restarted)
            // stay as they were while their file is there, instead of coming back from the
            // listing below without date or generation info.
            if (context != null && serverId != null) {
                items = withContext(Dispatchers.IO) {
                    LocalGalleryStore.saveGenerationRecords(context, serverId, historyJson)
                    LocalGalleryStore.mergeWithServer(context, serverId, items) { item ->
                        listedIds != null && applyMove(item, library.moves).fileId in listedIds
                    }
                }
            }

            // Device copies of files no longer on the PC are removed too
            if (mirror) {
                val gone = items.filter {
                    // Exact: also previews (temp files) the PC no longer knows
                    !it.isOnPc() || (exact && applyMove(it, library.moves).type != "output" && it.key !in historyKeys)
                }
                if (gone.isNotEmpty()) {
                    val goneKeys = gone.mapTo(HashSet()) { it.key }
                    items = items.filter { it.key !in goneKeys }
                    gone.forEach { MediaCache.evict(it.toCacheKey()) }
                    DebugLogger.i(TAG, "Removed ${gone.size} items that are no longer on the PC")
                    if (context != null && serverId != null) {
                        withContext(Dispatchers.IO) { LocalGalleryStore.removeKeys(context, serverId, goneKeys) }
                    }
                }
            }

            // Everything else in the output folder (no generation info; that's fine)
            if (listing != null) {
                synchronized(stateLock) { recentFileMoves.clear() }
                // Kept on the device before: they come from the listing again
                items = items.filter { !it.isOutputFile }
                val known = items.mapTo(HashSet()) { applyMove(it, library.moves).fileId }
                val files = listing.files.mapNotNull { path ->
                    GalleryItem.outputFile(path, fileTimes[path] ?: 0L).takeIf { it.fileId !in known }
                }
                items = items + files
                if (context != null && serverId != null) {
                    withContext(Dispatchers.IO) {
                        LocalGalleryStore.registerFiles(context, serverId, files.filter { !it.isInTrashFolder }, complete = mirror)
                    }
                }
                _serverFolders.value = listing.folders
                if (listing.fileOps) startServerSync(client, listing.files)
            }

            val previousCount = _galleryItems.value.size
            setAllItems(items)
            hasLoadedOnce = true
            lastLoadedAt = System.currentTimeMillis()
            if (context != null && serverId != null) startFileTimeFetch(context, serverId, client)
            DebugLogger.d(TAG, "Gallery refresh complete: ${items.size} items (was $previousCount)")

            // Cache gallery metadata for offline mode
            if (context != null && serverId != null) {
                withContext(Dispatchers.IO) { GalleryMetadataCache.saveMetadata(context, serverId, items) }
            }
            // Files about to be moved are downloaded after that (see processPendingMoves)
            if (!AlbumRepository.processPendingMoves() && context != null && serverId != null) {
                startLocalSync(context, serverId, client)
            }
            return true
        } catch (e: Exception) {
            DebugLogger.w(TAG, "Gallery refresh failed: ${e.message}")
            return false
        } finally {
            busy.value = false
            if (refreshAgain) {
                refreshAgain = false
                refresh()
            }
        }
    }

    /**
     * Load gallery data from offline cache.
     * @return true if cache was loaded successfully, false otherwise
     */
    private fun loadFromOfflineCache(): Boolean {
        val context = applicationContext ?: return false
        val serverId = ConnectionManager.currentServerId ?: return false

        val cachedItems = LocalGalleryStore.storedItems(context, serverId).takeIf { it.isNotEmpty() }
            ?: GalleryMetadataCache.loadMetadata(context, serverId)
        if (cachedItems == null) {
            DebugLogger.w(TAG, "No offline cache available for gallery")
            return false
        }
        ensureLibrary(context, serverId)
        setAllItems(cachedItems)
        hasLoadedOnce = true
        DebugLogger.d(TAG, "Gallery loaded from offline cache: ${cachedItems.size} items")
        return true
    }

    /** Keep every image on the phone from now on, and download those that are missing. */
    fun keepAllOnPhone() {
        val context = applicationContext ?: return
        AppSettings.setLocalKeepCount(context, AppSettings.LOCAL_KEEP_ALL)
        // Lists every file on the PC first, then downloads
        refresh()
    }

    class LocalSyncProgress(val done: Int, val total: Int)

    /** Images being downloaded to the phone right now, or null */
    private val _localSyncProgress = MutableStateFlow<LocalSyncProgress?>(null)
    val localSyncProgress: StateFlow<LocalSyncProgress?> = _localSyncProgress.asStateFlow()

    /** Run the device copy sync now (e.g. after a folder's cache setting changed). */
    fun requestLocalSync() {
        val context = applicationContext ?: return
        val serverId = ConnectionManager.currentServerId ?: return
        val client = comfyUIClient ?: return
        if (AppSettings.isOfflineMode(context)) return
        startLocalSync(context, serverId, client)
    }

    /** Items in a folder set to "don't keep on phone" (also ones about to be moved there). */
    private fun noCachePredicate(): (GalleryItem) -> Boolean {
        val lib = _library.value
        val folders = lib.noCacheAlbums.filter { AlbumRepository.isFolder(it) }.map { AlbumRepository.folderOf(it) }
        if (folders.isEmpty()) return { false }
        return { item ->
            val folder = lib.pendingMoves[item.promptId] ?: item.subfolder
            item.type == "output" && folders.any { f -> folder == f || folder.startsWith("$f/") }
        }
    }

    /** Download new items to the device (and phone Photos) in the background. */
    private fun startLocalSync(context: Context, serverId: String, client: ComfyUIClient) {
        synchronized(stateLock) {
            // Already running: run once more when it ends, so new items are not skipped
            if (localSyncJob?.isActive == true) { localSyncAgain = true; return }
            localSyncAgain = false
            localSyncJob = scope.launch(Dispatchers.IO) {
                while (true) {
                    try {
                        LocalGalleryStore.syncDownloads(context, serverId, client, noCachePredicate(), ::locate) { done, total ->
                            _localSyncProgress.value = LocalSyncProgress(done, total)
                        }
                    } catch (e: Exception) {
                        DebugLogger.w(TAG, "Local sync failed: ${e.message}")
                    } finally {
                        _localSyncProgress.value = null
                    }
                    synchronized(stateLock) {
                        if (!localSyncAgain) return@launch
                        localSyncAgain = false
                    }
                }
            }
        }
    }

    /** Saved file dates of [serverId] (loaded when the server changes). Call with [stateLock] held. */
    private fun savedFileTimes(context: Context, serverId: String): MutableMap<String, Long> {
        if (fileTimeServerId != serverId) {
            fileTimeServerId = serverId
            savedFileTimes = FileTimeStore.load(context, serverId)
        }
        return savedFileTimes
    }

    /**
     * Read the dates of output files that have none (not in the history, and no date in the
     * listing: no ComfyMobile extension) from the server's Last-Modified header, a few at a
     * time. Items get their date as results come in; dates are saved, so each file is asked once.
     */
    private fun startFileTimeFetch(context: Context, serverId: String, client: ComfyUIClient) {
        if (fileTimeJob?.isActive == true) return
        val missing = synchronized(stateLock) {
            val saved = savedFileTimes(context, serverId)
            allItems.filter { it.timestamp <= 0 && it.type == "output" && it.path !in saved }
                .map { it.path }.distinct()
        }
        if (missing.isEmpty()) return
        fileTimeJob = scope.launch(Dispatchers.IO) {
            DebugLogger.d(TAG, "Reading dates of ${missing.size} files from the server")
            for (chunk in missing.chunked(FILE_TIME_BATCH)) {
                val results = chunk.map { path ->
                    async { path to client.fetchFileTime(path.substringAfterLast('/'), path.substringBeforeLast('/', "")) }
                }.awaitAll()
                val found = results.mapNotNull { (path, time) -> time?.let { path to it } }.toMap()
                // Server not reachable: try again on the next refresh
                if (found.isEmpty()) break
                val toSave = synchronized(stateLock) {
                    if (fileTimeServerId != serverId) return@launch
                    savedFileTimes.putAll(found)
                    val dated = found.filterValues { it > 0 }
                    if (dated.isNotEmpty()) {
                        val moves = _library.value.moves
                        rawItems = rawItems.map { item ->
                            if (item.timestamp > 0 || item.type != "output") item
                            else dated[applyMove(item, moves).path]?.let { item.copy(timestamp = it) } ?: item
                        }.sortedByDescending { it.timestamp }
                        publish()
                    }
                    savedFileTimes.toMap()
                }
                FileTimeStore.save(context, serverId, toSave)
            }
        }
    }

    /**
     * Make the PC's output folder match the app (ComfyMobile extension only):
     * - files deleted in the app that are still there are deleted on the PC
     * - albums made in the app become folders on the PC (see [AlbumRepository.syncToServer])
     */
    private fun startServerSync(client: ComfyUIClient, listedFiles: List<String>) {
        if (serverSyncJob?.isActive == true) return
        serverSyncJob = scope.launch {
            try {
                // Only files no history image uses (a new image may have reused a deleted name)
                val purged = _library.value.purged
                val historyPaths = synchronized(stateLock) {
                    allItems.filter { !it.isOutputFile }.mapTo(HashSet()) { it.fileId }
                }
                val leftovers = listedFiles.filter {
                    val id = GalleryItem.outputFileId(it)
                    id in purged && id !in historyPaths
                }
                if (leftovers.isNotEmpty()) {
                    DebugLogger.i(TAG, "Deleting ${leftovers.size} files deleted in the app")
                    val deleted = withContext(Dispatchers.IO) { client.deleteOutputFiles(leftovers) }
                    // Gone: a new file that gets the same name later is not hidden
                    val ids = deleted.mapTo(HashSet()) { GalleryItem.outputFileId(it) }
                    if (ids.isNotEmpty()) updateLibrary { lib -> lib.copy(purged = lib.purged - ids) }
                }
                AlbumRepository.syncToServer(client)
            } catch (e: Exception) {
                DebugLogger.w(TAG, "Server sync failed: ${e.message}")
            }
        }
    }

    // Library state

    private fun ensureLibrary(context: Context, serverId: String) {
        synchronized(stateLock) {
            if (libraryServerId == serverId) return
            libraryServerId = serverId
            _library.value = GalleryLibraryStore.load(context, serverId)
        }
    }

    /** Newest first; items without a date last (keeps each day in one run for the day headers). */
    private fun setAllItems(items: List<GalleryItem>) {
        synchronized(stateLock) {
            rawItems = items.sortedByDescending { it.timestamp }
            publish()
        }
    }

    /**
     * Apply moves, purges, dates set by dragging and the trash to the loaded items, and split
     * them into gallery and trash. Call with [stateLock] held.
     */
    private fun publish() {
        val library = _library.value
        val trash = library.trash
        // Moved items first come from the history (with generation info); the output folder
        // listing of the same file is dropped as a duplicate
        allItems = rawItems
            .map { applyMove(it, library.moves) }
            .distinctBy { it.fileId }
            .filter { it.libraryId !in library.purged }
            .let { items ->
                val dates = library.dates
                if (dates.isEmpty()) items
                else items.map { item -> dates[item.libraryId]?.let { item.copy(timestamp = it) } ?: item }
                    .sortedByDescending { it.timestamp }
            }
        // In the trash: marked in the app, or in the trash folder on the PC
        val (trashed, visible) = allItems.partition { it.libraryId in trash || it.isInTrashFolder }
        _galleryItems.value = visible
        _trashedItems.value = trashed.sortedByDescending { trash[it.libraryId] ?: 0L }
    }

    /** Change the library of the current server; the items are updated and it is saved. */
    fun updateLibrary(transform: (GalleryLibrary) -> GalleryLibrary) {
        val context = applicationContext
        val serverId = ConnectionManager.currentServerId
        synchronized(stateLock) {
            if (context != null && serverId != null) ensureLibrary(context, serverId)
            _library.value = transform(_library.value)
            publish()
        }
        if (context != null && serverId != null) scheduleLibrarySave(context, serverId)
    }

    private var librarySaveJob: Job? = null

    /** Save the latest library shortly (drag reordering changes it many times in a row). */
    private fun scheduleLibrarySave(context: Context, serverId: String) {
        synchronized(stateLock) {
            librarySaveJob?.cancel()
            librarySaveJob = scope.launch(Dispatchers.IO) {
                delay(300)
                val library = synchronized(stateLock) {
                    if (libraryServerId != serverId) return@launch
                    _library.value
                }
                GalleryLibraryStore.save(context, serverId, library)
            }
        }
    }

    /** Change the known output subfolders (until the next listing). */
    fun updateServerFolders(transform: (List<String>) -> List<String>) {
        _serverFolders.value = transform(_serverFolders.value)
    }

    // Moves running on the PC, and moves done so far (see [fetchFromPc])
    private val movesRunning = AtomicInteger()
    private val movesDone = AtomicInteger()

    private inline fun <T> whileMoving(move: () -> T): T {
        movesRunning.incrementAndGet()
        try {
            return move()
        } finally {
            movesDone.incrementAndGet()
            movesRunning.decrementAndGet()
        }
    }

    /**
     * The history and the files in the output folder (null if they could not be listed), read
     * while no file was being moved. A listing from before a move showed the image at its old
     * place too, or dropped it as gone.
     * @return null if the server could not be reached
     */
    private suspend fun fetchFromPc(client: ComfyUIClient): Pair<JSONObject, ComfyUIClient.OutputListing?>? {
        repeat(10) {
            while (movesRunning.get() > 0) delay(100)
            val moves = movesDone.get()
            val history = withContext(Dispatchers.IO) {
                suspendCancellableCoroutine<JSONObject?> { cont -> client.fetchAllHistory { cont.resume(it) } }
            } ?: return null
            val listing = withContext(Dispatchers.IO) { client.listOutputFiles() }
            if (movesRunning.get() == 0 && movesDone.get() == moves) return history to listing
        }
        return null
    }

    /** [item] where its file is now: it may be from a list made before the file was moved. */
    fun locate(item: GalleryItem): GalleryItem = synchronized(stateLock) { applyMove(item, _library.value.moves) }

    /** The item at the location the app moved its file to, if it was moved. */
    private fun applyMove(item: GalleryItem, moves: Map<String, String>): GalleryItem {
        val path = (if (item.isOutputFile) recentFileMoves[item.fileId] else moves[item.libraryId]) ?: return item
        return item.movedTo(path)
    }

    // Trash and order

    /**
     * Move items to the trash. They can be restored until the trash is emptied.
     *
     * They leave the gallery right away; their files are then moved into output/_trash (below
     * it, the folder they were in, so they can go back). Files that could not be moved stay in
     * the trash in the app only. Needs [canEditFiles]; otherwise nothing changes.
     * The move finishes even if the caller is cancelled (e.g. the viewer is closed).
     *
     * @return Number of items whose files could not be moved to the trash folder
     */
    suspend fun moveToTrash(items: Collection<GalleryItem>): Int {
        if (items.isEmpty()) return 0
        // Read-only while not connected with the extension
        val client = fileOpsClient() ?: return items.size
        val now = System.currentTimeMillis()
        updateLibrary { lib -> lib.copy(trash = lib.trash + items.map { it.libraryId to now }) }
        val toMove = items.filter { !it.isInTrashFolder }
        if (toMove.isEmpty()) return 0
        return withContext(NonCancellable) {
            var failed = 0
            // A file found only in the output folder is identified by its path, which changes
            val renamed = mutableMapOf<String, String>()
            for ((folder, group) in toMove.groupBy { it.trashFolder }) {
                val moved = moveFiles(client, group, folder)
                failed += group.size - moved.size
                moved.forEach { (item, path) ->
                    if (item.isOutputFile) renamed[item.libraryId] = GalleryItem.outputFileId(path)
                }
            }
            if (renamed.isNotEmpty()) {
                updateLibrary { lib -> lib.copy(trash = lib.trash - renamed.keys + renamed.values.map { it to now }) }
            }
            refresh()
            failed
        }
    }

    /**
     * Take items out of the trash; files in output/_trash go back to the folder they came from.
     * @return Number of items whose files could not be moved back (they stay in the trash)
     */
    suspend fun restoreFromTrash(items: Collection<GalleryItem>): Int {
        if (items.isEmpty()) return 0
        // Read-only while not connected with the extension
        val client = fileOpsClient() ?: return items.size
        val ids = items.mapTo(HashSet()) { it.libraryId }
        updateLibrary { lib -> lib.copy(trash = lib.trash - ids) }

        val inTrashFolder = items.filter { it.isInTrashFolder }
        if (inTrashFolder.isEmpty()) return 0
        return withContext(NonCancellable) {
            var failed = 0
            for ((folder, group) in inTrashFolder.groupBy { it.folderBeforeTrash }) {
                failed += group.size - moveFiles(client, group, folder).size
            }
            refresh()
            failed
        }
    }

    /** Give items a new date (library id -> ms since epoch), e.g. after dragging one to another place. */
    fun setDates(dates: Map<String, Long>) {
        if (dates.isEmpty()) return
        updateLibrary { lib -> lib.copy(dates = lib.dates + dates) }
    }

    /**
     * Delete items for good: they are hidden permanently, removed from the device copy,
     * deleted on the PC (ComfyMobile extension), and a history entry is removed from the
     * server once none of its images are left.
     */
    suspend fun deletePermanently(items: Collection<GalleryItem>) {
        if (items.isEmpty()) return
        // Read-only while not connected with the extension
        if (fileOpsClient() == null) return
        val ids = items.mapTo(HashSet()) { it.libraryId }
        updateLibrary { lib ->
            lib.copy(trash = lib.trash - ids, purged = lib.purged + ids, dates = lib.dates - ids)
        }
        val remainingPrompts = synchronized(stateLock) { allItems.mapTo(HashSet()) { it.promptId } }

        val context = applicationContext
        val serverId = ConnectionManager.currentServerId
        withContext(Dispatchers.IO) {
            if (context != null && serverId != null) {
                LocalGalleryStore.removeKeys(context, serverId, items.mapTo(HashSet()) { it.key })
            }
            items.forEach { MediaCache.evict(it.toCacheKey()) }
        }

        val client = comfyUIClient
        val outputs = items.filter { it.type == "output" }
        val deleted = if (client != null && client.hasFileOps && outputs.isNotEmpty()) {
            withContext(Dispatchers.IO) { client.deleteOutputFiles(outputs.map { it.path }) }
        } else emptySet()
        // Files still on the PC (no extension, or deleting failed) are hidden by their path too,
        // or the output folder listing would bring them back once the history forgets them.
        // The next sync with the extension deletes them.
        val left = outputs.filter { it.path !in deleted }.mapTo(HashSet()) { it.fileId }
        if (left.isNotEmpty()) updateLibrary { lib -> lib.copy(purged = lib.purged + left) }
        client ?: return

        // Remove history entries that have no images left (best effort; hidden either way)
        items.filter { !it.isOutputFile }.map { it.promptId }.distinct()
            .filter { it !in remainingPrompts }
            .forEach { promptId ->
                withContext(Dispatchers.IO) {
                    suspendCancellableCoroutine<Boolean> { cont -> client.deleteHistoryItem(promptId) { cont.resume(it) } }
                }
            }
    }

    // Moving files

    /** Every item (also trashed ones) whose file is in output subfolder [folder] or below it. */
    private fun itemsInFolder(folder: String): List<GalleryItem> = synchronized(stateLock) {
        allItems.filter { it.isInFolder(folder) }
    }

    /**
     * Move items into an output subfolder ("" = the output root). The files are moved on the
     * PC (ComfyMobile extension, [canEditFiles]); otherwise nothing is moved.
     *
     * @return Number of items that could not be moved
     */
    suspend fun moveToFolder(items: Collection<GalleryItem>, folder: String): Int {
        val client = fileOpsClient() ?: return items.size
        val toMove = items.filter { it.type != "output" || it.subfolder != folder }
        if (toMove.isEmpty()) return 0
        val moved = moveFiles(client, toMove, folder)
        // Thumbnails and copies are keyed by name; refresh so the new location is listed
        refresh()
        return toMove.size - moved.size
    }

    /**
     * Move files into [folder] on the PC and remember where they went.
     * @return The new path (relative to the output folder) of each item that was moved
     */
    private suspend fun moveFiles(client: ComfyUIClient, toMove: List<GalleryItem>, folder: String): Map<GalleryItem, String> = whileMoving {
        // Files are only ever moved on the PC (ComfyMobile extension). Copying instead left the
        // original behind as a duplicate, so without the extension nothing is moved.
        if (!client.hasFileOps) return@whileMoving emptyMap()
        val newPaths: Map<GalleryItem, String> = withContext(Dispatchers.IO) {
            val byKey = toMove.associateBy { "${it.type}/${it.path}" }
            val moved = client.moveOutputFiles(byKey.values.map { it.type to it.path }, folder) ?: emptyMap()
            moved.mapNotNull { (key, newPath) -> byKey[key]?.let { it to newPath } }.toMap()
        }

        recordMoves(newPaths)
        newPaths
    }

    /** Result of [moveFolderFiles] */
    class FolderMove(
        /** The folder was moved on the PC as a whole (nothing left behind) */
        val asWhole: Boolean,
        /** Items that were in the folder */
        val items: Int,
        /** Items that could not be moved */
        val failed: Int
    )

    /**
     * Move everything in output subfolder [from] into [to] ("" = the output folder itself).
     * With the ComfyMobile extension 2+ the folder is moved on the PC with everything in it;
     * otherwise its images are moved one by one.
     */
    suspend fun moveFolderFiles(from: String, to: String): FolderMove = whileMoving {
        val client = fileOpsClient() ?: return@whileMoving itemsInFolder(from).size.let { FolderMove(asWhole = false, items = it, failed = it) }
        val moved = if (client.fileOpsVersion >= 2) {
            withContext(Dispatchers.IO) { client.moveOutputFolder(from, to) }
        } else null
        val items = itemsInFolder(from)
        if (moved == null) return@whileMoving FolderMove(asWhole = false, items = items.size, failed = moveToFolder(items, to))

        val byPath = items.groupBy { it.fileId }
        recordMoves(
            moved.entries.flatMap { (old, new) -> byPath[GalleryItem.outputFileId(old)].orEmpty().map { it to new } }.toMap()
        )
        FolderMove(asWhole = true, items = items.size, failed = 0)
    }

    /**
     * Remember where files went: [newPaths] maps items to their new path (relative to the
     * output folder).
     */
    private fun recordMoves(newPaths: Map<GalleryItem, String>) {
        if (newPaths.isEmpty()) return
        synchronized(stateLock) {
            for ((item, newPath) in newPaths) {
                if (item.isOutputFile) recentFileMoves[item.fileId] = newPath
            }
        }
        // Generated images: keyed by prompt + filename, so a new image that gets the old
        // filename is not sent here too
        val moved = newPaths.entries.filter { (item, _) -> !item.isOutputFile }
        updateLibrary { lib ->
            // Moved before and renamed then: the history still knows the image by its first name
            val earlier = lib.moves.entries.groupBy({ it.value }, { it.key })
            val moves = moved.flatMap { (item, newPath) ->
                val ids = earlier[item.path].orEmpty().filter { it.startsWith(item.historyIdPrefix) }
                (ids + item.libraryId).map { it to newPath }
            }
            lib.copy(moves = lib.moves + moves)
        }
    }

    // Duplicate cleanup

    /**
     * Files in the output folder itself that also exist (same content) in an album folder.
     * [ComfyUIClient.DuplicatesResult.Found] holds pairs of (root path, album copy that is kept).
     */
    suspend fun findRootDuplicates(): Pair<ComfyUIClient.DuplicatesResult, List<Pair<String, String>>> {
        val client = comfyUIClient ?: return ComfyUIClient.DuplicatesResult.Failed to emptyList()
        val result = withContext(Dispatchers.IO) { client.findOutputDuplicates() }
        val groups = (result as? ComfyUIClient.DuplicatesResult.Found)?.groups ?: return result to emptyList()
        return result to groups.flatMap { group ->
            // Never keep only the copy in the trash
            val keep = group.firstOrNull { '/' in it && !GalleryItem.isTrashFolder(it.substringBeforeLast('/')) }
                ?: return@flatMap emptyList()
            group.filter { '/' !in it }.map { it to keep }
        }
    }

    /**
     * Delete root copies found by [findRootDuplicates]. An image's generation info stays
     * with the album copy that is kept.
     * @return Number of files deleted
     */
    suspend fun deleteRootDuplicates(duplicates: List<Pair<String, String>>): Int {
        val client = fileOpsClient() ?: return 0
        if (duplicates.isEmpty()) return 0
        // History images whose file is a root copy now point at the kept copy
        val rootToKeep = duplicates.associate { (root, keep) -> GalleryItem.outputFileId(root) to keep }
        val atRoot = synchronized(stateLock) {
            allItems.filter { !it.isOutputFile && it.fileId in rootToKeep }
        }
        if (atRoot.isNotEmpty()) {
            updateLibrary { lib ->
                lib.copy(moves = lib.moves + atRoot.associate { it.libraryId to rootToKeep.getValue(it.fileId) })
            }
        }
        val deleted = withContext(Dispatchers.IO) { client.deleteOutputFiles(duplicates.map { it.first }) }
        // Gone from disk: drop the root listing right away (a refresh confirms it)
        val deletedIds = deleted.mapTo(HashSet()) { GalleryItem.outputFileId(it) }
        synchronized(stateLock) {
            rawItems = rawItems.filterNot { it.isOutputFile && it.fileId in deletedIds }
            publish()
        }
        refresh()
        return deleted.size
    }

    /**
     * Reset repository state (for logout/disconnect).
     * Called by ConnectionManager when disconnecting.
     * Note: Uses MediaCache.reset() to preserve disk cache for offline mode.
     * User can still clear disk cache manually via Settings → Clear Cache.
     */
    fun reset() {
        DebugLogger.i(TAG, "Resetting repository")
        _serverFolders.value = emptyList()
        synchronized(stateLock) {
            rawItems = emptyList()
            allItems = emptyList()
            libraryServerId = null
            _library.value = GalleryLibrary()
            publish()
        }
        hasLoadedOnce = false
        periodicRefreshJob?.cancel()
        periodicRefreshJob = null
        localSyncJob?.cancel()
        localSyncJob = null
        fileTimeJob?.cancel()
        fileTimeJob = null
        // Clear media cache (preserves disk cache for offline mode)
        MediaCache.reset()
    }
}
