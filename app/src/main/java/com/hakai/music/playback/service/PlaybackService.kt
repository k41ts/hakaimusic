package com.hakai.music.playback.service

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import com.hakai.music.playback.NetworkRecovery
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.hakai.music.playback.engines.GiveUpOnRejectedStreamPolicy
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.hakai.music.MainActivity
import com.hakai.music.R
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.core.logging.PlaybackTrace
import com.hakai.music.core.config.UserPreferences
import com.hakai.music.di.ApplicationScope
import com.hakai.music.playback.PlayerManager
import com.hakai.music.playback.bridge.YouTubeWebViewHost
import com.hakai.music.playback.engines.ResolvingStreamDataSourceFactory
import com.hakai.music.playback.focus.PlaybackFocusController
import com.hakai.music.playback.loudness.VolumeController
import com.hakai.music.playback.toTrack
import com.hakai.music.source.api.StreamResolver
import com.hakai.music.source.youtube.OtherUploads
import com.hakai.music.widget.PlayerWidgetUpdater
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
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

    @Inject lateinit var otherUploads: OtherUploads

    @Inject lateinit var librarySessionCallback: PlaybackSessionCallback

    @Inject lateinit var webViewHost: YouTubeWebViewHost

    @Inject @ApplicationScope lateinit var applicationScope: CoroutineScope

    @Inject lateinit var userPreferences: UserPreferences

    private var player: ExoPlayer? = null
    private var playerManager: PlayerManager? = null
    private var mediaLibrarySession: MediaLibrarySession? = null
    private var focusController: PlaybackFocusController? = null
    private var volumeController: VolumeController? = null
    private var networkRecovery: NetworkRecovery? = null
    private var widgetUpdater: PlayerWidgetUpdater? = null

    override fun onCreate() {
        super.onCreate()

        val exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(
                    ResolvingStreamDataSourceFactory(this, okHttpClient, streamResolver),
                ).setLoadErrorHandlingPolicy(GiveUpOnRejectedStreamPolicy()),
            )
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                // Focus is owned by PlaybackFocusController instead: Media3's built-in handling
                // pauses for any app that takes focus, including another app's video, and it only
                // ever covers this player rather than the WebView engine as well.
                /* handleAudioFocus = */ false,
            )
            // Audio is small, so hold far more of it than the video-sized defaults: most songs end
            // up wholly in memory within seconds, and a dropped connection mid-song goes unheard.
            // Once a song is fully loaded the player starts loading the next one too.
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(
                        MIN_BUFFER_MS,
                        MAX_BUFFER_MS,
                        BUFFER_FOR_PLAYBACK_MS,
                        BUFFER_AFTER_REBUFFER_MS,
                    )
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build(),
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            // Previous restarts the track before it goes back to the one before it. Past this
            // window the button is a jump; inside it, it is "start this again", which is what a
            // listener means when they press it a few seconds into a song.
            .setMaxSeekToPreviousPositionMs(MAX_SEEK_TO_PREVIOUS_MS)
            .build()

        player = exoPlayer
        val session = MediaLibrarySession.Builder(this, exoPlayer, librarySessionCallback)
            .setSessionActivity(openAppIntent())
            .build()
        mediaLibrarySession = session

        val volume = VolumeController()
        volumeController = volume
        volume.attach(exoPlayer)
        applicationScope.launch {
            userPreferences.settings
                .map { it.normalizeLoudness }
                .distinctUntilChanged()
                .collect { volume.setEnabled(it) }
        }

        val focus = PlaybackFocusController(this, mainLooper, volume)
        focusController = focus
        focus.attach(exoPlayer)

        // The home-screen widget follows whatever is making sound, like the policies above.
        val widget = PlayerWidgetUpdater(this)
        widgetUpdater = widget
        widget.attach(exoPlayer)

        playerManager = PlayerManager(
            exoPlayer = exoPlayer,
            webViewHost = webViewHost,
            scope = applicationScope,
            looper = mainLooper,
            onPlayerSwapped = { swapped ->
                session.player = swapped
                // The focus policy and the volume policy both act on whatever is actually making
                // sound, so both follow the swap.
                focus.attach(swapped)
                volume.attach(swapped)
                widget.attach(swapped)
            },
            onSongRefused = otherUploads::distrust,
        )

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setChannelId(PLAYBACK_CHANNEL_ID)
                .setChannelName(R.string.notification_channel_playback)
                .build()
                .apply { setSmallIcon(R.drawable.ic_notification_hakai) },
        )
        session.setMediaButtonPreferences(mediaButtonPreferences(session.player))
        exoPlayer.addListener(MediaButtonListener(session))

        networkRecovery = NetworkRecovery(this, exoPlayer, mainLooper)
        exoPlayer.addListener(TraceListener(exoPlayer))
        exoPlayer.addListener(
            object : Player.Listener {
                override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                    if (reason != Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) return
                    otherUploads.remember(List(exoPlayer.mediaItemCount) { exoPlayer.getMediaItemAt(it).toTrack() })
                }
            },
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
        widgetUpdater?.release()
        widgetUpdater = null
        networkRecovery?.release()
        networkRecovery = null
        focusController?.release()
        focusController = null
        volumeController?.release()
        volumeController = null
        mediaLibrarySession?.release()
        mediaLibrarySession = null
        // PlayerManager owns both engines, including the ExoPlayer instance.
        playerManager?.release()
        playerManager = null
        player = null
        super.onDestroy()
    }

    /**
     * Shuffle and repeat are the controls a listener reaches for without unlocking the phone, so
     * they are published as session buttons instead of living only on the player screen.
     *
     * These are *preferences*: Media3 hands them to the platform, which decides how many actually
     * appear and where. Both are plain player commands, so a controller that never talks to our
     * code — Android Auto, a watch, a car head unit — can still execute them.
     */
    private fun mediaButtonPreferences(player: Player): List<CommandButton> {
        val shuffleOn = player.shuffleModeEnabled
        val shuffle = CommandButton.Builder(
            if (shuffleOn) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF,
        )
            .setDisplayName(getString(R.string.cd_shuffle))
            .setPlayerCommand(Player.COMMAND_SET_SHUFFLE_MODE, !shuffleOn)
            .setSlots(CommandButton.SLOT_BACK_SECONDARY, CommandButton.SLOT_OVERFLOW)
            .build()

        val repeat = CommandButton.Builder(
            when (player.repeatMode) {
                Player.REPEAT_MODE_ONE -> CommandButton.ICON_REPEAT_ONE
                Player.REPEAT_MODE_ALL -> CommandButton.ICON_REPEAT_ALL
                else -> CommandButton.ICON_REPEAT_OFF
            },
        )
            .setDisplayName(getString(R.string.cd_repeat))
            .setPlayerCommand(Player.COMMAND_SET_REPEAT_MODE, nextRepeatMode(player.repeatMode))
            .setSlots(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW)
            .build()

        return listOf(shuffle, repeat)
    }

    /**
     * A command button carries a fixed parameter, so the buttons are rebuilt whenever the state they
     * encode moves — otherwise the notification would keep offering the transition it already made.
     */
    private inner class MediaButtonListener(
        private val session: MediaLibrarySession,
    ) : Player.Listener {

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = refresh()

        override fun onRepeatModeChanged(repeatMode: Int) = refresh()

        override fun onAvailableCommandsChanged(availableCommands: Player.Commands) = refresh()

        private fun refresh() {
            session.setMediaButtonPreferences(mediaButtonPreferences(session.player))
        }
    }

    /**
     * Diagnostic mirror of the player. It changes no behaviour: it exists so a silent track can be
     * told apart from a track that never reached the player at all.
     */
    private inner class TraceListener(private val player: ExoPlayer) : Player.Listener {

        override fun onPlaybackStateChanged(playbackState: Int) = report("playbackState")

        override fun onIsPlayingChanged(isPlaying: Boolean) = report("isPlaying")

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) =
            report("playWhenReady reason=$reason")

        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
            PlaybackTrace.log(
                PlaybackTrace.Stage.EXO_STATE,
                mediaItem?.mediaId,
                "transition reason=$reason uri=${mediaItem?.localConfiguration?.uri}",
            )
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            PlaybackTrace.log(
                PlaybackTrace.Stage.EXO_AUDIO,
                player.currentMediaItem?.mediaId,
                "audioSessionId=$audioSessionId volume=${player.volume} " +
                    "deviceVolume=${player.deviceVolume} muted=${player.isDeviceMuted}",
            )
        }

        override fun onPlayerError(error: PlaybackException) {
            PlaybackTrace.warn(
                PlaybackTrace.Stage.EXO_ERROR,
                player.currentMediaItem?.mediaId,
                "code=${error.errorCode} name=${error.errorCodeName} " +
                    "cause=${error.cause?.let { it::class.simpleName }} " +
                    "causeMessage=${error.cause?.message} " +
                    "rootCause=${error.rootCauseName()}",
                error,
            )
        }

        private fun report(what: String) {
            PlaybackTrace.log(
                PlaybackTrace.Stage.EXO_STATE,
                player.currentMediaItem?.mediaId,
                "$what state=${player.playbackState.stateName()} isPlaying=${player.isPlaying} " +
                    "playWhenReady=${player.playWhenReady} volume=${player.volume} " +
                    "suppression=${player.playbackSuppressionReason} " +
                    "position=${player.currentPosition} duration=${player.duration} " +
                    "items=${player.mediaItemCount}",
            )
        }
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

private const val PLAYBACK_CHANNEL_ID = "hakai.playback"

/** Sonora uses the same three seconds, and so does most of the field; it reads as natural. */
private const val MAX_SEEK_TO_PREVIOUS_MS = 3_000L
private const val MIN_BUFFER_MS = 60_000
private const val MAX_BUFFER_MS = 360_000
private const val BUFFER_FOR_PLAYBACK_MS = 1_500
private const val BUFFER_AFTER_REBUFFER_MS = 4_000

private fun nextRepeatMode(current: Int): Int = when (current) {
    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
    else -> Player.REPEAT_MODE_OFF
}

private fun Int.stateName(): String = when (this) {
    Player.STATE_IDLE -> "IDLE"
    Player.STATE_BUFFERING -> "BUFFERING"
    Player.STATE_READY -> "READY"
    Player.STATE_ENDED -> "ENDED"
    else -> "UNKNOWN($this)"
}

private fun PlaybackException.rootCauseName(): String {
    var current: Throwable = this
    while (current.cause != null && current.cause !== current) current = current.cause!!
    return "${current::class.simpleName}: ${current.message}"
}
