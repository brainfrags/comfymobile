package sh.hnet.comfychair.cache

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/** content:// URI of an app file (cache or files dir), e.g. for the video player. */
internal fun fileProviderUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

/**
 * Write [bytes] to the temp file a video is played from (cacheDir/playback_*.mp4, cleared with
 * the cache). [id] keeps the files of different videos apart.
 */
internal fun writePlaybackFile(context: Context, id: String, bytes: ByteArray): File =
    File(context.cacheDir, "playback_${id.hashCode()}.mp4").apply { writeBytes(bytes) }
