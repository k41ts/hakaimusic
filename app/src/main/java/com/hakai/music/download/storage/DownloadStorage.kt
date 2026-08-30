package com.hakai.music.download.storage

import android.content.Context
import android.os.StatFs
import com.hakai.music.core.error.AppError
import com.hakai.music.core.error.AppException
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Files live in app-specific external storage: no permission is needed, the location is
 * predictable, and uninstalling the app takes its downloads with it.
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

    fun partialFile(trackId: String): File = File(partialRoot, "$trackId.part")

    fun finalFile(trackId: String, title: String, extension: String): File =
        File(root, "${sanitize(title)}-$trackId.$extension")

    fun existingFinalFile(trackId: String): File? =
        root.listFiles()?.firstOrNull { it.isFile && it.name.contains(trackId) }

    /**
     * Refuses a download that would leave the device with no headroom, rather than filling the
     * disk and failing partway with a confusing IO error.
     */
    fun requireFreeSpace(bytes: Long?) {
        val needed = (bytes ?: 0L) + FREE_SPACE_MARGIN_BYTES
        val stat = StatFs(root.absolutePath)
        if (stat.availableBytes < needed) throw AppException(AppError.InsufficientStorage)
    }

    fun cleanupPartials(keepTrackIds: Set<String>) {
        partialRoot.listFiles()?.forEach { file ->
            val trackId = file.name.removeSuffix(".part")
            if (trackId !in keepTrackIds) file.delete()
        }
    }

    fun extensionFor(mimeType: String): String = when {
        mimeType.contains("mp4") || mimeType.contains("aac") -> "m4a"
        mimeType.contains("webm") || mimeType.contains("opus") -> "webm"
        mimeType.contains("mpeg") -> "mp3"
        else -> "bin"
    }

    private fun sanitize(name: String): String =
        name.replace(Regex("[^A-Za-z0-9 ._-]"), "").trim().take(MAX_NAME_LENGTH).ifBlank { "track" }

    private companion object {
        const val FREE_SPACE_MARGIN_BYTES = 64L * 1024 * 1024
        const val MAX_NAME_LENGTH = 60
    }
}
