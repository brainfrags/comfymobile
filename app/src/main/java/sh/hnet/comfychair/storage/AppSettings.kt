package sh.hnet.comfychair.storage

import android.content.Context
import android.content.SharedPreferences

/**
 * Global app settings singleton.
 * Provides access to app-wide settings that need to be checked from multiple places.
 */
object AppSettings {
    private const val PREFS_NAME = "AppSettings"
    private const val KEY_MEDIA_CACHE_DISABLED = "media_cache_disabled"
    private const val KEY_MEMORY_FIRST_CACHE = "memory_first_cache"
    private const val KEY_LIVE_PREVIEW_ENABLED = "live_preview_enabled"
    private const val KEY_DEBUG_LOGGING_ENABLED = "debug_logging_enabled"
    private const val KEY_AUTO_CONNECT = "autoConnect"
    private const val KEY_SHOW_BUILT_IN_WORKFLOWS = "show_built_in_workflows"
    private const val KEY_OFFLINE_MODE = "offline_mode"
    private const val KEY_EDGE_ROUTER = "edge_router"
    private const val DEFAULT_EDGE_ROUTER = "hermite"
    private const val KEY_PROMPT_SPELL_CHECK = "prompt_spell_check"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Apply [change] to the settings asynchronously. */
    private fun edit(context: Context, change: SharedPreferences.Editor.() -> Unit) {
        val editor = prefs(context).edit()
        editor.change()
        editor.apply()
    }

    /**
     * Check if live preview is enabled.
     * When enabled (default), intermediate preview images are shown during generation.
     * When disabled, only the final result is displayed.
     */
    fun isLivePreviewEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_LIVE_PREVIEW_ENABLED, true)  // Default: true (show live previews)
    }

    /**
     * Set whether live preview should be enabled.
     */
    fun setLivePreviewEnabled(context: Context, enabled: Boolean) {
        edit(context) { putBoolean(KEY_LIVE_PREVIEW_ENABLED, enabled) }
    }

    /**
     * Check if memory-first caching is enabled.
     * When enabled (default), media is kept in RAM and persisted to disk on app background.
     * When disabled, media is written directly to disk (disk-first mode for low-end devices).
     */
    fun isMemoryFirstCache(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_MEMORY_FIRST_CACHE, true)  // Default: true (memory-first)
    }

    /**
     * Set whether memory-first caching should be enabled.
     */
    fun setMemoryFirstCache(context: Context, enabled: Boolean) {
        edit(context) { putBoolean(KEY_MEMORY_FIRST_CACHE, enabled) }
    }

    /**
     * Check if media cache is disabled.
     * When disabled, the app does not persist preview images and videos to disk.
     * Only applicable in memory-first mode.
     */
    fun isMediaCacheDisabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_MEDIA_CACHE_DISABLED, false)
    }

    /**
     * Set whether media cache should be disabled.
     */
    fun setMediaCacheDisabled(context: Context, disabled: Boolean) {
        edit(context) { putBoolean(KEY_MEDIA_CACHE_DISABLED, disabled) }
    }

    /**
     * Check if debug logging is enabled.
     * When enabled, operational logs are captured in memory for troubleshooting.
     * Default is false (off).
     */
    fun isDebugLoggingEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_DEBUG_LOGGING_ENABLED, false)
    }

    /**
     * Set whether debug logging should be enabled.
     */
    fun setDebugLoggingEnabled(context: Context, enabled: Boolean) {
        edit(context) { putBoolean(KEY_DEBUG_LOGGING_ENABLED, enabled) }
    }

    /**
     * Check if auto-connect is enabled.
     * When enabled (default), the app auto-connects to the last selected server on startup.
     */
    fun isAutoConnectEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_AUTO_CONNECT, true)  // Default: true (auto-connect)
    }

    /**
     * Set whether auto-connect should be enabled.
     */
    fun setAutoConnectEnabled(context: Context, enabled: Boolean) {
        edit(context) { putBoolean(KEY_AUTO_CONNECT, enabled) }
    }

    /**
     * Check if built-in workflows should be shown.
     * When enabled (default), built-in workflows are displayed alongside user workflows.
     * When disabled, only user-created workflows are shown.
     */
    fun isShowBuiltInWorkflows(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_SHOW_BUILT_IN_WORKFLOWS, false)  // Default: false (only your own workflows)
    }

    /**
     * Set whether built-in workflows should be shown.
     */
    fun setShowBuiltInWorkflows(context: Context, show: Boolean) {
        edit(context) { putBoolean(KEY_SHOW_BUILT_IN_WORKFLOWS, show) }
    }

    /**
     * Check if offline mode is enabled.
     * When enabled, the app operates with cached data only and does not connect to the server.
     * Requires disk-first cache mode to be enabled for full functionality.
     * Default is false (online mode).
     */
    fun isOfflineMode(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_OFFLINE_MODE, false)
    }

    /**
     * Set whether offline mode should be enabled.
     * Note: Should only be enabled when disk-first cache mode is active.
     */
    fun setOfflineMode(context: Context, enabled: Boolean) {
        edit(context) { putBoolean(KEY_OFFLINE_MODE, enabled) }
    }

    /**
     * Get the selected edge router ID for the workflow editor.
     * Default is "hermite" (Hermite spline).
     */
    fun getEdgeRouterId(context: Context): String {
        return prefs(context).getString(KEY_EDGE_ROUTER, DEFAULT_EDGE_ROUTER) ?: DEFAULT_EDGE_ROUTER
    }

    /**
     * Set the edge router ID for the workflow editor.
     */
    fun setEdgeRouterId(context: Context, routerId: String) {
        edit(context) { putString(KEY_EDGE_ROUTER, routerId) }
    }

    /**
     * Check if spell check and autocorrect are enabled in prompt input fields.
     * Default is false — AI prompts contain many non-standard tokens that would be
     * flagged as errors, so the feature is opt-in.
     */
    fun isPromptSpellCheckEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_PROMPT_SPELL_CHECK, false)
    }

    fun setPromptSpellCheckEnabled(context: Context, enabled: Boolean) {
        edit(context) { putBoolean(KEY_PROMPT_SPELL_CHECK, enabled) }
    }

    private const val KEY_PROMPT_EXPAND = "prompt_expand"

    fun isPromptExpandEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_PROMPT_EXPAND, false)
    }

    fun setPromptExpandEnabled(context: Context, enabled: Boolean) {
        edit(context) { putBoolean(KEY_PROMPT_EXPAND, enabled) }
    }

    private const val KEY_SAVE_TO_PHONE = "save_to_phone"
    private const val KEY_SAVE_TO_PHONE_SINCE = "save_to_phone_since"
    private const val KEY_LOCAL_KEEP_COUNT = "local_keep_count"

    /** How many of the newest gallery items are kept on the phone for offline viewing */
    const val LOCAL_KEEP_COUNT_DEFAULT = 300
    const val LOCAL_KEEP_COUNT_MIN = 50
    const val LOCAL_KEEP_COUNT_MAX = 2000
    const val LOCAL_KEEP_COUNT_STEP = 50
    /** Keep every image on the phone (no limit) */
    const val LOCAL_KEEP_ALL = Int.MAX_VALUE

    fun getLocalKeepCount(context: Context): Int {
        val v = prefs(context).getInt(KEY_LOCAL_KEEP_COUNT, LOCAL_KEEP_COUNT_DEFAULT)
        return if (v > LOCAL_KEEP_COUNT_MAX) LOCAL_KEEP_ALL else v.coerceAtLeast(LOCAL_KEEP_COUNT_MIN)
    }

    /** A count above [LOCAL_KEEP_COUNT_MAX] means [LOCAL_KEEP_ALL]. */
    fun setLocalKeepCount(context: Context, count: Int) {
        val v = if (count > LOCAL_KEEP_COUNT_MAX) LOCAL_KEEP_ALL else count.coerceAtLeast(LOCAL_KEEP_COUNT_MIN)
        edit(context) { putInt(KEY_LOCAL_KEEP_COUNT, v) }
    }

    /**
     * Whether gallery outputs are also saved to the phone's Photos
     * (Pictures/ComfyMobile, Movies/ComfyMobile). Default: false (only kept inside the app).
     */
    fun isSaveToPhoneEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_SAVE_TO_PHONE, false)
    }

    fun setSaveToPhoneEnabled(context: Context, enabled: Boolean) {
        val turnedOn = enabled && !isSaveToPhoneEnabled(context)
        edit(context) {
            putBoolean(KEY_SAVE_TO_PHONE, enabled)
            if (turnedOn) putLong(KEY_SAVE_TO_PHONE_SINCE, System.currentTimeMillis())
        }
    }

    /**
     * When saving to Photos was turned on (ms since epoch). Every item generated since then is
     * saved, however many there are (not only the newest ones kept on the device).
     */
    fun getSaveToPhoneSince(context: Context): Long {
        val p = prefs(context)
        if (p.contains(KEY_SAVE_TO_PHONE_SINCE)) return p.getLong(KEY_SAVE_TO_PHONE_SINCE, 0L)
        // Turned on before this was recorded: count from now
        val now = System.currentTimeMillis()
        edit(context) { putLong(KEY_SAVE_TO_PHONE_SINCE, now) }
        return now
    }

    private const val KEY_GALLERY_VIEW_MODE = "gallery_view_mode"

    /** Gallery view mode name (see GalleryViewMode). */
    fun getGalleryViewMode(context: Context): String? {
        return prefs(context).getString(KEY_GALLERY_VIEW_MODE, null)
    }

    fun setGalleryViewMode(context: Context, mode: String) {
        edit(context) { putString(KEY_GALLERY_VIEW_MODE, mode) }
    }

    private const val KEY_GALLERY_SORT_ORDER = "gallery_sort_order"
    private const val KEY_SLIDESHOW_SECONDS = "slideshow_seconds"
    private const val KEY_CURRENT_ALBUM_PREFIX = "current_album_"
    private const val KEY_LAST_ALBUM_PREFIX = "last_album_"

    /** Album selected for generation/gallery on a server, or null for none. */
    fun getCurrentAlbumId(context: Context, serverId: String): String? {
        return prefs(context).getString(KEY_CURRENT_ALBUM_PREFIX + serverId, null)
    }

    fun setCurrentAlbumId(context: Context, serverId: String, albumId: String?) {
        edit(context) {
            if (albumId == null) remove(KEY_CURRENT_ALBUM_PREFIX + serverId)
            else putString(KEY_CURRENT_ALBUM_PREFIX + serverId, albumId)
        }
    }

    /** Folder last selected on a server (new images go there while none is selected), or null. */
    fun getLastAlbumId(context: Context, serverId: String): String? {
        return prefs(context).getString(KEY_LAST_ALBUM_PREFIX + serverId, null)
    }

    fun setLastAlbumId(context: Context, serverId: String, albumId: String?) {
        edit(context) {
            if (albumId == null) remove(KEY_LAST_ALBUM_PREFIX + serverId)
            else putString(KEY_LAST_ALBUM_PREFIX + serverId, albumId)
        }
    }

    const val SLIDESHOW_SECONDS_DEFAULT = 4
    const val SLIDESHOW_SECONDS_MIN = 2
    const val SLIDESHOW_SECONDS_MAX = 20

    /** Seconds each picture stays on screen in the slideshow. */
    fun getSlideshowSeconds(context: Context): Int {
        return prefs(context).getInt(KEY_SLIDESHOW_SECONDS, SLIDESHOW_SECONDS_DEFAULT)
            .coerceIn(SLIDESHOW_SECONDS_MIN, SLIDESHOW_SECONDS_MAX)
    }

    fun setSlideshowSeconds(context: Context, seconds: Int) {
        edit(context) { putInt(KEY_SLIDESHOW_SECONDS, seconds.coerceIn(SLIDESHOW_SECONDS_MIN, SLIDESHOW_SECONDS_MAX)) }
    }

    private const val KEY_ALBUM_SORT_ORDER = "gallery_album_sort_order"

    /** Album list sort order name (see AlbumSortOrder). */
    fun getAlbumSortOrder(context: Context): String? {
        return prefs(context).getString(KEY_ALBUM_SORT_ORDER, null)
    }

    fun setAlbumSortOrder(context: Context, order: String) {
        edit(context) { putString(KEY_ALBUM_SORT_ORDER, order) }
    }

    /** Gallery sort order name (see GallerySortOrder). */
    fun getGallerySortOrder(context: Context): String? {
        return prefs(context).getString(KEY_GALLERY_SORT_ORDER, null)
    }

    fun setGallerySortOrder(context: Context, order: String) {
        edit(context) { putString(KEY_GALLERY_SORT_ORDER, order) }
    }
}
