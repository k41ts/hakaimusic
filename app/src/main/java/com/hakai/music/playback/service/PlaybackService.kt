package com.hakai.music.playback.service

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.hakai.music.MainActivity
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.di.ApplicationScope
import com.hakai.music.playback.PlayerManager
import com.hakai.music.playback.bridge.YouTubeWebViewHost
import com.hakai.music.playback.engines.ResolvingStreamDataSourceFactory
import com.hakai.music.source.api.StreamResolver
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import okhttp3.OkHttpClient

/**
 * The long-lived owner of playback. The Activity is disposable: everything the user hears is driven
 * from here, so Home, screen off, rotation and Activity recreation do not interrupt a track.
 */
@UnstableApi
@AndroidEntryPoint
class PlaybackService : MediaLibraryService() {

    @Inject lateinit var okHttpClient: OkHttpClient

    @Inject lateinit var streamResolver: StreamResolver

    @Inject lateinit var librarySessionCallback: PlaybackSessionCallback

    @Inject lateinit var webViewHost: YouTubeWebViewHost

    @Inject @ApplicationScope lateinit var applicationScope: CoroutineScope

    private var player: ExoPlayer? = null
    private var playerManager: PlayerManager? = null
    private var mediaLibrarySession: MediaLibrarySession? = null

    override fun onCreate() {
        super.onCreate()

        val exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(
                    ResolvingStreamDataSourceFactory(okHttpClient, streamResolver),
                ),
            )
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        player = exoPlayer
        val session = MediaLibrarySession.Builder(this, exoPlayer, librarySessionCallback)
            .setSessionActivity(openAppIntent())
            .build()
        mediaLibrarySession = session

        playerManager = PlayerManager(
            exoPlayer = exoPlayer,
            webViewHost = webViewHost,
            scope = applicationScope,
            looper = mainLooper,
            onPlayerSwapped = { swapped -> session.player = swapped },
        )

        HakaiLog.info(LogArea.PLAYER) { "playback service created" }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        mediaLibrarySession

    /**
     * Swiping the app away should not kill audio that is still playing, but leaving a paused,
     * invisible session alive is just a stuck notification.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val current = player
        if (current == null || !current.playWhenReady || current.mediaItemCount == 0) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        mediaLibrarySession?.release()
        mediaLibrarySession = null
        // PlayerManager owns both engines, including the ExoPlayer instance.
        playerManager?.release()
        playerManager = null
        player = null
        super.onDestroy()
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
