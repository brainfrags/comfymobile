package sh.hnet.comfychair.storage

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import sh.hnet.comfychair.gallery.GalleryItem
import sh.hnet.comfychair.util.DebugLogger
import java.io.File

/**
 * Per-server gallery organisation that is not an album:
 * - trash: items deleted by the user (file id -> time moved to trash)
 * - purged: items deleted from the trash; hidden for good
 * - dates: dates set by dragging an item to another place (file id -> ms since epoch);
 *   they win over the server's date
 * - moves: files the app moved into another output folder (original file id -> new path
 *   relative to the output folder), so history items still find their file
 * - folders: album folders created in the app (shown even while empty)
 * - covers: album cover chosen by the user (album id -> file id)
 * - albumOrder: custom album order set by drag and drop (album ids, first = top)
 * - hiddenAlbums: albums hidden from the album list (album ids)
 * - albumSorts: item order inside an album, if it has its own (album id -> sort order name)
 * - pcFolders: those of [folders] the PC's last listing had; one that is gone from a later
 *   listing was deleted on the PC (one never listed still has to be created there)
 * - noCacheAlbums: folders whose items are not kept on the phone (album ids)
 * - pendingMoves: prompts generated while a folder album was selected (prompt id -> folder);
 *   their files are moved into the folder once they appear
 *
 * Items are identified by [GalleryItem.libraryId].
 *
 * Stored in filesDir/local_gallery/{serverId}/library.json
 */
data class GalleryLibrary(
    val trash: Map<String, Long> = emptyMap(),
    val purged: Set<String> = emptySet(),
    val dates: Map<String, Long> = emptyMap(),
    val moves: Map<String, String> = emptyMap(),
    val folders: Set<String> = emptySet(),
    val pendingMoves: Map<String, String> = emptyMap(),
    val covers: Map<String, String> = emptyMap(),
    val albumOrder: List<String> = emptyList(),
    val hiddenAlbums: Set<String> = emptySet(),
    val albumSorts: Map<String, String> = emptyMap(),
    val noCacheAlbums: Set<String> = emptySet(),
    val pcFolders: Set<String> = emptySet()
)

object GalleryLibraryStore {
    private const val TAG = "GalleryLibrary"
    private const val FILE = "library.json"

    private fun file(context: Context, serverId: String): File =
        File(File(File(context.filesDir, "local_gallery"), serverId).apply { mkdirs() }, FILE)

    fun load(context: Context, serverId: String): GalleryLibrary {
        return try {
            val f = file(context, serverId)
            if (!f.exists()) return GalleryLibrary()
            val o = JSONObject(f.readText())
            GalleryLibrary(
                trash = o.longMap("trash"),
                purged = o.stringList("purged").toSet(),
                dates = o.longMap("dates"),
                moves = o.stringMap("moves"),
                folders = o.stringList("folders").toSet(),
                pendingMoves = o.stringMap("pendingMoves"),
                covers = o.stringMap("covers"),
                albumOrder = o.stringList("albumOrder"),
                hiddenAlbums = o.stringList("hiddenAlbums").toSet(),
                albumSorts = o.stringMap("albumSorts"),
                noCacheAlbums = o.stringList("noCacheAlbums").toSet(),
                pcFolders = o.stringList("pcFolders").toSet()
            )
        } catch (e: Exception) {
            DebugLogger.e(TAG, "Failed to load library: ${e.message}")
            GalleryLibrary()
        }
    }

    private fun JSONObject.stringList(name: String): List<String> =
        optJSONArray(name)?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()

    private fun JSONObject.stringMap(name: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        optJSONObject(name)?.let { m -> m.keys().forEach { k -> map[k] = m.optString(k) } }
        return map
    }

    private fun JSONObject.longMap(name: String): Map<String, Long> {
        val map = mutableMapOf<String, Long>()
        optJSONObject(name)?.let { m -> m.keys().forEach { k -> map[k] = m.optLong(k) } }
        return map
    }

    private fun mapJson(map: Map<String, Any>) = JSONObject().apply { map.forEach { (k, v) -> put(k, v) } }

    fun save(context: Context, serverId: String, library: GalleryLibrary) {
        try {
            val o = JSONObject().apply {
                put("trash", mapJson(library.trash))
                put("purged", JSONArray(library.purged.toList()))
                put("dates", mapJson(library.dates))
                put("moves", mapJson(library.moves))
                put("folders", JSONArray(library.folders.toList()))
                put("pendingMoves", mapJson(library.pendingMoves))
                put("covers", mapJson(library.covers))
                put("albumOrder", JSONArray(library.albumOrder))
                put("hiddenAlbums", JSONArray(library.hiddenAlbums.toList()))
                put("albumSorts", mapJson(library.albumSorts))
                put("noCacheAlbums", JSONArray(library.noCacheAlbums.toList()))
                put("pcFolders", JSONArray(library.pcFolders.toList()))
            }
            val f = file(context, serverId)
            val tmp = File(f.parentFile, "$FILE.tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(f)
        } catch (e: Exception) {
            DebugLogger.e(TAG, "Failed to save library: ${e.message}")
        }
    }
}
