package com.hakai.music.data.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.hakai.music.BuildConfig
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.core.util.Clock
import com.hakai.music.data.local.dao.SettingDao
import com.hakai.music.data.local.entity.SettingEntity
import com.hakai.music.di.ApplicationScope
import com.hakai.music.di.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Where the updater stands. One value for the whole app, so the dialog and Settings agree. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: AppRelease) : UpdateState

    /** [progress] is 0..1, or null while the size is unknown. */
    data class Downloading(val release: AppRelease, val progress: Float?) : UpdateState

    /** Downloaded and checked; waiting for Android's installer, or for the permission to open it. */
    data class Ready(val release: AppRelease, val file: File) : UpdateState
    data class Failed(val message: String, val release: AppRelease?) : UpdateState
}

/**
 * Updates the app from GitHub Releases, so an install made from an APK keeps itself current.
 *
 * It finds the newest release, downloads the APK for this build type into the cache, checks it
 * against the SHA-256 GitHub publishes, and hands it to Android's own installer. Android then
 * checks that the new APK is signed with the same key as the installed app and refuses it
 * otherwise; nothing here can install anything without the user confirming on the system screen.
 */
@Singleton
class AppUpdater @Inject constructor(
    @param:ApplicationContext private val context: Context,
    okHttpClient: OkHttpClient,
    private val settingDao: SettingDao,
    private val clock: Clock,
    @param:ApplicationScope private val scope: CoroutineScope,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** True while the update dialog should be on screen. */
    private val _prompt = MutableStateFlow(false)
    val prompt: StateFlow<Boolean> = _prompt.asStateFlow()

    // The shared client's 45-second call limit would cut a 30 MB download short on a slow
    // connection, and its disk cache has no business holding an APK.
    private val apiClient = okHttpClient
    private val downloadClient = okHttpClient.newBuilder()
        .cache(null)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private var job: Job? = null

    val currentVersionName: String get() = BuildConfig.VERSION_NAME

    /**
     * The check made on its own when the app opens: at most every few hours, and quiet. It only
     * puts the dialog up for a version the user has not already put off with "Later".
     */
    fun checkInBackground() {
        if (job?.isActive == true) return
        job = scope.launch {
            val now = clock.nowMillis()
            val last = settingDao.get(KEY_LAST_CHECK)?.toLongOrNull() ?: 0L
            if (now - last < AUTO_CHECK_INTERVAL_MS) return@launch
            val release = try {
                fetchNewer()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // Offline at launch is normal; the next launch tries again.
                HakaiLog.info(LogArea.UPDATE) { "update check skipped: ${failure.message}" }
                return@launch
            }
            settingDao.put(SettingEntity(KEY_LAST_CHECK, now.toString()))
            if (release == null) return@launch
            _state.value = UpdateState.Available(release)
            val dismissed = settingDao.get(KEY_DISMISSED)?.toIntOrNull() ?: 0
            if (release.versionCode > dismissed) _prompt.value = true
        }
    }

    /** "Check for updates" in Settings: always asks, and says what it found. */
    fun checkNow() {
        if (job?.isActive == true) return
        job = scope.launch {
            _state.value = UpdateState.Checking
            _state.value = try {
                val release = fetchNewer()
                settingDao.put(SettingEntity(KEY_LAST_CHECK, clock.nowMillis().toString()))
                if (release == null) {
                    UpdateState.UpToDate
                } else {
                    _prompt.value = true
                    UpdateState.Available(release)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                HakaiLog.warn(LogArea.UPDATE, "update check failed", failure)
                UpdateState.Failed("Couldn't reach GitHub. Check your connection and try again.", null)
            }
        }
    }

    /** Puts the dialog up; first asks GitHub again when this process has not seen the release yet. */
    fun showPrompt() {
        when (_state.value) {
            is UpdateState.Available, is UpdateState.Downloading, is UpdateState.Ready -> _prompt.value = true
            else -> checkNow()
        }
    }

    /** "Later": the dialog stays away for this version, and comes back for the next one. */
    fun dismiss() {
        _prompt.value = false
        val release = when (val current = _state.value) {
            is UpdateState.Available -> current.release
            is UpdateState.Failed -> current.release
            else -> null
        } ?: return
        scope.launch { settingDao.put(SettingEntity(KEY_DISMISSED, release.versionCode.toString())) }
    }

    /** Hides the dialog without putting the version off, as when a download carries on. */
    fun hidePrompt() {
        _prompt.value = false
    }

    fun download(release: AppRelease) {
        if (job?.isActive == true) return
        job = scope.launch {
            _state.value = UpdateState.Downloading(release, null)
            _state.value = try {
                val file = fetchApk(release)
                UpdateState.Ready(release, file)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                HakaiLog.warn(LogArea.UPDATE, "update download failed", failure)
                UpdateState.Failed(
                    failure.message?.takeIf { failure is UpdateException }
                        ?: "The download stopped. Check your connection and try again.",
                    release,
                )
            }
            val ready = _state.value
            if (ready is UpdateState.Ready && canInstall()) install(ready.file)
        }
    }

    /** Set while the user is on the system page allowing installs, so coming back carries on. */
    @Volatile private var installAfterPermission = false

    /** "Install": straight to the installer, or first to the page that allows it. */
    fun requestInstall(file: File) {
        if (canInstall()) {
            install(file)
            return
        }
        installAfterPermission = true
        context.startActivity(installPermissionIntent())
    }

    /** Called each time the app comes back to the screen. */
    fun onForeground() {
        val ready = _state.value
        if (installAfterPermission && ready is UpdateState.Ready && canInstall()) {
            installAfterPermission = false
            install(ready.file)
            return
        }
        checkInBackground()
    }

    /** Android asks once whether this app may install apps. */
    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    /** The system page where the user lets this app install updates. */
    private fun installPermissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Opens Android's installer on the downloaded APK. Returns false if nothing could open it. */
    private fun install(file: File): Boolean {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.wrapped", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (missing: ActivityNotFoundException) {
            HakaiLog.warn(LogArea.UPDATE, "no installer for the update", missing)
            _state.value = UpdateState.Failed("This phone has no app that can install the update.", null)
            false
        }
    }

    /**
     * For the background check: a newer release the user has neither put off with "Later" nor
     * been told about yet, and marks it told. Null when there is nothing new to say.
     */
    suspend fun newReleaseToAnnounce(): AppRelease? {
        val release = fetchNewer() ?: return null
        settingDao.put(SettingEntity(KEY_LAST_CHECK, clock.nowMillis().toString()))
        _state.value = UpdateState.Available(release)
        val dismissed = settingDao.get(KEY_DISMISSED)?.toIntOrNull() ?: 0
        val announced = settingDao.get(KEY_ANNOUNCED)?.toIntOrNull() ?: 0
        if (release.versionCode <= maxOf(dismissed, announced)) return null
        settingDao.put(SettingEntity(KEY_ANNOUNCED, release.versionCode.toString()))
        return release
    }

    /** The newest release, if it is newer than this install; null when this is already the newest. */
    private suspend fun fetchNewer(): AppRelease? = withContext(ioDispatcher) {
        val request = Request.Builder()
            .url("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .build()
        apiClient.newCall(request).execute().use { response ->
            // 404 is a repository with no release yet: nothing to update to, not a failure.
            if (response.code == HTTP_NOT_FOUND) return@withContext null
            if (!response.isSuccessful) throw IOException("GitHub answered ${response.code}")
            val release = parseLatestRelease(response.body.string(), BuildConfig.BUILD_TYPE)
            release?.takeIf { it.versionCode > BuildConfig.VERSION_CODE }
        }
    }

    private suspend fun fetchApk(release: AppRelease): File = withContext(ioDispatcher) {
        val dir = File(context.cacheDir, UPDATE_DIR).apply { mkdirs() }
        val target = File(dir, "hakaimusic-${release.versionCode}.apk")
        // An earlier, finished download of the same version is used as it is.
        if (target.exists() && release.sha256 != null && sha256(target) == release.sha256) return@withContext target
        dir.listFiles()?.forEach { it.delete() }

        val partial = File(dir, "${target.name}.part")
        val request = Request.Builder().url(release.apkUrl).build()
        downloadClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("download answered ${response.code}")
            val body = response.body
            val total = body.contentLength().takeIf { it > 0 } ?: release.sizeBytes.takeIf { it > 0 }
            val digest = MessageDigest.getInstance("SHA-256")
            var read = 0L
            var lastShown = -1
            body.byteStream().use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        read += count
                        if (total != null) {
                            val percent = (read * 100 / total).toInt()
                            if (percent != lastShown) {
                                lastShown = percent
                                _state.value = UpdateState.Downloading(release, percent / 100f)
                            }
                        }
                    }
                }
            }
            val hex = digest.digest().joinToString("") { "%02x".format(it) }
            if (release.sha256 != null && hex != release.sha256) {
                partial.delete()
                throw UpdateException("The downloaded file was damaged. Try again.")
            }
        }
        if (!partial.renameTo(target)) throw IOException("could not keep the download")
        target
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** A failure whose message is fit to show as it is. */
    private class UpdateException(message: String) : IOException(message)

    private companion object {
        const val KEY_LAST_CHECK = "update_last_check"
        const val KEY_DISMISSED = "update_dismissed_version"
        const val KEY_ANNOUNCED = "update_announced_version"
        const val AUTO_CHECK_INTERVAL_MS = 6L * 60 * 60 * 1000
        const val UPDATE_DIR = "updates"
        const val APK_MIME = "application/vnd.android.package-archive"
        const val HTTP_NOT_FOUND = 404
        const val BUFFER_BYTES = 64 * 1024
    }
}
