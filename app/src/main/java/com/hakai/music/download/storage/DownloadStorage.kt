package com.hakai.music.download.storage

import android.Manifest
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.hakai.music.core.error.AppError
import com.hakai.music.core.error.AppException
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where downloads live.
 *
 * A song in progress is a private partial file. A finished one is published to the phone's own
 * Music folder, so file managers and other players see it and it outlives the app. Android 9 and
 * older need a storage permission for that; without it the song stays in the app's folder, where
 * this app can still play it. Songs saved by older versions stay where they are and keep working.
 */
@Singleton
class DownloadStorage @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {

    private val root: File
        get() = File(context.getExternalFilesDir(null) ?: context.filesDir, "downloads")
            .also { it.mkdirs() }

    private val partialRoot: File
        get() = File(root, ".partial").also { it.mkdirs() }

    /** Named for its encoding too: a resume must never continue one encoding with another. */
    fun partialFile(trackId: String, itag: Int?): File = File(partialRoot, "$trackId.${itag ?: 0}.part")

    fun deletePartials(trackId: String) {
        partialRoot.listFiles()?.filter { it.name.startsWith("$trackId.") }?.forEach { it.delete() }
    }

    /** Moves a finished partial to its final place and returns the URI it can be played from. */
    fun publish(partial: File, trackId: String, title: String, artist: String?, mimeType: String): String {
        val extension = extensionFor(mimeType)
        val name = "${displayName(title, artist, trackId)}.$extension"
        val uri = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> publishToMediaStore(partial, name, title, artist, mimeType)
            canWriteMusicFolder() -> publishToMusicFolder(partial, name)
            else -> File(root, "$trackId.$extension").also { partial.copyDurably(FileOutputStream(it)) }.toURI().toString()
        }
        partial.delete()
        return uri
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun publishToMediaStore(
        partial: File,
        name: String,
        title: String,
        artist: String?,
        mimeType: String,
    ): String {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name)
            put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
            put(MediaStore.Audio.Media.TITLE, title)
            artist?.let { put(MediaStore.Audio.Media.ARTIST, it) }
            put(MediaStore.Audio.Media.IS_MUSIC, 1)
            put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/$FOLDER")
            // Hidden from every other app until it is whole.
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: throw IOException("media store refused the file")
        try {
            val file = resolver.openFileDescriptor(uri, "w") ?: throw IOException("media store gave no file")
            partial.copyDurably(ParcelFileDescriptor.AutoCloseOutputStream(file))
            resolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
        } catch (failure: Throwable) {
            resolver.delete(uri, null, null)
            throw failure
        }
        return uri.toString()
    }

    private fun publishToMusicFolder(partial: File, name: String): String {
        @Suppress("DEPRECATION")
        val music = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
        val folder = File(music, FOLDER).apply { mkdirs() }
        var target = File(folder, name)
        var copy = 1
        while (target.exists()) target = File(folder, "${name.substringBeforeLast('.')} (${copy++}).${name.substringAfterLast('.')}")
        partial.copyDurably(FileOutputStream(target))
        MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), null, null)
        return target.toURI().toString()
    }

    /**
     * Copies and waits until the bytes are on the disk. The partial is deleted right after, and a
     * phone that loses power in between would otherwise be left with an empty song.
     */
    private fun File.copyDurably(output: FileOutputStream) = output.use { out ->
        inputStream().use { it.copyTo(out) }
        out.fd.sync()
    }

    private fun canWriteMusicFolder(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED

    /** Whether a saved song is still there to be opened. An empty file is a lost one. */
    fun isReadable(fileUri: String): Boolean = runCatching {
        val uri = fileUri.toUri()
        if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length != 0L } ?: false
        } else {
            File(URI(fileUri)).let { it.canRead() && it.length() > 0L }
        }
    }.getOrDefault(false)

    fun delete(fileUri: String) {
        runCatching {
            val uri = fileUri.toUri()
            if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
                context.contentResolver.delete(uri, null, null)
            } else {
                val file = File(URI(fileUri))
                if (file.delete() && !file.startsWith(root)) {
                    MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), null, null)
                }
            }
        }.onFailure { HakaiLog.warn(LogArea.DOWNLOAD, "could not delete a saved song", it) }
    }

    /**
     * Refuses a download that would leave the device with no headroom, rather than filling the
     * disk and failing partway with a confusing IO error.
     */
    fun requireFreeSpace(bytes: Long?) {
        // Twice, because publishing copies the finished file before the partial is removed.
        val needed = (bytes ?: 0L) * 2 + FREE_SPACE_MARGIN_BYTES
        val stat = StatFs(root.absolutePath)
        if (stat.availableBytes < needed) throw AppException(AppError.InsufficientStorage)
    }

    fun cleanupPartials(keepTrackIds: Set<String>) {
        partialRoot.listFiles()?.forEach { file ->
            val trackId = file.name.substringBefore('.')
            if (trackId !in keepTrackIds) file.delete()
        }
    }

    fun extensionFor(mimeType: String): String = when {
        mimeType.contains("mp4") || mimeType.contains("aac") -> "m4a"
        mimeType.contains("webm") || mimeType.contains("opus") -> "webm"
        mimeType.contains("mpeg") -> "mp3"
        else -> "bin"
    }

    internal companion object {
        /** The folder under the phone's Music folder. */
        const val FOLDER = "HakaiMusic"

        /**
         * "Artist - Title" as a file name. Only what file systems refuse is removed, so a title in
         * kana or hangul keeps its name; the length is kept well inside the 255-byte limit.
         */
        fun displayName(title: String, artist: String?, trackId: String): String {
            // "Artist - Song" uploads already say who it is, and their artist is often a channel name.
            val named = artist.isNullOrBlank() || " - " in title || title.contains(artist, ignoreCase = true)
            val full = if (named) title else "$artist - $title"
            return full.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim(' ', '.')
                .take(MAX_NAME_LENGTH)
                .trimEnd()
                .ifBlank { trackId }
        }

        const val FREE_SPACE_MARGIN_BYTES = 64L * 1024 * 1024
        const val MAX_NAME_LENGTH = 60
    }
}
