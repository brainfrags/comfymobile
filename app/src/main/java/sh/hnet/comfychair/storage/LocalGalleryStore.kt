package sh.hnet.comfychair.storage

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import sh.hnet.comfychair.ComfyUIClient
import sh.hnet.comfychair.cache.MediaCacheKey
import sh.hnet.comfychair.util.DebugLogger
import sh.hnet.comfychair.gallery.GalleryItem
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.resume

/**
 * Keeps an on-device copy of the newest gallery items (how many: [AppSettings.getLocalKeepCount]),
 * so they can be viewed without a connection. Older copies are removed from the device; the
 * PC's output folder stays the source of truth.
 *
 * Layout: filesDir/local_gallery/{serverId}/index.json + original files.
 * Optionally also saves each item once to the phone's shared Photos
 * (Pictures/ComfyMobile, Movies/ComfyMobile).
 */
object LocalGalleryStore {
    private const val TAG = "LocalGallery"
    private const val ROOT_DIR = "local_gallery"
    private const val INDEX_FILE = "index.json"
    private const val INDEX_SAVE_INTERVAL_MS = 3000L
    /** Stop keeping images when the phone has less than this left */
    private const val MIN_FREE_SPACE = 500L * 1024 * 1024

    private class Entry(
        var item: GalleryItem,
        val seq: Long,
        var downloaded: Boolean,
        var savedToPhone: Boolean,
        /** When it was generated (ms since epoch), 0 if unknown */
        var time: Long = 0L
    ) {
        fun toItem() = item.copy(index = seq.toInt(), timestamp = time)
    }

    // serverId -> (keyString -> entry)
    private val indexes = mutableMapOf<String, LinkedHashMap<String, Entry>>()
    private val lock = Any()

    private fun serverDir(context: Context, serverId: String) =
        File(File(context.filesDir, ROOT_DIR), serverId).apply { mkdirs() }

    private fun safeName(keyString: String) = keyString.replace(Regex("[^A-Za-z0-9._-]"), "_")

    /** Where the device copy of the item with cache key string [keyString] is (or would be) kept. */
    private fun copyFile(context: Context, serverId: String, keyString: String) =
        File(serverDir(context, serverId), if (keyString.startsWith("file:")) hashedName(keyString) else safeName(keyString))

    /**
     * Name for a file without a prompt id: its key is only a path, and [safeName] would give
     * paths that differ in other characters (e.g. Korean folder names) the same name.
     */
    private fun hashedName(keyString: String): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(keyString.toByteArray())
            .take(16).joinToString("") { "%02x".format(it) }
        return "file_$hash.${safeName(keyString.substringAfterLast('.', ""))}"
    }

    /** Local file for an item, or null if not stored on device. */
    fun localFile(context: Context, serverId: String?, key: MediaCacheKey): File? {
        if (serverId == null) return null
        val file = copyFile(context, serverId, key.keyString)
        return if (file.exists() && file.length() > 0) file else null
    }

    private fun index(context: Context, serverId: String): LinkedHashMap<String, Entry> =
        indexes.getOrPut(serverId) { load(context, serverId) }

    private fun load(context: Context, serverId: String): LinkedHashMap<String, Entry> {
        val map = LinkedHashMap<String, Entry>()
        try {
            val f = File(serverDir(context, serverId), INDEX_FILE)
            if (!f.exists()) return map
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val seq = o.getLong("seq")
                val item = GalleryItem(
                    promptId = o.getString("promptId"),
                    filename = o.getString("filename"),
                    subfolder = o.optString("subfolder", ""),
                    type = o.optString("type", "output"),
                    isVideo = o.optBoolean("isVideo", false),
                    index = seq.toInt()
                )
                val key = item.toCacheKey().keyString
                // Older indexes have no time: use the local copy's date as an approximation
                val time = o.optLong("time", 0L).takeIf { it > 0 }
                    ?: copyFile(context, serverId, key).takeIf { it.exists() }?.lastModified()
                    ?: 0L
                map[key] = Entry(item, seq, o.optBoolean("downloaded") || copyFile(context, serverId, key).exists(), o.optBoolean("savedToPhone"), time)
            }
        } catch (e: Exception) {
            DebugLogger.e(TAG, "Failed to load index: ${e.message}")
        }
        return map
    }

    private fun persist(context: Context, serverId: String) {
        try {
            val arr = JSONArray()
            index(context, serverId).values.forEach { e ->
                arr.put(JSONObject().apply {
                    put("promptId", e.item.promptId)
                    put("filename", e.item.filename)
                    put("subfolder", e.item.subfolder)
                    put("type", e.item.type)
                    put("isVideo", e.item.isVideo)
                    put("seq", e.seq)
                    put("downloaded", e.downloaded)
                    put("savedToPhone", e.savedToPhone)
                    put("time", e.time)
                })
            }
            val f = File(serverDir(context, serverId), INDEX_FILE)
            val tmp = File(f.parentFile, "$INDEX_FILE.tmp")
            tmp.writeText(arr.toString())
            tmp.renameTo(f)
        } catch (e: Exception) {
            DebugLogger.e(TAG, "Failed to save index: ${e.message}")
        }
    }

    /**
     * Register the items currently on the server and return the merged list:
     * server items plus items only kept on the device, newest first.
     * [serverItems] must be ordered newest first.
     *
     * @param fileOnServer Whether an item that is no longer in the server's history still has
     *   its file on the server (ComfyUI forgets its history when it restarts). Such items are
     *   kept as they were (date, generation info) even if they are not downloaded yet.
     */
    fun mergeWithServer(
        context: Context,
        serverId: String,
        serverItems: List<GalleryItem>,
        fileOnServer: (GalleryItem) -> Boolean = { false }
    ): List<GalleryItem> =
        synchronized(lock) {
            val idx = index(context, serverId)
            var nextSeq = (idx.values.maxOfOrNull { it.seq } ?: 0L) + 1
            // Oldest first so newer items get higher sequence numbers
            for (item in serverItems.asReversed()) {
                val k = item.toCacheKey().keyString
                val existing = idx[k]
                if (existing == null) {
                    val time = item.timestamp.takeIf { it > 0 } ?: System.currentTimeMillis()
                    idx[k] = Entry(item, nextSeq++, downloaded = false, savedToPhone = false, time = time)
                } else {
                    // The server's time is exact; prefer it over an approximation
                    if (item.timestamp > 0) existing.time = item.timestamp
                    if (existing.item.subfolder != item.subfolder || existing.item.type != item.type) {
                        // File was moved to another folder on the server; keep the same entry
                        existing.item = item.copy(index = existing.item.index)
                    }
                }
            }
            persist(context, serverId)
            val onServer = serverItems.mapTo(HashSet()) { it.key }
            idx.values
                .filter { it.downloaded || it.item.key in onServer || fileOnServer(it.item) }
                .sortedByDescending { it.seq }
                .map { it.toItem() }
        }

    /** Items available on device only (for offline mode). */
    fun storedItems(context: Context, serverId: String): List<GalleryItem> = synchronized(lock) {
        index(context, serverId).values
            .filter { it.downloaded }
            .sortedByDescending { it.seq }
            .map { it.toItem() }
    }

    /**
     * Register files found only in the output folder (no history), so they are kept on the
     * device like the others.
     * @param complete [files] is all of them: copies of other such files are removed
     */
    fun registerFiles(context: Context, serverId: String, files: List<GalleryItem>, complete: Boolean) {
        synchronized(lock) {
            val idx = index(context, serverId)
            var changed = false
            if (complete) {
                val keys = files.mapTo(HashSet()) { it.key }
                for (key in idx.values.filter { it.item.isOutputFile && it.item.key !in keys }.map { it.item.key }) {
                    idx.remove(key)
                    copyFile(context, serverId, key).delete()
                    changed = true
                }
            }
            var nextSeq = (idx.values.maxOfOrNull { it.seq } ?: 0L) + 1
            for (item in files.asReversed()) {
                if (item.key in idx) continue
                idx[item.key] = Entry(item, nextSeq++, downloaded = false, savedToPhone = false, time = item.timestamp)
                changed = true
            }
            if (changed) persist(context, serverId)
        }
    }

    /**
     * An image renamed when it was moved ("a.png" -> "a (1).png") has an entry under each name:
     * keep only the one with its name now, with the copy that is already there. Call with [lock] held.
     */
    private fun mergeRenamed(context: Context, serverId: String, locate: (GalleryItem) -> GalleryItem) {
        val idx = index(context, serverId)
        val renamed = idx.values.mapNotNull { old ->
            idx[locate(old.item).key]?.takeIf { it !== old }?.let { old to it }
        }
        if (renamed.isEmpty()) return
        for ((old, new) in renamed) {
            val file = copyFile(context, serverId, old.item.key)
            if (old.downloaded && !new.downloaded && file.renameTo(copyFile(context, serverId, new.item.key))) {
                new.downloaded = true
            } else {
                file.delete()
            }
            if (old.savedToPhone) new.savedToPhone = true
            idx.remove(old.item.key)
        }
        persist(context, serverId)
    }

    /**
     * Keep the newest [AppSettings.getLocalKeepCount] items on the device: download those not
     * kept yet (and, if enabled, save them to the phone's Photos) and remove older copies.
     * Runs sequentially; safe to call repeatedly.
     *
     * @param noCache Items not to keep on the device (folders set to no cache)
     * @param locate The item where its file is now (files are moved while this runs)
     */
    suspend fun syncDownloads(
        context: Context,
        serverId: String,
        client: ComfyUIClient,
        noCache: (GalleryItem) -> Boolean,
        locate: (GalleryItem) -> GalleryItem,
        onProgress: (done: Int, total: Int) -> Unit
    ) {
        val saveToPhone = AppSettings.isSaveToPhoneEnabled(context)
        val keepCount = AppSettings.getLocalKeepCount(context)
        // Everything generated since it was turned on goes to Photos, also what is not kept on
        // the device; files without history were not generated here
        val since = if (saveToPhone) AppSettings.getSaveToPhoneSince(context) else Long.MAX_VALUE
        fun Entry.wantsPhoto() = saveToPhone && !savedToPhone && !item.isOutputFile && time >= since

        val pending = synchronized(lock) {
            mergeRenamed(context, serverId, locate)
            val all = index(context, serverId).values.sortedWith(compareByDescending<Entry> { it.time }.thenByDescending { it.seq })
            // Items of "don't keep on phone" folders are never kept (and don't count toward the limit)
            val (excluded, newestFirst) = all.partition { noCache(locate(it.item)) }
            // Beyond the limit: free the space (the item stays in the gallery while it is on the PC)
            val tooOld = (newestFirst.drop(keepCount) + excluded).filter { it.downloaded }
            if (tooOld.isNotEmpty()) {
                tooOld.forEach { e ->
                    copyFile(context, serverId, e.item.key).delete()
                    e.downloaded = false
                }
                DebugLogger.i(TAG, "Removed ${tooOld.size} copies from the device (keeping $keepCount, ${excluded.size} in no-cache folders)")
                persist(context, serverId)
            }
            val kept = newestFirst.take(keepCount).filter { !it.downloaded || it.wantsPhoto() }
            val photosOnly = (newestFirst.drop(keepCount) + excluded).filter { it.wantsPhoto() }
            kept.map { it to true } + photosOnly.map { it to false }
        }
        if (pending.isEmpty()) return
        DebugLogger.i(TAG, "Syncing ${pending.size} items (device copy / Photos)")

        // The index is written now and then, not for every one of thousands of images
        var savedAt = System.currentTimeMillis()
        try {
            for ((i, next) in pending.withIndex()) {
                onProgress(i, pending.size)
                val (entry, keepCopy) = next
                if (keepCopy && context.filesDir.usableSpace < MIN_FREE_SPACE) {
                    DebugLogger.w(TAG, "Phone storage almost full; stopped keeping images")
                    break
                }
                // Removed meanwhile
                if (synchronized(lock) { index(context, serverId)[entry.item.key] !== entry }) continue

                val item = entry.item
                val file = copyFile(context, serverId, item.key)
                val hasCopy = entry.downloaded && file.exists()
                val available: ByteArray? = if (hasCopy) {
                    try { file.readBytes() } catch (_: Exception) { null }
                } else {
                    val at = locate(item)
                    val fetched = suspendCancellableCoroutine<ByteArray?> { cont ->
                        client.fetchRawBytes(at.filename, at.subfolder, at.type) { b, _ -> cont.resume(b) }
                    }
                    // Moved meanwhile: its old name may be another image's already
                    fetched?.takeIf { locate(item) == at }
                }
                val bytes = available ?: continue  // Not available now; retry on next sync

                if (keepCopy && !hasCopy) {
                    try {
                        // Renamed when done: a copy that is there is always complete
                        val tmp = File(file.parentFile, "download.tmp")
                        tmp.writeBytes(bytes)
                        if (tmp.renameTo(file)) entry.downloaded = true
                    } catch (e: Exception) {
                        DebugLogger.e(TAG, "Failed to write local copy: ${e.message}")
                    }
                }
                if (entry.wantsPhoto() && saveToPhotos(context, item, bytes)) entry.savedToPhone = true

                if (System.currentTimeMillis() - savedAt > INDEX_SAVE_INTERVAL_MS) {
                    synchronized(lock) { persist(context, serverId) }
                    savedAt = System.currentTimeMillis()
                }
            }
        } finally {
            synchronized(lock) { persist(context, serverId) }
        }
    }

    /**
     * Compare the size of every copy with the file on the PC and remove those that differ
     * (another image's picture, or changed on the PC); the next sync downloads them again.
     * @return Number of copies removed
     */
    suspend fun removeWrongCopies(
        context: Context,
        serverId: String,
        client: ComfyUIClient,
        locate: (GalleryItem) -> GalleryItem
    ): Int {
        val copies = synchronized(lock) { index(context, serverId).values.filter { it.downloaded } }
        val wrong = copies.chunked(8).flatMap { chunk ->
            coroutineScope {
                chunk.map { entry ->
                    async(Dispatchers.IO) {
                        val at = locate(entry.item)
                        val size = client.fetchFileSize(at.filename, at.subfolder, at.type)
                        entry.takeIf { size != null && size != copyFile(context, serverId, entry.item.key).length() }
                    }
                }.awaitAll().filterNotNull()
            }
        }
        if (wrong.isEmpty()) return 0
        DebugLogger.i(TAG, "Removed ${wrong.size} copies that differ from the PC")
        synchronized(lock) {
            wrong.forEach {
                copyFile(context, serverId, it.item.key).delete()
                it.downloaded = false
            }
            persist(context, serverId)
        }
        return wrong.size
    }

    private fun mimeFor(filename: String, isVideo: Boolean): String {
        val ext = filename.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "avi" -> "video/x-msvideo"
            else -> if (isVideo) "video/mp4" else "image/png"
        }
    }

    private fun saveToPhotos(context: Context, item: GalleryItem, bytes: ByteArray): Boolean {
        val mime = mimeFor(item.filename, item.isVideo)
        val isVideoMime = mime.startsWith("video/")
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, item.filename)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                (if (isVideoMime) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/ComfyMobile"
            )
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = if (isVideoMime) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val resolver = context.contentResolver
        val uri = resolver.insert(collection, values) ?: return false
        return try {
            resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: throw IllegalStateException("no stream")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            true
        } catch (e: Exception) {
            DebugLogger.e(TAG, "Failed to save to Photos: ${e.message}")
            resolver.delete(uri, null, null)
            false
        }
    }

    // Generation records (the prompt/graph used), kept per promptId so the
    // generation info survives a ComfyUI restart even if the file has no metadata.

    private fun recordFile(context: Context, serverId: String, promptId: String): File =
        File(File(serverDir(context, serverId), "records").apply { mkdirs() }, "${safeName(promptId)}.json")

    /** Save the prompt graph of every history entry not saved yet. */
    fun saveGenerationRecords(context: Context, serverId: String, historyJson: JSONObject) {
        for (promptId in historyJson.keys()) {
            try {
                val file = recordFile(context, serverId, promptId)
                if (file.exists()) continue
                // History entry: { "prompt": [number, prompt_id, {graph}, extra_data, outputs], ... }
                val graph = historyJson.optJSONObject(promptId)
                    ?.optJSONArray("prompt")
                    ?.optJSONObject(2) ?: continue
                file.writeText(graph.toString())
            } catch (e: Exception) {
                DebugLogger.w(TAG, "Failed to save generation record: ${e.message}")
            }
        }
    }

    /** The saved prompt graph (API format JSON) for a prompt, or null. */
    fun loadGenerationRecord(context: Context, serverId: String?, promptId: String): String? {
        if (serverId == null) return null
        val file = recordFile(context, serverId, promptId)
        return if (file.exists()) try { file.readText() } catch (_: Exception) { null } else null
    }

    /**
     * Remove single items (by cache key string) from the device copy. The generation
     * record of a prompt is removed once none of its items are left.
     */
    fun removeKeys(context: Context, serverId: String?, keyStrings: Set<String>) {
        if (serverId == null || keyStrings.isEmpty()) return
        synchronized(lock) {
            val idx = index(context, serverId)
            val removed = keyStrings.mapNotNull { k -> idx.remove(k)?.also { copyFile(context, serverId, k).delete() } }
            if (removed.isEmpty()) return
            val remainingPrompts = idx.values.mapTo(HashSet()) { it.item.promptId }
            removed.map { it.item.promptId }.distinct()
                .filter { it !in remainingPrompts }
                .forEach { recordFile(context, serverId, it).delete() }
            persist(context, serverId)
        }
    }
}
