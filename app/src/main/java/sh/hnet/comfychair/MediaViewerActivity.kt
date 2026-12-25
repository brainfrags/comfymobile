package sh.hnet.comfychair

import sh.hnet.comfychair.gallery.GalleryItem
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import sh.hnet.comfychair.cache.MediaCache
import sh.hnet.comfychair.cache.MediaCacheKey
import sh.hnet.comfychair.cache.PriorityLruCache
import sh.hnet.comfychair.repository.GalleryRepository
import sh.hnet.comfychair.ui.screens.MediaViewerScreen
import sh.hnet.comfychair.ui.theme.ComfyChairTheme
import sh.hnet.comfychair.viewmodel.MediaViewerItem
import sh.hnet.comfychair.viewmodel.MediaViewerViewModel
import sh.hnet.comfychair.viewmodel.ViewerMode
/**
 * Simple in-memory cache for passing bitmaps between activities.
 * Avoids expensive PNG compression/decompression when launching MediaViewer.
 */
object BitmapCache {
    private var cachedBitmap: Bitmap? = null

    fun put(bitmap: Bitmap) {
        cachedBitmap = bitmap
    }

    fun get(): Bitmap? {
        return cachedBitmap
    }

    fun clear() {
        cachedBitmap = null
    }
}

/**
 * Hands the gallery item list to the viewer in memory. A big gallery (thousands of items with
 * the output folder) does not fit in an Intent: Android limits a transaction to about 1 MB and
 * kills the app when it is exceeded.
 */
object ViewerItemsHolder {
    @Volatile
    private var items: List<MediaViewerItem> = emptyList()

    fun put(list: List<MediaViewerItem>) {
        items = list
    }

    fun get(): List<MediaViewerItem> = items
}

/**
 * Activity for fullscreen media viewing.
 * Supports two modes:
 * - Gallery mode: Swipe navigation between items from ComfyUI history
 * - Single mode: Single preview from generation screens
 */
class MediaViewerActivity : ComponentActivity() {

    private val viewModel: MediaViewerViewModel by viewModels()
    private lateinit var insetsController: WindowInsetsControllerCompat

    companion object {
        // Intent extras
        const val EXTRA_MODE = "mode"
        const val MODE_GALLERY = "gallery"
        const val MODE_SINGLE = "single"

        // Gallery mode extras
        const val EXTRA_HOSTNAME = "hostname"
        const val EXTRA_PORT = "port"
        const val EXTRA_GALLERY_ITEMS_JSON = "gallery_items_json"
        const val EXTRA_INITIAL_INDEX = "initial_index"
        const val EXTRA_IS_TRASH = "is_trash"

        // Single mode extras
        const val EXTRA_IS_VIDEO = "is_video"
        const val EXTRA_VIDEO_URI = "video_uri"

        // Single mode file info (for metadata extraction)
        const val EXTRA_FILENAME = "filename"
        const val EXTRA_SUBFOLDER = "subfolder"
        const val EXTRA_TYPE = "type"

        // Result
        const val RESULT_ITEM_DELETED = "item_deleted"

        /**
         * Create intent for gallery mode (swipe navigation between items)
         */
        fun createGalleryIntent(
            context: Context,
            hostname: String,
            port: Int,
            items: List<MediaViewerItem>,
            initialIndex: Int,
            isTrash: Boolean = false
        ): Intent {
            return Intent(context, MediaViewerActivity::class.java).apply {
                putExtra(EXTRA_MODE, MODE_GALLERY)
                putExtra(EXTRA_HOSTNAME, hostname)
                putExtra(EXTRA_PORT, port)
                // In memory, not as an extra (see ViewerItemsHolder)
                ViewerItemsHolder.put(items)
                putExtra(EXTRA_INITIAL_INDEX, initialIndex)
                putExtra(EXTRA_IS_TRASH, isTrash)
            }
        }

        /**
         * Create intent for viewing a generation screen's preview (or a recent result) with
         * swipe navigation through the whole gallery.
         *
         * If the shown image is already in the gallery, the viewer opens at that item.
         * Otherwise (e.g. a live preview during generation) the image is shown first and
         * the gallery items follow it.
         *
         * @param bitmap The image currently shown in the preview (null for a gallery item)
         * @param promptId The prompt that made it, null for a live preview. A name is not enough
         *   to find it: ComfyUI gives the same name to the next image once a file was moved.
         */
        fun createPreviewIntent(
            context: Context,
            hostname: String,
            port: Int,
            bitmap: Bitmap?,
            promptId: String?,
            filename: String?,
            subfolder: String?,
            type: String?
        ): Intent {
            // One page per image (the gallery grid shows them the same way)
            val items = GalleryRepository.getInstance().galleryItems.value
                .distinctBy { it.key }
                .map { MediaViewerItem(it.promptId, it.filename, it.subfolder, it.type, it.isVideo, it.index) }
            val ofPrompt = items.indices.filter { items[it].promptId == promptId }
            // Renamed when it was moved: the only image of that prompt is still the right one
            val found = ofPrompt.firstOrNull { items[it].filename == filename } ?: ofPrompt.singleOrNull()
            if (found != null) {
                // Show the preview bitmap right away instead of waiting for the full image
                if (bitmap != null) {
                    MediaCache.putBitmap(
                        MediaCacheKey(items[found].promptId, items[found].filename),
                        bitmap,
                        PriorityLruCache.PRIORITY_CURRENT
                    )
                }
                return createGalleryIntent(context, hostname, port, items, found)
            }
            if (bitmap == null) {
                // A gallery item that just left the list: still open that one, not another
                val item = MediaViewerItem(
                    promptId = promptId ?: "",
                    filename = filename ?: "",
                    subfolder = subfolder ?: "",
                    type = type ?: "output",
                    isVideo = GalleryItem.isVideoFile(filename ?: "")
                )
                return createGalleryIntent(context, hostname, port, listOf(item) + items, 0)
            }

            val preview = MediaViewerItem(
                promptId = MediaViewerItem.PREVIEW_PROMPT_ID,
                filename = filename ?: "",
                subfolder = subfolder ?: "",
                type = type ?: "output",
                isVideo = false
            )
            MediaCache.putBitmap(
                MediaCacheKey(preview.promptId, preview.filename),
                bitmap,
                PriorityLruCache.PRIORITY_CURRENT
            )
            return createGalleryIntent(context, hostname, port, listOf(preview) + items, 0)
        }

        /**
         * Create intent for single image mode (from generation screen preview)
         *
         * @param hostname Server hostname for metadata extraction (optional)
         * @param port Server port for metadata extraction (optional)
         * @param filename Server filename for metadata extraction (optional)
         * @param subfolder Server subfolder for metadata extraction (optional)
         * @param type Server type for metadata extraction (optional)
         */
        fun createSingleImageIntent(
            context: Context,
            bitmap: Bitmap,
            hostname: String? = null,
            port: Int? = null,
            filename: String? = null,
            subfolder: String? = null,
            type: String? = null
        ): Intent {
            // Store bitmap in memory cache (avoids expensive PNG compression/decompression)
            BitmapCache.put(bitmap)

            return Intent(context, MediaViewerActivity::class.java).apply {
                putExtra(EXTRA_MODE, MODE_SINGLE)
                putExtra(EXTRA_IS_VIDEO, false)
                // Add server and file info for metadata extraction
                hostname?.let { putExtra(EXTRA_HOSTNAME, it) }
                port?.let { putExtra(EXTRA_PORT, it) }
                filename?.let { putExtra(EXTRA_FILENAME, it) }
                subfolder?.let { putExtra(EXTRA_SUBFOLDER, it) }
                type?.let { putExtra(EXTRA_TYPE, it) }
            }
        }

        /**
         * Create intent for single video mode (from generation screen preview)
         *
         * Note: For videos, metadata can be extracted directly from the video file,
         * so server info is optional but can be provided for consistency.
         */
        fun createSingleVideoIntent(
            context: Context,
            videoUri: Uri,
            hostname: String? = null,
            port: Int? = null,
            filename: String? = null,
            subfolder: String? = null,
            type: String? = null
        ): Intent {
            return Intent(context, MediaViewerActivity::class.java).apply {
                putExtra(EXTRA_MODE, MODE_SINGLE)
                putExtra(EXTRA_IS_VIDEO, true)
                putExtra(EXTRA_VIDEO_URI, videoUri.toString())
                // Add server and file info for metadata extraction
                hostname?.let { putExtra(EXTRA_HOSTNAME, it) }
                port?.let { putExtra(EXTRA_PORT, it) }
                filename?.let { putExtra(EXTRA_FILENAME, it) }
                subfolder?.let { putExtra(EXTRA_SUBFOLDER, it) }
                type?.let { putExtra(EXTRA_TYPE, it) }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Setup system bars control for hide/show behavior
        insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        val mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_SINGLE

        when (mode) {
            MODE_GALLERY -> initializeGalleryMode()
            MODE_SINGLE -> initializeSingleMode()
        }

        setContent {
            val uiState by viewModel.uiState.collectAsState()
            val hasDeletedItems by viewModel.hasDeletedItems.collectAsState()

            // Control system bars based on UI visibility
            LaunchedEffect(uiState.isUiVisible) {
                if (uiState.isUiVisible) {
                    insetsController.show(WindowInsetsCompat.Type.systemBars())
                } else {
                    insetsController.hide(WindowInsetsCompat.Type.systemBars())
                }
            }

            ComfyChairTheme(forceDarkStatusBar = true) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    MediaViewerScreen(
                        viewModel = viewModel,
                        onClose = {
                            // Set result only if items were actually deleted
                            if (hasDeletedItems) {
                                setResult(Activity.RESULT_OK, Intent().apply {
                                    putExtra(RESULT_ITEM_DELETED, true)
                                })
                            }
                            finish()
                        },
                        onOpenGeneration = {
                            // Back to the generation screens (closes the gallery above them);
                            // MainNavHost picks up the ViewerHandoff request
                            startActivity(Intent(this, MainContainerActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            })
                            finish()
                        }
                    )
                }
            }
        }
    }

    private fun initializeGalleryMode() {
        val hostname = intent.getStringExtra(EXTRA_HOSTNAME) ?: ""
        val port = intent.getIntExtra(EXTRA_PORT, 8188)
        val itemsJson = intent.getStringExtra(EXTRA_GALLERY_ITEMS_JSON)
        val initialIndex = intent.getIntExtra(EXTRA_INITIAL_INDEX, 0)
        val isTrash = intent.getBooleanExtra(EXTRA_IS_TRASH, false)

        val items = itemsJson?.let { MediaViewerItem.listFromJson(it) } ?: ViewerItemsHolder.get()
        if (items.isEmpty()) {
            // The app was restarted while the viewer was open: the list is gone
            finish()
            return
        }

        viewModel.initialize(
            context = this,
            hostname = hostname,
            port = port,
            mode = ViewerMode.GALLERY,
            items = items,
            initialIndex = initialIndex,
            isTrash = isTrash
        )
    }

    private fun initializeSingleMode() {
        val isVideo = intent.getBooleanExtra(EXTRA_IS_VIDEO, false)

        // Extract server and file info for metadata extraction
        val hostname = intent.getStringExtra(EXTRA_HOSTNAME) ?: ""
        val port = intent.getIntExtra(EXTRA_PORT, 0)
        val filename = intent.getStringExtra(EXTRA_FILENAME) ?: ""
        val subfolder = intent.getStringExtra(EXTRA_SUBFOLDER) ?: ""
        val type = intent.getStringExtra(EXTRA_TYPE) ?: "output"

        if (isVideo) {
            val videoUriString = intent.getStringExtra(EXTRA_VIDEO_URI)
            val videoUri = videoUriString?.let { Uri.parse(it) }

            // Create a single item for the video with file info
            val item = MediaViewerItem(
                promptId = "",
                filename = filename,
                subfolder = subfolder,
                type = type,
                isVideo = true,
                index = 0
            )

            viewModel.initialize(
                context = this,
                hostname = hostname,
                port = port,
                mode = ViewerMode.SINGLE,
                items = listOf(item),
                initialIndex = 0,
                singleVideoUri = videoUri
            )
        } else {
            // Retrieve bitmap from memory cache (avoids file I/O)
            val bitmap = BitmapCache.get()
            BitmapCache.clear()

            // Create a single item for the image with file info
            val item = MediaViewerItem(
                promptId = "",
                filename = filename,
                subfolder = subfolder,
                type = type,
                isVideo = false,
                index = 0
            )

            viewModel.initialize(
                context = this,
                hostname = hostname,
                port = port,
                mode = ViewerMode.SINGLE,
                items = listOf(item),
                initialIndex = 0,
                singleBitmap = bitmap
            )
        }
    }
}
